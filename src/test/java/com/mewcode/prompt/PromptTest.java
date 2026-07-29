package com.mewcode.prompt;

import com.mewcode.tool.BashTool;
import com.mewcode.tool.EditFileTool;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptTest {
    @Test void stablePromptUsesPriorityOrderAndBlankLineSeparatedModules() {
        String prompt = Prompt.buildSystemPrompt();
        assertTrue(prompt.indexOf("你是 MewCode") < prompt.indexOf("优先使用专用的 ReadFile"));
        assertTrue(prompt.contains("\n\n"));
    }

    @Test void assembleSystemSkipsBlankSlotsAndLetsNewModulesInsertByPriority() {
        String prompt = Prompt.assembleSystem(List.of(
                new Module("late", 30, "late"),
                new Module("blank", 20, ""),
                new Module("first", 10, "first"),
                new Module("middle", 25, "middle")));
        assertEquals("first\n\nmiddle\n\nlate", prompt);
        assertFalse(prompt.contains("blank"));
        assertFalse(prompt.contains("\n\n\n"));
    }

    @Test void stablePromptIsDeterministicAndDoesNotContainDynamicEnvironmentValues() {
        String first = Prompt.buildSystemPrompt();
        String second = Prompt.buildSystemPrompt();
        assertEquals(first, second);
        assertFalse(first.contains("Working directory:"));
        assertFalse(first.contains("Git status:"));
    }

    @Test void promptAndToolDescriptionsReinforceSafeToolUse() {
        String prompt = Prompt.buildSystemPrompt();
        assertTrue(prompt.contains("ReadFile、Glob 和 Grep"));
        assertTrue(prompt.contains("编辑文件前必须先用 ReadFile"));
        assertTrue(new EditFileTool().description().contains("ReadFile"));
        assertTrue(new BashTool().description().contains("ReadFile/Glob/Grep"));
    }

    @Test void parameterizedPromptIncludesOnlyNonBlankMemoryModules() {
        String prompt = Prompt.buildSystemPrompt("use java", "- [user_preference] concise");
        assertTrue(prompt.contains("use java"));
        assertTrue(prompt.contains("concise"));
        assertFalse(Prompt.buildSystemPrompt("", "").contains("use java"));
    }

    @Test void rendersSkillCatalogAndActiveBodies() {
        String catalog = SkillsBlock.renderCatalog(List.of(new SkillsBlock.CatalogItem("demo", "Does useful work")));
        assertTrue(catalog.contains("## Available Skills"));
        assertTrue(Prompt.buildSystemPrompt("", "", catalog).contains("- demo: Does useful work"));
        assertTrue(SkillsBlock.renderActive(List.of(new SkillsBlock.ActiveItem("demo", "SOP"))).contains("### Skill: demo"));
        assertTrue(SkillsBlock.renderActive(List.of()).isEmpty());
    }
}
