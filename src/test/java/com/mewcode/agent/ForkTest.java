package com.mewcode.agent;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForkTest {
    @Test
    void emptyParentCreatesBoilerplateUserMessage() {
        List<Message> result = Fork.buildForkedMessages(List.of(), "inspect code");
        assertEquals(1, result.size());
        assertEquals(Message.Role.USER, result.getFirst().role());
        assertTrue(result.getFirst().content().startsWith(Fork.FORK_BOILERPLATE_TAG));
        assertTrue(result.getFirst().content().endsWith("inspect code"));
    }

    @Test
    void completedToolCallsArePreservedWithoutPlaceholders() {
        ToolCall call = new ToolCall("call-1", "ReadFile", "{}");
        List<Message> parent = List.of(
                Message.user("read"),
                new Message(Message.Role.ASSISTANT, "", List.of(call), List.of()),
                new Message(Message.Role.TOOL, "", List.of(),
                        List.of(new ToolResponse("call-1", "ok", false))));
        List<Message> result = Fork.buildForkedMessages(parent, "continue");
        assertEquals(parent.size() + 1, result.size());
        assertEquals(Message.Role.USER, result.getLast().role());
    }

    @Test
    void danglingToolCallsReceivePlaceholderResults() {
        List<Message> parent = List.of(
                Message.user("work"),
                new Message(Message.Role.ASSISTANT, "", List.of(
                        new ToolCall("one", "ReadFile", "{}"),
                        new ToolCall("two", "Grep", "{}")), List.of()));
        List<Message> result = Fork.buildForkedMessages(parent, "continue");
        Message placeholder = result.get(result.size() - 2);
        assertEquals(Message.Role.TOOL, placeholder.role());
        assertEquals(List.of("one", "two"),
                placeholder.toolResults().stream().map(ToolResponse::toolCallId).toList());
        assertTrue(placeholder.toolResults().stream().allMatch(ToolResponse::isError));
    }

    @Test
    void recognizesForkMarker() {
        List<Message> forked = Fork.buildForkedMessages(List.of(Message.user("hello")), "task");
        assertTrue(Fork.isForkContext(forked));
        assertFalse(Fork.isForkContext(List.of(Message.user("ordinary"))));
    }
}
