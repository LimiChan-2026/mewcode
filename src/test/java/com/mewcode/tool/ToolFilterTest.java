package com.mewcode.tool;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolFilterTest {
    private static final List<String> ALL = List.of(
            "ReadFile", "WriteFile", "EditFile", "Bash", "Grep",
            "Agent", "TaskList", "SendMessage", "mcp__search");

    @Test
    void constantsContainRequiredGuards() {
        assertEquals(List.of("Agent"), ToolFilter.ALL_AGENT_DISALLOWED_TOOLS);
        assertTrue(ToolFilter.ASYNC_AGENT_ALLOWED_TOOLS.contains("ReadFile"));
    }

    @Test
    void definitionAgentLosesAgentTool() {
        assertEquals(List.of("ReadFile", "WriteFile", "EditFile", "Bash", "Grep",
                        "TaskList", "SendMessage", "mcp__search"),
                filter(false, false, List.of(), List.of()));
    }

    @Test
    void forkKeepsAgentButBackgroundRemovesMetaTools() {
        List<String> filtered = filter(true, true, List.of(), List.of());
        assertTrue(filtered.contains("ReadFile"));
        assertTrue(filtered.contains("mcp__search"));
        assertTrue(filtered.contains("Agent"));
        assertFalse(filtered.contains("TaskList"));
        assertFalse(filtered.contains("SendMessage"));
    }

    @Test
    void allowlistAndDenylistCompose() {
        assertEquals(List.of("ReadFile"), filter(false, false,
                List.of("ReadFile", "Bash"), List.of("Bash")));
    }

    @Test
    void recognizesMcpAndSkillTools() {
        assertTrue(ToolFilter.isMcpOrSkill("mcp__server__call"));
        assertTrue(ToolFilter.isMcpOrSkill("skill__review"));
        assertFalse(ToolFilter.isMcpOrSkill("Bash"));
    }

    @Test
    void preservesDynamicallyRegisteredSkillToolsInBackground() {
        List<String> filtered = ToolFilter.applyAgentToolFilter(new ToolFilter.FilterParams(
                List.of("ReadFile", "custom-review-tool"), 1, true, false,
                List.of(), List.of(), List.of("custom-review-tool")));
        assertEquals(List.of("ReadFile", "custom-review-tool"), filtered);
    }

    @Test
    void teammateGetsOnlyNamespacedCollaborationTools() {
        List<String> teamTools = ToolFilter.TEAMMATE_EXTRA_TOOLS;
        List<String> filtered = ToolFilter.applyAgentToolFilter(new ToolFilter.FilterParams(
                List.of("ReadFile", "TaskGet", "SendMessage",
                        "TeamTaskCreate", "TeamTaskGet", "TeamTaskList",
                        "TeamTaskUpdate", "TeamSendMessage"),
                1, true, false, List.of("ReadFile"), List.of(), List.of(), true));
        assertEquals(List.of("ReadFile",
                "TeamTaskCreate", "TeamTaskGet", "TeamTaskList",
                "TeamTaskUpdate", "TeamSendMessage"), filtered);
        assertEquals(5, teamTools.size());
        assertFalse(filtered.contains("TaskGet"));
        assertFalse(filtered.contains("SendMessage"));

        List<String> nonTeammate = ToolFilter.applyAgentToolFilter(
                new ToolFilter.FilterParams(
                        List.of("ReadFile", "TeamTaskCreate", "TeamSendMessage"),
                        1, true, false, List.of("ReadFile"), List.of(),
                        List.of(), false));
        assertEquals(List.of("ReadFile"), nonTeammate);
    }

    private static List<String> filter(boolean background, boolean fork,
                                       List<String> allowed, List<String> denied) {
        return ToolFilter.applyAgentToolFilter(new ToolFilter.FilterParams(
                ALL, SourceOrdinal.BUILTIN, background, fork, allowed, denied));
    }

    private static final class SourceOrdinal {
        private static final int BUILTIN = 1;
    }
}
