package com.mewcode.subagent;

import com.mewcode.permission.Mode;

import java.util.List;
import java.util.Objects;

/**
 * A complete Markdown-backed sub-agent role definition (ch13 spec F4).
 *
 * @param name role name
 * @param description short description exposed by the Agent tool
 * @param tools optional tool allowlist
 * @param disallowedTools tool denylist
 * @param model model override or {@code inherit}
 * @param maxTurns maximum ReAct iterations, or zero for the global default
 * @param permissionMode permission fallback mode
 * @param dontAsk whether unresolved Ask decisions should be allowed
 * @param background whether this role always runs in the background
 * @param isolation optional execution isolation strategy
 * @param systemPrompt Markdown body used as the system prompt
 * @param filePath source path used for diagnostics
 * @param source definition source and precedence
 */
public record Definition(
        String name,
        String description,
        List<String> tools,
        List<String> disallowedTools,
        String model,
        int maxTurns,
        Mode permissionMode,
        boolean dontAsk,
        boolean background,
        String isolation,
        String systemPrompt,
        String filePath,
        Source source) {

    public Definition {
        name = Objects.requireNonNull(name, "name");
        description = Objects.requireNonNull(description, "description");
        tools = tools == null ? List.of() : List.copyOf(tools);
        disallowedTools = disallowedTools == null ? List.of() : List.copyOf(disallowedTools);
        model = model == null || model.isBlank() ? "inherit" : model;
        permissionMode = permissionMode == null ? Mode.DEFAULT : permissionMode;
        isolation = "worktree".equals(isolation) ? "worktree" : "";
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        filePath = filePath == null ? "" : filePath;
        source = source == null ? Source.BUILTIN : source;
    }

    public boolean isFork() {
        return "__fork__".equals(name);
    }
}
