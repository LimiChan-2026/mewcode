package com.mewcode.tui.tea;

/** Reserved for mouse support; retaining it keeps event dispatch extensible. */
public record MouseMessage(int x, int y, String action) implements Message { }

