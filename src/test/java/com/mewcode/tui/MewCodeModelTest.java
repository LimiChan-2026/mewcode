package com.mewcode.tui;

import com.mewcode.agent.Agent;
import com.mewcode.agent.CompactEvent;
import com.mewcode.agent.CompactPhase;
import com.mewcode.config.ProviderConfig;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.ToolResult;
import com.mewcode.tui.tea.KeyPressMessage;
import com.mewcode.tui.tea.WindowSizeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MewCodeModelTest {
    @Test void shiftTabCyclesPermissionModesAndStatusBarHidesProviderName(@TempDir Path root) {
        ProviderConfig provider = new ProviderConfig();
        provider.setName("internal-provider");
        provider.setProtocol("openai");
        provider.setBaseUrl("https://example.invalid/v1");
        provider.setApiKey("test-key");
        provider.setModel("test-model");
        MewCodeModel model = new MewCodeModel(List.of(provider), ToolRegistry.createDefault(), PermissionEngine.create(root));

        assertTrue(model.view().contains("DEFAULT"));
        assertFalse(model.view().contains("internal-provider"));
        model.update(KeyPressMessage.named("shift+tab"));
        assertTrue(model.view().contains("ACCEPT EDITS"));
        model.update(KeyPressMessage.named("shift+tab"));
        assertTrue(model.view().contains("PLAN"));
        model.update(KeyPressMessage.named("shift+tab"));
        assertTrue(model.view().contains("BYPASS"));
        model.update(KeyPressMessage.named("shift+tab"));
        assertTrue(model.view().contains("DEFAULT"));
    }

    @Test void leftAndRightMoveTheInputCursorInsteadOfAppendingArrowBytes(@TempDir Path root) {
        MewCodeModel model = model(root);
        model.update(KeyPressMessage.character('a'));
        model.update(KeyPressMessage.character('b'));
        model.update(KeyPressMessage.named("left"));
        model.update(KeyPressMessage.character('X'));

        String view = stripAnsi(model.view());
        assertTrue(view.contains("aX▏b"));
        assertFalse(view.contains("aAb"));
        model.update(KeyPressMessage.named("right"));
        model.update(KeyPressMessage.character('!'));
        assertTrue(stripAnsi(model.view()).contains("aXb!▏"));
    }

    // ── ch08: 命令分发与压缩提示 ──

    private static void type(MewCodeModel model, String text) {
        for (char c : text.toCharArray()) model.update(KeyPressMessage.character(c));
    }

    @Test void unknownSlashCommandShowsFriendlyHintWithoutStartingTurn(@TempDir Path root) {
        MewCodeModel model = model(root);
        type(model, "/unknown");
        model.update(KeyPressMessage.named("enter"));
        String history = model.dumpHistory();
        assertTrue(history.contains("未知命令"), "未注册命令应给出友好提示");
        assertTrue(history.contains("/help"), "提示应引导用户查看命令帮助");
        assertFalse(model.view().contains("Agent running"), "命令路径不应启动 LLM 轮次");
        assertFalse(history.contains("╭─ You"), "命令输入不应作为用户消息进入对话");
    }

    @Test void migratedPlanCommandSwitchesModeWithoutTurn(@TempDir Path root) {
        MewCodeModel model = model(root);
        type(model, "/plan");
        model.update(KeyPressMessage.named("enter"));
        assertTrue(model.view().contains("PLAN"), "状态栏应显示 PLAN 模式");
        assertTrue(model.dumpHistory().contains("PLAN 模式"));
        assertFalse(model.view().contains("Agent running"));
    }

    @Test void helpStatusAndCompletionAreLocalAndDiscoverable(@TempDir Path root) {
        MewCodeModel model = model(root);
        type(model, "/help");
        model.update(KeyPressMessage.named("enter"));
        String history = model.dumpHistory();
        assertTrue(history.contains("/clear") && history.contains("/status"));
        assertFalse(model.view().contains("Agent running"));

        type(model, "/status");
        model.update(KeyPressMessage.named("enter"));
        assertTrue(model.dumpHistory().contains("Mode:"));

        model.update(KeyPressMessage.character('/'));
        assertTrue(stripAnsi(model.view()).contains("/clear"));
        model.update(KeyPressMessage.character('s'));
        String menu = stripAnsi(model.view());
        assertTrue(menu.contains("/session") && menu.contains("/status"));
        assertFalse(menu.contains("/clear"));
    }

    @Test void migratedExitCommandQuits(@TempDir Path root) {
        MewCodeModel model = model(root);
        type(model, "/exit");
        model.update(KeyPressMessage.named("enter"));
        assertTrue(model.shouldQuit(), "/exit 应请求退出");
    }

    @Test void migratedDoCommandStartsExecutionTurn(@TempDir Path root) {
        MewCodeModel model = model(root);
        type(model, "/do");
        model.update(KeyPressMessage.named("enter"));
        assertTrue(model.view().contains("Agent running"), "/do 应启动一轮执行");
        assertTrue(model.dumpHistory().contains("/do"), "转录应展示 /do 的用户块");
        assertTrue(model.view().contains("DEFAULT"), "/do 应切回 DEFAULT 模式");
    }

    @Test void compactCommandWithoutAgentShowsNoticeAsync(@TempDir Path root) throws Exception {
        MewCodeModel model = model(root);
        type(model, "/compact");
        model.update(KeyPressMessage.named("enter"));
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline
                && !model.dumpHistory().contains("Agent 未启动")) {
            Thread.sleep(20);
        }
        assertTrue(model.dumpHistory().contains("Agent 未启动"),
                "会话尚未开始时 /compact 应提示而非崩溃");
        assertFalse(model.view().contains("Agent running"), "/compact 不应触发 LLM 普通对话");
    }

    @Test void formatCompactNoticeCoversAllPhases() {
        assertEquals("正在压缩上下文...", Commands.formatCompactNotice(
                new CompactEvent(CompactPhase.BEFORE_AUTO, 0, 0, null)));
        assertEquals("上下文撞墙，自动压缩中...", Commands.formatCompactNotice(
                new CompactEvent(CompactPhase.BEFORE_EMERGENCY, 0, 0, null)));
        assertEquals("已压缩,token 从 167000 降至 12000", Commands.formatCompactNotice(
                new CompactEvent(CompactPhase.AFTER_AUTO, 167000, 12000, null)));
        assertTrue(Commands.formatCompactNotice(
                        new CompactEvent(CompactPhase.AFTER_EMERGENCY, 0, 0, new RuntimeException("boom")))
                .contains("压缩失败"));
    }

    @Test void pushCompactResultRendersTokenComparisonViaSharedFormatter(@TempDir Path root) {
        MewCodeModel model = model(root);
        model.pushCompactResult(new Agent.ForceCompactResult(120000, 42000, null));
        assertTrue(model.dumpHistory().contains("已压缩,token 从 120000 降至 42000"),
                "手动压缩完成后应显示 token 对比系统消息");
        model.pushCompactResult(new Agent.ForceCompactResult(500, 300, null));
        assertTrue(model.dumpHistory().contains("已压缩,token 从 500 降至 300"),
                "远低于阈值的结果同样正常显示，无阈值拦截");
        model.pushCompactResult(new Agent.ForceCompactResult(0, 0, new RuntimeException("summary down")));
        assertTrue(model.dumpHistory().contains("压缩失败"), "失败结果应渲染压缩失败提示");
    }

    @Test void queuedTextDeltasRenderBeforeTheFinalResponseIsCommitted(@TempDir Path root) throws Exception {
        QueueClient client = new QueueClient(List.of(List.of(
                new StreamEvent.TextDelta("first-"),
                new StreamEvent.TextDelta("second-"),
                new StreamEvent.TextDelta("third"),
                new StreamEvent.StreamEnd("stop", 0, 0))));
        MewCodeModel model = streamingModel(root, ToolRegistry.createDefault(), client);

        submit(model, "stream");
        client.awaitFirstRequest();
        String live = "";
        long liveDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!live.contains("first-") && System.nanoTime() < liveDeadline) {
            model.update(new WindowSizeMessage(100, 30));
            live = stripAnsi(model.view());
            if (!live.contains("first-")) Thread.sleep(5);
        }
        assertTrue(live.contains("first-"));
        assertFalse(live.contains("second-"), "单帧不能吞掉所有已排队的文本事件");
        assertTrue(live.contains("Agent running"));
        assertFalse(model.dumpHistory().contains("first-second-third"));

        pumpUntilIdle(model);
        String history = stripAnsi(model.dumpHistory());
        assertTrue(history.contains("first-second-third"));
        assertEquals(1, occurrences(history, "first-second-third"));
    }

    @Test void oversizedDeltaIsSplitAtCodePointBoundaries(@TempDir Path root) throws Exception {
        String firstChunk = "a".repeat(319) + "😀";
        String complete = firstChunk + "z";
        QueueClient client = new QueueClient(List.of(List.of(
                new StreamEvent.TextDelta(complete), new StreamEvent.StreamEnd("stop", 0, 0))));
        MewCodeModel model = streamingModel(root, ToolRegistry.createDefault(), client);

        submit(model, "stream");
        client.awaitFirstRequest();
        String firstFrame = "";
        long frameDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!firstFrame.contains(firstChunk) && System.nanoTime() < frameDeadline) {
            model.update(new WindowSizeMessage(100, 30));
            firstFrame = stripAnsi(model.view());
            if (!firstFrame.contains(firstChunk)) Thread.sleep(5);
        }
        assertTrue(firstFrame.contains(firstChunk));
        assertFalse(firstFrame.contains(complete));
        assertFalse(firstFrame.contains("\uFFFD"), "不得截断 emoji 的代理对");

        model.update(new WindowSizeMessage(100, 30));
        assertTrue(stripAnsi(model.view()).contains(complete));
        pumpUntilIdle(model);
        assertTrue(stripAnsi(model.dumpHistory()).contains(complete));
    }

    @Test void textBeforeToolIsCommittedBeforeTheToolOutput(@TempDir Path root) throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(echoTool());
        QueueClient client = new QueueClient(List.of(
                List.of(new StreamEvent.TextDelta("before-tool"),
                        new StreamEvent.ToolCallComplete(new ToolCall("echo-1", "Echo", "{}")),
                        new StreamEvent.StreamEnd("tool_calls", 0, 0)),
                List.of(new StreamEvent.TextDelta("after-tool"), new StreamEvent.StreamEnd("stop", 0, 0))));
        MewCodeModel model = streamingModel(root, registry, client);

        submit(model, "stream");
        client.awaitFirstRequest();
        pumpUntilIdle(model);

        String history = stripAnsi(model.dumpHistory());
        int preamble = history.indexOf("before-tool");
        int tool = history.indexOf("Echo(");
        int finalText = history.indexOf("after-tool");
        assertTrue(preamble >= 0 && tool > preamble && finalText > tool);
    }

    @Test void textBeforeFailureIsPreservedBeforeTheError(@TempDir Path root) throws Exception {
        QueueClient client = new QueueClient(List.of(List.of(
                new StreamEvent.TextDelta("before-error"), new StreamEvent.Error("boom"))));
        MewCodeModel model = streamingModel(root, ToolRegistry.createDefault(), client);

        submit(model, "stream");
        client.awaitFirstRequest();
        pumpUntilIdle(model);

        String history = stripAnsi(model.dumpHistory());
        assertTrue(history.indexOf("before-error") < history.indexOf("请求失败：boom"));
    }

    @Test void agentToolDisplaysRoleAndDescriptionInsteadOfRawArguments(@TempDir Path root) throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(agentDisplayTool());
        QueueClient client = new QueueClient(List.of(
                List.of(new StreamEvent.ToolCallComplete(new ToolCall(
                                "agent-1", "Agent",
                                """
                                {"prompt":"plan","description":"制定电商系统实施计划",\
                                "subagent_type":"Plan","name":"ecommerce_planner"}
                                """)),
                        new StreamEvent.StreamEnd("tool_calls", 0, 0)),
                List.of(new StreamEvent.TextDelta("done"), new StreamEvent.StreamEnd("stop", 0, 0))));
        MewCodeModel model = streamingModel(root, registry, client);

        submit(model, "stream");
        client.awaitFirstRequest();
        pumpUntilIdle(model);

        String history = stripAnsi(model.dumpHistory());
        assertTrue(history.contains("● Plan（制定电商系统实施计划）"));
        assertFalse(history.contains("Agent(subagent_type="));
        assertFalse(history.contains("name=ecommerce_planner"));
    }

    @Test void taskGetHidesLargeResultAndShowsOnlyTerminalStatus(@TempDir Path root) throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(taskGetDisplayTool());
        QueueClient client = new QueueClient(List.of(
                List.of(new StreamEvent.ToolCallComplete(new ToolCall(
                                "task-get-1", "TaskGet",
                                """
                                {"task_id":"task_00000001","wait_for_completion":true}
                                """)),
                        new StreamEvent.StreamEnd("tool_calls", 0, 0)),
                List.of(new StreamEvent.TextDelta("summary"), new StreamEvent.StreamEnd("stop", 0, 0))));
        MewCodeModel model = streamingModel(root, registry, client);

        submit(model, "stream");
        client.awaitFirstRequest();
        pumpUntilIdle(model);

        String history = stripAnsi(model.dumpHistory());
        assertTrue(history.contains("● TaskGet(task_00000001)"));
        assertTrue(history.contains("completed · ecommerce_planner"));
        assertFalse(history.contains("HIDDEN-LARGE-TASK-RESULT"));
    }

    private static MewCodeModel model(Path root) {
        ProviderConfig provider = new ProviderConfig();
        provider.setName("internal-provider");
        provider.setProtocol("openai");
        provider.setBaseUrl("https://example.invalid/v1");
        provider.setApiKey("test-key");
        provider.setModel("test-model");
        return new MewCodeModel(List.of(provider), ToolRegistry.createDefault(), PermissionEngine.create(root));
    }

    private static MewCodeModel streamingModel(Path root, ToolRegistry registry, LlmClient client) {
        ProviderConfig provider = new ProviderConfig();
        provider.setName("test-provider");
        provider.setProtocol("openai");
        provider.setBaseUrl("https://example.invalid/v1");
        provider.setApiKey("test-key");
        provider.setModel("test-model");
        return MewCodeModel.withClientForTesting(
                List.of(provider), registry, PermissionEngine.create(root), client);
    }

    private static void submit(MewCodeModel model, String prompt) {
        type(model, prompt);
        model.update(KeyPressMessage.named("enter"));
    }

    private static void pumpUntilIdle(MewCodeModel model) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            model.update(new WindowSizeMessage(100, 30));
            if (!stripAnsi(model.view()).contains("Agent running")) return;
            Thread.sleep(5);
        }
        throw new AssertionError("stream did not finish");
    }

    private static int occurrences(String value, String needle) {
        int count = 0;
        for (int index = value.indexOf(needle); index >= 0; index = value.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    private static Tool echoTool() {
        return new Tool() {
            @Override public String name() { return "Echo"; }
            @Override public String description() { return "test echo"; }
            @Override public Map<String, Object> schema() { return Map.of("type", "object"); }
            @Override public boolean readOnly() { return true; }
            @Override public ToolResult execute(Map<String, Object> arguments) { return ToolResult.ok("echoed"); }
        };
    }

    private static Tool agentDisplayTool() {
        return new Tool() {
            @Override public String name() { return "Agent"; }
            @Override public String description() { return "test agent"; }
            @Override public Map<String, Object> schema() { return Map.of("type", "object"); }
            @Override public boolean readOnly() { return true; }
            @Override public ToolResult execute(Map<String, Object> arguments) {
                return ToolResult.ok("{\"task_id\":\"task_00000001\",\"status\":\"async_launched\"}");
            }
        };
    }

    private static Tool taskGetDisplayTool() {
        return new Tool() {
            @Override public String name() { return "TaskGet"; }
            @Override public String description() { return "test task get"; }
            @Override public Map<String, Object> schema() { return Map.of("type", "object"); }
            @Override public boolean readOnly() { return true; }
            @Override public ToolResult execute(Map<String, Object> arguments) {
                return ToolResult.ok("""
                        {"id":"task_00000001","name":"ecommerce_planner","status":"completed",\
                        "result":"HIDDEN-LARGE-TASK-RESULT"}
                        """);
            }
        };
    }

    private static final class QueueClient implements LlmClient {
        private final List<List<StreamEvent>> scripts;
        private final AtomicInteger requests = new AtomicInteger();
        private final CountDownLatch firstRequest = new CountDownLatch(1);

        private QueueClient(List<List<StreamEvent>> scripts) { this.scripts = scripts; }

        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            int index = requests.getAndIncrement();
            BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
            events.addAll(scripts.get(Math.min(index, scripts.size() - 1)));
            firstRequest.countDown();
            return events;
        }

        @Override public String model() { return "test-model"; }

        private void awaitFirstRequest() throws Exception {
            assertTrue(firstRequest.await(3, TimeUnit.SECONDS), "Agent 未发起模型请求");
        }
    }

    private static String stripAnsi(String value) {
        return value.replaceAll("\\u001B\\[[0-9;]*m", "");
    }
}
