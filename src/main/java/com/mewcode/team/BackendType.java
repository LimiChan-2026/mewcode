package com.mewcode.team;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Execution backend selected when a team is created. */
public enum BackendType {
    TMUX("tmux"), ITERM2("iterm2"), IN_PROCESS("in-process");
    private final String wire;
    BackendType(String wire) { this.wire = wire; }
    @JsonValue public String wireValue() { return wire; }
    @JsonCreator public static BackendType fromWire(String value) {
        for (BackendType type : values()) if (type.wire.equalsIgnoreCase(value)) return type;
        throw new IllegalArgumentException("未知 Team 后端: " + value);
    }
}
