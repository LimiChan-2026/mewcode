package com.mewcode.skills;

import com.mewcode.command.Ui;
import com.mewcode.conversation.Message;
import java.nio.file.Files;

/** Dispatches a catalog Skill to the main conversation or a model-provided isolated run. */
public final class Executor {
    private final Catalog catalog;
    public Executor(Catalog catalog) { this.catalog = catalog; }
    public void execute(Ui ui, String name, String args) {
        Skill skill = catalog.get(name).orElse(null);
        if (skill == null) { ui.error("skill not found: " + name); return; }
        try { skill.setPromptBody(SkillParser.parseSkillDir(skill.sourceDir(), skill.source()).promptBody()); }
        catch (Exception e) { System.err.println("skill " + name + " reread failed, using cached body: " + e.getMessage()); }
        String rendered = Render.renderBody(skill, args);
        if (skill.meta().isFork()) {
            String forkPrompt = rendered;
            if ("recent".equals(skill.meta().forkContext()) || "full".equals(skill.meta().forkContext())) {
                int limit = "recent".equals(skill.meta().forkContext()) ? 5 : Integer.MAX_VALUE;
                String context = ui.recentMessages(limit).stream()
                        .map(message -> message.role().name().toLowerCase(java.util.Locale.ROOT) + ": " + message.content())
                        .collect(java.util.stream.Collectors.joining("\n"));
                if (!context.isBlank()) forkPrompt = "## Conversation Context\n\n" + context + "\n\n" + rendered;
            }
            ui.runForkSkill("/" + name, forkPrompt, skill.meta().allowedTools());
        }
        else ui.injectAndSend("/" + name, rendered);
    }
}
