package com.mewcode.tool;

import com.mewcode.skills.ActiveSkills;
import com.mewcode.skills.Catalog;
import com.mewcode.skills.Skill;
import java.util.Map;

public final class LoadSkillTool implements Tool {
    private final Catalog catalog; private final ActiveSkills active; private final ToolRegistry registry;
    public LoadSkillTool(Catalog catalog, ActiveSkills active, ToolRegistry registry) { this.catalog = catalog; this.active = active; this.registry = registry; }
    @Override public String name() { return "LoadSkill"; }
    @Override public String description() { return "Activate a Skill SOP and its specialized tools by name."; }
    @Override public boolean readOnly() { return true; }
    @Override public boolean isSystem() { return true; }
    @Override public Map<String, Object> schema() { return ToolSupport.schema(Map.of("name", ToolSupport.stringProperty("Skill name to activate")), "name"); }
    @Override public ToolResult execute(Map<String, Object> args) {
        String name = String.valueOf(args.getOrDefault("name", ""));
        Skill skill = catalog.get(name).orElse(null);
        if (skill == null) return ToolResult.error("unknown skill: " + name);
        try { skill.setPromptBody(com.mewcode.skills.SkillParser.parseSkillDir(skill.sourceDir(), skill.source()).promptBody()); }
        catch (Exception e) { System.err.println("skill " + name + " reread failed, using cached body: " + e.getMessage()); }
        active.activate(skill.meta().name(), skill.promptBody());
        skill.toolSpecs().forEach(spec -> registry.registerSkillTool(new SkillTool(spec.name(), spec.description(), spec.inputSchemaJson(), spec.command(), spec.baseDir())));
        return ToolResult.ok("Skill " + name + " activated. SOP pinned to env context. " + skill.toolSpecs().size() + " specialized tools registered.");
    }
}
