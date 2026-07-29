package com.mewcode.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.security.SecretRedactor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ToolRegistry {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final List<String> order = new ArrayList<>();
    private final Map<String, Tool> tools = new LinkedHashMap<>();
    private final java.util.Set<String> skillTools = new java.util.LinkedHashSet<>();

    public void register(Tool tool) {
        if (tools.containsKey(tool.name())) throw new IllegalArgumentException("工具已注册: " + tool.name());
        order.add(tool.name());
        tools.put(tool.name(), tool);
    }

    public Optional<Tool> get(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    public int count() { return tools.size(); }

    public List<ToolDefinition> definitions() {
        return order.stream().map(tools::get)
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema()))
                .toList();
    }

    public List<ToolDefinition> readOnlyDefinitions() {
        return order.stream().map(tools::get).filter(tool -> tool.readOnly() || tool.isSystem())
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema()))
                .toList();
    }

    public List<ToolDefinition> definitionsFiltered(List<String> allowed) {
        java.util.Set<String> names = allowed == null ? java.util.Set.of() : new java.util.HashSet<>(allowed);
        return order.stream().map(tools::get).filter(tool -> tool.isSystem() || names.contains(tool.name()))
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema())).toList();
    }

    /** Exact filtering used for child Agents, including system tools in the allowlist decision. */
    public List<ToolDefinition> definitionsExact(List<String> allowed) {
        java.util.Set<String> names = allowed == null ? java.util.Set.of() : new java.util.HashSet<>(allowed);
        return order.stream().filter(names::contains).map(tools::get)
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema())).toList();
    }

    public List<String> names() {
        return List.copyOf(order);
    }

    public List<String> skillToolNames() {
        return List.copyOf(skillTools);
    }

    /** Dynamic Skill tools may replace a previous definition with the same name. */
    public void registerSkillTool(Tool tool) {
        if (tools.containsKey(tool.name()) && !skillTools.contains(tool.name())) {
            throw new IllegalArgumentException(
                    "Skill 工具名与已注册工具冲突: " + tool.name());
        }
        if (!tools.containsKey(tool.name())) order.add(tool.name());
        tools.put(tool.name(), tool);
        skillTools.add(tool.name());
    }

    public boolean isReadOnly(String name) {
        Tool tool = tools.get(name);
        return tool != null && tool.readOnly();
    }

    public Duration timeout(String name) {
        Tool tool = tools.get(name);
        return tool == null ? DEFAULT_TIMEOUT : tool.timeout();
    }

    public ToolResult execute(String name, String rawArguments) {
        return execute(name, rawArguments, ToolContext.root());
    }

    public ToolResult execute(String name, String rawArguments, ToolContext context) {
        Tool tool = tools.get(name);
        if (tool == null) return ToolResult.error("未知工具: " + name);
        try {
            String json = rawArguments == null || rawArguments.isBlank() ? "{}" : rawArguments;
            Map<String, Object> arguments = JSON.readValue(json, new TypeReference<>() { });
            ToolResult result = ToolContext.callWith(context, () -> tool.execute(arguments));
            return new ToolResult(SecretRedactor.redact(result.content()), result.isError());
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return ToolResult.error("工具 " + name + " 执行失败: " + message);
        }
    }

    public static ToolRegistry createDefault() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new ReadFileTool());
        registry.register(new WriteFileTool());
        registry.register(new EditFileTool());
        registry.register(new BashTool());
        registry.register(new GlobTool());
        registry.register(new GrepTool());
        return registry;
    }
}
