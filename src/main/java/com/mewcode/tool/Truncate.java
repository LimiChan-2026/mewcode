package com.mewcode.tool;

import java.nio.charset.StandardCharsets;

public final class Truncate {
    private static final String MARKER = "\n[truncated]";
    private Truncate() { }

    public static String byLinesAndBytes(String value, int maxLines, int maxBytes) {
        String[] lines = value.split("\\R", -1);
        boolean truncated = lines.length > maxLines;
        StringBuilder result = new StringBuilder();
        int count = Math.min(lines.length, maxLines);
        for (int i = 0; i < count; i++) {
            if (i > 0) result.append('\n');
            result.append(lines[i]);
        }
        String limited = result.toString();
        if (limited.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            truncated = true;
            int end = Math.min(limited.length(), maxBytes);
            while (end > 0 && limited.substring(0, end).getBytes(StandardCharsets.UTF_8).length > maxBytes) end--;
            limited = limited.substring(0, end);
        }
        return truncated ? limited + MARKER : limited;
    }

    public static String characters(String value, int maxCharacters) {
        if (value.length() <= maxCharacters) return value;
        return value.substring(0, maxCharacters) + MARKER;
    }
}

