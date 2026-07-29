package com.mewcode.permission;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** A user-facing permission rule such as {@code Bash(git *)} or {@code Write(src/**)}. */
public record Rule(String tool, Matcher matcher, boolean allow, String raw) {
    public Rule {
        tool = tool == null ? "" : tool.trim();
        raw = raw == null ? "" : raw.trim().replace('\\', '/');
    }

    /** Compatibility constructor for callers that create legacy glob rules directly. */
    public Rule(String tool, String pattern, boolean allow) {
        this(tool, compileUnchecked(pattern, "Bash".equals(tool)), allow, pattern);
    }

    public String pattern() { return raw; }

    static Optional<Rule> parse(String text, boolean allow) {
        if (text == null || text.isBlank()) return Optional.empty();
        String value = text.trim();
        int open = value.indexOf('(');
        if (open < 0) {
            return value.contains(")") ? Optional.empty() : Optional.of(new Rule(value, (Matcher) null, allow, ""));
        }
        if (!value.endsWith(")") || open == 0) return Optional.empty();
        String tool = value.substring(0, open).trim();
        if (tool.isEmpty()) return Optional.empty();
        String pattern = value.substring(open + 1, value.length() - 1);
        try {
            return Optional.of(new Rule(tool, pattern.isEmpty() ? null : Matchers.compile(pattern, "Bash".equals(tool)), allow, pattern));
        } catch (MatcherCompileException error) {
            System.err.printf("rule %s parse failed: %s%n", text, error.getMessage());
            return Optional.empty();
        }
    }

    /** Tool-name matching: exact (case-insensitive) unless the rule contains {@code *}, then glob. */
    static boolean matchesTool(String ruleTool, String friendlyName) {
        if (ruleTool == null || ruleTool.isEmpty()) return false;
        if (ruleTool.indexOf('*') < 0) return ruleTool.equalsIgnoreCase(friendlyName);
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < ruleTool.length(); i++) {
            char c = ruleTool.charAt(i);
            if (c == '*') {
                while (i + 1 < ruleTool.length() && ruleTool.charAt(i + 1) == '*') i++;
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.append('$').toString(), Pattern.CASE_INSENSITIVE)
                .matcher(friendlyName == null ? "" : friendlyName).matches();
    }

    static boolean matchesGlob(String pattern, String target, boolean filePath) {
        if (pattern == null || pattern.isEmpty()) return true;
        String candidate = target == null ? "" : target.replace('\\', '/');
        return filePath ? matchesPath(pattern.replace('\\', '/'), candidate) : matchesCommand(pattern, candidate);
    }

    static String escapeGlob(String text) {
        StringBuilder escaped = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '*' || c == '\\') escaped.append('\\');
            escaped.append(c);
        }
        return escaped.toString();
    }

    private static Matcher compileUnchecked(String pattern, boolean command) {
        if (pattern == null || pattern.isEmpty()) return null;
        try { return Matchers.compile(pattern, command); }
        catch (MatcherCompileException error) { throw new IllegalArgumentException(error.getMessage(), error); }
    }

    private static boolean matchesCommand(String glob, String target) {
        StringBuilder regex = new StringBuilder("^");
        boolean escaped = false;
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (escaped) {
                regex.append(Pattern.quote(String.valueOf(c)));
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '*') {
                while (i + 1 < glob.length() && glob.charAt(i + 1) == '*') i++;
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (escaped) regex.append(Pattern.quote("\\"));
        return Pattern.compile(regex.append('$').toString(), Pattern.DOTALL).matcher(target).matches();
    }

    private static boolean matchesPath(String glob, String target) {
        return matchSegments(split(glob), 0, split(target), 0);
    }

    private static List<String> split(String value) {
        List<String> result = new ArrayList<>();
        for (String part : value.split("/", -1)) if (!part.isEmpty()) result.add(part);
        return result;
    }

    private static boolean matchSegments(List<String> pattern, int p, List<String> target, int t) {
        if (p == pattern.size()) return t == target.size();
        if ("**".equals(pattern.get(p))) {
            for (int next = t; next <= target.size(); next++) {
                if (matchSegments(pattern, p + 1, target, next)) return true;
            }
            return false;
        }
        return t < target.size() && matchesSegment(pattern.get(p), target.get(t))
                && matchSegments(pattern, p + 1, target, t + 1);
    }

    private static boolean matchesSegment(String glob, String target) {
        StringBuilder regex = new StringBuilder("^");
        boolean escaped = false;
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (escaped) {
                regex.append(Pattern.quote(String.valueOf(c)));
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '*') {
                regex.append("[^/]*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (escaped) regex.append(Pattern.quote("\\"));
        return Pattern.compile(regex.append('$').toString()).matcher(target).matches();
    }
}
