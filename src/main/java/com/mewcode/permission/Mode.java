package com.mewcode.permission;

import java.util.Locale;
import java.util.Optional;

/** The permission fallback profiles available during a conversation. */
public enum Mode {
    DEFAULT("default"),
    ACCEPT_EDITS("acceptEdits"),
    PLAN("plan"),
    BYPASS("bypassPermissions");

    private final String displayName;

    Mode(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public static Optional<Mode> parse(String value) {
        if (value == null) return Optional.empty();
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "default" -> Optional.of(DEFAULT);
            case "acceptedits", "accept_edits", "accept-edits" -> Optional.of(ACCEPT_EDITS);
            case "plan" -> Optional.of(PLAN);
            case "bypasspermissions", "bypass_permissions", "bypass-permissions", "bypass" -> Optional.of(BYPASS);
            default -> Optional.empty();
        };
    }
}
