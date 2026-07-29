package com.mewcode.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SendMessageTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Manager manager;

    public SendMessageTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "SendMessage"; }
    @Override public String description() { return "给已完成且仍在内存中的具名后台 Agent 续派任务。"; }
    @Override public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("name", Map.of("type", "string"));
        properties.put("message", Map.of("type", "string"));
        return Map.of("type", "object", "properties", properties,
                "required", List.of("name", "message"), "additionalProperties", false);
    }
    @Override public boolean readOnly() { return false; }
    @Override public boolean isSystem() { return true; }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        String name = string(arguments.get("name"));
        String message = string(arguments.get("message"));
        if (name.isBlank() || message.isBlank()) return ToolResult.error("name and message are required");
        try {
            String id = manager.sendMessage(name, message);
            return ToolResult.ok(JSON.writeValueAsString(
                    Map.of("task_id", id, "status", "resumed")));
        } catch (TaskNotFoundException | TaskBusyException error) {
            return ToolResult.error(error.getMessage());
        } catch (Exception error) {
            return ToolResult.error(error.getMessage());
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
