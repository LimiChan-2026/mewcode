package com.mewcode.permission;

import java.util.regex.Pattern;

/** Matches a value using a pre-compiled regular expression. */
public record RegexMatcher(Pattern compiled, String source) implements Matcher {
    @Override public boolean match(String candidate) { return compiled.matcher(candidate == null ? "" : candidate).find(); }
    @Override public String describe() { return "~" + source; }
}
