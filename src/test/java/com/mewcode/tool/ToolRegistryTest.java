package com.mewcode.tool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolRegistryTest {
    @TempDir Path temp;

    @Test void definitionsReturnsSixOrdered() {
        ToolRegistry registry = ToolRegistry.createDefault();
        assertEquals(List.of("ReadFile", "WriteFile", "EditFile", "Bash", "Glob", "Grep"),
                registry.definitions().stream().map(definition -> definition.name()).toList());
        assertTrue(registry.get("ReadFile").isPresent());
        assertTrue(registry.get("missing").isEmpty());
        assertEquals(List.of("ReadFile", "Glob", "Grep"),
                registry.readOnlyDefinitions().stream().map(definition -> definition.name()).toList());
        assertTrue(registry.isReadOnly("ReadFile"));
        assertFalse(registry.isReadOnly("WriteFile"));
    }

    @Test void systemToolsSurviveWhitelistFiltering() {
        ToolRegistry registry = ToolRegistry.createDefault();
        registry.register(new Tool() {
            public String name() { return "system"; } public String description() { return "x"; }
            public Map<String, Object> schema() { return Map.of("type", "object"); }
            public boolean readOnly() { return true; } public boolean isSystem() { return true; }
            public ToolResult execute(Map<String, Object> args) { return ToolResult.ok("ok"); }
        });
        assertEquals(List.of("system"), registry.definitionsFiltered(List.of()).stream().map(d -> d.name()).toList());
    }

    @Test void readFileAddsLineNumbersAndHandlesMissing() throws Exception {
        Path file = temp.resolve("notes.txt");
        Files.writeString(file, "alpha\nbeta");
        ToolRegistry registry = ToolRegistry.createDefault();
        ToolResult read = registry.execute("ReadFile", "{\"path\":\"" + jsonPath(file) + "\"}");
        assertFalse(read.isError());
        assertTrue(read.content().contains("1\talpha"));
        assertTrue(registry.execute("ReadFile", "{\"path\":\"missing-file\"}").isError());
    }

    @Test void writeAndEditCoverUniqueZeroAndMultipleMatches() throws Exception {
        ToolRegistry registry = ToolRegistry.createDefault();
        Path nested = temp.resolve("a/b/file.txt");
        String path = jsonPath(nested);
        ToolResult written = registry.execute("WriteFile", "{\"path\":\"" + path + "\",\"content\":\"one two\"}");
        assertFalse(written.isError());
        assertEquals("one two", Files.readString(nested));

        ToolResult unique = registry.execute("EditFile", "{\"path\":\"" + path + "\",\"old_string\":\"two\",\"new_string\":\"three\"}");
        assertFalse(unique.isError());
        assertEquals("one three", Files.readString(nested));

        ToolResult zero = registry.execute("EditFile", "{\"path\":\"" + path + "\",\"old_string\":\"absent\",\"new_string\":\"x\"}");
        assertTrue(zero.isError());
        assertTrue(zero.content().contains("未找到"));

        Files.writeString(nested, "same same");
        ToolResult multiple = registry.execute("EditFile", "{\"path\":\"" + path + "\",\"old_string\":\"same\",\"new_string\":\"x\"}");
        assertTrue(multiple.isError());
        assertTrue(multiple.content().contains("2 处"));
    }

    @Test void bashReturnsOutputAndEnforcesTimeout() {
        ToolResult echo = new BashTool().execute(Map.of("command", "echo tool-ok"));
        assertFalse(echo.isError());
        assertTrue(echo.content().contains("tool-ok"));
        assertTrue(echo.content().contains("exit_code: 0"));

        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        String slow = windows ? "ping -n 4 127.0.0.1 > nul" : "sleep 2";
        ToolResult timeout = new BashTool(Duration.ofMillis(100)).execute(Map.of("command", slow));
        assertTrue(timeout.isError());
        assertTrue(timeout.content().contains("超时"));
    }

    @Test void bashUsesPowerShellCommandsAndUtf8OnWindows() {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        if (!windows) return;
        ToolResult result = new BashTool().execute(Map.of(
                "command", "Write-Output '中文正常'; Get-ChildItem -Force | Select-Object -First 1 -ExpandProperty Name"));
        assertFalse(result.isError());
        assertTrue(result.content().contains("中文正常"));
        assertTrue(result.content().contains("exit_code: 0"));
    }

    @Test void globAndGrepFindExpectedFilesAndLines() throws Exception {
        Path source = temp.resolve("src/main/Demo.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "class Demo { String marker = \"needle-value\"; }");
        ToolRegistry registry = ToolRegistry.createDefault();

        ToolResult glob = registry.execute("Glob", "{\"path\":\"" + jsonPath(temp) + "\",\"pattern\":\"**/*.java\"}");
        assertFalse(glob.isError());
        assertTrue(glob.content().contains("src/main/Demo.java"));

        ToolResult grep = registry.execute("Grep", "{\"path\":\"" + jsonPath(temp) + "\",\"pattern\":\"needle-value\",\"glob\":\"**/*.java\"}");
        assertFalse(grep.isError());
        assertTrue(grep.content().contains("Demo.java:1:"));
    }

    private static String jsonPath(Path path) {
        return path.toString().replace("\\", "\\\\");
    }
}
