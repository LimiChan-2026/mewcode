package com.mewcode.memory;

import java.util.Arrays;

public enum NoteType {
    USER_PREFERENCE("user_preference"), CORRECTION_FEEDBACK("correction_feedback"),
    PROJECT_KNOWLEDGE("project_knowledge"), REFERENCE_MATERIAL("reference_material");
    private final String wire;
    NoteType(String wire) { this.wire = wire; }
    public String wire() { return wire; }
    public static NoteType fromWire(String value) {
        return Arrays.stream(values()).filter(type -> type.wire.equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知笔记类型: " + value));
    }
}
