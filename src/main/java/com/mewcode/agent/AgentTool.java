package com.mewcode.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.subagent.Definition;
import com.mewcode.task.Manager;
import com.mewcode.task.PartialState;
import com.mewcode.task.Usage;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolFilter;
import com.mewcode.tool.ToolResult;
import com.mewcode.tool.ToolContext;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.BackendType;
import com.mewcode.team.backend.Backend;
import com.mewcode.team.backend.BackendFactory;
import com.mewcode.team.backend.SpawnRequest;
import com.mewcode.team.backend.SpawnResult;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.permission.Mode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/** Unified tool for launching definition-based and conversation-Fork child Agents. */
public final class AgentTool implements Tool {
    public static final long AUTO_BACKGROUND_MS = 120_000L;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> MODELS = Set.of("haiku", "sonnet", "opus", "inherit");

    private final com.mewcode.subagent.Catalog catalog;
    private final Manager taskManager;
    private final boolean backgroundEnabled;
    private final Function<String, LlmClient> modelResolver;
    private final WorktreeManager worktreeManager;
    private final TeamManager teamManager;
    private volatile Agent parent;

    public AgentTool(com.mewcode.subagent.Catalog catalog, Manager taskManager,
                     Agent parent, boolean backgroundEnabled) {
        this(catalog, taskManager, parent, backgroundEnabled, ignored -> null);
    }

    public AgentTool(com.mewcode.subagent.Catalog catalog, Manager taskManager,
                     Agent parent, boolean backgroundEnabled,
                     Function<String, LlmClient> modelResolver) {
        this(catalog, taskManager, parent, backgroundEnabled, modelResolver, null);
    }

    public AgentTool(com.mewcode.subagent.Catalog catalog, Manager taskManager,
                     Agent parent, boolean backgroundEnabled,
                     Function<String, LlmClient> modelResolver, WorktreeManager worktreeManager) {
        this(catalog, taskManager, parent, backgroundEnabled, modelResolver, worktreeManager, null);
    }

    public AgentTool(com.mewcode.subagent.Catalog catalog, Manager taskManager,
                     Agent parent, boolean backgroundEnabled,
                     Function<String, LlmClient> modelResolver, WorktreeManager worktreeManager,
                     TeamManager teamManager) {
        this.catalog = java.util.Objects.requireNonNull(catalog);
        this.taskManager = java.util.Objects.requireNonNull(taskManager);
        this.parent = parent;
        this.backgroundEnabled = backgroundEnabled;
        this.modelResolver = modelResolver == null ? ignored -> null : modelResolver;
        this.worktreeManager = worktreeManager;
        this.teamManager = teamManager;
    }

    public void setParent(Agent value) {
        parent = value;
    }

    @Override public String name() { return "Agent"; }

    @Override
    public String description() {
        return "启动独立子 Agent。subagent_type 可选值: "
                + String.join(", ", catalog.list().stream().map(Definition::name).toList())
                + "；留空时 Fork 当前对话并在后台执行。后台任务启动后调用一次 TaskGet 等待结果，"
                + "不要使用 Bash、TaskList 或重复 TaskGet 轮询。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("prompt", stringProperty("交给子 Agent 的任务指令"));
        properties.put("description", stringProperty("供界面展示的一句话任务描述"));
        properties.put("subagent_type", stringProperty("预定义角色名；留空表示 Fork"));
        properties.put("model", Map.of("type", "string",
                "enum", List.of("haiku", "sonnet", "opus", "inherit")));
        properties.put("run_in_background", Map.of("type", "boolean"));
        properties.put("name", stringProperty("用于 SendMessage 续派的任务名"));
        properties.put("teamName", stringProperty("可选 Team 名称；提供后以 Team 队员身份后台启动"));
        properties.put("planModeRequired", Map.of(
                "type", "boolean", "description", "Team 队员是否必须先提交计划"));
        return Map.of("type", "object", "properties", properties,
                "required", List.of("prompt", "description"), "additionalProperties", false);
    }

    @Override public boolean readOnly() { return false; }
    @Override public Duration timeout() {
        return Duration.ofMillis(AUTO_BACKGROUND_MS + 10_000L);
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        String prompt = string(arguments.get("prompt"));
        String description = string(arguments.get("description"));
        if (prompt.isBlank()) return ToolResult.error("prompt is required");
        if (description.isBlank()) return ToolResult.error("description is required");

        String model = string(arguments.get("model")).toLowerCase(Locale.ROOT);
        if (!model.isBlank() && !MODELS.contains(model)) {
            return ToolResult.error("未知 model: " + model);
        }

        Agent.ExecutionContext caller = Agent.currentExecutionContext();
        String requestedTeam = string(arguments.get("teamName"));
        Team team = null;
        if (!requestedTeam.isBlank()) {
            if (teamManager == null) return ToolResult.error("Team 管理器未配置");
            team = teamManager.get(requestedTeam).orElse(null);
            if (team == null) return ToolResult.error("Team 不存在: " + requestedTeam);
            if (caller != null && caller.subAgent()) return ToolResult.error("Team 队员不能再创建 Team 队员");
        }
        if (caller != null && caller.subAgent()) {
            return caller.fork() || Fork.isForkContext(caller.conversation().getMessages())
                    ? ToolResult.error("Fork 子 Agent 不能再启动 Agent")
                    : ToolResult.error("子 Agent 不能再启动 Agent");
        }

        Agent host = parent;
        if (host == null) return ToolResult.error("Agent tool is not attached to the main Agent");
        ConversationManager parentConversation = caller == null ? null : caller.conversation();

        String type = string(arguments.get("subagent_type"));
        Definition definition;
        if (type.isBlank()) {
            definition = catalog.forkDefinition();
            if (parentConversation == null) {
                return ToolResult.error("Fork requires an active parent conversation");
            }
            if (Fork.isForkContext(parentConversation.getMessages())) {
                return ToolResult.error("Fork 子 Agent 不能再启动 Agent");
            }
        } else {
            definition = catalog.resolve(type).orElse(null);
            if (definition == null) return ToolResult.error("未知 subagent_type: " + type);
        }

        boolean isolated = "worktree".equals(definition.isolation());
        if (isolated && worktreeManager == null) return ToolResult.error("worktree 管理器未配置");
        if (team != null && worktreeManager == null) {
            return ToolResult.error("Team 队员必须使用独立 worktree");
        }
        if (team != null && definition.isFork() && team.backend() != BackendType.IN_PROCESS) {
            return ToolResult.error("Pane Team 队员必须指定 subagent_type；跨进程 Fork 未启用");
        }
        boolean requestedBackground = bool(arguments.get("run_in_background"));
        boolean background = team != null || (!isolated && (definition.isFork() || definition.background() || requestedBackground));
        if (background && !backgroundEnabled) {
            return ToolResult.error(definition.isFork()
                    ? "后台禁用，无法 Fork"
                    : "后台模式已被配置禁用");
        }

        List<String> allowed = ToolFilter.applyAgentToolFilter(new ToolFilter.FilterParams(
                host.registry().names(),
                definition.source().ordinal() + 1,
                background,
                definition.isFork(),
                definition.tools(),
                definition.disallowedTools(),
                host.registry().skillToolNames(), team != null));

        String selectedModel = model.isBlank() ? definition.model() : model;
        LlmClient childClient = host.client();
        if (!selectedModel.isBlank() && !"inherit".equals(selectedModel)) {
            LlmClient resolved = modelResolver.apply(selectedModel);
            if (resolved != null) childClient = resolved;
        }

        String taskName = string(arguments.get("name"));
        String agentName = taskName.isBlank() ? definition.name() : taskName;
        boolean planModeRequired = team != null && bool(arguments.get("planModeRequired"));
        ApprovalUpgrader upgrader = background
                ? (cancel, request) -> taskManager.upgradeApproval(agentName, cancel, request)
                : (cancel, request) -> host.upgradeChildApproval(agentName, cancel, request);
        LaunchFork.Options options = new LaunchFork.Options(
                childClient,
                host.registry(),
                host.version(),
                host.permissions(),
                host.createChildRuntime(),
                host.instructionText(),
                host.skillCatalog(),
                allowed,
                (definition.isFork() ? host.forkSystemPrompt() : definition.systemPrompt())
                        + (team == null ? "" : "\n\nIMPORTANT: You are running as an agent in a team. "
                        + "Use TeamSendMessage to report results to the team lead; text responses alone are not shared."),
                definition.maxTurns(),
                planModeRequired ? Mode.PLAN : definition.permissionMode(),
                team != null || definition.dontAsk(),
                upgrader,
                agentName,
                definition.isFork());
        Agent child = LaunchFork.create(options);

        ConversationManager childConversation;
        String taskText;
        if (definition.isFork()) {
            childConversation = ConversationManager.fromMessages(
                    Fork.buildForkedMessages(parentConversation.getMessages(), prompt), null, null);
            taskText = "";
        } else {
            childConversation = new ConversationManager();
            taskText = prompt;
        }

        if (background) {
            String teamWorktreePath = "";
            String teamBranch = "";
            if (team != null && worktreeManager != null) {
                try {
                    String memberName = taskName.isBlank() ? definition.name() : taskName;
                    var worktree = worktreeManager.create("team-" + team.sanitizedName() + "/" + memberName, "HEAD", false);
                    teamWorktreePath = worktree.path().toString();
                    teamBranch = worktree.branch();
                } catch (Exception error) {
                    return ToolResult.error("无法创建 Team worktree: " + safeMessage(error));
                }
            }
            if (team != null && !teamWorktreePath.isBlank()) {
                child.setToolContext(ToolContext.withCwd(java.nio.file.Path.of(teamWorktreePath)));
            }
            if (team != null) {
                String memberName = taskName.isBlank() ? definition.name() : taskName;
                String requestedAgentId = "agent-" + java.util.UUID.randomUUID()
                        .toString().replace("-", "");
                Path sessionDir = teamManager.projectRoot().resolve(".mewcode/sessions")
                        .resolve(requestedAgentId).toAbsolutePath().normalize();
                try {
                    Files.createDirectories(sessionDir);
                    Backend backend = BackendFactory.create(team.backend(), taskManager);
                    if (team.backend() != BackendType.IN_PROCESS) {
                        new Mailbox(team.mailboxDir()).write(requestedAgentId,
                                new Message("lead", memberName, MessageType.TEXT,
                                        "initial team task", prompt, Map.of(), 0, false));
                    }
                    teamManager.registry().register(memberName, requestedAgentId);
                    team.addMember(new TeammateInfo(
                            memberName, requestedAgentId, definition.name(), selectedModel,
                            teamWorktreePath, teamBranch, backend.type(), "", true,
                            planModeRequired, sessionDir.toString()));
                    SpawnResult spawned = backend.spawn(new SpawnRequest(
                            team.sanitizedName(), memberName, requestedAgentId,
                            teamWorktreePath, sessionDir.toString(), definition.name(), selectedModel,
                            taskText, planModeRequired, child, childConversation, taskManager));
                    String id = spawned.agentId();
                    teamManager.registry().register(memberName, id);
                    team.updateMemberRuntime(memberName, id, backend.type(), spawned.paneId());
                    return ToolResult.ok(json(Map.of(
                            "memberName", memberName,
                            "agentId", id,
                            "worktree", teamWorktreePath,
                            "backend", backend.type().wireValue(),
                            "paneId", spawned.paneId())));
                } catch (Exception error) {
                    teamManager.rollbackMemberLaunch(
                            team, memberName, sessionDir, teamWorktreePath);
                    return ToolResult.error("Team 队员启动失败: " + safeMessage(error));
                }
            }
            String id = taskManager.launch(child, childConversation, taskName, taskText);
            return ToolResult.ok(json(Map.of("task_id", id, "status", "async_launched")));
        }
        if (isolated) return runInlineWorktree(host, child, childConversation, taskName, prompt,
                caller == null ? ToolContext.root() : caller.toolContext(), definition);
        return runInline(host, child, childConversation, taskName, prompt);
    }

    private ToolResult runInlineWorktree(Agent host, Agent child, ConversationManager conversation,
                                         String taskName, String prompt, ToolContext context,
                                         Definition definition) {
        CancelToken cancel = new CancelToken();
        CancelToken parentCancel = host.activeCancelToken();
        if (parentCancel != null) parentCancel.onCancel(cancel::cancel);
        SubmissionPublisher<AgentEvent> events = new SubmissionPublisher<>(Runnable::run, 64);
        Progress progress = new Progress();
        events.subscribe(progress);
        CompletableFuture<String> future = new CompletableFuture<>();
        Thread.ofVirtual().name("mewcode-subagent-worktree").start(() -> {
            try { future.complete(new AgentWorktreeRunner(worktreeManager)
                    .execute(context, definition, child, conversation, prompt, cancel, events)); }
            catch (Throwable error) { future.completeExceptionally(error); }
            finally { events.close(); }
        });
        try {
            return ToolResult.ok(future.get(AUTO_BACKGROUND_MS, TimeUnit.MILLISECONDS));
        } catch (TimeoutException timeout) {
            // Worktree-isolated child jobs deliberately stay foreground in this chapter.
            cancel.cancel();
            return ToolResult.error("隔离子 Agent 执行超时，已请求取消");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); cancel.cancel(); return ToolResult.error("subagent interrupted");
        } catch (ExecutionException error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            return ToolResult.error("subagent error: " + safeMessage(cause));
        }
    }

    private ToolResult runInline(Agent host, Agent child, ConversationManager conversation,
                                 String taskName, String prompt) {
        CancelToken cancel = new CancelToken();
        CancelToken parentCancel = host.activeCancelToken();
        if (parentCancel != null) parentCancel.onCancel(cancel::cancel);
        SubmissionPublisher<AgentEvent> events = new SubmissionPublisher<>(Runnable::run, 64);
        Progress progress = new Progress();
        events.subscribe(progress);
        CompletableFuture<String> future = new CompletableFuture<>();
        Thread.ofVirtual().name("mewcode-subagent-inline").start(() -> {
            try {
                future.complete(child.runToCompletion(cancel, conversation, prompt, events));
            } catch (Throwable error) {
                future.completeExceptionally(error);
            } finally {
                events.close();
            }
        });
        try {
            return ToolResult.ok(future.get(AUTO_BACKGROUND_MS, TimeUnit.MILLISECONDS));
        } catch (TimeoutException timeout) {
            String id = taskManager.adoptRunning(
                    child, conversation, taskName, prompt, cancel, future, events, progress.snapshot());
            return ToolResult.ok(json(Map.of(
                    "task_id", id, "status", "timed_out_to_background")));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            cancel.cancel();
            return ToolResult.error("subagent interrupted");
        } catch (ExecutionException error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            return ToolResult.error("subagent error: " + safeMessage(cause));
        }
    }

    private static Map<String, Object> stringProperty(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static boolean bool(Object value) {
        return value instanceof Boolean b ? b
                : value != null && Boolean.parseBoolean(String.valueOf(value));
    }

    private static String json(Map<String, Object> value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static String safeMessage(Throwable throwable) {
        return throwable.getMessage() == null
                ? throwable.getClass().getSimpleName() : throwable.getMessage();
    }

    private static final class Progress implements Flow.Subscriber<AgentEvent> {
        private final AtomicInteger toolCount = new AtomicInteger();
        private final AtomicReference<String> lastActivity = new AtomicReference<>("");
        private final AtomicReference<String> lastText = new AtomicReference<>("");
        private final AtomicReference<Usage> usage = new AtomicReference<>(Usage.ZERO);

        @Override public void onSubscribe(Flow.Subscription subscription) {
            subscription.request(Long.MAX_VALUE);
        }

        @Override public void onNext(AgentEvent event) {
            if (event instanceof AgentEvent.Tool tool && tool.event().phase() == Phase.START) {
                toolCount.incrementAndGet();
                lastActivity.set(tool.event().name());
            } else if (event instanceof AgentEvent.Text text) {
                lastText.updateAndGet(existing -> existing + text.delta());
            } else if (event instanceof AgentEvent.UsageReport report) {
                usage.updateAndGet(value -> value.plus(report.inputTokens(), report.outputTokens(),
                        report.cacheWrite(), report.cacheRead()));
            }
        }

        @Override public void onError(Throwable throwable) { }
        @Override public void onComplete() { }

        PartialState snapshot() {
            return new PartialState(lastText.get(), toolCount.get(), lastActivity.get(), usage.get());
        }
    }
}
