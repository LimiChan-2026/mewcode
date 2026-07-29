package com.mewcode.command;

import com.mewcode.skills.Executor;
import java.util.List;

public final class Skills {
    private Skills() { }
    public static void register(CommandRegistry registry, List<SkillSummary> skills, Executor executor) {
        registry.removeSkillCommands();
        for (SkillSummary item : skills) {
            final String name = item.name();
            if (registry.lookup(name).isPresent()) {
                System.err.println("skill " + name + " skipped: command name is reserved");
                continue;
            }
            registry.register(new Command(name, List.of(), item.description() + " [skill]", Kind.PROMPT, false, true,
                    ui -> executor.execute(ui, name, "")));
        }
    }
}
