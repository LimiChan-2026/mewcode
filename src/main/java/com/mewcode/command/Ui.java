package com.mewcode.command;

import com.mewcode.permission.Mode;
import java.util.List;
import com.mewcode.hook.HookRule;

/** Narrow command-facing surface implemented by the TUI model. */
public interface Ui {
    void println(String message);
    void error(String message);
    Mode mode();
    void setMode(Mode mode);
    void injectAndSend(String displayLabel, String presetPrompt);
    long usageInput();
    long usageOutput();
    String modelName();
    String cwd();
    int toolCount();
    List<String> memoryFiles();
    String sessionPath();
    String sessionId();
    void quit();
    void forceCompact();
    void openResumeMenu();
    void clearAndNewSession();
    List<SkillSummary> listCatalogSkills();
    List<String> listActiveSkills();
    void clearActiveSkills();
    void appendAssistantMessage(String text);
    List<com.mewcode.conversation.Message> recentMessages(int count);
    void runForkSkill(String displayLabel, String prompt, List<String> allowedTools);
    boolean idle();
    List<HookRule> hookRules();
    List<String> hookSources();
    WorktreeAccessor worktreeAccessor();
}
