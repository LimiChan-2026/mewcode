package com.mewcode.tool;

import java.time.Duration;
import java.util.Map;

public interface Tool {
    String name();
    String description();
    Map<String, Object> schema();
    /** True for tools that cannot mutate external state and may run concurrently. */
    boolean readOnly();
    /** Maximum time the Agent waits for this tool before cancelling its execution. */
    default Duration timeout() { return ToolRegistry.DEFAULT_TIMEOUT; }
    /** System tools are always visible and bypass permission-mode filtering. */
    default boolean isSystem() { return false; }
    ToolResult execute(Map<String, Object> arguments);
}
