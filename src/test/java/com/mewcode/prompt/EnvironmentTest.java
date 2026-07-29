package com.mewcode.prompt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnvironmentTest {
    @TempDir Path temp;
    @Test void renderIncludesAvailableEnvironmentFieldsAndOmitsEmptyValues() {
        Environment environment = new Environment("D:/work", "Windows", "2026-07-26", "clean", "0.5.0", "demo");
        String rendered = environment.render();
        assertTrue(rendered.contains("Working directory: D:/work"));
        assertTrue(rendered.contains("Platform: Windows"));
        assertTrue(rendered.contains("Date: 2026-07-26"));
        assertTrue(rendered.contains("Git status: clean"));
        assertTrue(rendered.contains("MewCode version: 0.5.0"));
        assertTrue(rendered.contains("Model: demo"));
        assertFalse(new Environment("", "", "", "", "", "").render().contains("Git status"));
    }

    @Test void gatherDegradesWithoutThrowingWhenGitInformationIsUnavailable() {
        String previousDirectory = java.lang.System.getProperty("user.dir");
        java.lang.System.setProperty("user.dir", temp.toString());
        try {
            Environment environment = assertDoesNotThrow(() -> Environment.gather("dev", "test-model"));
            assertTrue(environment.gitStatus().isEmpty());
            assertTrue(environment.render().contains("Working directory:"));
            assertTrue(environment.render().contains("Platform:"));
            assertTrue(environment.render().contains("Date:"));
        } finally {
            java.lang.System.setProperty("user.dir", previousDirectory);
        }
    }
}
