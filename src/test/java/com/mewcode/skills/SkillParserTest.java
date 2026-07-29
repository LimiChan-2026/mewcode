package com.mewcode.skills;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SkillParserTest {
    @TempDir Path temp;
    @Test void parsesMinimalSkill() throws Exception {
        Files.writeString(temp.resolve("SKILL.md"), "---\nname: demo\ndescription: Demo skill\n---\nBody");
        Skill skill = SkillParser.parseSkillDir(temp, SkillSource.PROJECT);
        assertEquals("demo", skill.meta().name()); assertEquals("Body", skill.promptBody());
    }
    @Test void rejectsBadNameAndMissingFile() throws Exception {
        assertThrows(SkillParseException.class, () -> SkillParser.parseSkillDir(temp, SkillSource.USER));
        Files.writeString(temp.resolve("SKILL.md"), "---\nname: Bad Name\ndescription: x\n---\n");
        assertThrows(SkillParseException.class, () -> SkillParser.parseSkillDir(temp, SkillSource.USER));
    }
    @Test void parsesToolJson() throws Exception {
        Files.writeString(temp.resolve("SKILL.md"), "---\nname: demo\ndescription: x\n---\nbody");
        Files.writeString(temp.resolve("tool.json"), "{\"tools\":[{\"name\":\"echoer\",\"description\":\"x\",\"input_schema\":{\"type\":\"object\"},\"command\":[\"references/run\"]}]}");
        Skill skill = SkillParser.parseSkillDir(temp, SkillSource.PROJECT);
        assertEquals("echoer", skill.toolSpecs().getFirst().name());
    }
}
