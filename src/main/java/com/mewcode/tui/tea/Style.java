package com.mewcode.tui.tea;

/** ANSI styling kept in one place so rendering is testable and terminal-independent. */
public final class Style {
    public static final String RESET = "\u001B[0m";
    private final ANSI256Color foreground;
    private final boolean bold;
    private final boolean dim;

    public Style(ANSI256Color foreground, boolean bold, boolean dim) {
        this.foreground = foreground;
        this.bold = bold;
        this.dim = dim;
    }

    public String render(String text) {
        String prefix = (foreground == null ? "" : foreground.foreground()) + (bold ? "\u001B[1m" : "") + (dim ? "\u001B[2m" : "");
        return prefix + text + RESET;
    }
}

