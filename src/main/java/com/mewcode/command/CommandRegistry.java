package com.mewcode.command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Startup-time command registry with collision detection and discovery queries. */
public final class CommandRegistry {
    private final Map<String, Command> byName = new HashMap<>();
    private final List<Command> visible = new ArrayList<>();

    public void register(Command command) {
        validate(command.name());
        for (String alias : command.aliases()) validate(alias);
        List<String> keys = new ArrayList<>();
        keys.add(command.name());
        keys.addAll(command.aliases());
        for (String key : keys) {
            if (byName.containsKey(key)) {
                throw new IllegalStateException("命令名/别名冲突: " + key);
            }
        }
        for (String key : keys) byName.put(key, command);
        if (!command.hidden()) {
            visible.add(command);
            visible.sort(java.util.Comparator.comparing(Command::name));
        }
    }

    public Optional<Command> lookup(String name) {
        return Optional.ofNullable(byName.get(name == null ? "" : name.toLowerCase(Locale.ROOT)));
    }

    public List<Command> visible() { return List.copyOf(visible); }

    public List<Command> prefixMatch(String prefix) {
        String normalized = prefix == null ? "" : prefix.strip().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("/")) normalized = normalized.substring(1);
        final String needle = normalized;
        return visible.stream().filter(command -> command.name().startsWith(needle)).toList();
    }

    public void removeSkillCommands() {
        List<Command> removed = visible.stream().filter(Command::skill).toList();
        for (Command command : removed) {
            byName.entrySet().removeIf(entry -> entry.getValue() == command);
            visible.remove(command);
        }
    }

    private static void validate(String value) {
        if (value == null || value.isBlank() || !value.equals(value.toLowerCase(Locale.ROOT))
                || value.contains("/")) {
            throw new IllegalArgumentException("命令名和别名必须是非空小写文本: " + value);
        }
    }
}
