package com.mewcode.instructions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Loads the project, configuration and user-level MEWCODE.md instruction files. */
public final class Loader {
    private static final Pattern INCLUDE = Pattern.compile("^@include (.+)$");
    private static final int MAX_DEPTH = 5;
    private final Path projectRoot;
    private final Path userHome;

    public Loader(Path projectRoot) { this(projectRoot, Path.of(System.getProperty("user.home"))); }

    /** The overload is intentionally public so include behavior is easy to test in isolation. */
    public Loader(Path projectRoot, Path userHome) {
        this.projectRoot = projectRoot.toAbsolutePath().normalize();
        this.userHome = userHome.toAbsolutePath().normalize();
    }

    public String load() {
        List<String> parts = new ArrayList<>();
        add(parts, projectRoot.resolve("MEWCODE.md"), projectRoot);
        add(parts, projectRoot.resolve(".mewcode/MEWCODE.md"), projectRoot);
        Path userRoot = userHome.resolve(".mewcode");
        add(parts, userRoot.resolve("MEWCODE.md"), userRoot);
        return String.join("\n\n", parts);
    }

    private void add(List<String> parts, Path file, Path boundary) {
        try {
            String loaded = loadFile(file, boundary, 1, new HashSet<>());
            if (!loaded.isBlank()) parts.add(loaded);
        } catch (IOException ignored) {
            // An instruction file is optional and must never prevent startup.
        }
    }

    public String loadFile(Path file, Path boundary, int depth, Set<Path> visited) throws IOException {
        if (depth > MAX_DEPTH) return warning("超过最大嵌套深度，已跳过", file);
        Path normalizedBoundary = boundary.toAbsolutePath().normalize();
        Path candidate = file.toAbsolutePath().normalize();
        if (!candidate.startsWith(normalizedBoundary)) return warning("路径超出允许范围，已跳过", file);
        Path absolute;
        try { absolute = file.toRealPath(); } catch (NoSuchFileException missing) { return ""; }
        if (!absolute.startsWith(normalizedBoundary)) return warning("路径超出允许范围，已跳过", file);
        if (!visited.add(absolute)) return warning("检测到环路，已跳过", file);
        try {
            byte[] bytes = Files.readAllBytes(absolute);
            for (int i = 0; i < Math.min(512, bytes.length); i++) {
                if (bytes[i] == 0) return "<!-- @include 二进制文件不可读，已跳过: " + file + " -->";
            }
            String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\\R", -1);
            StringBuilder result = new StringBuilder();
            for (String line : lines) {
                Matcher include = INCLUDE.matcher(line);
                if (include.matches()) {
                    Path target = absolute.getParent().resolve(include.group(1)).normalize();
                    if (depth >= MAX_DEPTH) {
                        // Preserve the original directive at the configured boundary so users can fix it.
                        result.append(line).append('\n')
                                .append(warning("超过最大嵌套深度，已跳过", target));
                    } else {
                        result.append(loadFile(target, normalizedBoundary, depth + 1, visited));
                    }
                } else {
                    result.append(line);
                }
                result.append('\n');
            }
            return result.toString().stripTrailing();
        } finally {
            visited.remove(absolute);
        }
    }

    private static String warning(String reason, Path path) {
        return "<!-- @include " + reason + ": " + path + " -->";
    }
}
