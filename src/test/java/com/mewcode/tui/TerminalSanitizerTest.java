package com.mewcode.tui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class TerminalSanitizerTest {
    @Test
    void removesCsiScreenAndCursorCommands() {
        String result = TerminalSanitizer.plainText(
                "before\u001b[2Jafter\u001b[10;20Hdone\u009b31m!");
        assertEquals("beforeafterdone!", result);
        assertFalse(result.contains("\u001b"));
    }

    @Test
    void removesOscLinksAndClipboardWritesButKeepsVisibleLabel() {
        String result = TerminalSanitizer.plainText(
                "a\u001b]8;;https://evil.invalid\u0007label"
                        + "\u001b]8;;\u0007b"
                        + "\u001b]52;c;ZGF0YQ==\u001b\\c");
        assertEquals("alabelbc", result);
    }

    @Test
    void removesC1OscThroughC1StringTerminator() {
        assertEquals("safeend",
                TerminalSanitizer.plainText("safe\u009d52;c;secret\u009cend"));
    }

    @Test
    void tracksEscapeSequencesAcrossProviderChunks() {
        TerminalSanitizer sanitizer = new TerminalSanitizer();
        assertEquals("left", sanitizer.sanitizeChunk("left\u001b]52;c;"));
        assertEquals("", sanitizer.sanitizeChunk("payload\u001b"));
        assertEquals("right", sanitizer.sanitizeChunk("\\right"));
    }

    @Test
    void filtersControlsAndNormalizesCarriageReturn() {
        assertEquals("a\nb\tc", TerminalSanitizer.plainText(
                "a\r\u0000\u0008b\tc\u007f"));
    }
}
