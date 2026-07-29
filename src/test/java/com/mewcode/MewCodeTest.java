package com.mewcode;

import com.mewcode.permission.Mode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MewCodeTest {
    @Test
    void plainNonInteractivePromptNeverInheritsBypass() {
        assertEquals(Mode.DEFAULT, MewCode.nonInteractiveMode(null));
        assertEquals(Mode.DEFAULT, MewCode.nonInteractiveMode(Mode.DEFAULT));
        assertEquals(Mode.DEFAULT, MewCode.nonInteractiveMode(Mode.BYPASS));
        assertEquals(Mode.ACCEPT_EDITS,
                MewCode.nonInteractiveMode(Mode.ACCEPT_EDITS));
        assertEquals(Mode.PLAN, MewCode.nonInteractiveMode(Mode.PLAN));
    }

    @Test
    void nonGitWorkspaceSilentlyDisablesWorktreeSupport(@TempDir Path workspace) {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
            assertNull(MewCode.tryCreateWorktreeManager(workspace));
        } finally {
            System.setErr(originalErr);
        }
        assertEquals("", stderr.toString(StandardCharsets.UTF_8));
    }
}
