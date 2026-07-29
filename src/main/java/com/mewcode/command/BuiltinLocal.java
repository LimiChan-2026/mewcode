package com.mewcode.command;

import java.util.List;

final class BuiltinLocal {
    private BuiltinLocal() { }

    static Command.Handler help(CommandRegistry registry) {
        return ui -> {
            List<Command> commands = registry.visible();
            int width = commands.stream().mapToInt(command -> command.name().length()).max().orElse(0);
            String text = commands.stream()
                    .map(command -> ("/%-" + width + "s  %s").formatted(command.name(), command.description()))
                    .collect(java.util.stream.Collectors.joining("\n"));
            ui.println(text);
        };
    }

    static Command.Handler status() {
        return ui -> ui.println("MewCode Status\n\n"
                + line("Mode:", ui.mode().toString()) + "\n"
                + line("Tokens:", "%d in / %d out".formatted(ui.usageInput(), ui.usageOutput())) + "\n"
                + line("Tools:", "%d enabled".formatted(ui.toolCount())) + "\n"
                + line("Memories:", "%d files".formatted(ui.memoryFiles().size())) + "\n"
                + line("Model:", ui.modelName()) + "\n"
                + line("Directory:", ui.cwd()));
    }

    static Command.Handler memory() {
        return ui -> {
            List<String> files = ui.memoryFiles();
            ui.println(files.isEmpty() ? "无已加载的记忆文件" : String.join("\n", files));
        };
    }

    static Command.Handler permission() { return ui -> ui.println(ui.mode().toString()); }
    static Command.Handler hooks() {
        return ui -> {
            var rules = ui.hookRules();
            if (rules.isEmpty()) { ui.println("No hooks loaded."); return; }
            StringBuilder output = new StringBuilder();
            String previous = "";
            for (var rule : rules) {
                String event = rule.event().wireName();
                if (!event.equals(previous)) { if (!previous.isEmpty()) output.append('\n'); output.append(event).append(':').append('\n'); previous = event; }
                String type = rule.action().getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
                output.append("  ").append(rule.name()).append("  ").append(event).append("  ").append(type);
                if (rule.onlyOnce()) output.append("  [once]"); if (rule.async()) output.append("  [async]"); output.append('\n');
            }
            output.append("Loaded from: ").append(String.join(", ", ui.hookSources())); ui.println(output.toString());
        };
    }
    static Command.Handler session() {
        return ui -> ui.println("Session: " + ui.sessionId() + "\nPath: " + ui.sessionPath());
    }

    private static String line(String key, String value) { return "%-11s %s".formatted(key, value); }
}
