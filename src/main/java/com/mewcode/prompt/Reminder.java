package com.mewcode.prompt;

/** Builds dynamic system reminders that deliberately stay out of persistent conversation history. */
public final class Reminder {
    public static final String EXECUTE_DIRECTIVE = "请按上面的计划开始执行。";
    public static final String PLAN_REMINDER_FULL = "你正处于 PLAN 模式。只能使用当前可用的只读工具进行调研；不得写入或编辑文件，也不得执行 shell 命令。请给出清晰的分步实施计划，然后停止并等待 /do 批准。";
    public static final String PLAN_REMINDER_CONCISE = "保持 PLAN 模式：只用当前可用的只读工具调研，给出计划后等待 /do。";

    private Reminder() { }

    public static String systemReminder(String body) {
        if (body == null || body.isBlank()) return "";
        return "<system-reminder>\n" + body.strip() + "\n</system-reminder>";
    }

    public static String plan(boolean full) {
        return systemReminder(full ? PLAN_REMINDER_FULL : PLAN_REMINDER_CONCISE);
    }
}
