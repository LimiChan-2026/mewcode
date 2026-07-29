package com.mewcode.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.compact.CompactConstants;
import com.mewcode.compact.CompactException;
import com.mewcode.compact.ContextCompactor;
import com.mewcode.compact.Recovery;
import com.mewcode.compact.Token;
import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.PromptTooLongException;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.llm.ToolResponse;
import com.mewcode.llm.Usage;
import com.mewcode.memory.Manager;
import com.mewcode.permission.Decision;
import com.mewcode.permission.Mode;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.prompt.Environment;
import com.mewcode.prompt.Prompt;
import com.mewcode.prompt.Reminder;
import com.mewcode.prompt.SkillsBlock;
import com.mewcode.skills.Catalog;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.ToolResult;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolContext;
import com.mewcode.hook.DispatchResult;
import com.mewcode.hook.Event;
import com.mewcode.hook.Payload;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/** ReAct loop: repeatedly asks the model, executes requested tools, and feeds results back. */
public final class Agent {
    public static final int MAX_ITERATIONS = 25;
    static final int MAX_UNKNOWN_RUN = 3;
    static final String NOTICE_MAX_ITER = "已达到最大迭代轮数 25，自动停止；可以继续发消息推进。";
    static final String NOTICE_UNKNOWN_TOOLS = "连续多轮只请求未注册的工具，自动停止。";
    static final String NOTICE_STREAM_ERROR = "请求出错，本轮已中断。";
    static final String NOTICE_CANCELLED = "本轮已取消。";
    static final String NOTICE_EMPTY_RESPONSE =
            "模型连续两次返回空内容，未获得可显示的答复。请重试；若持续发生，请检查模型名称和兼容接口。";
    static final String EMPTY_RESPONSE_RETRY_REMINDER =
            "上一响应没有返回任何可显示文本或工具调用。请直接回答用户最后一个请求；"
                    + "即使请求与编码无关也应正常回答，不要再次返回空内容。";
    static final int MAX_EMPTY_RESPONSE_RETRIES = 1;
    static final int PLAN_REMINDER_INTERVAL = 4;

    private static final ObjectMapper JSON = new ObjectMapper();
    private final LlmClient client;
    private final ToolRegistry registry;
    private final String version;
    private final PermissionEngine permissions;
    private final SessionRuntime runtime;
    private final Manager memoryManager;
    private final String instructionText;
    private final Catalog catalog;
    private final List<String> allowedTools;
    private final String systemPrompt;
    private final int maxTurns;
    private volatile Mode permissionMode;
    private volatile boolean permissionModeSet;
    private final boolean dontAsk;
    private final ApprovalUpgrader approvalUpgrader;
    private final boolean subAgent;
    private final boolean forkAgent;
    private final String subAgentName;
    private final ReentrantLock runLock = new ReentrantLock();
    private volatile Thread agentThread;
    private volatile CancelToken activeCancel;
    private volatile BlockingQueue<AgentEvent> activeOutput;
    private volatile ToolContext toolContext = ToolContext.root();
    private static final InheritableThreadLocal<ExecutionContext> CURRENT_CONTEXT =
            new InheritableThreadLocal<>();

    public Agent(LlmClient client, ToolRegistry registry) {
        this(client, registry, "dev", PermissionEngine.create(java.nio.file.Path.of("")), null);
    }

    public Agent(LlmClient client, ToolRegistry registry, String version) {
        this(client, registry, version, PermissionEngine.create(java.nio.file.Path.of("")), null);
    }

    public Agent(LlmClient client, ToolRegistry registry, String version, PermissionEngine permissions) {
        this(client, registry, version, permissions, null);
    }

    public Agent(LlmClient client, ToolRegistry registry, String version, PermissionEngine permissions,
                 SessionRuntime runtime) {
        this(client, registry, version, permissions, runtime, null, "");
    }

    public Agent(LlmClient client, ToolRegistry registry, String version, PermissionEngine permissions,
                 SessionRuntime runtime, Manager memoryManager, String instructionText) {
        this(client, registry, version, permissions, runtime, memoryManager, instructionText, null, List.of());
    }

    public Agent(LlmClient client, ToolRegistry registry, String version, PermissionEngine permissions,
                 SessionRuntime runtime, Manager memoryManager, String instructionText,
                 Catalog catalog, List<String> allowedTools) {
        this(client, registry, version, permissions, runtime, memoryManager, instructionText,
                catalog, allowedTools, "", 0, null, false, false,
                ApprovalUpgrader.DEFAULT, false, false, "");
    }

    private Agent(LlmClient client, ToolRegistry registry, String version, PermissionEngine permissions,
                  SessionRuntime runtime, Manager memoryManager, String instructionText,
                  Catalog catalog, List<String> allowedTools, String systemPrompt, int maxTurns,
                  Mode permissionMode, boolean permissionModeSet, boolean dontAsk,
                  ApprovalUpgrader approvalUpgrader, boolean subAgent, boolean forkAgent,
                  String subAgentName) {
        this.client = client;
        this.registry = registry;
        this.version = version == null ? "" : version;
        this.permissions = permissions == null ? PermissionEngine.create(java.nio.file.Path.of("")) : permissions;
        this.toolContext = ToolContext.withCwd(this.permissions.root());
        this.runtime = runtime;
        this.memoryManager = memoryManager;
        this.instructionText = instructionText == null ? "" : instructionText;
        this.catalog = catalog;
        this.allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        this.maxTurns = Math.max(0, maxTurns);
        this.permissionMode = permissionMode == null ? Mode.DEFAULT : permissionMode;
        this.permissionModeSet = permissionModeSet;
        this.dontAsk = dontAsk;
        this.approvalUpgrader = approvalUpgrader == null ? ApprovalUpgrader.DEFAULT : approvalUpgrader;
        this.subAgent = subAgent;
        this.forkAgent = forkAgent;
        this.subAgentName = subAgentName == null ? "" : subAgentName;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Current Agent invocation, inherited by virtual threads used for tool execution. */
    public static ExecutionContext currentExecutionContext() {
        return CURRENT_CONTEXT.get();
    }

    public record ExecutionContext(
            Agent agent,
            ConversationManager conversation,
            boolean subAgent,
            boolean fork,
            String name,
            ToolContext toolContext) { }

    public void setToolContext(ToolContext context) {
        toolContext = context == null ? ToolContext.root() : context;
    }

    public ToolContext toolContext() { return toolContext; }

    public void setPermissionMode(Mode mode) {
        permissionMode = mode == null ? Mode.DEFAULT : mode;
        permissionModeSet = true;
    }

    public Mode permissionMode() {
        return permissionMode;
    }

    /** Builder used by sub-agent launchers while existing constructors remain source-compatible. */
    public static final class Builder {
        private LlmClient client;
        private ToolRegistry registry;
        private String version = "dev";
        private PermissionEngine permissions;
        private SessionRuntime runtime;
        private Manager memoryManager;
        private String instructionText = "";
        private Catalog catalog;
        private List<String> allowedTools = List.of();
        private String systemPrompt = "";
        private int maxTurns;
        private Mode permissionMode = Mode.DEFAULT;
        private boolean permissionModeSet;
        private boolean dontAsk;
        private ApprovalUpgrader approvalUpgrader = ApprovalUpgrader.DEFAULT;
        private boolean subAgent;
        private boolean forkAgent;
        private String subAgentName = "";

        public Builder client(LlmClient value) { client = value; return this; }
        public Builder provider(LlmClient value) { return client(value); }
        public Builder registry(ToolRegistry value) { registry = value; return this; }
        public Builder version(String value) { version = value; return this; }
        public Builder permissions(PermissionEngine value) { permissions = value; return this; }
        public Builder runtime(SessionRuntime value) { runtime = value; return this; }
        public Builder memoryManager(Manager value) { memoryManager = value; return this; }
        public Builder instructionText(String value) { instructionText = value; return this; }
        public Builder catalog(Catalog value) { catalog = value; return this; }
        public Builder allowedTools(List<String> value) { allowedTools = value; return this; }
        public Builder systemPrompt(String value) { systemPrompt = value; return this; }
        public Builder maxTurns(int value) { maxTurns = Math.max(0, value); return this; }
        public Builder permissionMode(Mode value) {
            permissionMode = value == null ? Mode.DEFAULT : value;
            permissionModeSet = true;
            return this;
        }
        public Builder dontAsk(boolean value) { dontAsk = value; return this; }
        public Builder approvalUpgrader(ApprovalUpgrader value) { approvalUpgrader = value; return this; }
        public Builder subAgent(String name, boolean fork) {
            subAgent = true;
            subAgentName = name;
            forkAgent = fork;
            return this;
        }

        public Agent build() {
            if (client == null) throw new IllegalStateException("Agent client is required");
            if (registry == null) throw new IllegalStateException("Agent registry is required");
            return new Agent(client, registry, version, permissions, runtime, memoryManager,
                    instructionText, catalog, allowedTools, systemPrompt, maxTurns,
                    permissionMode, permissionModeSet, dontAsk, approvalUpgrader,
                    subAgent, forkAgent, subAgentName);
        }
    }

    public BlockingQueue<AgentEvent> run(ConversationManager conversation, Mode mode, CancelToken cancel) {
        BlockingQueue<AgentEvent> output = new LinkedBlockingQueue<>();
        activeCancel = cancel;
        agentThread = Thread.ofVirtual().name("mewcode-agent-loop").start(() -> {
            runLock.lock();
            try {
                execute(conversation, mode, cancel, output);
            } finally {
                runLock.unlock();
            }
        });
        return output;
    }

    public BlockingQueue<AgentEvent> run(ConversationManager conversation) {
        return run(conversation, Mode.DEFAULT, new CancelToken());
    }

    /**
     * Runs a child Agent until it stops requesting tools and returns its final assistant text.
     * The implementation consumes {@link #run} so the main and child paths share one ReAct loop.
     */
    public String runToCompletion(CancelToken cancel, ConversationManager conversation, String task,
                                  SubmissionPublisher<AgentEvent> events) throws Exception {
        if (task != null && !task.isBlank()) conversation.addUserMessage(task);
        BlockingQueue<AgentEvent> output = run(conversation, Mode.DEFAULT,
                cancel == null ? new CancelToken() : cancel);
        boolean reachedLimit = false;
        boolean cancelled = false;
        while (true) {
            AgentEvent event = output.take();
            if (events != null) events.submit(event);
            if (event instanceof AgentEvent.Notice notice) {
                reachedLimit |= notice.message().startsWith("已达到最大迭代轮数");
                cancelled |= NOTICE_CANCELLED.equals(notice.message());
            } else if (event instanceof AgentEvent.Failed failed) {
                throw new IllegalStateException(failed.message());
            } else if (event instanceof AgentEvent.Done) {
                String finalText = lastAssistantText(conversation);
                if (cancelled) throw new CancellationException(NOTICE_CANCELLED);
                if (reachedLimit) throw new MaxTurnsReachedException(finalText, effectiveMaxTurns());
                return finalText;
            }
        }
    }

    public String runToCompletion(CancelToken cancel, ConversationManager conversation, String task)
            throws Exception {
        return runToCompletion(cancel, conversation, task, null);
    }

    /**
     * 手动 /compact 入口。TUI 在 virtual thread 中调用，由 runLock 保证与 run 互斥。
     */
    public ForceCompactResult runForceCompact(ConversationManager conv, List<ToolDefinition> defs) {
        runLock.lock();
        try {
            if (runtime == null) {
                return new ForceCompactResult(0, 0,
                        new IllegalStateException("SessionRuntime 未注入，无法执行 compact"));
            }
            int cw = runtime.contextWindow;
            long est = Token.estimateTokens(runtime.getUsageAnchor(),
                    conv.getMessages(), runtime.getAnchorMsgLen());

            ContextCompactor.ManageInput in = new ContextCompactor.ManageInput(
                    conv, client, defs, cw,
                    runtime.replacement, runtime.recovery, runtime.autoTracking, runtime.session,
                    runtime.getUsageAnchor(), runtime.getAnchorMsgLen(), est,
                    ContextCompactor.TriggerKind.MANUAL);

            dispatchHook(Event.PRE_COMPACT, Mode.DEFAULT, Map.of("trigger", "manual"));
            ContextCompactor.ManageOutput out = ContextCompactor.manage(in);
            dispatchHook(Event.POST_COMPACT, Mode.DEFAULT, Map.of("trigger", "manual", "before_tokens", out.beforeTokens(), "after_tokens", out.afterTokens()));
            return new ForceCompactResult(out.beforeTokens(), out.afterTokens(), null);
        } catch (CompactException e) {
            return new ForceCompactResult(0, 0, e);
        } finally {
            runLock.unlock();
        }
    }

    public record ForceCompactResult(long before, long after, Throwable error) {}

    public void cancel() {
        CancelToken cancel = activeCancel;
        if (cancel != null) cancel.cancel();
        client.cancel();
    }

    private void execute(ConversationManager conversation, Mode mode, CancelToken cancel,
                         BlockingQueue<AgentEvent> output) {
        Mode activeMode = permissionModeSet ? permissionMode : (mode == null ? Mode.DEFAULT : mode);
        int turnLimit = effectiveMaxTurns();
        String stableSystem = systemPrompt.isBlank()
                ? Prompt.buildSystemPrompt(instructionText,
                        memoryManager == null ? "" : memoryManager.loadIndex(), skillsCatalog())
                : systemPrompt;
        int unknownRun = 0;
        int emptyResponseRetries = 0;
        String emptyResponseRetryReminder = "";
        ExecutionContext previous = CURRENT_CONTEXT.get();
        CURRENT_CONTEXT.set(new ExecutionContext(this, conversation, subAgent, forkAgent, subAgentName, toolContext));
        activeOutput = output;
        try {
            for (int iter = 1; iter <= turnLimit; iter++) {
                if (cancel.isCancelled()) {
                    finishCancelled(conversation, output);
                    return;
                }
                offer(output, new AgentEvent.Iteration(iter));

                // 本轮迭代开头：按 mode 选 defs，同一份列表给 manageContext 和 streamOnce 共用
                List<ToolDefinition> defs = definitionsFor(activeMode);
                String environment = Environment.gather(version, client.model()).render();
                String active = activeSkillsText();
                if (!active.isBlank()) environment += "\n\n" + active;

                // 每轮 streamOnce 之前调 manageContext (AUTO)
                if (runtime != null) {
                    int cw = runtime.contextWindow;
                    long anchor = runtime.getUsageAnchor();
                    int anchorLen = runtime.getAnchorMsgLen();
                    long est = Token.estimateTokens(anchor, conversation.getMessages(), anchorLen);

                    // 判断是否触发 layer2（用于 emit CompactEvent）
                    boolean willSummarize = cw > CompactConstants.SUMMARY_RESERVE
                            + CompactConstants.AUTO_SAFETY_MARGIN
                            && est >= (cw - CompactConstants.SUMMARY_RESERVE
                                    - CompactConstants.AUTO_SAFETY_MARGIN)
                            && !runtime.autoTracking.tripped();

                    if (willSummarize) {
                        offer(output, new CompactEvent(CompactPhase.BEFORE_AUTO, 0L, 0L, null));
                    }

                    ContextCompactor.ManageInput in = new ContextCompactor.ManageInput(
                            conversation, client, defs, cw,
                            runtime.replacement, runtime.recovery, runtime.autoTracking, runtime.session,
                            anchor, anchorLen, est, ContextCompactor.TriggerKind.AUTO);

                    dispatchHook(Event.PRE_COMPACT, activeMode, Map.of("trigger", "auto"));
                    ContextCompactor.ManageOutput mcOut;
                    Throwable mcErr = null;
                    try {
                        mcOut = ContextCompactor.manage(in);
                    } catch (CompactException e) {
                        mcErr = e;
                        mcOut = new ContextCompactor.ManageOutput(est, est);
                    }

                    if (willSummarize) {
                        offer(output, new CompactEvent(CompactPhase.AFTER_AUTO,
                                mcOut.beforeTokens(), mcOut.afterTokens(), mcErr));
                    }
                    dispatchHook(Event.POST_COMPACT, activeMode, Map.of("trigger", "auto", "before_tokens", mcOut.beforeTokens(), "after_tokens", mcOut.afterTokens()));

                    if (mcErr != null) {
                        ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
                        offer(output, new AgentEvent.Failed("上下文压缩失败: " + mcErr.getMessage()));
                        return;
                    }
                }

                String reminder = mergeReminders(
                        buildReminder(activeMode, iter), emptyResponseRetryReminder);
                emptyResponseRetryReminder = "";

                boolean emergencyRetried = false;

                StreamOutcome outcome;
                try {
                    outcome = streamOnce(conversation, defs, stableSystem, environment,
                            reminder, cancel, output);
                } catch (StreamException ex) {
                    if (ex.getCause() instanceof PromptTooLongException && !emergencyRetried
                            && runtime != null) {
                        // 紧急压缩路径
                        offer(output, new CompactEvent(CompactPhase.BEFORE_EMERGENCY, 0L, 0L, null));

                        int cw = runtime.contextWindow;
                        long est = Token.estimateTokens(0, conversation.getMessages(), 0);
                        ContextCompactor.ManageInput emIn = new ContextCompactor.ManageInput(
                                conversation, client, defs, cw,
                                runtime.replacement, runtime.recovery, runtime.autoTracking,
                                runtime.session,
                                0, 0, est, ContextCompactor.TriggerKind.EMERGENCY);

                        ContextCompactor.ManageOutput emOut;
                        Throwable emErr = null;
                        try {
                            emOut = ContextCompactor.manage(emIn);
                        } catch (CompactException e) {
                            emErr = e;
                            emOut = new ContextCompactor.ManageOutput(est, est);
                        }

                        offer(output, new CompactEvent(CompactPhase.AFTER_EMERGENCY,
                                emOut.beforeTokens(), emOut.afterTokens(), emErr));

                        if (emErr != null) {
                            ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
                            offer(output, new AgentEvent.Failed(
                                    "紧急压缩失败: " + emErr.getMessage()));
                            return;
                        }

                        // 重置锚点 + 重估
                        runtime.updateAnchor(0L, 0);
                        long est2 = Token.estimateTokens(0L, conversation.getMessages(), 0);
                        if (est2 >= runtime.contextWindow
                                - CompactConstants.MANUAL_SAFETY_MARGIN) {
                            ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
                            offer(output, new AgentEvent.Failed(
                                    "紧急压缩后 token 估算仍过高，无法恢复"));
                            return;
                        }

                        emergencyRetried = true;
                        try {
                            outcome = streamOnce(conversation, defs, stableSystem, environment,
                                    reminder, cancel, output);
                        } catch (StreamException ex2) {
                            ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
                            offer(output, new AgentEvent.Failed(
                                    "紧急压缩重试仍失败: " + ex2.getMessage()));
                            return;
                        }
                    } else {
                        ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
                        offer(output, new AgentEvent.Failed(
                                "请求失败: " + ex.getMessage()));
                        return;
                    }
                }

                if (outcome.usage() != null) {
                    offer(output, new AgentEvent.UsageReport(
                            outcome.usage().inputTokens(), outcome.usage().outputTokens(),
                            outcome.usage().cacheWrite(), outcome.usage().cacheRead()));
                    // 更新 usageAnchor（仅主对话路径）
                    if (runtime != null) {
                        runtime.updateAnchor(Token.usageAnchor(outcome.usage()),
                                conversation.size());
                    }
                }

                if (outcome.failed()) {
                    if (cancel.isCancelled()) finishCancelled(conversation, output);
                    else {
                        ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
                        offer(output, new AgentEvent.Failed(outcome.error()));
                    }
                    return;
                }
                if (outcome.calls().isEmpty()) {
                    if (outcome.text().isBlank()
                            && emptyResponseRetries < MAX_EMPTY_RESPONSE_RETRIES
                            && iter < turnLimit) {
                        emptyResponseRetries++;
                        emptyResponseRetryReminder = EMPTY_RESPONSE_RETRY_REMINDER;
                        continue;
                    }
                    String finalText = outcome.text().isBlank()
                            ? NOTICE_EMPTY_RESPONSE : outcome.text();
                    if (outcome.text().isBlank()) offer(output, new AgentEvent.Text(finalText));
                    conversation.addAssistantMessage(finalText);
                    updateMemory(conversation);
                    dispatchHook(Event.STOP, activeMode, Map.of("iter", iter));
                    offer(output, new AgentEvent.Done());
                    return;
                }

                emptyResponseRetries = 0;
                conversation.addAssistantWithToolCalls(outcome.text(), outcome.calls());
                unknownRun = allUnknown(outcome.calls()) ? unknownRun + 1 : 0;
                BatchOutcome batch = executeBatched(outcome.calls(), activeMode, cancel, output);

                // ReadFile 追踪：在 addToolResults 之前写入 recovery
                if (runtime != null) {
                    trackReadFiles(outcome.calls(), batch);
                }

                conversation.addToolResults(batch.results());

                if (!batch.completed() || cancel.isCancelled()) {
                    finishCancelled(conversation, output);
                    return;
                }
                if (unknownRun >= MAX_UNKNOWN_RUN) {
                    ensureAssistantTail(conversation, NOTICE_UNKNOWN_TOOLS);
                    offer(output, new AgentEvent.Notice(NOTICE_UNKNOWN_TOOLS));
                    offer(output, new AgentEvent.Done());
                    return;
                }
            }
            String maxNotice = turnLimit == MAX_ITERATIONS
                    ? NOTICE_MAX_ITER
                    : "已达到最大迭代轮数 " + turnLimit + "，自动停止。";
            ensureAssistantTail(conversation, maxNotice);
            offer(output, new AgentEvent.Notice(maxNotice));
            dispatchHook(Event.STOP, activeMode, Map.of("iter", turnLimit));
            offer(output, new AgentEvent.Done());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finishCancelled(conversation, output);
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            ensureAssistantTail(conversation, NOTICE_STREAM_ERROR);
            offer(output, new AgentEvent.Failed("Agent 执行失败: " + message));
        } finally {
            activeOutput = null;
            if (previous == null) CURRENT_CONTEXT.remove();
            else CURRENT_CONTEXT.set(previous);
        }
    }

    /**
     * 在工具执行完成后、addToolResults 之前，记录 ReadFile 的纯净字节到 recovery。
     */
    private void trackReadFiles(List<ToolCall> calls, BatchOutcome batch) {
        for (int i = 0; i < calls.size(); i++) {
            ToolCall call = calls.get(i);
            if (!"ReadFile".equals(call.name())) continue;

            ToolResponse response = batch.results().get(i);
            if (response.isError()) continue;

            try {
                Map<String, Object> args = JSON.readValue(call.arguments(),
                        new com.fasterxml.jackson.core.type.TypeReference<>() {});
                Object pathObj = args.get("path");
                if (!(pathObj instanceof String path) || path.isBlank()) continue;

                Path absPath = Path.of(path).toAbsolutePath().normalize();
                String content = Files.readString(absPath, StandardCharsets.UTF_8);
                runtime.recovery.recordFile(absPath.toString(), content);
            } catch (IOException ignored) {
                // recovery 缺一条无所谓
            }
        }
    }

    private StreamOutcome streamOnce(ConversationManager conversation, List<ToolDefinition> definitions,
                                     String stableSystem, String environment, String reminder,
                                     CancelToken cancel, BlockingQueue<AgentEvent> output)
            throws StreamException {
        String prompt = conversation.getMessages().isEmpty() ? "" : conversation.getMessages().getLast().content();
        dispatchHook(Event.PRE_USER_MESSAGE, Mode.DEFAULT, Map.of("prompt", prompt));
        String lateReminders = runtime == null ? "" : String.join("\n\n", runtime.takeReminders());
        String requestReminder = reminder.isBlank() ? lateReminders
                : lateReminders.isBlank() ? reminder : reminder + "\n\n" + lateReminders;
        Request request = new Request(conversation.getMessages(), definitions,
                new com.mewcode.llm.System(stableSystem, environment), requestReminder);
        BlockingQueue<StreamEvent> stream = client.stream(request);
        cancel.onCancel(() -> client.cancel(stream));
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        Usage usage = null;
        try {
            while (true) {
                if (cancel.isCancelled()) {
                    client.cancel();
                    return new StreamOutcome(text.toString(), calls, usage, true, NOTICE_CANCELLED);
                }
                StreamEvent event = stream.poll(100, TimeUnit.MILLISECONDS);
                if (event == null) continue;
                if (event instanceof StreamEvent.TextDelta delta) {
                    text.append(delta.text());
                    offer(output, new AgentEvent.Text(delta.text()));
                } else if (event instanceof StreamEvent.ToolCallComplete complete) {
                    calls.add(complete.call());
                } else if (event instanceof StreamEvent.UsageEvent report) {
                    usage = report.usage();
                } else if (event instanceof StreamEvent.Error error) {
                    if (error.cause() instanceof PromptTooLongException ptl) {
                        throw new StreamException(ptl);
                    }
                    return new StreamOutcome(text.toString(), calls, usage, true, error.message());
                } else if (event instanceof StreamEvent.StreamEnd) {
                    return new StreamOutcome(text.toString(), List.copyOf(calls), usage, false, "");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new StreamOutcome(text.toString(), calls, usage, true, NOTICE_CANCELLED);
        }
    }

    private BatchOutcome executeBatched(List<ToolCall> calls, Mode mode, CancelToken cancel,
                                        BlockingQueue<AgentEvent> output) throws InterruptedException {
        ToolResponse[] responses = new ToolResponse[calls.size()];
        int index = 0;
        while (index < calls.size()) {
            if (cancel.isCancelled()) {
                fillCancelled(calls, responses, index, output);
                return new BatchOutcome(List.of(responses), false);
            }
            if (registry.isReadOnly(calls.get(index).name())) {
                int end = index + 1;
                while (end < calls.size() && registry.isReadOnly(calls.get(end).name())) end++;
                executeReadOnlyBatch(calls, responses, index, end, mode, cancel, output);
                index = end;
            } else {
                executeSerial(calls, responses, index, mode, cancel, output);
                index++;
            }
            if (cancel.isCancelled()) {
                fillCancelled(calls, responses, index, output);
                return new BatchOutcome(List.of(responses), false);
            }
        }
        return new BatchOutcome(List.of(responses), true);
    }

    // ... (remaining helper methods unchanged from original)
    private void executeReadOnlyBatch(List<ToolCall> calls, ToolResponse[] responses, int start, int end, Mode mode,
                                      CancelToken cancel, BlockingQueue<AgentEvent> output)
            throws InterruptedException {
        boolean[] allowed = new boolean[end - start];
        for (int i = start; i < end; i++) {
            ToolCall call = calls.get(i);
            DispatchResult hook = dispatchHook(Event.PRE_TOOL_USE, mode,
                    Map.of("tool_name", call.name(), "tool_input", arguments(call)));
            if (hook.blocked()) {
                allowed[i - start] = false;
                responses[i] = new ToolResponse(call.id(), "[hook " + hook.blockingHookName() + "] " + hook.reason(), true);
                emitToolStart(call, output);
                continue;
            }
            PermissionEngine.CheckResult check = registry.get(calls.get(i).name()).map(Tool::isSystem).orElse(false)
                    ? new PermissionEngine.CheckResult(Decision.ALLOW, "")
                    : permissions.check(mode, calls.get(i), true, toolContext.resolvePath(""));
            allowed[i - start] = check.decision() != Decision.DENY;
            if (!allowed[i - start]) {
                responses[i] = new ToolResponse(calls.get(i).id(), check.reason(), true);
            }
            emitToolStart(calls.get(i), output);
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ToolResult>> futures = new ArrayList<>();
            List<Integer> futureIndexes = new ArrayList<>();
            for (int i = start; i < end; i++) {
                if (!allowed[i - start]) continue;
                ToolCall call = calls.get(i);
                futures.add(executor.submit(() -> registry.execute(call.name(), call.arguments(), toolContext)));
                futureIndexes.add(i);
            }
            for (int futureIndex = 0; futureIndex < futures.size(); futureIndex++) {
                int callIndex = futureIndexes.get(futureIndex);
                ToolResult result = await(futures.get(futureIndex), cancel,
                        registry.timeout(calls.get(callIndex).name()));
                responses[callIndex] = response(calls.get(callIndex), result);
            }
            if (cancel.isCancelled()) futures.forEach(future -> future.cancel(true));
        }
        for (int i = start; i < end; i++) {
            ToolCall call = calls.get(i);
            ToolResponse response = responses[i];
            dispatchHook(Event.POST_TOOL_USE, mode, Map.of("tool_name", call.name(), "tool_input", arguments(call),
                    "tool_result", response.content(), "is_error", response.isError()));
            emitToolEnd(call, response, output);
        }
    }

    private void executeSerial(List<ToolCall> calls, ToolResponse[] responses, int index, Mode mode,
                               CancelToken cancel, BlockingQueue<AgentEvent> output) throws InterruptedException {
        ToolCall call = calls.get(index);
        emitToolStart(call, output);
        DispatchResult hook = dispatchHook(Event.PRE_TOOL_USE, mode, Map.of("tool_name", call.name(), "tool_input", arguments(call)));
        if (hook.blocked()) {
            responses[index] = new ToolResponse(call.id(), "[hook " + hook.blockingHookName() + "] " + hook.reason(), true);
            emitToolEnd(call, responses[index], output);
            return;
        }
        boolean forkNestingGuard = forkAgent && "Agent".equals(call.name());
        PermissionEngine.CheckResult check = forkNestingGuard
                ? new PermissionEngine.CheckResult(Decision.ALLOW, "")
                : registry.get(call.name()).map(Tool::isSystem).orElse(false)
                ? new PermissionEngine.CheckResult(Decision.ALLOW, "")
                : permissions.check(mode, call, false, toolContext.resolvePath(""));
        if (check.decision() == Decision.DENY) {
            responses[index] = new ToolResponse(call.id(), check.reason(), true);
            emitToolEnd(call, responses[index], output);
            return;
        }
        if (check.decision() == Decision.ASK) {
            // dontAsk is an explicit property of a delegated child role. It is not used by the
            // ordinary -p path, which keeps unresolved requests visible and denies them there.
            Outcome outcome = dontAsk ? Outcome.ALLOW_ONCE
                    : requestApproval(call, check.reason(), cancel, output);
            if (outcome == null || cancel.isCancelled()) {
                responses[index] = new ToolResponse(call.id(), NOTICE_CANCELLED, true);
                emitToolEnd(call, responses[index], output);
                return;
            }
            if (outcome == Outcome.DENY_ONCE) {
                responses[index] = new ToolResponse(call.id(), "用户拒绝了本次工具调用", true);
                emitToolEnd(call, responses[index], output);
                return;
            }
            if (outcome == Outcome.ALLOW_FOREVER) {
                try {
                    permissions.persistLocalAllow(call, toolContext.resolvePath(""));
                } catch (java.io.IOException error) {
                    System.err.println("无法保存永久权限规则：" + error.getMessage());
                }
            }
        }
        ToolResult result;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            result = await(executor.submit(() -> registry.execute(call.name(), call.arguments(), toolContext)),
                    cancel, registry.timeout(call.name()));
        }
        responses[index] = response(call, result);
        dispatchHook(Event.POST_TOOL_USE, mode, Map.of("tool_name", call.name(), "tool_input", arguments(call),
                "tool_result", responses[index].content(), "is_error", responses[index].isError()));
        emitToolEnd(call, responses[index], output);
    }

    private Outcome requestApproval(ToolCall call, String reason, CancelToken cancel,
                                    BlockingQueue<AgentEvent> output) {
        BlockingQueue<Outcome> response = new ArrayBlockingQueue<>(1);
        cancel.onCancel(() -> response.offer(Outcome.DENY_ONCE));
        dispatchHook(Event.NOTIFICATION, Mode.DEFAULT, Map.of("kind", "approval", "detail", call.name()));
        ApprovalRequest request = new ApprovalRequest(
                call.name(), preview(call), reason, response);
        Optional<Outcome> upgraded = approvalUpgrader.upgrade(cancel, request);
        if (upgraded.isPresent()) return upgraded.get();
        offer(output, new AgentEvent.Approval(request));
        try {
            Outcome outcome = response.take();
            return cancel.isCancelled() ? null : outcome;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static ToolResult await(Future<ToolResult> future, CancelToken cancel,
                                    java.time.Duration timeout) throws InterruptedException {
        java.time.Duration effectiveTimeout = timeout == null
                ? ToolRegistry.DEFAULT_TIMEOUT : timeout;
        long deadline = System.nanoTime() + effectiveTimeout.toNanos();
        while (true) {
            if (cancel.isCancelled()) {
                future.cancel(true);
                return ToolResult.error(NOTICE_CANCELLED);
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                future.cancel(true);
                return ToolResult.error("工具执行超时");
            }
            try {
                return future.get(Math.min(TimeUnit.NANOSECONDS.toMillis(remaining) + 1, 100), TimeUnit.MILLISECONDS);
            } catch (TimeoutException ignored) {
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                return ToolResult.error("工具执行失败: " + (cause == null ? e.getMessage() : cause.getMessage()));
            }
        }
    }

    private void fillCancelled(List<ToolCall> calls, ToolResponse[] responses, int from,
                               BlockingQueue<AgentEvent> output) {
        for (int i = from; i < calls.size(); i++) {
            emitToolStart(calls.get(i), output);
            responses[i] = new ToolResponse(calls.get(i).id(), NOTICE_CANCELLED, true);
            emitToolEnd(calls.get(i), responses[i], output);
        }
    }

    private void emitToolStart(ToolCall call, BlockingQueue<AgentEvent> output) {
        offer(output, new AgentEvent.Tool(new ToolEvent(call.name(), preview(call), Phase.START, "", false)));
    }

    private void emitToolEnd(ToolCall call, ToolResponse response, BlockingQueue<AgentEvent> output) {
        offer(output, new AgentEvent.Tool(new ToolEvent(
                call.name(), preview(call), Phase.END, response.content(), response.isError())));
    }

    private static ToolResponse response(ToolCall call, ToolResult result) {
        return new ToolResponse(call.id(), result.content(), result.isError());
    }

    private String buildReminder(Mode mode, int iter) {
        String plan = mode == Mode.PLAN ? Reminder.plan(iter == 1 || (iter - 1) % PLAN_REMINDER_INTERVAL == 0) : "";
        if (runtime == null) return plan;
        String hooks = String.join("\n\n", runtime.takeReminders());
        return plan.isBlank() ? hooks : hooks.isBlank() ? plan : plan + "\n\n" + hooks;
    }

    private static String mergeReminders(String first, String second) {
        String left = first == null ? "" : first;
        String right = second == null ? "" : second;
        return left.isBlank() ? right : right.isBlank() ? left : left + "\n\n" + right;
    }

    private DispatchResult dispatchHook(Event event, Mode mode, Map<String, Object> extra) {
        if (runtime == null || runtime.hookEngine == null) return DispatchResult.empty();
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("event", event.wireName()); data.put("session_id", runtime.session == null ? "" : runtime.session.sessionId());
        data.put("cwd", Path.of("").toAbsolutePath().normalize().toString()); data.put("mode", (mode == null ? Mode.DEFAULT : mode).name().toLowerCase(java.util.Locale.ROOT));
        data.putAll(extra);
        DispatchResult result = runtime.hookEngine.dispatch(event, new Payload(data));
        runtime.appendReminders(result.injectedPrompts());
        return result;
    }

    private static Map<String, Object> arguments(ToolCall call) {
        try { return JSON.readValue(call.arguments(), new com.fasterxml.jackson.core.type.TypeReference<>() {}); }
        catch (Exception ignored) { return Map.of(); }
    }

    private boolean allUnknown(List<ToolCall> calls) {
        return calls.stream().allMatch(call -> registry.get(call.name()).isEmpty());
    }

    private static void ensureAssistantTail(ConversationManager conversation, String fallback) {
        if (conversation.lastRole().orElse(null) != Message.Role.ASSISTANT) {
            conversation.addAssistantMessage(fallback);
        }
    }

    private void updateMemory(ConversationManager conversation) {
        if (memoryManager == null || runtime == null) return;
        List<Message> all = conversation.getMessages();
        int start = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).role() == Message.Role.USER) { start = i; break; }
        }
        List<Message> recent = all.subList(start, all.size());
        String userText = recent.isEmpty() ? "" : recent.getFirst().content().toLowerCase(java.util.Locale.ROOT);
        boolean explicit = List.of("记住", "记忆", "别忘", "remember", "memo").stream().anyMatch(userText::contains);
        if (explicit) memoryManager.rememberExplicitly(recent.getFirst().content());
        if (runtime.incrementTurnCount() % 5 == 0 || explicit) memoryManager.updateAsync(recent);
    }

    private static void finishCancelled(ConversationManager conversation, BlockingQueue<AgentEvent> output) {
        ensureAssistantTail(conversation, NOTICE_CANCELLED);
        offer(output, new AgentEvent.Notice(NOTICE_CANCELLED));
        offer(output, new AgentEvent.Done());
    }

    private static String lastAssistantText(ConversationManager conversation) {
        List<Message> messages = conversation.getMessages();
        for (int index = messages.size() - 1; index >= 0; index--) {
            if (messages.get(index).role() == Message.Role.ASSISTANT) {
                return messages.get(index).content();
            }
        }
        return "";
    }

    private int effectiveMaxTurns() {
        return maxTurns > 0 ? maxTurns : MAX_ITERATIONS;
    }

    private static String preview(ToolCall call) {
        if ("Agent".equals(call.name())) {
            String agentPreview = previewAgent(call.arguments());
            if (agentPreview != null) return agentPreview;
        }
        return previewArguments(call.arguments());
    }

    private static String previewAgent(String arguments) {
        try {
            JsonNode root = JSON.readTree(arguments);
            if (root == null || !root.isObject()) return null;

            List<String> parts = new ArrayList<>();
            String type = root.path("subagent_type").asText("").trim();
            parts.add("subagent_type=" + abbreviate(type.isBlank() ? "Fork" : type, 40));

            String name = root.path("name").asText("").trim();
            if (!name.isBlank()) parts.add("name=" + abbreviate(name, 40));

            String description = root.path("description").asText("").trim();
            if (!description.isBlank()) parts.add("description=" + abbreviate(description, 80));
            return String.join(", ", parts);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String previewArguments(String arguments) {
        try {
            JsonNode root = JSON.readTree(arguments);
            for (String field : List.of("path", "command", "pattern", "task_id")) {
                String value = root.path(field).asText("");
                if (!value.isBlank()) return abbreviate(value, 80);
            }
        } catch (Exception ignored) { }
        return abbreviate(arguments, 80);
    }

    private static String abbreviate(String value, int max) {
        String compact = value == null ? "" : value.replaceAll("\\s+", " ").trim();
        return compact.length() <= max ? compact : compact.substring(0, max - 3) + "...";
    }

    private static void offer(BlockingQueue<AgentEvent> output, AgentEvent event) {
        try { output.put(event); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private List<ToolDefinition> definitionsFor(Mode mode) {
        if (subAgent) return registry.definitionsExact(allowedTools);
        if (!allowedTools.isEmpty()) return registry.definitionsFiltered(allowedTools);
        return mode == Mode.PLAN ? registry.readOnlyDefinitions() : registry.definitions();
    }

    LlmClient client() { return client; }
    ToolRegistry registry() { return registry; }
    String version() { return version; }
    PermissionEngine permissions() { return permissions; }
    Catalog skillCatalog() { return catalog; }
    String instructionText() { return instructionText; }
    CancelToken activeCancelToken() { return activeCancel; }
    int configuredMaxTurns() { return effectiveMaxTurns(); }

    String forkSystemPrompt() {
        return Prompt.buildSystemPrompt(
                instructionText,
                memoryManager == null ? "" : memoryManager.loadIndex(),
                skillsCatalog());
    }

    public SessionRuntime createChildRuntime() {
        if (runtime == null) return null;
        SessionRuntime child = new SessionRuntime(
                new ContentReplacementState(),
                new Recovery.RecoveryState(),
                new AutoCompactTrackingState(),
                runtime.session,
                runtime.contextWindow);
        child.hookEngine = runtime.hookEngine;
        return child;
    }

    Optional<Outcome> upgradeChildApproval(CancelToken cancel, ApprovalRequest request) {
        return upgradeChildApproval(subAgentName, cancel, request);
    }

    Optional<Outcome> upgradeChildApproval(String childName, CancelToken cancel,
                                           ApprovalRequest request) {
        BlockingQueue<AgentEvent> output = activeOutput;
        if (output == null) return Optional.empty();
        String label = childName == null || childName.isBlank() ? "SubAgent" : childName;
        ApprovalRequest forwarded = new ApprovalRequest(
                request.name(),
                request.arguments(),
                "[来自 SubAgent " + label + "] " + request.reason(),
                request.respond());
        offer(output, new AgentEvent.Approval(forwarded));
        try {
            Outcome outcome = request.respond().take();
            return cancel.isCancelled() ? Optional.of(Outcome.DENY_ONCE) : Optional.of(outcome);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Optional.of(Outcome.DENY_ONCE);
        }
    }

    private String skillsCatalog() {
        if (catalog == null) return "";
        return SkillsBlock.renderCatalog(catalog.list().stream()
                .map(skill -> new SkillsBlock.CatalogItem(skill.meta().name(), skill.meta().description())).toList());
    }

    private String activeSkillsText() {
        if (runtime == null) return "";
        return SkillsBlock.renderActive(runtime.activeSkills.snapshot().stream()
                .map(entry -> new SkillsBlock.ActiveItem(entry.name(), entry.body())).toList());
    }

    private record StreamOutcome(String text, List<ToolCall> calls, Usage usage, boolean failed, String error) { }
    private record BatchOutcome(List<ToolResponse> results, boolean completed) { }

    /** streamOnce 抛出的 checked exception。Agent 主循环据此判断 PTL。 */
    public static class StreamException extends Exception {
        public StreamException(Throwable cause) {
            super(cause);
        }
    }
}
