package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;
import com.mewcode.llm.Usage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenTest {
    @Test void estimateIsZeroForEmptyConversationWithoutAnchor() {
        assertEquals(0, Token.estimateTokens(0, List.of(), 0));
    }

    @Test void estimateAddsOnlyMessagesAfterTheAnchorPoint() {
        Message first = Message.user("x".repeat(700));
        Message second = Message.user("y".repeat(350));
        long estimated = Token.estimateTokens(1000, List.of(first, second), 1);
        assertEquals(1000 + (long) Math.ceil(350 / 3.5), estimated,
                "只应统计锚点之后新增消息的字符增量");
    }

    @Test void estimateCountsToolCallsAndToolResults() {
        Message assistant = new Message(Message.Role.ASSISTANT, "",
                List.of(new ToolCall("id-1", "ReadFile", "{\"path\":\"abc\"}")), List.of());
        Message tool = new Message(Message.Role.TOOL, "", List.of(),
                List.of(new ToolResponse("id-1", "z".repeat(35), false)));
        int chars = Token.messageChars(List.of(assistant, tool));
        assertEquals("{\"path\":\"abc\"}".length() + 35, chars);
    }

    @Test void estimateDoesNotOverflowWithHugeAnchor() {
        Message big = Message.user("m".repeat(100_000));
        long estimated = Token.estimateTokens(2_000_000_000L, List.of(big), 0);
        assertTrue(estimated > 2_000_000_000L);
        assertEquals(2_000_000_000L + (long) Math.ceil(100_000 / 3.5), estimated);
    }

    @Test void usageAnchorSumsAllFourFields() {
        assertEquals(12 + 3 + 7 + 9, Token.usageAnchor(new Usage(12, 3, 7, 9)));
    }
}
