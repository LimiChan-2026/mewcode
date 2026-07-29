package com.mewcode.llm;

import com.mewcode.conversation.Message;

import java.util.List;

/** Complete provider-neutral request; reminders are dynamic and are not persisted in conversation. */
public record Request(List<Message> messages, List<ToolDefinition> tools, System system, String reminder) {
    public Request {
        messages = messages == null ? List.of() : List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
        system = system == null ? new System("", "") : system;
        reminder = reminder == null ? "" : reminder;
    }
}
