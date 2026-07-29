package com.mewcode.subagent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogTest {
    @Test
    void loadsBuiltins() {
        List<Definition> builtins = BuiltinLoader.builtinDefinitions();
        assertEquals(List.of("Explore", "Plan", "general-purpose"),
                builtins.stream().map(Definition::name).toList());
    }

    @Test
    void projectOverridesUserAndBuiltin(@TempDir Path directory) throws Exception {
        Path oldHome = Path.of(System.getProperty("user.home"));
        Path home = directory.resolve("home");
        Path root = directory.resolve("project");
        write(home.resolve(".mewcode/agents/explore.md"), "Explore", "user");
        write(root.resolve(".mewcode/agents/explore.md"), "Explore", "project");
        try {
            System.setProperty("user.home", home.toString());
            Catalog catalog = Catalog.load(root);
            Definition resolved = catalog.resolve("Explore").orElseThrow();
            assertEquals(Source.PROJECT, resolved.source());
            assertEquals("project\n", resolved.systemPrompt());
            assertEquals(1, catalog.listBySource(Source.USER).size());
            assertEquals(1, catalog.listBySource(Source.PROJECT).size());
        } finally {
            System.setProperty("user.home", oldHome.toString());
        }
    }

    @Test
    void invalidProjectDefinitionIsSkipped(@TempDir Path root) throws Exception {
        Path agents = root.resolve(".mewcode/agents");
        Files.createDirectories(agents);
        Files.writeString(agents.resolve("bad.md"), "---\nname: bad\n---\nbody");
        Catalog catalog = Catalog.load(root);
        assertTrue(catalog.resolve("bad").isEmpty());
        assertTrue(catalog.resolve("Explore").isPresent());
    }

    @Test
    void forkDefinitionIsRecognized(@TempDir Path root) {
        Definition fork = Catalog.load(root).forkDefinition();
        assertTrue(fork.isFork());
        assertTrue(fork.background());
    }

    private static void write(Path file, String name, String body) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                ---
                name: %s
                description: override
                ---
                %s
                """.formatted(name, body));
    }
}
