package com.mewcode.tui.tea;

public record KeyPressMessage(String key, char character) implements Message {
    public static KeyPressMessage named(String key) { return new KeyPressMessage(key, '\0'); }
    public static KeyPressMessage character(char character) { return new KeyPressMessage("character", character); }
}

