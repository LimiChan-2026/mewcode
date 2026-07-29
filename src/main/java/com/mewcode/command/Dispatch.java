package com.mewcode.command;

import java.util.Locale;

/** Parses only the zero-argument slash-command grammar. */
public final class Dispatch {
    private Dispatch() { }

    public record Parsed(String name, boolean isSlash) { }

    public static Parsed parse(String input) {
        String value = input == null ? "" : input.strip();
        if (!value.startsWith("/")) return new Parsed("", false);
        String rest = value.substring(1);
        if (rest.isEmpty()) return new Parsed("", true);
        int whitespace = firstWhitespace(rest);
        if (whitespace < 0) return new Parsed(rest.toLowerCase(Locale.ROOT), true);
        String name = rest.substring(0, whitespace).toLowerCase(Locale.ROOT);
        return rest.substring(whitespace).strip().isEmpty()
                ? new Parsed(name, true) : new Parsed("", true);
    }

    private static int firstWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) return index;
        }
        return -1;
    }
}
