package com.mewcode.command;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandRegistryTest {
    private static Command command(String name, List<String> aliases, boolean hidden) {
        return new Command(name, aliases, name + " description", Kind.LOCAL, hidden, ui -> { });
    }

    @Test void rejectsNameAndAliasCollisionsAtRegistration() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(command("help", List.of("h"), false));
        assertTrue(assertThrows(IllegalStateException.class,
                () -> registry.register(command("h", List.of(), false))).getMessage().contains("h"));
        assertTrue(assertThrows(IllegalStateException.class,
                () -> registry.register(command("help", List.of(), false))).getMessage().contains("help"));
    }

    @Test void visibleAndPrefixMatchAreSortedAndExcludeHidden() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(command("status", List.of("s"), false));
        registry.register(command("session", List.of(), false));
        registry.register(command("secret", List.of(), true));
        assertEquals(List.of("session", "status"), registry.visible().stream().map(Command::name).toList());
        assertEquals(List.of("session", "status"), registry.prefixMatch("/s").stream().map(Command::name).toList());
        assertEquals("status", registry.lookup("S").orElseThrow().name());
    }
}
