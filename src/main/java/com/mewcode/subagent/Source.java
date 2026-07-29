package com.mewcode.subagent;

/** Origin of a sub-agent definition, ordered from lowest to highest priority. */
public enum Source {
    BUILTIN,
    USER,
    PROJECT,
    PLUGIN;

    @Override
    public String toString() {
        return switch (this) {
            case BUILTIN -> "builtin";
            case USER -> "user";
            case PROJECT -> "project";
            case PLUGIN -> "plugin";
        };
    }
}
