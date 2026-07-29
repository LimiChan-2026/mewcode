package com.mewcode.conversation;

import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;

import java.util.List;
import java.util.Objects;

/** A protocol-independent conversation turn, including tool-use turns. */
public record Message(Role role, String content, List<ToolCall> toolCalls, List<ToolResponse> toolResults) {
    public enum Role { USER, ASSISTANT, TOOL }

    public Message {
        Objects.requireNonNull(role, "role");
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        toolResults = toolResults == null ? List.of() : List.copyOf(toolResults);
    }

    public static Message user(String text) {
        return new Message(Role.USER, text, List.of(), List.of());
    }

    public static Message assistant(String text) {
        return new Message(Role.ASSISTANT, text, List.of(), List.of());
    }
}

