package com.mewcode.hook;

import java.util.Locale;
import java.util.Optional;

/** Supported lifecycle events. */
public enum Event {
    SESSION_START, SESSION_END, SESSION_RESUME, USER_PROMPT_SUBMIT, STOP, PRE_USER_MESSAGE,
    PRE_TOOL_USE, POST_TOOL_USE, PRE_COMPACT, POST_COMPACT, NOTIFICATION;

    public boolean isBlocking() { return this == PRE_TOOL_USE || this == USER_PROMPT_SUBMIT; }

    public String wireName() {
        return switch (this) {
            case SESSION_START -> "SessionStart"; case SESSION_END -> "SessionEnd";
            case SESSION_RESUME -> "SessionResume"; case USER_PROMPT_SUBMIT -> "UserPromptSubmit";
            case STOP -> "Stop"; case PRE_USER_MESSAGE -> "PreUserMessage";
            case PRE_TOOL_USE -> "PreToolUse"; case POST_TOOL_USE -> "PostToolUse";
            case PRE_COMPACT -> "PreCompact"; case POST_COMPACT -> "PostCompact";
            case NOTIFICATION -> "Notification";
        };
    }

    public static Optional<Event> parse(String text) {
        if (text == null) return Optional.empty();
        String normalized = text.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return java.util.Arrays.stream(values()).filter(event -> event.name().replace("_", "").equals(normalized)).findFirst();
    }
}
