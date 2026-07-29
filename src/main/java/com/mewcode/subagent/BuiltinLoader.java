package com.mewcode.subagent;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Loads the built-in definitions packaged in the application JAR. */
public final class BuiltinLoader {
    private static final List<String> FILES = List.of(
            "general-purpose.md", "explore.md", "plan.md");

    private BuiltinLoader() { }

    public static List<Definition> builtinDefinitions() {
        List<Definition> definitions = new ArrayList<>(FILES.size());
        for (String file : FILES) {
            String resource = "/subagent/builtin/" + file;
            try (InputStream input = BuiltinLoader.class.getResourceAsStream(resource)) {
                if (input == null) throw new IllegalStateException("builtin agent missing: " + file);
                definitions.add(Parser.parseDefinition(
                        input.readAllBytes(), "classpath:subagent/builtin/" + file, Source.BUILTIN));
            } catch (IOException | ParserException error) {
                throw new IllegalStateException("invalid builtin agent " + file + ": " + error.getMessage(), error);
            }
        }
        definitions.sort(Comparator.comparing(Definition::name));
        return List.copyOf(definitions);
    }
}
