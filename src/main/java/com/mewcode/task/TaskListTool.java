package com.mewcode.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;

import java.util.LinkedHashMap;
import java.util.Map;

public final class TaskListTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Manager manager;

    public TaskListTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "TaskList"; }
    @Override public String description() {
        return "立即列出后台子 Agent 任务快照。不要循环调用来等待完成；等待并获取结果请调用 TaskGet。";
    }
    @Override public Map<String, Object> schema() {
        return Map.of("type", "object", "properties", Map.of(), "additionalProperties", false);
    }
    @Override public boolean readOnly() { return true; }
    @Override public boolean isSystem() { return true; }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        try {
            var rows = manager.list().stream().map(task -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", task.id());
                row.put("name", task.name());
                row.put("status", task.status().name().toLowerCase());
                row.put("tool_count", task.toolCount());
                row.put("last_activity", task.lastActivity());
                return row;
            }).toList();
            return ToolResult.ok(JSON.writeValueAsString(rows));
        } catch (Exception error) {
            return ToolResult.error(error.getMessage());
        }
    }
}
