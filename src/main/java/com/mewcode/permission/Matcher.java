package com.mewcode.permission;

/** Shared matching abstraction used by permission rules and lifecycle hooks. */
public sealed interface Matcher permits ExactMatcher, GlobMatcher, RegexMatcher, NotMatcher {
    boolean match(String value);

    String describe();
}
