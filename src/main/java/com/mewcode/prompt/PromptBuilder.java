package com.mewcode.prompt;

/** @deprecated Use {@link Prompt} and {@link Reminder}. */
@Deprecated
public final class PromptBuilder {
    @Deprecated public static final String PLAN_MODE_REMINDER = Reminder.PLAN_REMINDER_FULL;
    @Deprecated public static final String EXECUTE_DIRECTIVE = Reminder.EXECUTE_DIRECTIVE;
    private PromptBuilder() {}

    public static String buildSystemPrompt() {
        return Prompt.buildSystemPrompt();
    }
}
