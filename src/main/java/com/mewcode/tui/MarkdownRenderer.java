package com.mewcode.tui;

import com.mewcode.tui.tea.Style;

/** Lightweight ANSI markdown renderer for completed messages; streaming stays plain text. */
public final class MarkdownRenderer {
    private MarkdownRenderer() { }

    public static String render(String markdown) {
        markdown = TerminalSanitizer.plainText(markdown);
        StringBuilder rendered = new StringBuilder();
        boolean code = false;
        for (String line : markdown.split("\\R", -1)) {
            if (line.startsWith("```")) {
                code = !code;
                rendered.append(Styles.MUTED.render(code ? "┌ code" : "└"));
            } else if (code) {
                rendered.append("  ").append(line);
            } else if (line.matches("^#{1,6}\\s+.*")) {
                rendered.append(Styles.TITLE.render(line.replaceFirst("^#+\\s*", "")));
            } else if (line.matches("^[-*+]\\s+.*")) {
                rendered.append("• ").append(emphasis(line.replaceFirst("^[-*+]\\s+", "")));
            } else {
                rendered.append(emphasis(line));
            }
            rendered.append('\n');
        }
        return rendered.toString();
    }

    private static String emphasis(String text) {
        return text.replaceAll("\\*\\*(.+?)\\*\\*", "\u001B[1m$1" + Style.RESET)
                .replaceAll("`([^`]+)`", "\u001B[38;5;215m$1" + Style.RESET);
    }
}
