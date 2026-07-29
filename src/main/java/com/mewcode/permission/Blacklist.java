package com.mewcode.permission;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A deliberately small, heuristic set of command patterns that must never run. It is not a
 * complete shell safety solution, and intentionally has no configuration or bypass mechanism.
 */
final class Blacklist {
    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?i)(?:^|[;&|]\\s*)rm\\s+(?:-[a-z]*[rf][a-z]*\\s+)+(?:/+\\*?|~(?:/.*)?|\\$HOME(?:/.*)?)"),
            Pattern.compile("(?i)\\bdd\\b.*\\bof\\s*=\\s*/dev/(?:sd|hd|vd|xvd|nvme|disk)"),
            Pattern.compile(":\\s*\\(\\s*\\)\\s*\\{[^}]*\\|[^}]*&\\s*;?\\s*\\}"),
            Pattern.compile("(?i)\\bmkfs(?:\\.[a-z0-9_+-]+)?\\b"),
            Pattern.compile("(?i)>\\s*/dev/(?:sd|hd|vd|xvd|nvme|disk)"),
            Pattern.compile("(?i)\\bchmod\\s+-R\\s+0?777\\s+/")
    );

    private Blacklist() { }

    static boolean hits(String command) {
        if (command == null || command.isBlank()) return false;
        return PATTERNS.stream().anyMatch(pattern -> pattern.matcher(command).find());
    }
}
