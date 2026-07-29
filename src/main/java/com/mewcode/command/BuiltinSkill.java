package com.mewcode.command;

import java.util.Comparator;
import java.util.List;

final class BuiltinSkill {
    private BuiltinSkill() { }
    static Command.Handler list() {
        return ui -> {
            List<SkillSummary> skills = ui.listCatalogSkills();
            if (skills.isEmpty()) { ui.println("No skills loaded."); return; }
            ui.println("Available skills (" + skills.size() + "):");
            int width = skills.stream().mapToInt(s -> s.name().length()).max().orElse(0);
            skills.stream().sorted(Comparator.comparing(SkillSummary::name))
                    .forEach(s -> ui.println(("  /%-" + width + "s  %s").formatted(s.name(), s.description())));
            ui.println("Type /<skill-name> to invoke a skill.");
        };
    }
}
