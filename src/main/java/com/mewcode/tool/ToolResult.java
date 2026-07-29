package com.mewcode.tool;

/** Tools always return a value; operational failures are structured results, not exceptions. */
public record ToolResult(String content, boolean isError) {
    public static ToolResult ok(String content) { return new ToolResult(content, false); }
    public static ToolResult error(String content) { return new ToolResult(content, true); }
}

