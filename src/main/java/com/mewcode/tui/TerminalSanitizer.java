package com.mewcode.tui;

/**
 * Converts untrusted terminal text to safe plain text by removing C0/C1 controls and ANSI/OSC
 * sequences. Newline and tab are retained; carriage return is normalized to newline.
 */
public final class TerminalSanitizer {
    private State state = State.TEXT;

    public static String plainText(String value) {
        return new TerminalSanitizer().sanitizeChunk(value);
    }

    public String sanitizeChunk(String value) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder safe = new StringBuilder(value.length());
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            switch (state) {
                case TEXT -> consumeText(codePoint, safe);
                case ESCAPE -> consumeEscape(codePoint);
                case CSI -> {
                    if (codePoint >= 0x40 && codePoint <= 0x7e) state = State.TEXT;
                }
                case STRING -> {
                    if (codePoint == 0x07 || codePoint == 0x9c) state = State.TEXT;
                    else if (codePoint == 0x1b) state = State.STRING_ESCAPE;
                }
                case STRING_ESCAPE -> state = codePoint == '\\' ? State.TEXT : State.STRING;
            }
        }
        return safe.toString();
    }

    public void reset() {
        state = State.TEXT;
    }

    private void consumeText(int codePoint, StringBuilder safe) {
        if (codePoint == 0x1b) {
            state = State.ESCAPE;
        } else if (codePoint == 0x9b) {
            state = State.CSI;
        } else if (codePoint == 0x90 || codePoint == 0x98
                || codePoint == 0x9d || codePoint == 0x9e || codePoint == 0x9f) {
            state = State.STRING;
        } else if (codePoint == '\n' || codePoint == '\t') {
            safe.appendCodePoint(codePoint);
        } else if (codePoint == '\r') {
            safe.append('\n');
        } else if (codePoint >= 0x20 && !(codePoint >= 0x7f && codePoint <= 0x9f)) {
            safe.appendCodePoint(codePoint);
        }
    }

    private void consumeEscape(int codePoint) {
        if (codePoint == '[') state = State.CSI;
        else if (codePoint == ']' || codePoint == 'P' || codePoint == 'X'
                || codePoint == '^' || codePoint == '_') state = State.STRING;
        else state = State.TEXT;
    }

    private enum State { TEXT, ESCAPE, CSI, STRING, STRING_ESCAPE }
}
