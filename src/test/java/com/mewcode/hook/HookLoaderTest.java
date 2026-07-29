package com.mewcode.hook;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookLoaderTest {
    @TempDir Path root;

    @Test void loadsValidRulesAndSkipsInvalidBlockingAsyncRule() throws Exception {
        Path directory = Files.createDirectories(root.resolve(".mewcode"));
        Files.writeString(directory.resolve("hooks.yaml"), """
                hooks:
                  - name: greeting
                    event: SessionStart
                    action:
                      type: prompt
                      text: hello
                  - name: invalid
                    event: PreToolUse
                    async: true
                    action:
                      type: shell
                      command: exit 0
                """);
        HookEngine untrusted = HookLoader.load(root);
        assertTrue(untrusted.rules().isEmpty(),
                "project hooks must be disabled unless trust is explicit");
        HookEngine engine = HookLoader.load(root, true);
        assertTrue(engine.rules().stream().anyMatch(rule -> rule.name().equals("greeting")));
        assertFalse(engine.rules().stream().anyMatch(rule -> rule.name().equals("invalid")));
    }
}
