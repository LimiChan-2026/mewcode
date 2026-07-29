package com.mewcode.prompt;

import java.util.List;

public final class SkillsBlock {
    private SkillsBlock() { }
    public record CatalogItem(String name, String description) { }
    public record ActiveItem(String name, String body) { }
    public static String renderCatalog(List<CatalogItem> items) {
        if (items == null || items.isEmpty()) return "";
        String lines = items.stream().map(i -> "- " + i.name() + ": " + i.description()).collect(java.util.stream.Collectors.joining("\n"));
        return "## Available Skills\n\n" + lines + "\n\nCall the LoadSkill tool with {\"name\": \"<skill_name>\"} to activate a skill's full SOP and specialized tools before executing it.";
    }
    public static String renderActive(List<ActiveItem> entries) {
        if (entries == null || entries.isEmpty()) return "";
        return "## Active Skills\n\n" + entries.stream().map(e -> "### Skill: " + e.name() + "\n\n" + e.body()).collect(java.util.stream.Collectors.joining("\n\n"));
    }
}
