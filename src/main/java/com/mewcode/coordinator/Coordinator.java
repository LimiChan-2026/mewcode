package com.mewcode.coordinator;

import com.mewcode.config.AppConfig;
import java.util.List;
import java.util.Locale;

/** Coordinator Mode's immutable double lock and Lead prompt discipline. */
public final class Coordinator {
    private Coordinator() { }
    public static final List<String> ALLOWED_TOOLS = List.of("Agent", "TeamCreate", "TeamDelete",
            "TaskGet", "TaskList", "TaskStop", "SendMessage",
            "TeamTaskCreate", "TeamTaskGet", "TeamTaskList", "TeamTaskUpdate", "TeamSendMessage",
            "ReadFile", "Glob", "Grep", "Bash", "read_file", "glob", "grep", "bash");
    public static boolean isEnabled(AppConfig config) { return config != null && config.features().coordinatorMode() && envTruthy(System.getenv("MEWCODE_COORDINATOR_MODE")); }
    public static List<String> allowedTools() { return ALLOWED_TOOLS; }
    public static String systemPromptSuffix() { return """

            你处于 Coordinator 模式。按 Research、Synthesis、Implementation、Verification 四阶段协调团队。
            派出 Agent 或 SendMessage 后立刻停手等待汇报：不要自行 read_file、glob、grep、bash，也不要用 sleep 或 TaskList 轮询。
            只在首次定位、读取队员产出、或最终验证与收敛时使用读类工具。
            """; }
    static boolean envTruthy(String value) { if(value==null)return false; return switch(value.trim().toLowerCase(Locale.ROOT)){case "1","true","yes"->true;default->false;}; }
}
