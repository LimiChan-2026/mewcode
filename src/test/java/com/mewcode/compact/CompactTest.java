package com.mewcode.compact;

import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.llm.ToolResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompactTest {
    @TempDir Path workspace;

    private static final List<ToolDefinition> DEFS =
            List.of(new ToolDefinition("ReadFile", "读取文件", Map.of("type", "object")));

    private record Fixture(ConversationManager conv, FakeCompactClient client,
                           ContentReplacementState replacement, Recovery.RecoveryState recovery,
                           AutoCompactTrackingState tracking, SessionContext session) {}

    private Fixture fixture(FakeCompactClient client) throws Exception {
        return new Fixture(new ConversationManager(), client, new ContentReplacementState(),
                new Recovery.RecoveryState(), new AutoCompactTrackingState(),
                SessionContext.create(workspace));
    }

    private static ContextCompactor.ManageInput input(Fixture fx, int contextWindow,
                                                      ContextCompactor.TriggerKind trigger) {
        long est = Token.estimateTokens(0, fx.conv().getMessages(), 0);
        return new ContextCompactor.ManageInput(fx.conv(), fx.client(), DEFS, contextWindow,
                fx.replacement(), fx.recovery(), fx.tracking(), fx.session(), 0, 0, est, trigger);
    }

    @Test void autoTriggersSummaryWhenEstimateCrossesThreshold() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("摘要正文")));
        // cw=50000 → 阈值 17000 token；20 条 ×3500 字符 = 70000 字符 ≈ 20000 token 越过阈值。
        // 用多条消息构造，近期原文只会保留尾部一段，压缩后估算才能真正下降。
        for (int i = 0; i < 10; i++) {
            fx.conv().addUserMessage("u".repeat(3500));
            fx.conv().addAssistantMessage("a".repeat(3500));
        }
        ContextCompactor.ManageOutput out = ContextCompactor.manage(
                input(fx, 50000, ContextCompactor.TriggerKind.AUTO));

        assertEquals(1, fx.client().calls.get(), "应发起一次摘要请求");
        assertTrue(fx.client().requests.get(0).tools().isEmpty(), "摘要请求不携带工具");
        String first = fx.conv().getMessages().get(0).content();
        assertTrue(first.contains("## 历史会话摘要"));
        assertTrue(first.contains("摘要正文"));
        assertTrue(first.contains("## 最近读过的文件"));
        assertTrue(first.contains("## 当前可用工具"));
        assertTrue(first.contains("## 边界提示"));
        assertTrue(out.afterTokens() < out.beforeTokens(), "压缩后估算应下降");
    }

    @Test void autoSkipsSummaryBelowThreshold() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("不应出现")));
        fx.conv().addUserMessage("短消息");
        ContextCompactor.manage(input(fx, 200000, ContextCompactor.TriggerKind.AUTO));
        assertEquals(0, fx.client().calls.get(), "低于阈值不应触发摘要");
    }

    @Test void autoUsesLayer1OutputForThresholdDecision() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("不应出现")));
        fx.conv().addUserMessage("go");
        fx.conv().addAssistantWithToolCalls("", List.of(
                new com.mewcode.llm.ToolCall("big-1", "Bash", "{}")));
        fx.conv().addToolResults(List.of(new ToolResponse("big-1", "y".repeat(300000), false)));
        // 压缩前估算 ≈ 85715 ≥ 阈值 67000；layer1 落盘后估算跌到阈值下 → 不触发 layer2
        ContextCompactor.manage(input(fx, 100000, ContextCompactor.TriggerKind.AUTO));

        assertEquals(0, fx.client().calls.get(), "layer1 之后估算低于阈值时不应触发 layer2");
        assertTrue(Files.isRegularFile(Layer1.spillPath(fx.session(), "big-1")),
                "layer1 应已把大工具结果落盘");
        String replaced = fx.conv().getMessages().get(2).toolResults().get(0).content();
        assertTrue(replaced.contains("[content offloaded]"), "conversation 应写回 layer1 结果");
    }

    @Test void autoSkipsSummaryWhenBreakerTripped() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("不应出现")));
        fx.conv().addUserMessage("x".repeat(70000));
        fx.tracking().recordFailure();
        fx.tracking().recordFailure();
        fx.tracking().recordFailure();
        ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO));
        assertEquals(0, fx.client().calls.get(), "熔断后自动路径不应触发摘要");
    }

    @Test void autoFailuresAccumulateIntoBreakerAndStopAutoCompact() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.ioError("summary boom")));
        fx.conv().addUserMessage("x".repeat(70000));
        for (int i = 0; i < 3; i++) {
            assertThrows(CompactException.class,
                    () -> ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO)));
        }
        assertTrue(fx.tracking().tripped(), "连续 3 次自动摘要失败应熔断");
        int callsSoFar = fx.client().calls.get();
        ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO));
        assertEquals(callsSoFar, fx.client().calls.get(), "熔断后第 4 次不再发摘要请求");
    }

    @Test void ptlExhaustionCountsAsOneAutoFailure() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.ptl()));
        fx.conv().addUserMessage("x".repeat(70000));
        for (int i = 0; i < 3; i++) {
            assertThrows(CompactException.class,
                    () -> ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO)));
        }
        assertTrue(fx.tracking().tripped(), "PTL 重试用光同样按一次失败计入熔断");
    }

    @Test void autoSuccessClearsBreakerCounter() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> n <= 2
                ? FakeCompactClient.ioError("boom") : FakeCompactClient.summaryOk("成功摘要")));
        fx.conv().addUserMessage("x".repeat(70000));
        assertThrows(CompactException.class,
                () -> ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO)));
        assertThrows(CompactException.class,
                () -> ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO)));
        ContextCompactor.manage(input(fx, 50000, ContextCompactor.TriggerKind.AUTO));
        assertFalse(fx.tracking().tripped(), "成功后连续失败计数应清零");
        // 清零后再失败 2 次仍不熔断
        fx.conv().addUserMessage("y".repeat(70000));
        assertFalse(fx.tracking().tripped());
    }

    @Test void manualBypassesThresholdAndBreaker() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("手动摘要")));
        fx.conv().addUserMessage("远低于阈值的小对话");
        fx.tracking().recordFailure();
        fx.tracking().recordFailure();
        fx.tracking().recordFailure();
        assertTrue(fx.tracking().tripped());

        ContextCompactor.ManageOutput out = ContextCompactor.manage(
                input(fx, 200000, ContextCompactor.TriggerKind.MANUAL));
        assertEquals(1, fx.client().calls.get(), "手动路径应无条件执行摘要");
        assertTrue(fx.conv().getMessages().get(0).content().contains("手动摘要"));
        assertTrue(out.afterTokens() >= 0);
        assertTrue(fx.tracking().tripped(), "手动路径不触碰熔断计数");
    }

    @Test void emergencyRunsLayer1BeforeForceCompactAndBypassesBreaker() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("紧急摘要")));
        fx.conv().addUserMessage("go");
        fx.conv().addAssistantWithToolCalls("", List.of(
                new com.mewcode.llm.ToolCall("em-1", "Bash", "{}")));
        fx.conv().addToolResults(List.of(new ToolResponse("em-1", "z".repeat(60000), false)));
        fx.tracking().recordFailure();
        fx.tracking().recordFailure();
        fx.tracking().recordFailure();

        ContextCompactor.manage(input(fx, 200000, ContextCompactor.TriggerKind.EMERGENCY));

        assertTrue(Files.isRegularFile(Layer1.spillPath(fx.session(), "em-1")),
                "紧急路径应先强制跑一次 layer1 落盘");
        assertEquals(1, fx.client().calls.get(), "熔断状态不影响紧急压缩");
        assertTrue(fx.conv().getMessages().get(0).content().contains("紧急摘要"));
    }

    @Test void summaryRequestPromptEmbedsRecoverySnapshotOnlyFromEntrySnapshot() throws Exception {
        Fixture fx = fixture(new FakeCompactClient(n -> FakeCompactClient.summaryOk("摘要")));
        Path read = Files.writeString(workspace.resolve("seen.txt"), "文件内容");
        fx.recovery().recordFile(read.toString(), "文件内容");
        fx.conv().addUserMessage("小对话");
        ContextCompactor.manage(input(fx, 200000, ContextCompactor.TriggerKind.MANUAL));
        String first = fx.conv().getMessages().get(0).content();
        assertTrue(first.contains(read.toAbsolutePath().normalize().toString()),
                "恢复段应包含最近读过的文件");
    }
}
