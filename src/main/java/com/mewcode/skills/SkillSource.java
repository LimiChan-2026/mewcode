package com.mewcode.skills;

public enum SkillSource {
    BUILTIN, USER, PROJECT;

    @Override public String toString() { return name().toLowerCase(java.util.Locale.ROOT); }
}
