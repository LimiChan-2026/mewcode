package com.mewcode.tui;

public record ChatMessage(Role role, String content, long elapsedMillis) {
    public enum Role { USER, ASSISTANT, TOOL, TOOL_ERROR, NOTICE, ERROR }
}
