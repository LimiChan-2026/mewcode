package com.mewcode.command;

import com.mewcode.permission.Mode;
import java.util.List;

/** No-op UI useful to exercise command handlers without a terminal. */
public final class NopUi implements Ui {
    public static final NopUi INSTANCE = new NopUi();
    private NopUi() { }
    @Override public void println(String message) { }
    @Override public void error(String message) { }
    @Override public Mode mode() { return Mode.DEFAULT; }
    @Override public void setMode(Mode mode) { }
    @Override public void injectAndSend(String displayLabel, String presetPrompt) { }
    @Override public long usageInput() { return 0; }
    @Override public long usageOutput() { return 0; }
    @Override public String modelName() { return ""; }
    @Override public String cwd() { return ""; }
    @Override public int toolCount() { return 0; }
    @Override public List<String> memoryFiles() { return List.of(); }
    @Override public String sessionPath() { return ""; }
    @Override public String sessionId() { return ""; }
    @Override public void quit() { }
    @Override public void forceCompact() { }
    @Override public void openResumeMenu() { }
    @Override public void clearAndNewSession() { }
    @Override public List<SkillSummary> listCatalogSkills() { return List.of(); }
    @Override public List<String> listActiveSkills() { return List.of(); }
    @Override public void clearActiveSkills() { }
    @Override public void appendAssistantMessage(String text) { }
    @Override public List<com.mewcode.conversation.Message> recentMessages(int count) { return List.of(); }
    @Override public void runForkSkill(String displayLabel, String prompt, List<String> allowedTools) { }
    @Override public boolean idle() { return true; }
    @Override public List<com.mewcode.hook.HookRule> hookRules() { return List.of(); }
    @Override public List<String> hookSources() { return List.of(); }
    @Override public WorktreeAccessor worktreeAccessor() { return null; }
}
