package com.mewcode.permission;

/** Matches an entire value exactly. */
public record ExactMatcher(String value) implements Matcher {
    @Override public boolean match(String candidate) { return value.equals(candidate == null ? "" : candidate); }
    @Override public String describe() { return "=" + value; }
}
