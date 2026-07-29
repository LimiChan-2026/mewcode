package com.mewcode.permission;

/** Inverts another matcher. */
public record NotMatcher(Matcher inner) implements Matcher {
    @Override public boolean match(String candidate) { return !inner.match(candidate); }
    @Override public String describe() { return "!" + inner.describe(); }
}
