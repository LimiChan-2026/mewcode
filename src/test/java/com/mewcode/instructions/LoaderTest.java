package com.mewcode.instructions;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoaderTest {
    @TempDir Path root;

    @Test void loadsLayersAndExpandsIncludesWithinBoundary() throws Exception {
        Path home = Files.createDirectories(root.resolve("home"));
        Files.writeString(root.resolve("MEWCODE.md"), "project\n@include rules.md");
        Files.writeString(root.resolve("rules.md"), "rules");
        Files.createDirectories(root.resolve(".mewcode"));
        Files.writeString(root.resolve(".mewcode/MEWCODE.md"), "config");
        Files.createDirectories(home.resolve(".mewcode"));
        Files.writeString(home.resolve(".mewcode/MEWCODE.md"), "user");
        String result = new Loader(root, home).load();
        assertEquals("project\nrules\n\nconfig\n\nuser", result);
    }

    @Test void detectsLoopAndEscape() throws Exception {
        Files.writeString(root.resolve("MEWCODE.md"), "@include a.md\n@include ../outside.md");
        Files.writeString(root.resolve("a.md"), "@include MEWCODE.md");
        String result = new Loader(root, root.resolve("home")).load();
        assertTrue(result.contains("检测到环路"));
        assertTrue(result.contains("路径超出允许范围"));
    }
}
