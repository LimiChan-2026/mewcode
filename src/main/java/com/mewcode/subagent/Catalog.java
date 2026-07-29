package com.mewcode.subagent;

import com.mewcode.permission.Mode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Thread-safe catalog where project definitions override user definitions and builtins. */
public final class Catalog {
    private final Object lock = new Object();
    private final Map<String, Definition> definitions = new LinkedHashMap<>();
    private final EnumMap<Source, List<Definition>> bySource = new EnumMap<>(Source.class);

    public static Catalog load(Path root) {
        Catalog catalog = new Catalog();
        catalog.addAll(BuiltinLoader.builtinDefinitions(), Source.BUILTIN);
        catalog.addAll(loadFromDir(Path.of(System.getProperty("user.home", "."), ".mewcode", "agents"),
                Source.USER), Source.USER);
        Path projectRoot = root == null ? Path.of("").toAbsolutePath() : root.toAbsolutePath();
        catalog.addAll(loadFromDir(projectRoot.resolve(".mewcode/agents"), Source.PROJECT), Source.PROJECT);
        return catalog;
    }

    public Optional<Definition> resolve(String name) {
        if (name == null) return Optional.empty();
        synchronized (lock) {
            Definition exact = definitions.get(name);
            if (exact != null) return Optional.of(exact);
            return definitions.entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                    .map(Map.Entry::getValue)
                    .findFirst();
        }
    }

    public List<Definition> list() {
        synchronized (lock) {
            return definitions.values().stream()
                    .sorted(Comparator.comparing(Definition::name))
                    .toList();
        }
    }

    public List<Definition> listBySource(Source source) {
        synchronized (lock) {
            return List.copyOf(bySource.getOrDefault(source, List.of()));
        }
    }

    public Definition forkDefinition() {
        return new Definition("__fork__", "Fork-based subagent", List.of(), List.of(),
                "inherit", AgentDefaults.MAX_TURNS, Mode.DEFAULT, false, true,
                "", "", "internal:fork", Source.BUILTIN);
    }

    private void addAll(List<Definition> values, Source source) {
        synchronized (lock) {
            bySource.computeIfAbsent(source, ignored -> new ArrayList<>()).addAll(values);
            for (Definition definition : values) {
                String oldKey = definitions.keySet().stream()
                        .filter(key -> key.equalsIgnoreCase(definition.name()))
                        .findFirst().orElse(null);
                if (oldKey != null) definitions.remove(oldKey);
                definitions.put(definition.name(), definition);
            }
        }
    }

    private static List<Definition> loadFromDir(Path directory, Source source) {
        if (!Files.isDirectory(directory)) return List.of();
        List<Definition> result = new ArrayList<>();
        try (var paths = Files.list(directory)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".md"))
                    .sorted()
                    .forEach(path -> {
                        try {
                            result.add(Parser.parseFile(path, source));
                        } catch (IOException | ParserException error) {
                            System.err.println("subagent " + path + " skipped: " + error.getMessage());
                        }
                    });
        } catch (IOException error) {
            System.err.println("subagent directory " + directory + " skipped: " + error.getMessage());
        }
        return List.copyOf(result);
    }

    private static final class AgentDefaults {
        private static final int MAX_TURNS = 25;
    }
}
