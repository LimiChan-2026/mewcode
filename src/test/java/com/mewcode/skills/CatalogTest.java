package com.mewcode.skills;

import com.mewcode.tool.ToolRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CatalogTest {
    @TempDir Path temp;
    @Test void projectOverridesAndValidationFindsMissingTool() throws Exception {
        Path skill = temp.resolve(".mewcode/skills/commit"); Files.createDirectories(skill);
        Files.writeString(skill.resolve("SKILL.md"), "---\nname: commit\ndescription: Project version\nallowed_tools: [NotExist]\n---\nbody");
        Catalog catalog = Catalog.load(temp);
        assertEquals("Project version", catalog.get("commit").orElseThrow().meta().description());
        assertEquals(1, catalog.validateTools(ToolRegistry.createDefault()).stream().filter(i -> i.skillName().equals("commit")).count());
    }
}
