package com.mewcode.tool;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Applies the layered ch13 tool restrictions when a child Agent is constructed. */
public final class ToolFilter {
    public static final List<String> ALL_AGENT_DISALLOWED_TOOLS = List.of("Agent");
    public static final List<String> TEAMMATE_EXTRA_TOOLS = List.of(
            "TeamTaskCreate", "TeamTaskGet", "TeamTaskList", "TeamTaskUpdate", "TeamSendMessage");
    public static final List<String> CUSTOM_AGENT_DISALLOWED_TOOLS = List.of();
    public static final List<String> ASYNC_AGENT_ALLOWED_TOOLS = List.of(
            "ReadFile", "WriteFile", "EditFile", "Glob", "Grep", "Bash",
            "LoadSkill", "InstallSkill",
            "read_file", "write_file", "edit_file", "glob", "grep", "bash",
            "load_skill", "install_skill");

    private ToolFilter() { }

    public static List<String> applyAgentToolFilter(FilterParams parameters) {
        List<String> result = new ArrayList<>(parameters.all());
        if (!parameters.fork()) result.removeAll(ALL_AGENT_DISALLOWED_TOOLS);
        if (parameters.source() >= 2) result.removeAll(CUSTOM_AGENT_DISALLOWED_TOOLS);
        if (parameters.background()) {
            Set<String> base = new HashSet<>(ASYNC_AGENT_ALLOWED_TOOLS);
            result.removeIf(name -> !base.contains(name) && !(parameters.teammate() && TEAMMATE_EXTRA_TOOLS.contains(name)) && !isMcpOrSkill(name)
                    && !parameters.dynamicAllowed().contains(name)
                    && !(parameters.fork() && "Agent".equals(name)));
        }
        result.removeAll(parameters.disallowed());
        if (!parameters.allowed().isEmpty()) {
            Set<String> allowed = new HashSet<>(parameters.allowed());
            result.removeIf(name -> !allowed.contains(name)
                    && !(parameters.teammate() && TEAMMATE_EXTRA_TOOLS.contains(name)));
        }
        return List.copyOf(result);
    }

    public static boolean isMcpOrSkill(String name) {
        if (name == null) return false;
        return name.startsWith("mcp__") || name.startsWith("skill__");
    }

    public record FilterParams(
            List<String> all,
            int source,
            boolean background,
            boolean fork,
            List<String> allowed,
            List<String> disallowed,
            List<String> dynamicAllowed,
            boolean teammate) {
        public FilterParams(List<String> all, int source, boolean background, boolean fork,
                            List<String> allowed, List<String> disallowed) {
            this(all, source, background, fork, allowed, disallowed, List.of(), false);
        }

        public FilterParams(List<String> all, int source, boolean background, boolean fork,
                            List<String> allowed, List<String> disallowed, List<String> dynamicAllowed) {
            this(all, source, background, fork, allowed, disallowed, dynamicAllowed, false);
        }

        public FilterParams {
            all = all == null ? List.of() : List.copyOf(all);
            allowed = allowed == null ? List.of() : List.copyOf(allowed);
            disallowed = disallowed == null ? List.of() : List.copyOf(disallowed);
            dynamicAllowed = dynamicAllowed == null ? List.of() : List.copyOf(dynamicAllowed);
        }
    }
}
