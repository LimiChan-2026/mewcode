package com.mewcode.worktree;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** Best-effort setup for files intentionally not shared by Git worktrees. */
final class PostCreationSetup {
    private PostCreationSetup() { }

    static void run(Path repoRoot, Path worktree, List<String> symlinkDirs) {
        step("local config", () -> copyLocalConfigs(repoRoot, worktree));
        step("git hooks", () -> setupGitHooks(repoRoot, worktree));
        step("large directories", () -> symlinkLargeDirs(repoRoot, worktree, symlinkDirs));
        step("worktree include", () -> copyIncludedIgnored(repoRoot, worktree));
    }

    private static void copyLocalConfigs(Path root, Path target) throws IOException {
        for (String file : List.of(".mewcode/config.yaml", ".mewcode/settings.local.yaml")) {
            Path source = root.resolve(file);
            Path destination = target.resolve(file);
            if (Files.isRegularFile(source) && !Files.exists(destination)) {
                Files.createDirectories(destination.getParent());
                Files.copy(source, destination);
            }
        }
    }

    private static void setupGitHooks(Path root, Path target) throws IOException {
        Path hooks = root.resolve(".husky");
        String configured = Files.isDirectory(hooks) ? hooks.toAbsolutePath().toString() : "";
        if (configured.isBlank()) {
            try { configured = GitHelper.runGit(root, "config", "--get", "core.hooksPath"); }
            catch (IOException ignored) { return; }
            Path possible = Path.of(configured);
            if (!possible.isAbsolute()) configured = root.resolve(possible).normalize().toString();
        }
        if (!configured.isBlank()) GitHelper.runGit(target, "config", "core.hooksPath", configured);
    }

    private static void symlinkLargeDirs(Path root, Path target, List<String> dirs) throws IOException {
        for (String name : dirs) {
            Path source = root.resolve(name);
            Path destination = target.resolve(name);
            if (Files.exists(source) && !Files.exists(destination)) {
                Files.createSymbolicLink(destination, source.toAbsolutePath());
            }
        }
    }

    private static void copyIncludedIgnored(Path root, Path target) throws IOException {
        Path include = root.resolve(".worktreeinclude");
        if (!Files.isRegularFile(include)) return;
        List<String> patterns = Files.readAllLines(include).stream().map(String::trim)
                .filter(value -> !value.isEmpty() && !value.startsWith("#")).toList();
        if (patterns.isEmpty()) return;
        String output = GitHelper.runGit(root, "ls-files", "--others", "--ignored", "--exclude-standard", "--directory");
        for (String entry : output.lines().map(value -> value.replace('\\', '/')).toList()) {
            String normalized = entry.endsWith("/") ? entry.substring(0, entry.length() - 1) : entry;
            boolean selected = patterns.stream().anyMatch(pattern -> FileSystems.getDefault()
                    .getPathMatcher("glob:" + pattern).matches(Path.of(normalized)));
            Path source = root.resolve(normalized);
            if (selected && Files.isRegularFile(source)) {
                Path destination = target.resolve(normalized);
                Files.createDirectories(destination.getParent());
                Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void step(String name, ThrowingRunnable action) {
        try { action.run(); }
        catch (Exception error) { System.err.println("worktree: setup " + name + ": " + error.getMessage()); }
    }

    @FunctionalInterface private interface ThrowingRunnable { void run() throws Exception; }
}
