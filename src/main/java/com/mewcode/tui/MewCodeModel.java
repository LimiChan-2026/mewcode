package com.mewcode.tui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.AgentTool;
import com.mewcode.agent.ApprovalRequest;
import com.mewcode.agent.CancelToken;
import com.mewcode.agent.CompactEvent;
import com.mewcode.agent.CompactPhase;
import com.mewcode.agent.LaunchFork;
import com.mewcode.agent.Phase;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.compact.CompactConstants;
import com.mewcode.compact.Token;
import com.mewcode.llm.LlmClient;
import com.mewcode.memory.Manager;
import com.mewcode.session.SessionInfo;
import com.mewcode.session.SessionList;
import com.mewcode.session.SessionLoader;
import com.mewcode.session.Writer;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.prompt.Reminder;
import com.mewcode.permission.Mode;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.command.Builtins;
import com.mewcode.command.CommandRegistry;
import com.mewcode.command.Dispatch;
import com.mewcode.command.Kind;
import com.mewcode.command.Ui;
import com.mewcode.command.SkillSummary;
import com.mewcode.command.Skills;
import com.mewcode.command.WorktreeAccessor;
import com.mewcode.command.WorktreeCommand;
import com.mewcode.command.TeamCommand;
import com.mewcode.team.TeamManager;
import com.mewcode.coordinator.Coordinator;
import com.mewcode.skills.Catalog;
import com.mewcode.skills.Executor;
import com.mewcode.hook.DispatchResult;
import com.mewcode.hook.Event;
import com.mewcode.hook.Payload;
import com.mewcode.tui.tea.Command;
import com.mewcode.tui.tea.KeyPressMessage;
import com.mewcode.tui.tea.Message;
import com.mewcode.tui.tea.Model;
import com.mewcode.tui.tea.QuitMessage;
import com.mewcode.tui.tea.UpdateResult;
import com.mewcode.tui.tea.WindowSizeMessage;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.BlockingQueue;

/** The application state machine: provider picker, input editor, streaming and transcript. */
public final class MewCodeModel implements Model, Ui {
    private static final String VERSION = "0.5.0";
    private static final int STREAM_RENDER_CHUNK_CODE_POINTS = 320;
    private static final ObjectMapper JSON = new ObjectMapper();
    private final List<ProviderConfig> providers;
    private final ToolRegistry registry;
    private final CommandRegistry commandRegistry;
    private final CompletionMenu completion = new CompletionMenu();
    private final PermissionEngine permissions;
    // transcript 与 pendingCommits 会被 /compact 的 worker 线程通过 pushSystemNotice /
    // pushCompactResult 写入，与 UI 线程并发；用并发容器 + 同步块守护。
    private final List<ChatMessage> transcript =
            java.util.Collections.synchronizedList(new ArrayList<>());
    private final Deque<String> pendingCommits = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private final StringBuilder input = new StringBuilder();
    private int inputCursor;
    private final StringBuilder streamBuffer = new StringBuilder();
    private final StringBuilder pendingRenderText = new StringBuilder();
    private final TerminalSanitizer streamSanitizer = new TerminalSanitizer();
    private AppState state;
    private int selectedProvider;
    private ProviderConfig activeProvider;
    private LlmClient client;
    private Agent activeAgent;
    private CancelToken turnCancel;
    private ConversationManager conversation;
    private BlockingQueue<AgentEvent> events;
    private final List<String> currentTools = new ArrayList<>();
    private Mode mode;
    private ApprovalRequest pendingApproval;
    private int approvalCursor;
    private int iteration;
    private long usageInput;
    private long usageOutput;
    private boolean streaming;
    private boolean quit;
    private long startedAt;
    private long ticks;
    private int terminalWidth = 80;

    // ch08: 跨 run 持有的长生命周期状态
    private SessionRuntime runtime;
    private Agent agent; // 持久化 Agent，不再每轮 build
    private Writer writer;
    private final Manager memoryManager;
    private final String instructionText;
    private final Catalog catalog;
    private final Executor skillExecutor;
    private final com.mewcode.task.Manager taskManager;
    private final com.mewcode.subagent.Catalog subAgentCatalog;
    private final AgentTool agentTool;
    private boolean taskNotificationsSubscribed;
    private ConversationManager eventConversation;
    private boolean forkRun;
    private String forkSkillName = "skill";
    private List<SessionInfo> resumeSessions = List.of();
    private String resumeFilter = "";
    private int resumeCursor;
    private com.mewcode.worktree.WorktreeManager worktreeManager;
    private Path activeCwd;
    private TeamManager teamManager;
    private boolean coordinatorMode;
    private final Deque<String> pendingTeamUpdates =
            new java.util.concurrent.ConcurrentLinkedDeque<>();
    private long lastTeamMailPollNanos;

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry) {
        this(providers, registry, PermissionEngine.create(Path.of("")));
    }
    public void setTeamManager(TeamManager value) { this.teamManager = value; }
    public void setCoordinatorMode(boolean value) { this.coordinatorMode = value; }

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry, PermissionEngine permissions) {
        this(providers, registry, permissions, null);
    }

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry, PermissionEngine permissions,
                         SessionRuntime runtime) {
        this(providers, registry, permissions, runtime, null, null, "");
    }

    /** Package-visible test seam for exercising TUI streaming without an HTTP provider. */
    static MewCodeModel withClientForTesting(List<ProviderConfig> providers, ToolRegistry registry,
                                             PermissionEngine permissions, LlmClient client) {
        MewCodeModel model = new MewCodeModel(providers, registry, permissions);
        model.client = java.util.Objects.requireNonNull(client);
        return model;
    }

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry, PermissionEngine permissions,
                        SessionRuntime runtime, Writer writer, Manager memoryManager, String instructionText) {
        this(providers, registry, permissions, runtime, writer, memoryManager, instructionText, null, null);
    }

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry, PermissionEngine permissions,
                        SessionRuntime runtime, Writer writer, Manager memoryManager, String instructionText,
                        Catalog catalog, Executor skillExecutor) {
        this(providers, registry, permissions, runtime, writer, memoryManager, instructionText,
                catalog, skillExecutor, null, null, null);
    }

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry, PermissionEngine permissions,
                        SessionRuntime runtime, Writer writer, Manager memoryManager, String instructionText,
                        Catalog catalog, Executor skillExecutor,
                        com.mewcode.task.Manager taskManager,
                        com.mewcode.subagent.Catalog subAgentCatalog,
                        AgentTool agentTool) {
        this.providers = List.copyOf(providers);
        this.registry = registry;
        this.commandRegistry = new CommandRegistry();
        Builtins.registerAll(commandRegistry);
        this.catalog = catalog;
        this.skillExecutor = skillExecutor;
        this.taskManager = taskManager;
        this.subAgentCatalog = subAgentCatalog;
        this.agentTool = agentTool;
        if (catalog != null && skillExecutor != null) Skills.register(commandRegistry, catalog.list().stream()
                .map(skill -> new SkillSummary(skill.meta().name(), skill.meta().description(), skill.source().toString(), skill.meta().mode())).toList(), skillExecutor);
        this.permissions = permissions == null ? PermissionEngine.create(Path.of("")) : permissions;
        this.mode = this.permissions.startMode();
        this.runtime = runtime;
        this.writer = writer;
        this.memoryManager = memoryManager;
        this.instructionText = instructionText == null ? "" : instructionText;
        this.state = providers.size() == 1 ? AppState.CHAT : AppState.PROVIDER_SELECT;
        if (providers.size() == 1) activate(0);
    }

    @Override
    public Command init() {
        dispatchHook(Event.SESSION_START, java.util.Map.of());
        subscribeTaskNotifications();
        return Command.println(renderBanner());
    }

    @Override
    public UpdateResult<MewCodeModel> update(Message message) {
        ticks++;
        pollTaskApproval();
        if (!(message instanceof KeyPressMessage)) {
            UpdateResult<MewCodeModel> autonomous = pollTeamMailAndMaybeStartTurn();
            if (autonomous != null) return autonomous;
        }
        if (message instanceof WindowSizeMessage size) {
            terminalWidth = Math.max(40, size.width());
            return result(pollStream());
        }
        if (message instanceof QuitMessage) {
            stopAndQuit();
            return result(Command.quit());
        }
        if (message instanceof KeyPressMessage key) {
            return handleKey(key);
        }
        return result(pollStream());
    }

    private UpdateResult<MewCodeModel> pollTeamMailAndMaybeStartTurn() {
        if (teamManager == null) return null;
        long now = System.nanoTime();
        if (now - lastTeamMailPollNanos >= Duration.ofSeconds(1).toNanos()) {
            lastTeamMailPollNanos = now;
            try {
                for (TeamManager.LeadMail update : teamManager.pollLeadMail()) {
                    var message = update.message();
                    pendingTeamUpdates.add("""
                            <team-update team="%s" from="%s" type="%s" summary="%s">
                            %s
                            </team-update>
                            """.formatted(
                            TerminalSanitizer.plainText(update.teamName()),
                            TerminalSanitizer.plainText(message.from()),
                            message.type().wireValue(),
                            TerminalSanitizer.plainText(message.summary()),
                            TerminalSanitizer.plainText(message.content())).strip());
                }
            } catch (java.io.IOException error) {
                String notice = "Team mailbox 读取失败：" + TerminalSanitizer.plainText(
                        String.valueOf(error.getMessage()));
                transcript.add(new ChatMessage(ChatMessage.Role.ERROR, notice, 0));
                pendingCommits.add(errorBlock(notice, 0));
            }
        }
        if (pendingTeamUpdates.isEmpty() || streaming || state != AppState.CHAT
                || pendingApproval != null || input.length() > 0 || conversation == null
                || client == null) {
            return null;
        }
        StringBuilder prompt = new StringBuilder();
        String update;
        while ((update = pendingTeamUpdates.pollFirst()) != null) {
            if (!prompt.isEmpty()) prompt.append("\n\n");
            prompt.append(update);
        }
        if (runtime != null) runtime.appendReminders(List.of(prompt.toString()));
        return startTurn(prompt.toString(), "[team-update] 队员发来新消息");
    }

    private UpdateResult<MewCodeModel> handleKey(KeyPressMessage key) {
        if ("ctrl+c".equals(key.key())) {
            if (streaming || state == AppState.APPROVING) {
                cancelTurn();
                return result(Command.none());
            }
            stopAndQuit();
            return result(Command.quit());
        }
        if ("escape".equals(key.key()) && (streaming || state == AppState.APPROVING)) {
            cancelTurn();
            return result(Command.none());
        }
        if (state == AppState.PROVIDER_SELECT) {
            return handleProviderSelection(key);
        }
        if (state == AppState.RESUMING) return updateResume(key);
        if (state == AppState.APPROVING) return updateApproval(key);
        if ("shift+tab".equals(key.key()) && !streaming) {
            mode = nextMode(mode);
            String notice = "权限模式已切换为 " + mode.displayName() + "。";
            transcript.add(new ChatMessage(ChatMessage.Role.NOTICE, notice, 0));
            return result(Command.println(noticeBlock(notice)));
        }
        if (completion.active() && handleCompletionKey(key)) return result(Command.none());
        if (streaming) return result(Command.none());
        return switch (key.key()) {
            case "backspace" -> {
                if (inputCursor > 0) input.deleteCharAt(--inputCursor);
                syncCompletionFromInput();
                yield result(Command.none());
            }
            case "left" -> {
                inputCursor = Math.max(0, inputCursor - 1);
                yield result(Command.none());
            }
            case "right" -> {
                inputCursor = Math.min(input.length(), inputCursor + 1);
                yield result(Command.none());
            }
            case "alt+enter" -> {
                input.insert(inputCursor++, '\n');
                syncCompletionFromInput();
                yield result(Command.none());
            }
            case "enter" -> submit();
            case "character" -> {
                if (!Character.isISOControl(key.character())) input.insert(inputCursor++, key.character());
                syncCompletionFromInput();
                yield result(Command.none());
            }
            default -> result(Command.none());
        };
    }

    private UpdateResult<MewCodeModel> handleProviderSelection(KeyPressMessage key) {
        switch (key.key()) {
            case "up" -> selectedProvider = Math.floorMod(selectedProvider - 1, providers.size());
            case "down" -> selectedProvider = Math.floorMod(selectedProvider + 1, providers.size());
            case "enter" -> activate(selectedProvider);
            case "ctrl+c" -> stopAndQuit();
            default -> { }
        }
        return result(Command.none());
    }

    private UpdateResult<MewCodeModel> submit() {
        String prompt = input.toString().trim();
        if (prompt.isEmpty()) return result(Command.none());

        if (dispatchSlash(prompt)) {
            input.setLength(0);
            inputCursor = 0;
            completion.hide();
            return result(Command.none());
        }
        DispatchResult hook = dispatchHook(Event.USER_PROMPT_SUBMIT, java.util.Map.of("prompt", prompt));
        if (hook.blocked()) {
            error("[hook " + hook.blockingHookName() + "] " + hook.reason());
            return result(Command.none());
        }
        input.setLength(0);
        inputCursor = 0;
        completion.hide();

        return startTurn(prompt, prompt);
    }

    private UpdateResult<MewCodeModel> startTurn(String prompt, String displayedPrompt) {
        String safeDisplayedPrompt = TerminalSanitizer.plainText(displayedPrompt);
        transcript.add(new ChatMessage(ChatMessage.Role.USER, safeDisplayedPrompt, 0));
        conversation.addUserMessage(prompt);
        streamBuffer.setLength(0);
        pendingRenderText.setLength(0);
        streamSanitizer.reset();
        pendingCommits.clear();
        currentTools.clear();
        iteration = 0;
        startedAt = System.nanoTime();
        streaming = true;
        turnCancel = new CancelToken();
        // ch08: 复用持久化 Agent，不再每轮构建
        if (agent == null) {
            agent = new Agent(client, registry, VERSION, permissions, runtime, memoryManager,
                    coordinatorMode ? instructionText + Coordinator.systemPromptSuffix() : instructionText,
                    catalog, coordinatorMode ? Coordinator.allowedTools() : List.of());
            if (agentTool != null) agentTool.setParent(agent);
        }
        agent.setToolContext(com.mewcode.tool.ToolContext.withCwd(effectiveCwd()));
        activeAgent = agent;
        events = activeAgent.run(conversation, mode, turnCancel);
        eventConversation = conversation;
        forkRun = false;
        return result(Command.println(userBlock(safeDisplayedPrompt)));
    }

    private Command pollStream() {
        if (!pendingCommits.isEmpty()) return Command.println(pendingCommits.removeFirst());
        if (!streaming || events == null) return Command.none();
        if (renderNextTextChunk()) return Command.none();
        for (int seen = 0; seen < 200; seen++) {
            AgentEvent event = events.poll();
            if (event == null) break;
            if (event instanceof CompactEvent c) {
                String notice = Commands.formatCompactNotice(c);
                transcript.add(new ChatMessage(ChatMessage.Role.NOTICE, notice, 0));
                pendingCommits.add(noticeBlock(notice));
            } else if (event instanceof AgentEvent.Text delta) {
                pendingRenderText.append(streamSanitizer.sanitizeChunk(delta.delta()));
                if (renderNextTextChunk()) return Command.none();
            } else if (event instanceof AgentEvent.Tool tool) {
                handleToolEvent(tool);
            } else if (event instanceof AgentEvent.UsageReport usage) {
                usageInput += usage.inputTokens();
                usageOutput += usage.outputTokens();
            } else if (event instanceof AgentEvent.Iteration progress) {
                iteration = progress.number();
            } else if (event instanceof AgentEvent.Notice notice) {
                flushPartialResponse();
                transcript.add(new ChatMessage(ChatMessage.Role.NOTICE, notice.message(), 0));
                pendingCommits.add(noticeBlock(notice.message()));
            } else if (event instanceof AgentEvent.Approval approval) {
                pendingApproval = approval.request();
                approvalCursor = 0;
                state = AppState.APPROVING;
                return pendingCommits.isEmpty() ? Command.none() : Command.println(pendingCommits.removeFirst());
            } else if (event instanceof AgentEvent.Done) {
                finishAgentTurn();
            } else if (event instanceof AgentEvent.Failed error) {
                finishError(error.message());
            }
        }
        return pendingCommits.isEmpty() ? Command.none() : Command.println(pendingCommits.removeFirst());
    }

    private void handleToolEvent(AgentEvent.Tool toolEvent) {
        var event = toolEvent.event();
        if (event.phase() == Phase.START) {
            flushPartialResponse();
            currentTools.add(toolCallLabel(event.name(), event.argumentsPreview()));
        } else {
            if (!currentTools.isEmpty()) currentTools.removeFirst();
            String rendered = toolBlock(event.name(), event.argumentsPreview(), event.result(), event.isError());
            transcript.add(new ChatMessage(event.isError() ? ChatMessage.Role.TOOL_ERROR : ChatMessage.Role.TOOL, rendered, 0));
            pendingCommits.add(rendered);
        }
    }

    private void finishAgentTurn() {
        streaming = false;
        state = AppState.CHAT;
        pendingApproval = null;
        long elapsed = elapsedMillis();
        currentTools.clear();
        if (forkRun) {
            String completed = eventConversation == null ? "" : eventConversation.getMessages().stream()
                    .filter(message -> message.role() == com.mewcode.conversation.Message.Role.ASSISTANT)
                    .reduce((first, second) -> second).map(com.mewcode.conversation.Message::content).orElse("");
            if (completed.isBlank()) completed = "[skill review failed: no final response]";
            conversation.addAssistantMessage(completed);
            transcript.add(new ChatMessage(ChatMessage.Role.ASSISTANT, completed, elapsed));
            pendingCommits.add(assistantBlock(completed, elapsed));
            streamBuffer.setLength(0);
            forkRun = false;
        } else if (!streamBuffer.isEmpty()) {
            String completed = streamBuffer.toString();
            transcript.add(new ChatMessage(ChatMessage.Role.ASSISTANT, completed, elapsed));
            pendingCommits.add(assistantBlock(completed, elapsed));
            streamBuffer.setLength(0);
        }
        iteration = 0;
        turnCancel = null;
        pendingRenderText.setLength(0);
        // ch08: Agent 是持久化的，不要 null 掉
    }

    private void finishError(String error) {
        if (forkRun) {
            String failed = "[skill " + forkSkillName + " failed: " + error + "]";
            conversation.addAssistantMessage(failed);
            transcript.add(new ChatMessage(ChatMessage.Role.ASSISTANT, failed, elapsedMillis()));
            pendingCommits.add(assistantBlock(failed, elapsedMillis()));
            forkRun = false;
        }
        flushPartialResponse();
        streaming = false;
        state = AppState.CHAT;
        pendingApproval = null;
        currentTools.clear();
        long elapsed = elapsedMillis();
        String message = "请求失败：" + error;
        transcript.add(new ChatMessage(ChatMessage.Role.ERROR, message, elapsed));
        pendingCommits.add(errorBlock(message, elapsed));
        iteration = 0;
        turnCancel = null;
        pendingRenderText.setLength(0);
        // ch08: Agent 是持久化的，不要 null 掉
    }

    private void activate(int index) {
        selectedProvider = index;
        activeProvider = providers.get(index);
        client = LlmClient.create(activeProvider);
        if (memoryManager != null) memoryManager.setProvider(client, client.model());
        if (writer != null) writer.setModel(client.model());
        conversation = writer == null ? new ConversationManager()
                : new ConversationManager(writer::onAppend, writer::onReplace);
        // ch08: 注入 contextWindow 到 runtime
        if (runtime != null) {
            runtime.contextWindow = activeProvider.effectiveContextWindow();
        }
        state = AppState.CHAT;
    }

    // ── command.Ui implementation ──

    /** Dispatches a slash input locally and reports whether it was a command-shaped input. */
    public boolean dispatchSlash(String text) {
        refreshSkillCommands();
        String stripped = text == null ? "" : text.strip();
        if (stripped.equals("/worktree") || stripped.startsWith("/worktree ")) {
            try {
                String tail = stripped.length() == "/worktree".length() ? ""
                        : stripped.substring("/worktree".length()).trim();
                WorktreeCommand.handle(this, tail);
            } catch (Exception error) {
                error(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            }
            return true;
        }
        if (stripped.equals("/team") || stripped.startsWith("/team ")) {
            try {
                String tail = stripped.length() == "/team".length() ? "" : stripped.substring("/team".length()).trim();
                TeamCommand.handle(this, teamManager, tail);
            } catch (Exception error) {
                error(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            }
            return true;
        }
        Dispatch.Parsed parsed = Dispatch.parse(text);
        if (!parsed.isSlash()) return false;
        var command = commandRegistry.lookup(parsed.name());
        if (command.isEmpty()) {
            String suffix = parsed.name().isEmpty() ? "" : ": /" + parsed.name();
            println("未知命令" + suffix + "。输入 /help 查看可用命令");
            return true;
        }
        if (command.get().kind() != Kind.LOCAL && !idle()) {
            error("请等待当前任务完成");
            return true;
        }
        try {
            command.get().handler().handle(this);
        } catch (Exception exception) {
            error(exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage());
        }
        return true;
    }

    private boolean handleCompletionKey(KeyPressMessage key) {
        return switch (key.key()) {
            case "up" -> { completion.moveUp(); yield true; }
            case "down" -> { completion.moveDown(); yield true; }
            case "escape" -> { completion.hide(); yield true; }
            case "tab" -> {
                if (completion.selected() != null) executeSelectedCompletion();
                else completion.hide();
                yield true;
            }
            case "enter" -> {
                if (completion.selected() != null) executeSelectedCompletion();
                else {
                    String text = input.toString().strip();
                    input.setLength(0);
                    inputCursor = 0;
                    completion.hide();
                    dispatchSlash(text);
                }
                yield true;
            }
            default -> false;
        };
    }

    private void executeSelectedCompletion() {
        String text = "/" + completion.selected().name();
        input.setLength(0);
        inputCursor = 0;
        completion.hide();
        dispatchSlash(text);
    }

    private void syncCompletionFromInput() { refreshSkillCommands(); completion.update(input.toString(), commandRegistry); }

    private void refreshSkillCommands() {
        if (catalog != null && skillExecutor != null) Skills.register(commandRegistry, listCatalogSkills(), skillExecutor);
    }

    @Override public void println(String notice) { pushSystemNotice(notice); }

    @Override public void error(String message) {
        String text = message == null ? "未知错误" : message;
        transcript.add(new ChatMessage(ChatMessage.Role.ERROR, text, 0));
        pendingCommits.add(errorBlock(text, 0));
    }

    @Override public Mode mode() { return mode; }
    @Override public void setMode(Mode newMode) { mode = newMode; }
    @Override public long usageInput() { return usageInput; }
    @Override public long usageOutput() { return usageOutput; }
    @Override public String modelName() { return activeProvider == null ? "" : activeProvider.getModel(); }
    @Override public String cwd() { return effectiveCwd().toString(); }
    @Override public int toolCount() { return registry.count(); }
    @Override public List<String> memoryFiles() {
        if (memoryManager == null) return List.of();
        Manager.FilesList files = memoryManager.listFiles();
        return java.util.stream.Stream.concat(files.project().stream(), files.user().stream()).toList();
    }
    @Override public String sessionPath() { return writer == null ? "" : writer.path().toString(); }
    @Override public String sessionId() { return runtime == null || runtime.session == null ? "" : runtime.session.sessionId(); }
    @Override public boolean idle() { return !streaming && state == AppState.CHAT; }
    @Override public WorktreeAccessor worktreeAccessor() {
        return worktreeManager == null ? null : new TuiWorktreeAccessor(worktreeManager, path -> activeCwd = path);
    }

    /** Injected after construction so existing test constructors stay source compatible. */
    public void setWorktreeManager(com.mewcode.worktree.WorktreeManager manager) {
        worktreeManager = manager;
        if (manager != null && manager.currentSession() != null) {
            activeCwd = Path.of(manager.currentSession().worktreePath());
        }
    }

    private Path effectiveCwd() {
        return activeCwd == null ? Path.of("").toAbsolutePath().normalize() : activeCwd.toAbsolutePath().normalize();
    }

    @Override public void quit() { stopAndQuit(); }

    @Override public void forceCompact() {
        Thread.ofVirtual().name("mewcode-compact-cmd").start(() -> {
            Agent current = agent;
            if (current == null) { println("Agent 未启动（先发一条消息开始会话），无法执行 compact。"); return; }
            println("正在压缩上下文...");
            pushCompactResult(current.runForceCompact(conversation, registry.definitions()));
        });
    }

    @Override public void openResumeMenu() { beginResume(); }

    @Override public void injectAndSend(String displayLabel, String presetPrompt) {
        startTurn(presetPrompt, displayLabel);
    }

    @Override public List<SkillSummary> listCatalogSkills() {
        if (catalog == null) return List.of();
        return catalog.list().stream().map(skill -> new SkillSummary(skill.meta().name(), skill.meta().description(),
                skill.source().toString(), skill.meta().mode())).toList();
    }
    @Override public List<String> listActiveSkills() { return runtime == null ? List.of() : runtime.activeSkills.names(); }
    @Override public void clearActiveSkills() { if (runtime != null) runtime.activeSkills.clear(); }
    @Override public void appendAssistantMessage(String text) {
        conversation.addAssistantMessage(text);
        transcript.add(new ChatMessage(ChatMessage.Role.ASSISTANT, text, 0));
        pendingCommits.add(assistantBlock(text, 0));
    }
    @Override public List<com.mewcode.conversation.Message> recentMessages(int count) {
        List<com.mewcode.conversation.Message> all = conversation.getMessages();
        return all.subList(Math.max(0, all.size() - Math.max(0, count)), all.size());
    }
    @Override public void runForkSkill(String displayLabel, String prompt, List<String> allowedTools) {
        ConversationManager forkConversation = new ConversationManager();
        forkConversation.addUserMessage(prompt);
        streamBuffer.setLength(0); pendingCommits.clear(); currentTools.clear(); iteration = 0;
        startedAt = System.nanoTime(); streaming = true; turnCancel = new CancelToken(); forkRun = true;
        forkSkillName = displayLabel.startsWith("/") ? displayLabel.substring(1) : displayLabel;
        transcript.add(new ChatMessage(ChatMessage.Role.USER, displayLabel, 0));
        SessionRuntime childRuntime = agent == null ? isolatedRuntime() : agent.createChildRuntime();
        List<String> filteredTools = com.mewcode.tool.ToolFilter.applyAgentToolFilter(
                new com.mewcode.tool.ToolFilter.FilterParams(
                        registry.names(), 1, false, false,
                        allowedTools, List.of(), registry.skillToolNames()));
        LaunchFork.Options options = new LaunchFork.Options(
                client, registry, VERSION, permissions, childRuntime, instructionText, catalog,
                filteredTools, "", Agent.MAX_ITERATIONS, Mode.DEFAULT, false,
                com.mewcode.agent.ApprovalUpgrader.DEFAULT,
                "skill-fork-" + forkSkillName, false);
        activeAgent = LaunchFork.create(options);
        eventConversation = forkConversation;
        events = LaunchFork.launchEvents(turnCancel, forkConversation, "", options);
        pendingCommits.add(userBlock(displayLabel));
    }

    @Override public void clearAndNewSession() {
        try {
            dispatchHook(Event.SESSION_END, java.util.Map.of());
            SessionContext newSession = SessionContext.create(Path.of("").toAbsolutePath());
            Writer newWriter = Writer.create(newSession.sessionDir());
            if (client != null) newWriter.setModel(client.model());
            Writer oldWriter = writer;
            writer = newWriter;
            conversation = new ConversationManager(newWriter::onAppend, newWriter::onReplace);
            if (oldWriter != null) oldWriter.close();
            if (runtime != null) runtime.resetForNewSession(newSession);
            agent = null;
            activeAgent = null;
            if (agentTool != null) agentTool.setParent(null);
            usageInput = 0;
            usageOutput = 0;
            iteration = 0;
            dispatchHook(Event.SESSION_START, java.util.Map.of());
            synchronized (transcript) { transcript.clear(); }
            pendingCommits.clear();
            println("已清空当前会话，开启新 session");
        } catch (Exception exception) {
            error("无法创建新会话: " + exception.getMessage());
        }
    }

    void pushSystemNotice(String notice) {
        transcript.add(new ChatMessage(ChatMessage.Role.NOTICE, notice, 0));
        pendingCommits.add(noticeBlock(notice));
    }

    void cancelCurrentTurn() {
        cancelTurn();
    }

    private SessionRuntime isolatedRuntime() {
        if (runtime == null) return null;
        SessionRuntime child = new SessionRuntime(
                new com.mewcode.compact.state.ContentReplacementState(),
                new com.mewcode.compact.Recovery.RecoveryState(),
                new com.mewcode.compact.state.AutoCompactTrackingState(),
                runtime.session,
                runtime.contextWindow);
        child.hookEngine = runtime.hookEngine;
        return child;
    }

    private void subscribeTaskNotifications() {
        if (taskManager == null || taskNotificationsSubscribed) return;
        taskNotificationsSubscribed = true;
        taskManager.subscribeDone().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }
            @Override public void onNext(String id) {
                taskManager.get(id).ifPresent(task -> {
                    if (runtime != null) {
                        runtime.appendReminders(List.of(com.mewcode.task.Manager.notification(task)));
                    }
                });
            }
            @Override public void onError(Throwable throwable) {
                System.err.println("task notification stream failed: " + throwable.getMessage());
            }
            @Override public void onComplete() { }
        });
    }

    private void pollTaskApproval() {
        if (taskManager == null || pendingApproval != null) return;
        ApprovalRequest approval = taskManager.pollApproval();
        if (approval == null) return;
        pendingApproval = approval;
        approvalCursor = 0;
        state = AppState.APPROVING;
    }

    void requestQuit() {
        stopAndQuit();
    }

    boolean isStreaming() { return streaming; }

    void beginResume() {
        try {
            Path sessionsDir = Path.of("").toAbsolutePath().resolve(".mewcode/sessions");
            resumeSessions = SessionList.list(sessionsDir);
            resumeFilter = "";
            resumeCursor = 0;
            state = AppState.RESUMING;
            if (resumeSessions.isEmpty()) pushSystemNotice("没有可恢复的历史会话。");
        } catch (Exception e) {
            pushSystemNotice("无法读取会话列表: " + e.getMessage());
            state = AppState.CHAT;
        }
    }

    private UpdateResult<MewCodeModel> updateResume(KeyPressMessage key) {
        List<SessionInfo> visible = filteredSessions();
        switch (key.key()) {
            case "escape" -> state = AppState.CHAT;
            case "up" -> { if (!visible.isEmpty()) resumeCursor = Math.floorMod(resumeCursor - 1, visible.size()); }
            case "down" -> { if (!visible.isEmpty()) resumeCursor = Math.floorMod(resumeCursor + 1, visible.size()); }
            case "backspace" -> { if (!resumeFilter.isEmpty()) resumeFilter = resumeFilter.substring(0, resumeFilter.length() - 1); resumeCursor = 0; }
            case "character" -> { if (!Character.isISOControl(key.character())) { resumeFilter += key.character(); resumeCursor = 0; } }
            case "enter" -> { if (!visible.isEmpty()) resume(visible.get(Math.min(resumeCursor, visible.size() - 1))); }
            default -> { }
        }
        return result(Command.none());
    }

    private List<SessionInfo> filteredSessions() {
        String needle = resumeFilter.toLowerCase(java.util.Locale.ROOT);
        return resumeSessions.stream().filter(info -> info.title().toLowerCase(java.util.Locale.ROOT).contains(needle)).toList();
    }

    private void resume(SessionInfo info) {
        try {
            dispatchHook(Event.SESSION_END, java.util.Map.of());
            List<com.mewcode.conversation.Message> messages = new ArrayList<>(SessionLoader.load(info.dir()));
            if (Instant.now().minus(Duration.ofHours(6)).isAfter(info.modifiedAt())) {
                messages.add(com.mewcode.conversation.Message.user("[系统提示] 本会话已暂停超过 6 小时。部分上下文可能已过时，如需最新信息请重新读取相关文件。"));
            }
            if (writer != null) writer.close();
            writer = Writer.open(info.dir());
            if (client != null) writer.setModel(client.model());
            conversation = ConversationManager.fromMessages(messages, writer::onAppend, writer::onReplace);
            restoreTranscript(messages);
            if (runtime != null) runtime.session = SessionContext.open(Path.of("").toAbsolutePath(), info.id());
            agent = new Agent(client, registry, VERSION, permissions, runtime, memoryManager,
                    coordinatorMode ? instructionText + Coordinator.systemPromptSuffix() : instructionText,
                    catalog, coordinatorMode ? Coordinator.allowedTools() : List.of());
            if (runtime != null) {
                long estimated = Token.estimateTokens(runtime.getUsageAnchor(), conversation.getMessages(),
                        runtime.getAnchorMsgLen());
                long limit = runtime.contextWindow - CompactConstants.SUMMARY_RESERVE
                        - CompactConstants.AUTO_SAFETY_MARGIN;
                if (estimated >= limit) {
                    Agent.ForceCompactResult result = agent.runForceCompact(conversation, registry.definitions());
                    if (result.error() != null) pushSystemNotice("恢复会话时压缩失败: " + result.error().getMessage());
                }
            }
            state = AppState.CHAT;
            if (runtime != null) runtime.resetForNewSession(runtime.session);
            dispatchHook(Event.SESSION_RESUME, java.util.Map.of());
            pushSystemNotice("已恢复会话 " + info.id() + "，共 " + messages.size() + " 条消息");
        } catch (Exception e) {
            state = AppState.CHAT;
            pushSystemNotice("恢复会话失败: " + e.getMessage());
        }
    }

    @Override public List<com.mewcode.hook.HookRule> hookRules() {
        return runtime == null || runtime.hookEngine == null ? List.of() : runtime.hookEngine.rules();
    }

    @Override public List<String> hookSources() {
        return runtime == null || runtime.hookEngine == null ? List.of() : runtime.hookEngine.sources();
    }

    private DispatchResult dispatchHook(Event event, java.util.Map<String, Object> extras) {
        if (runtime == null || runtime.hookEngine == null) return DispatchResult.empty();
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("event", event.wireName());
        data.put("session_id", sessionId());
        data.put("cwd", cwd());
        data.put("mode", mode == null ? "default" : mode.name().toLowerCase(java.util.Locale.ROOT));
        data.putAll(extras);
        DispatchResult result = runtime.hookEngine.dispatch(event, new Payload(data));
        runtime.appendReminders(result.injectedPrompts());
        return result;
    }

    /** Replays restored protocol messages into the terminal's committed scrollback and exit dump. */
    private void restoreTranscript(List<com.mewcode.conversation.Message> messages) {
        synchronized (transcript) {
            transcript.clear();
        }
        pendingCommits.clear();
        for (com.mewcode.conversation.Message message : messages) {
            switch (message.role()) {
                case USER -> {
                    ChatMessage replay = new ChatMessage(ChatMessage.Role.USER, message.content(), 0);
                    transcript.add(replay);
                    pendingCommits.add(userBlock(replay.content()));
                }
                case ASSISTANT -> {
                    if (!message.content().isBlank()) {
                        ChatMessage replay = new ChatMessage(ChatMessage.Role.ASSISTANT, message.content(), 0);
                        transcript.add(replay);
                        pendingCommits.add(assistantBlock(replay.content(), 0));
                    }
                    for (var call : message.toolCalls()) {
                        String rendered = Styles.TOOL.render("● " + call.name() + "(" + call.arguments() + ")");
                        transcript.add(new ChatMessage(ChatMessage.Role.TOOL, rendered, 0));
                        pendingCommits.add(rendered);
                    }
                }
                case TOOL -> {
                    for (var result : message.toolResults()) {
                        String rendered = toolBlock("工具结果", result.toolCallId(), result.content(), result.isError());
                        transcript.add(new ChatMessage(result.isError() ? ChatMessage.Role.TOOL_ERROR : ChatMessage.Role.TOOL,
                                rendered, 0));
                        pendingCommits.add(rendered);
                    }
                }
            }
        }
    }

    void setPermissionMode(Mode m) {
        this.mode = m;
    }

    void startDoTurn() {
        mode = Mode.DEFAULT;
        startTurn(Reminder.EXECUTE_DIRECTIVE, "/do  执行上面的计划");
    }

    Agent getAgent() {
        return agent;
    }

    List<ToolDefinition> getToolDefinitions() {
        return registry.definitions();
    }

    ConversationManager getConversation() {
        return conversation;
    }

    void pushCompactResult(Agent.ForceCompactResult result) {
        CompactEvent ev = new CompactEvent(CompactPhase.AFTER_AUTO,
                result.before(), result.after(), result.error());
        String notice = Commands.formatCompactNotice(ev);
        transcript.add(new ChatMessage(ChatMessage.Role.NOTICE, notice, 0));
        pendingCommits.add(noticeBlock(notice));
    }

    private void stopAndQuit() {
        dispatchHook(Event.SESSION_END, java.util.Map.of());
        if (activeAgent != null) activeAgent.cancel();
        else if (client != null) client.cancel();
        quit = true;
        streaming = false;
    }

    private void cancelTurn() {
        if (pendingApproval != null) {
            pendingApproval.respond().offer(Outcome.DENY_ONCE);
            pendingApproval = null;
            state = AppState.CHAT;
        }
        pendingRenderText.setLength(0);
        if (turnCancel != null) turnCancel.cancel();
    }

    private UpdateResult<MewCodeModel> updateApproval(KeyPressMessage key) {
        switch (key.key()) {
            case "up" -> approvalCursor = Math.floorMod(approvalCursor - 1, 3);
            case "down" -> approvalCursor = Math.floorMod(approvalCursor + 1, 3);
            case "enter" -> sendApproval(outcomeFor(approvalCursor));
            default -> { }
        }
        return result(Command.none());
    }

    private void sendApproval(Outcome outcome) {
        if (pendingApproval == null) return;
        pendingApproval.respond().offer(outcome);
        pendingApproval = null;
        state = AppState.CHAT;
    }

    private static Outcome outcomeFor(int index) {
        return switch (index) {
            case 0 -> Outcome.ALLOW_ONCE;
            case 1 -> Outcome.ALLOW_FOREVER;
            default -> Outcome.DENY_ONCE;
        };
    }

    private static Mode nextMode(Mode current) {
        Mode[] modes = Mode.values();
        return modes[(current.ordinal() + 1) % modes.length];
    }

    private void flushPartialResponse() {
        if (streamBuffer.isEmpty()) return;
        String preamble = streamBuffer.toString();
        transcript.add(new ChatMessage(ChatMessage.Role.ASSISTANT, preamble, 0));
        pendingCommits.add(assistantPartialBlock(preamble));
        streamBuffer.setLength(0);
    }

    /** Advances one visual frame so queued provider output cannot skip the live TUI. */
    private boolean renderNextTextChunk() {
        if (pendingRenderText.isEmpty()) return false;
        int codePoints = pendingRenderText.codePointCount(0, pendingRenderText.length());
        int end = pendingRenderText.offsetByCodePoints(0,
                Math.min(STREAM_RENDER_CHUNK_CODE_POINTS, codePoints));
        streamBuffer.append(pendingRenderText, 0, end);
        pendingRenderText.delete(0, end);
        return true;
    }

    @Override
    public String view() {
        if (state == AppState.PROVIDER_SELECT) return providerView();
        if (state == AppState.RESUMING) return resumeView();
        StringBuilder view = new StringBuilder();
        if (state == AppState.APPROVING && pendingApproval != null) {
            view.append(approvalBlock(pendingApproval, approvalCursor));
        } else if (streaming) {
            if (!currentTools.isEmpty() && streamBuffer.isEmpty()) {
                for (String tool : currentTools) view.append(Styles.TOOL.render("● " + tool)).append("\n");
                view.append(Styles.MUTED.render("  ⎿ " + SpinnerVerbs.frame(ticks) + " Running… ("
                        + (elapsedMillis() / 1000) + "s · 第 " + Math.max(1, iteration) + " 轮)"));
            } else {
                view.append(Styles.TITLE.render("╭─ MewCode"))
                        .append("\n")
                        .append(blockBody(streamBuffer.isEmpty()
                                ? Styles.MUTED.render("Waiting for the first response token…")
                                : streamBuffer.toString()))
                        .append("\n")
                        .append(Styles.TITLE.render("╰─ "))
                        .append(Styles.MUTED.render(SpinnerVerbs.frame(ticks) + " Imagining… ("
                                + (elapsedMillis() / 1000) + "s · 第 " + Math.max(1, iteration) + " 轮)"));
            }
        }
        view.append("\n").append(Styles.MUTED.render("─".repeat(Math.max(40, terminalWidth)))).append("\n");
        if (state == AppState.APPROVING) {
            view.append(Styles.MUTED.render("❯ Waiting for your permission decision…  (Esc or Ctrl+C to cancel this turn)"));
        } else if (streaming) {
            view.append(Styles.MUTED.render("❯ Agent running…  (Esc or Ctrl+C to cancel this turn)"));
        } else {
            if (input.isEmpty()) {
                view.append("❯ ").append(Styles.MUTED.render("Send a message…  (输入 /help 查看命令)"))
                        .append(Styles.STATUS.render(" ▏"));
            } else {
                view.append("❯ ").append(renderInputWithCursor());
            }
        }
        if (completion.active()) view.append("\n").append(completion.render(terminalWidth));
        view.append("\n").append(statusBar());
        return view.toString();
    }

    private String statusBar() {
        String provider = switch (mode) {
            case DEFAULT -> "DEFAULT";
            case ACCEPT_EDITS -> "ACCEPT EDITS";
            case PLAN -> "PLAN";
            case BYPASS -> "BYPASS";
        };
        String model = activeProvider.getModel() + "  ↑" + compactTokens(usageInput) + " ↓" + compactTokens(usageOutput) + " tok";
        int gap = Math.max(1, terminalWidth - terminalWidth(provider) - terminalWidth(model));
        String coordinator = coordinatorMode ? " [COORDINATOR]" : "";
        return Styles.STATUS.render(provider + coordinator) + " ".repeat(Math.max(1, gap - coordinator.length())) + Styles.STATUS.render(model);
    }

    private static String compactTokens(long value) {
        if (value < 1000) return Long.toString(value);
        if (value < 1_000_000) return String.format(java.util.Locale.ROOT, "%.1fk", value / 1000.0);
        return String.format(java.util.Locale.ROOT, "%.1fm", value / 1_000_000.0);
    }

    private String renderInputWithCursor() {
        String before = input.substring(0, inputCursor);
        String after = input.substring(inputCursor);
        return before + Styles.STATUS.render("▏") + after;
    }

    private String userBlock(String content) {
        return Styles.USER.render("╭─ You") + "\n"
                + blockBody(content) + "\n"
                + Styles.USER.render("╰─");
    }

    private String assistantBlock(String content, long elapsed) {
        return Styles.TITLE.render("╭─ MewCode") + "\n"
                + blockBody(MarkdownRenderer.render(content)) + "\n"
                + Styles.TITLE.render("╰─") + "\n"
                + Styles.MUTED.render("Completed in " + formatSeconds(elapsed) + "s");
    }

    private String assistantPartialBlock(String content) {
        return Styles.TITLE.render("╭─ MewCode") + "\n"
                + blockBody(MarkdownRenderer.render(content)) + "\n"
                + Styles.TITLE.render("╰─");
    }

    private String toolBlock(String name, String arguments, String result, boolean isError) {
        name = TerminalSanitizer.plainText(name);
        arguments = TerminalSanitizer.plainText(arguments);
        result = TerminalSanitizer.plainText(result);
        String header = Styles.TOOL.render("● " + toolCallLabel(name, arguments));
        String summary = !isError && "TaskGet".equals(name)
                ? summarizeTaskGetResult(result) : summarizeToolResult(result);
        String marker = isError ? Styles.ERROR.render("  ⎿ ") : Styles.MUTED.render("  ⎿ ");
        String styled = isError ? Styles.ERROR.render(summary) : Styles.TOOL_RESULT.render(summary);
        return header + "\n" + marker + styled.replace("\n", "\n" + Styles.MUTED.render("    "));
    }

    private String approvalBlock(ApprovalRequest request, int cursor) {
        String[] options = {
                "允许本次",
                "永久允许（写入本地配置）",
                "拒绝本次"
        };
        StringBuilder block = new StringBuilder(Styles.TOOL.render(
                "● " + toolCallLabel(request.name(), request.arguments())));
        block.append('\n').append(Styles.MUTED.render("  触发原因：" + request.reason()));
        block.append('\n').append("  是否继续?");
        for (int i = 0; i < options.length; i++) {
            String prefix = i == cursor ? "> " : "  ";
            block.append('\n').append(i == cursor ? Styles.USER.render(prefix + options[i]) : prefix + options[i]);
        }
        return block.append('\n').append(Styles.MUTED.render("↑/↓ 选择 · Enter 确认 · Esc 取消")).toString();
    }

    private static String summarizeToolResult(String result) {
        String[] lines = result.strip().split("\\R", -1);
        int limit = Math.min(lines.length, 8);
        String summary = String.join("\n", java.util.Arrays.copyOf(lines, limit));
        if (lines.length > limit || summary.length() > 1000) {
            summary = summary.substring(0, Math.min(summary.length(), 1000)) + "\n[truncated in UI]";
        }
        return summary;
    }

    private static String summarizeTaskGetResult(String result) {
        try {
            JsonNode root = JSON.readTree(result);
            String status = root.path("status").asText("");
            if (status.isBlank()) return summarizeToolResult(result);
            String agentName = root.path("name").asText("");
            String timeout = root.path("wait_timed_out").asBoolean(false) ? " · wait timed out" : "";
            return status + (agentName.isBlank() ? "" : " · " + agentName) + timeout;
        } catch (Exception ignored) {
            return summarizeToolResult(result);
        }
    }

    private static String toolCallLabel(String name, String arguments) {
        String fallback = name + "(" + arguments + ")";
        if (!"Agent".equals(name) || arguments == null
                || !arguments.startsWith("subagent_type=")) {
            return fallback;
        }

        int typeStart = "subagent_type=".length();
        int typeEnd = arguments.indexOf(", ", typeStart);
        String type = (typeEnd < 0 ? arguments.substring(typeStart)
                : arguments.substring(typeStart, typeEnd)).trim();
        if (type.isBlank()) return fallback;

        String marker = ", description=";
        int descriptionStart = arguments.indexOf(marker);
        if (descriptionStart < 0) return type;
        String description = arguments.substring(descriptionStart + marker.length()).trim();
        return description.isBlank() ? type : type + "（" + description + "）";
    }

    private String errorBlock(String content, long elapsed) {
        content = TerminalSanitizer.plainText(content);
        return Styles.ERROR.render("╭─ Request error") + "\n"
                + blockBody(content) + "\n"
                + Styles.ERROR.render("╰─") + "\n"
                + Styles.MUTED.render("Elapsed " + formatSeconds(elapsed) + "s — you can send another message.");
    }

    private String noticeBlock(String content) {
        return Styles.MUTED.render("◆ " + TerminalSanitizer.plainText(content));
    }

    private String blockBody(String content) {
        String trimmed = content.stripTrailing();
        String prefix = Styles.MUTED.render("│ ");
        return prefix + trimmed.replace("\n", "\n" + prefix);
    }

    private String providerView() {
        StringBuilder view = new StringBuilder(Styles.TITLE.render("Choose a provider") + "\n");
        for (int i = 0; i < providers.size(); i++) {
            ProviderConfig provider = providers.get(i);
            String marker = i == selectedProvider ? "❯ " : "  ";
            view.append(i == selectedProvider ? Styles.USER.render(marker + provider.getName()) : marker + provider.getName())
                    .append(Styles.MUTED.render("  " + provider.getModel())).append('\n');
        }
        return view.append(Styles.MUTED.render("↑/↓ to select · Enter to continue · Ctrl+C to exit")).toString();
    }

    private String resumeView() {
        StringBuilder view = new StringBuilder(Styles.TITLE.render("恢复历史会话") + "\n");
        List<SessionInfo> visible = filteredSessions();
        for (int i = 0; i < visible.size(); i++) {
            SessionInfo info = visible.get(i);
            String marker = i == resumeCursor ? "❯ " : "  ";
            view.append(i == resumeCursor ? Styles.USER.render(marker + info.title()) : marker + info.title())
                    .append(Styles.MUTED.render("  · " + relative(info.modifiedAt()) + " · " + info.model()
                            + " · " + info.size() + " B")).append('\n');
        }
        if (visible.isEmpty()) view.append(Styles.MUTED.render("没有匹配的会话")).append('\n');
        return view.append(Styles.MUTED.render("搜索: " + resumeFilter + " · ↑/↓ 选择 · Enter 恢复 · Esc 取消")).toString();
    }

    private static String relative(Instant instant) {
        long seconds = Math.max(0, Duration.between(instant, Instant.now()).toSeconds());
        if (seconds < 3600) return Math.max(1, seconds / 60) + " minutes ago";
        if (seconds < 86400) return seconds / 3600 + " hours ago";
        return seconds / 86400 + " days ago";
    }

    private String renderBanner() {
        String cwd = Path.of("").toAbsolutePath().normalize().toString();
        return Styles.TITLE.render("  /\\_/\\\n ( o.o )   mewcode v" + VERSION + "\n  > ^ <") + "\n"
                + Styles.MUTED.render("Terminal AI assistant · " + cwd) + "\n"
                + Styles.MUTED.render("Ready. 输入 /help 查看命令，Shift+Tab 切换权限模式，Esc 取消当前任务。");
    }

    @Override
    public String dumpHistory() {
        StringBuilder dumped = new StringBuilder("\n" + renderBanner() + "\n\n");
        List<ChatMessage> snapshot;
        synchronized (transcript) {
            snapshot = new ArrayList<>(transcript);
        }
        for (ChatMessage message : snapshot) {
            switch (message.role()) {
                case USER -> dumped.append(userBlock(message.content()));
                case ASSISTANT -> dumped.append(assistantBlock(message.content(), message.elapsedMillis()));
                case TOOL, TOOL_ERROR -> dumped.append(message.content());
                case NOTICE -> dumped.append(noticeBlock(message.content()));
                case ERROR -> dumped.append(errorBlock(message.content(), message.elapsedMillis()));
            }
            dumped.append("\n\n");
        }
        return dumped.toString();
    }

    @Override public boolean shouldQuit() { return quit; }
    private UpdateResult<MewCodeModel> result(Command command) { return new UpdateResult<>(this, command); }
    private long elapsedMillis() { return startedAt == 0 ? 0 : Duration.ofNanos(System.nanoTime() - startedAt).toMillis(); }
    private static String formatSeconds(long millis) { return String.format(java.util.Locale.ROOT, "%.1f", millis / 1000.0); }

    private static int terminalWidth(String text) {
        int width = 0;
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            width += codePoint >= 0x2E80 && codePoint <= 0x9FFF ? 2 : 1;
        }
        return width;
    }
}
