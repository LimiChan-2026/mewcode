package com.mewcode.task;

/** Progress already observed before an inline Agent is adopted as a background task. */
public record PartialState(String lastAssistantText, int toolCount, String lastActivity, Usage usage) {
    public PartialState {
        lastAssistantText = lastAssistantText == null ? "" : lastAssistantText;
        lastActivity = lastActivity == null ? "" : lastActivity;
        usage = usage == null ? Usage.ZERO : usage;
    }
}
