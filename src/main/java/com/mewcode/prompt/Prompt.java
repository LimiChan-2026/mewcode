package com.mewcode.prompt;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Assembles the stable, cacheable portion of MewCode's system prompt. */
public final class Prompt {
    private Prompt() { }

    public static List<Module> fixedModules() {
        return Modules.fixedModules();
    }

    public static List<Module> optionalModules() {
        return Modules.optionalModules();
    }

    public static String assembleSystem(List<Module> modules) {
        return modules.stream()
                .filter(module -> module.content() != null && !module.content().isBlank())
                .sorted(Comparator.comparingInt(Module::priority))
                .map(Module::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
    }

    public static String buildSystemPrompt() {
        return buildSystemPrompt("", "");
    }

    public static String buildSystemPrompt(String instructions, String memory) {
        return buildSystemPrompt(instructions, memory, "");
    }

    public static String buildSystemPrompt(String instructions, String memory, String skillsCatalog) {
        List<Module> modules = new ArrayList<>(fixedModules());
        modules.addAll(Modules.optionalModules(instructions, memory, skillsCatalog));
        return assembleSystem(modules);
    }
}
