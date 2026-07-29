package com.mewcode.agent;

import com.mewcode.compact.Recovery;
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
import com.mewcode.llm.Usage;
import com.mewcode.prompt.Reminder;
import com.mewcode.permission.Mode;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentTest {
    @Test void runsMultipleIterationsUntilNaturalCompletion() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(new StreamEvent.TextDelta("checking"), tool("call-1", "Echo"),
                        new StreamEvent.UsageEvent(new Usage(10, 2)), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("final answer"),
                        new StreamEvent.UsageEvent(new Usage(20, 4)), end("stop")));
        ConversationManager conversation = conversation();
        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation, Mode.DEFAULT, new CancelToken()));

        assertEquals(2, client.requests.get());
        assertEquals(List.of(1, 2), events.stream().filter(AgentEvent.Iteration.class::isInstance)
                .map(AgentEvent.Iteration.class::cast).map(AgentEvent.Iteration::number).toList());
        assertEquals(2, events.stream().filter(AgentEvent.Tool.class::isInstance).count());
        assertEquals(2, events.stream().filter(AgentEvent.UsageReport.class::isInstance).count());
        assertTrue(events.stream().anyMatch(AgentEvent.Done.class::isInstance));
        assertEquals(List.of(Message.Role.USER, Message.Role.ASSISTANT, Message.Role.TOOL, Message.Role.ASSISTANT),
                conversation.getMessages().stream().map(Message::role).toList());
    }

    @Test void retriesOneEmptyResponseAndReturnsRecoveredText() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(end("stop"))
                : List.of(new StreamEvent.TextDelta("recovered answer"), end("stop")));
        ConversationManager conversation = conversation();

        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation, Mode.DEFAULT, new CancelToken()));

        assertEquals(2, client.requests.get());
        assertEquals("recovered answer", conversation.getMessages().getLast().content());
        assertTrue(client.receivedRequests.get(1).reminder()
                .contains("上一响应没有返回任何可显示文本"));
        assertFalse(events.stream().filter(AgentEvent.Text.class::isInstance)
                .map(AgentEvent.Text.class::cast)
                .anyMatch(event -> event.delta().equals(Agent.NOTICE_EMPTY_RESPONSE)));
    }

    @Test void stopsAfterBoundedEmptyResponseRetry() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> List.of(end("stop")));
        ConversationManager conversation = conversation();

        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation, Mode.DEFAULT, new CancelToken()));

        assertEquals(1 + Agent.MAX_EMPTY_RESPONSE_RETRIES, client.requests.get());
        assertEquals(Agent.NOTICE_EMPTY_RESPONSE, conversation.getMessages().getLast().content());
        assertTrue(events.stream().filter(AgentEvent.Text.class::isInstance)
                .map(AgentEvent.Text.class::cast)
                .anyMatch(event -> event.delta().equals(Agent.NOTICE_EMPTY_RESPONSE)));
    }

    @Test void stopsAtIterationLimit() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> List.of(
                tool("call-" + request, "Echo"), end("tool_calls")));
        ConversationManager conversation = conversation();
        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation, Mode.DEFAULT, new CancelToken()));
        assertEquals(Agent.MAX_ITERATIONS, client.requests.get());
        assertTrue(events.stream().filter(AgentEvent.Notice.class::isInstance)
                .map(AgentEvent.Notice.class::cast).anyMatch(event -> event.message().equals(Agent.NOTICE_MAX_ITER)));
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test void stopsAfterConsecutiveUnknownTools() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> List.of(
                tool("missing-" + request, "ImaginaryTool"), end("tool_calls")));
        ConversationManager conversation = conversation();
        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation, Mode.BYPASS, new CancelToken()));
        assertEquals(Agent.MAX_UNKNOWN_RUN, client.requests.get());
        assertTrue(events.stream().filter(AgentEvent.Notice.class::isInstance)
                .map(AgentEvent.Notice.class::cast)
                .anyMatch(event -> event.message().equals(Agent.NOTICE_UNKNOWN_TOOLS)));
    }

    @Test void consecutiveReadOnlyToolsRunTogetherBeforeSideEffect() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        AtomicLong lastReadFinished = new AtomicLong();
        AtomicLong writeStarted = new AtomicLong();
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("ReadProbe", true, arguments -> {
            int active = running.incrementAndGet();
            peak.accumulateAndGet(active, Math::max);
            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            running.decrementAndGet();
            lastReadFinished.accumulateAndGet(System.nanoTime(), Math::max);
            return ToolResult.ok("read");
        }));
        registry.register(tool("WriteProbe", false, arguments -> {
            writeStarted.set(System.nanoTime());
            return ToolResult.ok("write");
        }));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("r1", "ReadProbe"), tool("r2", "ReadProbe"), tool("w1", "WriteProbe"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        ConversationManager conversation = conversation();
        collect(new Agent(client, registry).run(conversation, Mode.BYPASS, new CancelToken()));

        assertTrue(peak.get() >= 2, "read-only calls should overlap");
        assertTrue(writeStarted.get() >= lastReadFinished.get(), "side-effect call must start after read batch");
        assertEquals(List.of("r1", "r2", "w1"), conversation.getMessages().get(2).toolResults().stream()
                .map(result -> result.toolCallId()).toList());
    }

    @Test void cancellationPairsToolResultsAndLeavesAssistantTail() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Blocking", false, arguments -> {
            started.countDown();
            try { Thread.sleep(10_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return ToolResult.error("interrupted");
        }));
        ScriptedClient client = new ScriptedClient(request -> List.of(tool("block-1", "Blocking"), end("tool_calls")));
        ConversationManager conversation = conversation();
        CancelToken cancel = new CancelToken();
        BlockingQueue<AgentEvent> output = new Agent(client, registry).run(conversation, Mode.BYPASS, cancel);
        assertTrue(started.await(3, TimeUnit.SECONDS));
        cancel.cancel();
        List<AgentEvent> events = collect(output);

        assertTrue(events.stream().filter(AgentEvent.Notice.class::isInstance)
                .map(AgentEvent.Notice.class::cast).anyMatch(event -> event.message().equals(Agent.NOTICE_CANCELLED)));
        assertEquals(Message.Role.TOOL, conversation.getMessages().get(2).role());
        assertEquals("block-1", conversation.getMessages().get(2).toolResults().getFirst().toolCallId());
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test void planModeExposesOnlyReadOnlyToolsAndInjectsFullReminder() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Read", true, arguments -> ToolResult.ok("read")));
        registry.register(tool("Write", false, arguments -> ToolResult.ok("write")));
        ScriptedClient client = new ScriptedClient(request -> List.of(new StreamEvent.TextDelta("plan"), end("stop")));
        collect(new Agent(client, registry).run(conversation(), Mode.PLAN, new CancelToken()));
        assertEquals(List.of("Read"), client.lastDefinitions.stream().map(ToolDefinition::name).toList());
        assertTrue(client.lastRequest.system().stable().contains("终端中工作的编码 Agent"));
        assertTrue(client.lastRequest.system().environment().contains("Model: test-model"));
        assertEquals(Reminder.plan(true), client.lastRequest.reminder());
    }

    @Test void streamFailureProducesFailedEventAndValidHistory() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> List.of(new StreamEvent.Error("network down")));
        ConversationManager conversation = conversation();
        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation, Mode.DEFAULT, new CancelToken()));
        assertTrue(events.stream().anyMatch(AgentEvent.Failed.class::isInstance));
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test void agentToolPreviewShowsSubagentTypeNameAndDescription() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Agent", false, arguments -> ToolResult.ok("delegated")));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("agent-1", "Agent",
                        """
                        {"prompt":"查找所有 Java 文件并分析","description":"搜索项目中的 Java 文件",\
                        "subagent_type":"Explore","name":"java-file-scout"}
                        """), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));

        List<AgentEvent> events = collect(new Agent(client, registry).run(
                conversation(), Mode.BYPASS, new CancelToken()));

        assertEquals(List.of(
                        "subagent_type=Explore, name=java-file-scout, description=搜索项目中的 Java 文件",
                        "subagent_type=Explore, name=java-file-scout, description=搜索项目中的 Java 文件"),
                toolPreviews(events));
    }

    @Test void agentToolPreviewLabelsMissingSubagentTypeAsFork() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Agent", false, arguments -> ToolResult.ok("forked")));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("agent-1", "Agent",
                        """
                        {"prompt":"复核当前实现","description":"复核当前实现","name":"reviewer"}
                        """), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));

        List<AgentEvent> events = collect(new Agent(client, registry).run(
                conversation(), Mode.BYPASS, new CancelToken()));

        assertEquals(List.of(
                        "subagent_type=Fork, name=reviewer, description=复核当前实现",
                        "subagent_type=Fork, name=reviewer, description=复核当前实现"),
                toolPreviews(events));
    }

    @Test void agentToolPreviewAbbreviatesDescriptionWithoutHidingType() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Agent", false, arguments -> ToolResult.ok("delegated")));
        String longDescription = "x".repeat(120);
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("agent-1", "Agent",
                        "{\"prompt\":\"inspect\",\"description\":\"" + longDescription
                                + "\",\"subagent_type\":\"Plan\"}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));

        String preview = toolPreviews(collect(new Agent(client, registry).run(
                conversation(), Mode.BYPASS, new CancelToken()))).getFirst();

        assertTrue(preview.startsWith("subagent_type=Plan, "));
        assertTrue(preview.endsWith("..."));
        assertFalse(preview.contains(longDescription));
    }

    @Test void nonAgentToolPreviewKeepsExistingFieldPriority() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("ReadFile", true, arguments -> ToolResult.ok("read")));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("read-1", "ReadFile",
                        "{\"path\":\"src/main/App.java\",\"pattern\":\"ignored\"}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));

        List<AgentEvent> events = collect(new Agent(client, registry).run(
                conversation(), Mode.BYPASS, new CancelToken()));

        assertEquals(List.of("src/main/App.java", "src/main/App.java"), toolPreviews(events));
    }

    @Test void planReminderUsesFullTextEveryFourIntervalsWithoutPersistingIt() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> request <= 4
                ? List.of(tool("call-" + request, "Echo"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("plan complete"), end("stop")));
        ConversationManager conversation = conversation();
        collect(new Agent(client, echoRegistry()).run(conversation, Mode.PLAN, new CancelToken()));

        assertEquals(5, client.receivedRequests.size());
        assertEquals(Reminder.plan(true), client.receivedRequests.get(0).reminder());
        assertEquals(Reminder.plan(false), client.receivedRequests.get(1).reminder());
        assertEquals(Reminder.plan(false), client.receivedRequests.get(2).reminder());
        assertEquals(Reminder.plan(false), client.receivedRequests.get(3).reminder());
        assertEquals(Reminder.plan(true), client.receivedRequests.get(4).reminder());
        assertFalse(conversation.getMessages().stream().anyMatch(message -> message.content().contains("system-reminder")));
    }

    @Test void cacheUsageIsForwardedToAgentEvents() throws Exception {
        ScriptedClient client = new ScriptedClient(request -> List.of(
                new StreamEvent.TextDelta("done"), new StreamEvent.UsageEvent(new Usage(12, 3, 7, 9)), end("stop")));
        List<AgentEvent> events = collect(new Agent(client, echoRegistry()).run(
                conversation(), Mode.DEFAULT, new CancelToken()));
        AgentEvent.UsageReport usage = events.stream().filter(AgentEvent.UsageReport.class::isInstance)
                .map(AgentEvent.UsageReport.class::cast).findFirst().orElseThrow();
        assertEquals(7, usage.cacheWrite());
        assertEquals(9, usage.cacheRead());
    }

    @Test void writeOperationsWaitForApprovalAndContinueAfterApproval(@TempDir Path root) throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("WriteFile", false, arguments -> {
            executions.incrementAndGet();
            return ToolResult.ok("written");
        }));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("write-1", "WriteFile", "{\"path\":\"out.txt\",\"content\":\"x\"}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        BlockingQueue<AgentEvent> queue = new Agent(client, registry, "test", PermissionEngine.create(root))
                .run(conversation(), Mode.DEFAULT, new CancelToken());
        AgentEvent.Approval approval = null;
        for (int i = 0; i < 5 && approval == null; i++) {
            AgentEvent event = queue.poll(3, TimeUnit.SECONDS);
            if (event instanceof AgentEvent.Approval found) approval = found;
        }
        assertTrue(approval != null, "writing should request human approval in default mode");
        approval.request().respond().offer(Outcome.ALLOW_ONCE);
        collect(queue);
        assertEquals(1, executions.get());
        assertEquals(2, client.requests.get());
    }

    // ── ch08: 上下文管理 ──

    private static SessionRuntime runtime(Path workspace, int contextWindow) throws Exception {
        return new SessionRuntime(new ContentReplacementState(), new Recovery.RecoveryState(),
                new AutoCompactTrackingState(), SessionContext.create(workspace), contextWindow);
    }

    private static List<StreamEvent> summaryEvents(String body) {
        return List.of(new StreamEvent.TextDelta("<summary>\n" + body + "\n</summary>"),
                new StreamEvent.UsageEvent(new Usage(100, 50)), end("stop"));
    }

    private static List<StreamEvent> ptlError() {
        return List.of(new StreamEvent.Error("prompt is too long",
                new PromptTooLongException("prompt is too long")));
    }

    private static List<CompactPhase> compactPhases(List<AgentEvent> events) {
        return events.stream().filter(CompactEvent.class::isInstance)
                .map(CompactEvent.class::cast).map(CompactEvent::phase).toList();
    }

    @Test void usageAnchorIsReplacedByLatestMainStreamUsage(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request -> switch (request) {
            case 1 -> List.of(tool("c1", "Echo"), new StreamEvent.UsageEvent(new Usage(600, 400)), end("tool_calls"));
            case 2 -> List.of(tool("c2", "Echo"), new StreamEvent.UsageEvent(new Usage(900, 600)), end("tool_calls"));
            default -> List.of(new StreamEvent.TextDelta("done"),
                    new StreamEvent.UsageEvent(new Usage(1400, 800)), end("stop"));
        });
        SessionRuntime runtime = runtime(root, 200000);
        ConversationManager conversation = conversation();
        collect(new Agent(client, echoRegistry(), "test", PermissionEngine.create(root), runtime)
                .run(conversation, Mode.DEFAULT, new CancelToken()));
        assertEquals(2200, runtime.getUsageAnchor(),
                "锚点应被替换为最近一次 usage 之和（1000→1500→2200），而不是累加");
        // 锚点在 usage 到达时记录，其后的最终 assistant 文本属于"锚点之后的增量"
        assertEquals(conversation.size() - 1, runtime.getAnchorMsgLen());
    }

    @Test void manualCompactDoesNotTouchUsageAnchor(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request -> summaryEvents("手动摘要"));
        SessionRuntime runtime = runtime(root, 200000);
        runtime.updateAnchor(4321, 1);
        ConversationManager conversation = conversation();
        Agent agent = new Agent(client, echoRegistry(), "test", PermissionEngine.create(root), runtime);
        Agent.ForceCompactResult result = agent.runForceCompact(conversation, List.of());
        assertNull(result.error());
        assertTrue(conversation.getMessages().getFirst().content().contains("手动摘要"));
        assertEquals(4321, runtime.getUsageAnchor(), "摘要请求结束后不得更新主对话锚点");
    }

    @Test void emergencyCompactRetriesOnceAfterPromptTooLong(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request -> switch (request) {
            case 1 -> ptlError();
            case 2 -> summaryEvents("紧急摘要");
            default -> List.of(new StreamEvent.TextDelta("recovered"),
                    new StreamEvent.UsageEvent(new Usage(10, 5)), end("stop"));
        });
        SessionRuntime runtime = runtime(root, 200000);
        ConversationManager conversation = conversation();
        List<AgentEvent> events = collect(new Agent(client, echoRegistry(), "test",
                PermissionEngine.create(root), runtime).run(conversation, Mode.DEFAULT, new CancelToken()));

        assertEquals(3, client.requests.get(), "PTL → 摘要 → 重试，共 3 次请求");
        assertEquals(List.of(CompactPhase.BEFORE_EMERGENCY, CompactPhase.AFTER_EMERGENCY),
                compactPhases(events));
        CompactEvent after = events.stream().filter(CompactEvent.class::isInstance)
                .map(CompactEvent.class::cast)
                .filter(e -> e.phase() == CompactPhase.AFTER_EMERGENCY).findFirst().orElseThrow();
        assertNull(after.error());
        assertTrue(events.stream().anyMatch(AgentEvent.Done.class::isInstance), "重试成功后整体应正常完成");
        assertTrue(conversation.getMessages().getFirst().content().contains("紧急摘要"));
        assertTrue(client.receivedRequests.get(1).tools().isEmpty(), "紧急摘要请求不携带工具");
    }

    @Test void emergencyCompactDoesNotRunTwiceWhenRetryHitsPtlAgain(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request -> switch (request) {
            case 1 -> ptlError();
            case 2 -> summaryEvents("紧急摘要");
            default -> ptlError();
        });
        SessionRuntime runtime = runtime(root, 200000);
        List<AgentEvent> events = collect(new Agent(client, echoRegistry(), "test",
                PermissionEngine.create(root), runtime).run(conversation(), Mode.DEFAULT, new CancelToken()));

        assertEquals(3, client.requests.get(), "重试再次 PTL 后不应发起第四次请求");
        assertTrue(events.stream().anyMatch(AgentEvent.Failed.class::isInstance),
                "重试仍 PTL 应按错误上抛，不进入第二次紧急压缩");
    }

    @Test void emergencyCompactAbortsWithoutRetryWhenStillTooBig(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request -> switch (request) {
            case 1 -> ptlError();
            default -> summaryEvents("紧急摘要");
        });
        // contextWindow 极小：压缩后估算仍 >= cw - 3000，视为不可恢复
        SessionRuntime runtime = runtime(root, 3100);
        List<AgentEvent> events = collect(new Agent(client, echoRegistry(), "test",
                PermissionEngine.create(root), runtime).run(conversation(), Mode.DEFAULT, new CancelToken()));

        assertEquals(2, client.requests.get(), "不可恢复时不应发起主对话重试");
        assertTrue(events.stream().filter(AgentEvent.Failed.class::isInstance)
                .map(AgentEvent.Failed.class::cast)
                .anyMatch(event -> event.message().contains("仍过高")));
    }

    @Test void autoCompactEmitsBeforeAndAfterEventsAroundSummary(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? summaryEvents("自动摘要") : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        SessionRuntime runtime = runtime(root, 50000);
        ConversationManager conversation = new ConversationManager();
        for (int i = 0; i < 10; i++) {
            conversation.addUserMessage("u".repeat(3500));
            conversation.addAssistantMessage("a".repeat(3500));
        }
        conversation.addUserMessage("continue");
        List<AgentEvent> events = collect(new Agent(client, echoRegistry(), "test",
                PermissionEngine.create(root), runtime).run(conversation, Mode.DEFAULT, new CancelToken()));

        assertEquals(List.of(CompactPhase.BEFORE_AUTO, CompactPhase.AFTER_AUTO), compactPhases(events));
        CompactEvent after = events.stream().filter(CompactEvent.class::isInstance)
                .map(CompactEvent.class::cast)
                .filter(e -> e.phase() == CompactPhase.AFTER_AUTO).findFirst().orElseThrow();
        assertNull(after.error());
        assertTrue(after.before() > after.after(), "自动压缩后估算应下降");
        int firstText = events.indexOf(events.stream()
                .filter(AgentEvent.Text.class::isInstance).findFirst().orElseThrow());
        int beforeAuto = events.indexOf(events.stream().filter(CompactEvent.class::isInstance)
                .findFirst().orElseThrow());
        assertTrue(beforeAuto < firstText, "压缩状态事件应先于主对话文本出现");
        assertTrue(client.receivedRequests.get(0).tools().isEmpty(), "自动摘要请求不携带工具");
        assertFalse(client.receivedRequests.get(1).tools().isEmpty(), "主对话请求应携带工具");
    }

    @Test void noCompactEventsWhenEstimateStaysBelowThreshold(@TempDir Path root) throws Exception {
        ScriptedClient client = new ScriptedClient(request ->
                List.of(new StreamEvent.TextDelta("done"), end("stop")));
        SessionRuntime runtime = runtime(root, 200000);
        List<AgentEvent> events = collect(new Agent(client, echoRegistry(), "test",
                PermissionEngine.create(root), runtime).run(conversation(), Mode.DEFAULT, new CancelToken()));
        assertEquals(0, events.stream().filter(CompactEvent.class::isInstance).count(),
                "低于阈值时不应发出任何压缩状态事件");
    }

    @Test void readFileSuccessRecordsCleanBytesIntoRecovery(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("notes.txt"), "clean line 1\nline 2");
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("ReadFile", true,
                arguments -> ToolResult.ok("     1\tclean line 1\n     2\tline 2")));
        String escapedPath = file.toString().replace("\\", "\\\\");
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(tool("rf-1", "ReadFile", "{\"path\":\"" + escapedPath + "\"}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        SessionRuntime runtime = runtime(root, 200000);
        collect(new Agent(client, registry, "test", PermissionEngine.create(root), runtime)
                .run(conversation(), Mode.DEFAULT, new CancelToken()));

        List<Recovery.FileReadRecord> snapshot = runtime.recovery.snapshot();
        assertEquals(1, snapshot.size(), "ReadFile 成功后应记录一条文件追踪");
        assertEquals(file.toAbsolutePath().normalize().toString(), snapshot.get(0).path());
        assertEquals("clean line 1\nline 2", snapshot.get(0).content(),
                "追踪内容应为不带行号前缀的纯净字节");
    }

    private static ToolRegistry echoRegistry() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Echo", true, arguments -> ToolResult.ok("echo-result")));
        return registry;
    }

    private static Tool tool(String name, boolean readOnly, ToolAction action) {
        return new Tool() {
            @Override public String name() { return name; }
            @Override public String description() { return name; }
            @Override public Map<String, Object> schema() { return Map.of("type", "object", "properties", Map.of()); }
            @Override public boolean readOnly() { return readOnly; }
            @Override public ToolResult execute(Map<String, Object> arguments) { return action.execute(arguments); }
        };
    }

    private static ConversationManager conversation() {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("do the task");
        return conversation;
    }

    private static StreamEvent.ToolCallComplete tool(String id, String name) {
        return new StreamEvent.ToolCallComplete(new ToolCall(id, name, "{}"));
    }

    private static StreamEvent.ToolCallComplete tool(String id, String name, String arguments) {
        return new StreamEvent.ToolCallComplete(new ToolCall(id, name, arguments));
    }

    private static StreamEvent.StreamEnd end(String reason) {
        return new StreamEvent.StreamEnd(reason, 0, 0);
    }

    private static List<String> toolPreviews(List<AgentEvent> events) {
        return events.stream()
                .filter(AgentEvent.Tool.class::isInstance)
                .map(AgentEvent.Tool.class::cast)
                .map(AgentEvent.Tool::event)
                .map(ToolEvent::argumentsPreview)
                .toList();
    }

    private static List<AgentEvent> collect(BlockingQueue<AgentEvent> queue) throws Exception {
        List<AgentEvent> events = new ArrayList<>();
        while (true) {
            AgentEvent event = queue.poll(10, TimeUnit.SECONDS);
            if (event == null) throw new AssertionError("agent timed out");
            events.add(event);
            if (event instanceof AgentEvent.Done || event instanceof AgentEvent.Failed) return events;
        }
    }

    @FunctionalInterface private interface ToolAction { ToolResult execute(Map<String, Object> arguments); }

    private static final class ScriptedClient implements LlmClient {
        private final IntFunction<List<StreamEvent>> script;
        private final AtomicInteger requests = new AtomicInteger();
        private volatile List<ToolDefinition> lastDefinitions = List.of();
        private volatile Request lastRequest;
        private final List<Request> receivedRequests = new java.util.concurrent.CopyOnWriteArrayList<>();

        private ScriptedClient(IntFunction<List<StreamEvent>> script) { this.script = script; }

        @Override
        public BlockingQueue<StreamEvent> stream(Request request) {
            int requestNumber = requests.incrementAndGet();
            lastDefinitions = List.copyOf(request.tools());
            lastRequest = request;
            receivedRequests.add(request);
            BlockingQueue<StreamEvent> stream = new LinkedBlockingQueue<>();
            stream.addAll(script.apply(requestNumber));
            return stream;
        }

        @Override public String model() { return "test-model"; }
    }
}
