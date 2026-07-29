package com.mewcode.skills;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RenderTest {
    @Test void replacesArgumentsAndAddsToolGuidance() {
        Skill skill = new Skill(new SkillMeta("demo", "x", List.of("ReadFile"), "inline", "none", ""),
                "Do $ARGUMENTS", Path.of("."), SkillSource.PROJECT, List.of());
        String result = Render.renderBody(skill, "work");
        assertTrue(result.contains("ReadFile")); assertTrue(result.endsWith("Do work"));
    }
    @Test void appendsRequestWithoutPlaceholder() {
        Skill skill = new Skill(new SkillMeta("demo", "x", List.of(), "inline", "none", ""), "Do it", Path.of("."), SkillSource.PROJECT, List.of());
        assertEquals("Do it\n\n## User Request\n\nwork", Render.renderBody(skill, "work"));
    }
}
