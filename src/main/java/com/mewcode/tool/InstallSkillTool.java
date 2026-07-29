package com.mewcode.tool;

import com.mewcode.skills.Catalog;
import com.mewcode.skills.Install;
import java.nio.file.Path;
import java.util.Map;

public final class InstallSkillTool implements Tool {
    private final Catalog catalog; private final Path workDir;
    public InstallSkillTool(Catalog catalog, Path workDir) { this.catalog = catalog; this.workDir = workDir; }
    @Override public String name() { return "InstallSkill"; }
    @Override public String description() { return "Download and install a Skill zip from an HTTP(S) URL."; }
    @Override public boolean readOnly() { return false; }
    @Override public Map<String, Object> schema() { return ToolSupport.schema(Map.of("source", ToolSupport.stringProperty("URL of a Skill zip")), "source"); }
    @Override public ToolResult execute(Map<String, Object> args) {
        String source = String.valueOf(args.getOrDefault("source", ""));
        try { String name = Install.installFromUrl(source, catalog, workDir); return ToolResult.ok("Skill " + name + " installed to ~/.mewcode/skills/" + name + "."); }
        catch (Exception e) { return ToolResult.error(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
    }
}
