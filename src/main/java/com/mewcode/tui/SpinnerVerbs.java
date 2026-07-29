package com.mewcode.tui;

public final class SpinnerVerbs {
    private static final String[] FRAMES = {"◐", "◓", "◑", "◒"};
    private SpinnerVerbs() { }
    public static String frame(long tick) { return FRAMES[(int) (tick % FRAMES.length)]; }
}

