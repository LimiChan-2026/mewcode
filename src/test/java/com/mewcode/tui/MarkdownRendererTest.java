package com.mewcode.tui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownRendererTest {
    @Test void emitsRealAnsiEscapesRatherThanLiteralEscapeText() {
        String rendered = MarkdownRenderer.render("**bold** and `code`");
        assertTrue(rendered.contains("\u001B[1m"));
        assertFalse(rendered.contains("\\u001B"));
        assertFalse(rendered.contains("**bold**"));
    }
}
