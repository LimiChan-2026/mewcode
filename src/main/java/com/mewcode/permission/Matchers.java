package com.mewcode.permission;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Compiler for the exact ({@code =}), regex ({@code ~}), not ({@code !}), and glob matcher syntax. */
public final class Matchers {
    private Matchers() { }

    public static Matcher compile(String source, boolean command) throws MatcherCompileException {
        if (source == null || source.isEmpty()) throw new MatcherCompileException("empty matcher pattern");
        if (source.startsWith("=")) return new ExactMatcher(source.substring(1));
        if (source.startsWith("!")) return new NotMatcher(compile(source.substring(1), command));
        if (source.startsWith("~")) {
            String regex = source.substring(1);
            try { return new RegexMatcher(Pattern.compile(regex), regex); }
            catch (PatternSyntaxException error) { throw new MatcherCompileException(error.getDescription(), error); }
        }
        return new GlobMatcher(source, command);
    }
}
