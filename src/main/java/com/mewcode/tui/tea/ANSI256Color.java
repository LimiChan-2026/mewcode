package com.mewcode.tui.tea;

public record ANSI256Color(int value) {
    public ANSI256Color {
        if (value < 0 || value > 255) throw new IllegalArgumentException("ANSI colour must be 0..255");
    }

    public String foreground() { return "\u001B[38;5;" + value + "m"; }
    public String background() { return "\u001B[48;5;" + value + "m"; }
}

