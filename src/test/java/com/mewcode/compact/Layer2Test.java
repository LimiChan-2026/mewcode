package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.PromptTooLongException;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Layer2Test {

    private static Message user(String text) {
        return Message.user(text);
    }

    private static Message assistantWithCall(String callId, int contentChars) {
        return new Message(Message.Role.ASSISTANT, "a".repeat(contentChars),
                List.of(new ToolCall(callId, "Echo", "{}")), List.of());
    }

    private static Message toolResult(String callId, int contentChars) {
        return new Message(Message.Role.TOOL, "", List.of(),
                List.of(new ToolResponse(callId, "t".repeat(contentChars), false)));
    }

    // ── pickRecentTail ──

    @Test void recentTailRequiresBothTokenAndCountFloors() {
        // 每条 10000 字符：4 条即满足字符下界(35000)，但条数下界 5 要求继续
        List<Message> msgs = new ArrayList<>();
        for (int i = 0; i < 10; i++) msgs.add(user("m".repeat(10000)));
        List<Message> tail = Layer2.pickRecentTail(msgs);
        assertEquals(5, tail.size(), "字符下界先满足时仍需凑够条数下界");

        // 每条 1000 字符：5 条满足条数下界，但字符下界要求覆盖全部 10 条仍不足 → 全保留
        List<Message> small = new ArrayList<>();
        for (int i = 0; i < 10; i++) small.add(user("s".repeat(1000)));
        assertEquals(10, Layer2.pickRecentTail(small).size(),
                "条数下界先满足时仍需向前累积字符下界（不足则全保留）");
    }

    @Test void recentTailNeverStartsWithDanglingToolResult() {
        // 构造让截断点恰好落在 tool 消息上：尾部累计在 t2 处同时满足两个下界
        List<Message> msgs = List.of(
                user("u".repeat(200)),            // 0
                assistantWithCall("A", 10),       // 1
                toolResult("A", 12000),           // 2  ← 截断点会落在这
                assistantWithCall("B", 6000),     // 3
                toolResult("B", 6000),            // 4
                assistantWithCall("C", 6000),     // 5
                toolResult("C", 6000));           // 6
        List<Message> tail = Layer2.pickRecentTail(msgs);
        assertNotEquals(Message.Role.TOOL, tail.get(0).role(), "首条不可为落单的 tool_result");
        assertEquals(Message.Role.ASSISTANT, tail.get(0).role());
        assertTrue(!tail.get(0).toolCalls().isEmpty(), "应前推到带 tool_use 的 assistant");
        assertTrue(tail.size() >= 5);
    }

    @Test void recentTailOfEmptyListIsEmpty() {
        assertEquals(List.of(), Layer2.pickRecentTail(List.of()));
    }

    // ── joinAfterSummary ──

    @Test void joinInsertsAssistantBridgeWhenRecentStartsWithUser() {
        Message summary = user("## 历史会话摘要 ...");
        List<Message> joined = Layer2.joinAfterSummary(summary, List.of(user("旧的用户消息")));
        assertEquals(3, joined.size());
        assertEquals(Message.Role.USER, joined.get(0).role());
        assertEquals(Message.Role.ASSISTANT, joined.get(1).role(), "user/user 之间应插入 assistant 衔接");
        assertEquals(Message.Role.USER, joined.get(2).role());
    }

    @Test void joinSkipsLeadingToolsAndStillAvoidsConsecutiveUsers() {
        Message summary = user("## 历史会话摘要 ...");
        List<Message> recent = List.of(toolResult("X", 10), user("用户消息"));
        List<Message> joined = Layer2.joinAfterSummary(summary, recent);
        for (int i = 1; i < joined.size(); i++) {
            assertTrue(!(joined.get(i - 1).role() == Message.Role.USER
                            && joined.get(i).role() == Message.Role.USER),
                    "不允许出现 user/user 连续");
        }
        assertTrue(joined.stream().noneMatch(m -> m.role() == Message.Role.TOOL),
                "打头的落单 tool 应被丢弃");
    }

    // ── groupByUserTurn ──

    @Test void groupsSplitOnEachUserMessage() {
        List<List<Message>> groups = Layer2.groupByUserTurn(List.of(
                user("q1"), assistantWithCall("A", 5), toolResult("A", 5),
                user("q2"), assistantWithCall("B", 5)));
        assertEquals(2, groups.size());
        assertEquals(3, groups.get(0).size());
        assertEquals(2, groups.get(1).size());
    }

    @Test void leadingNonUserMessagesLandInFirstGroup() {
        List<List<Message>> groups = Layer2.groupByUserTurn(List.of(
                assistantWithCall("A", 5), toolResult("A", 5), user("q")));
        assertEquals(2, groups.size());
        assertEquals(2, groups.get(0).size());
    }

    // ── summarizeOnce 预检 ──

    @Test void summarizeOncePrechecksPromptSizeWithoutSendingRequest() {
        FakeCompactClient client = new FakeCompactClient(n -> FakeCompactClient.summaryOk("ok"));
        // contextWindow=50000 → 预检阈值 = 50000-20000-3000 = 27000 token ≈ 94500 字符
        List<Message> huge = List.of(user("h".repeat(120_000)));
        assertThrows(PromptTooLongException.class,
                () -> Layer2.summarizeOnce(client, huge, 50000));
        assertEquals(0, client.calls.get(), "预检拦截时不应发出真实请求");
    }

    @Test void summarizeOncePassesThroughTypedPtlFromProvider() {
        FakeCompactClient client = new FakeCompactClient(n -> FakeCompactClient.ptl());
        assertThrows(PromptTooLongException.class,
                () -> Layer2.summarizeOnce(client, List.of(user("hi")), 200000));
        assertEquals(1, client.calls.get());
    }

    @Test void summarizeOnceExtractsSummaryAndSendsNoTools() throws Exception {
        FakeCompactClient client = new FakeCompactClient(n -> FakeCompactClient.summaryOk("正文"));
        String summary = Layer2.summarizeOnce(client, List.of(user("hi")), 200000);
        assertEquals("正文", summary);
        assertTrue(client.requests.get(0).tools().isEmpty(), "摘要请求不允许携带工具定义");
    }

    // ── ptlRetry ──

    private static List<Message> conversationWithGroups(int groups) {
        List<Message> msgs = new ArrayList<>();
        for (int i = 0; i < groups; i++) {
            msgs.add(user("question-" + i));
            msgs.add(assistantWithCall("c" + i, 5));
            msgs.add(toolResult("c" + i, 5));
        }
        return msgs;
    }

    private static int groupsInRequest(com.mewcode.llm.Request request) {
        String body = request.messages().get(0).content();
        int count = 0;
        for (String line : body.split("\n")) {
            if (line.startsWith("user: question-")) count++;
        }
        return count;
    }

    @Test void ptlRetryDropsExactlyOneOldestGroupPerDirectRetry() throws Exception {
        FakeCompactClient client = new FakeCompactClient(n -> n <= 2
                ? FakeCompactClient.ptl() : FakeCompactClient.summaryOk("summary"));
        List<Message> msgs = conversationWithGroups(6);
        String result = Layer2.ptlRetry(client, msgs, 200000,
                new PromptTooLongException("initial"));
        assertEquals("summary", result);
        assertEquals(List.of(5, 4, 3),
                client.requests.stream().map(Layer2Test::groupsInRequest).toList(),
                "前 3 次直接重试每次丢最旧 1 组");
        // 最旧的组先被丢弃
        assertTrue(client.requests.get(0).messages().get(0).content().contains("question-5"));
        assertTrue(!client.requests.get(0).messages().get(0).content().contains("question-0\n"));
    }

    @Test void ptlRetryFallsBackToPercentageDropsAfterDirectRetries() throws Exception {
        FakeCompactClient client = new FakeCompactClient(n -> n <= 4
                ? FakeCompactClient.ptl() : FakeCompactClient.summaryOk("summary"));
        List<Message> msgs = conversationWithGroups(10);
        String result = Layer2.ptlRetry(client, msgs, 200000,
                new PromptTooLongException("initial"));
        assertEquals("summary", result);
        // 3 次直接重试：9、8、7 组；之后按比例：ceil(7*0.2)=2 → 5 组，ceil(5*0.2)=1 → 4 组成功
        assertEquals(List.of(9, 8, 7, 5, 4),
                client.requests.stream().map(Layer2Test::groupsInRequest).toList());
    }

    @Test void ptlRetryExhaustionThrowsWithoutSendingEmptyRequest() {
        FakeCompactClient client = new FakeCompactClient(n -> FakeCompactClient.ptl());
        List<Message> msgs = conversationWithGroups(5);
        assertThrows(CompactException.class,
                () -> Layer2.ptlRetry(client, msgs, 200000, new PromptTooLongException("initial")));
        for (var request : client.requests) {
            assertTrue(groupsInRequest(request) >= 1, "不允许发送空消息组的摘要请求");
        }
    }

    @Test void ptlRetryRethrowsNonPtlErrorsImmediately() {
        FakeCompactClient client = new FakeCompactClient(n -> n == 1
                ? FakeCompactClient.ptl() : FakeCompactClient.ioError("boom"));
        List<Message> msgs = conversationWithGroups(6);
        assertThrows(IOException.class,
                () -> Layer2.ptlRetry(client, msgs, 200000, new PromptTooLongException("initial")));
        assertEquals(2, client.calls.get(), "非 PTL 错误应立即上抛，不再继续丢组重试");
    }
}
