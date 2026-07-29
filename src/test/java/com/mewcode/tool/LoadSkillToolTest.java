package com.mewcode.tool;

import com.mewcode.skills.ActiveSkills;
import com.mewcode.skills.Catalog;
import com.mewcode.skills.Skill;
import com.mewcode.skills.SkillMeta;
import com.mewcode.skills.SkillSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LoadSkillToolTest {
    @TempDir Path temp;
    @Test void activatesKnownSkillAndKeepsSystemToolVisible() throws Exception {
        Files.writeString(temp.resolve("SKILL.md"), "---\nname: demo\ndescription: Demo\n---\nLatest SOP");
        Catalog catalog = new Catalog();
        catalog.register(new Skill(new SkillMeta("demo", "Demo", List.of(), "inline", "none", ""), "Old", temp, SkillSource.PROJECT, List.of()));
        ActiveSkills active = new ActiveSkills(); ToolRegistry registry = ToolRegistry.createDefault();
        LoadSkillTool tool = new LoadSkillTool(catalog, active, registry); registry.register(tool);
        assertFalse(tool.execute(Map.of("name", "demo")).isError());
        assertEquals(List.of("demo"), active.names());
        assertTrue(active.snapshot().getFirst().body().contains("Latest SOP"));
        assertEquals(List.of("LoadSkill"), registry.definitionsFiltered(List.of()).stream().map(d -> d.name()).toList());
        assertTrue(tool.execute(Map.of("name", "missing")).content().contains("unknown skill: missing"));
    }
}
