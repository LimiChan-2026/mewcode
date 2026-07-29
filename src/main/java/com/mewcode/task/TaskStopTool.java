package com.mewcode.task;

import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;

import java.util.List;
import java.util.Map;

public final class TaskStopTool implements Tool {
    private final Manager manager;

    public TaskStopTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "TaskStop"; }
    @Override public String description() { return "请求取消指定后台子 Agent 任务。"; }
    @Override public Map<String, Object> schema() {
        return Map.of("type", "object",
                "properties", Map.of("task_id", Map.of("type", "string")),
                "required", List.of("task_id"), "additionalProperties", false);
    }
    @Override public boolean readOnly() { return false; }
    @Override public boolean isSystem() { return true; }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        String id = arguments.get("task_id") == null ? "" : String.valueOf(arguments.get("task_id")).trim();
        if (id.isBlank()) return ToolResult.error("task_id is required");
        return manager.stop(id)
                ? ToolResult.ok("{\"status\":\"cancellation_requested\"}")
                : ToolResult.error("未知 task_id: " + id);
    }
}
