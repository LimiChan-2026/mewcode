package com.mewcode.tool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceLimitsTest {
    @TempDir Path temp;

    @Test
    void readFileStopsAtByteAndLineBudget() throws Exception {
        Path large = temp.resolve("large.txt");
        Files.writeString(large, ("line\n").repeat(100_000));

        ToolResult result = ToolContext.callWith(
                ToolContext.withCwd(temp),
                () -> new ReadFileTool().execute(Map.of("path", "large.txt")));

        assertTrue(result.content().contains("[truncated: read limit"));
        assertTrue(result.content().length() < 300_000);
    }

    @Test
    void bashTerminatesProducerWhenOutputBudgetIsExceeded() throws Exception {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        String command = windows
                ? "[Console]::Out.Write('x' * 300000)"
                : "head -c 300000 /dev/zero | tr '\\0' x";

        ToolResult result = ToolContext.callWith(
                ToolContext.withCwd(temp),
                () -> new BashTool(Duration.ofSeconds(10))
                        .execute(Map.of("command", command)));

        assertTrue(result.isError());
        assertTrue(result.content().contains(
                "[truncated: process terminated after output exceeded"));
        assertTrue(result.content().length() < 280_000);
    }
}
