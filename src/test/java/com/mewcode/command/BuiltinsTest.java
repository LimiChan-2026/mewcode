package com.mewcode.command;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class BuiltinsTest {
    @Test void registersBuiltinsAndHandlersAreUiIndependent() {
        CommandRegistry registry = new CommandRegistry();
        Builtins.registerAll(registry);
        assertEquals(List.of("clear", "compact", "do", "exit", "help", "hooks", "memory", "permission",
                        "plan", "resume", "session", "skill", "status"),
                registry.visible().stream().map(Command::name).toList());
        for (Command command : registry.visible()) {
            assertDoesNotThrow(() -> command.handler().handle(NopUi.INSTANCE), command.name());
        }
    }
}
