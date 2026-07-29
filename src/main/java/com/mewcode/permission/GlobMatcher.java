package com.mewcode.permission;

/** Matches commands or paths with the legacy glob semantics. */
public record GlobMatcher(String pattern, boolean command) implements Matcher {
    @Override public boolean match(String candidate) {
        return Rule.matchesGlob(pattern, candidate == null ? "" : candidate, !command);
    }
    @Override public String describe() { return pattern; }
}
