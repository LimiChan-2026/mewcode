package com.mewcode.subagent;

import com.mewcode.permission.Mode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParserTest {
    @Test
    void parsesDefinitionAndBody() throws Exception {
        Definition definition = parse("""
                ---
                name: reviewer
                description: reviews code
                tools: [ReadFile, Grep]
                disallowedTools: [Bash]
                model: sonnet
                maxTurns: 7
                permissionMode: acceptEdits
                background: true
                ---

                Review the code carefully.
                """);

        assertEquals("reviewer", definition.name());
        assertEquals("reviews code", definition.description());
        assertEquals(java.util.List.of("ReadFile", "Grep"), definition.tools());
        assertEquals(java.util.List.of("Bash"), definition.disallowedTools());
        assertEquals("sonnet", definition.model());
        assertEquals(7, definition.maxTurns());
        assertEquals(Mode.ACCEPT_EDITS, definition.permissionMode());
        assertTrue(definition.background());
        assertTrue(definition.systemPrompt().startsWith("Review the code"));
    }

    @Test
    void dontAskUsesDefaultModeAndFlag() throws Exception {
        Definition definition = parse("""
                ---
                name: auto
                description: automatic
                permissionMode: dontAsk
                ---
                body
                """);
        assertEquals(Mode.DEFAULT, definition.permissionMode());
        assertTrue(definition.dontAsk());
    }

    @Test
    void unknownFieldsFallBackWithoutDroppingDefinition() throws Exception {
        Definition definition = parse("""
                ---
                name: fallback
                description: fallback test
                model: unknown-model
                permissionMode: mystery
                ---
                body
                """);
        assertEquals("inherit", definition.model());
        assertEquals(Mode.DEFAULT, definition.permissionMode());
        assertFalse(definition.dontAsk());
    }

    @Test
    void rejectsMissingRequiredFieldsAndUnclosedFrontmatter() {
        assertThrows(ParserException.class, () -> parse("""
                ---
                description: no name
                ---
                body
                """));
        assertThrows(ParserException.class, () -> parse("""
                ---
                name: no-description
                ---
                body
                """));
        assertThrows(ParserException.class, () -> parse("""
                ---
                name: broken
                description: broken
                """));
    }

    @Test
    void parseFileReadsUtf8Definition(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("agent.md");
        Files.writeString(file, """
                ---
                name: file-agent
                description: loaded from a file
                ---
                文件正文
                """, StandardCharsets.UTF_8);
        Definition definition = Parser.parseFile(file, Source.PROJECT);
        assertEquals(Source.PROJECT, definition.source());
        assertEquals("文件正文\n", definition.systemPrompt());
        assertEquals(file.toAbsolutePath().toString(), definition.filePath());
    }

    private static Definition parse(String text) throws Exception {
        return Parser.parseDefinition(text.getBytes(StandardCharsets.UTF_8), "test.md", Source.PROJECT);
    }
}
