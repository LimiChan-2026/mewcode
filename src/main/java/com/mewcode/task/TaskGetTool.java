package com.mewcode.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TaskGetTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration WAIT_TIMEOUT = Duration.ofMinutes(5);
    private final Manager manager;

    public TaskGetTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "TaskGet"; }
    @Override public String description() {
        return "按 task_id 获取后台任务的完整状态与结果。默认等待任务结束，"
                + "不要配合 Bash 或 TaskList 循环轮询；只需即时快照时传 wait_for_completion=false。";
    }
    @Override public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("task_id", Map.of(
                "type", "string", "description", "TaskList 返回的任务 ID"));
        properties.put("wait_for_completion", Map.of(
                "type", "boolean",
                "description", "是否等待任务进入 completed/failed/cancelled，默认 true",
                "default", true));
        return Map.of("type", "object",
                "properties", properties,
                "required", List.of("task_id"), "additionalProperties", false);
    }
    @Override public boolean readOnly() { return true; }
    @Override public boolean isSystem() { return true; }
    @Override public Duration timeout() { return WAIT_TIMEOUT.plusSeconds(5); }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        String id = string(arguments.get("task_id"));
        if (id.isBlank()) return ToolResult.error("task_id is required");
        BackgroundTask task = manager.get(id).orElse(null);
        if (task == null) return ToolResult.error("未知 task_id: " + id);
        try {
            boolean waitForCompletion = arguments.get("wait_for_completion") == null
                    || bool(arguments.get("wait_for_completion"));
            boolean waitTimedOut = waitForCompletion
                    && task.status() == Status.RUNNING
                    && !task.awaitTerminal(WAIT_TIMEOUT);

            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", task.id());
            value.put("name", task.name());
            value.put("status", task.status().name().toLowerCase());
            value.put("task", task.task());
            value.put("result", task.result());
            value.put("error", task.error() == null ? "" : String.valueOf(task.error().getMessage()));
            value.put("start_time", task.startTime().toString());
            value.put("end_time", task.endTime() == null ? "" : task.endTime().toString());
            value.put("tool_count", task.toolCount());
            value.put("last_activity", task.lastActivity());
            value.put("usage", task.usage());
            if (waitTimedOut) value.put("wait_timed_out", true);
            return ToolResult.ok(JSON.writeValueAsString(value));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return ToolResult.error("TaskGet 等待被取消");
        } catch (Exception error) {
            return ToolResult.error(error.getMessage());
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static boolean bool(Object value) {
        return value instanceof Boolean booleanValue
                ? booleanValue : Boolean.parseBoolean(String.valueOf(value));
    }
}
