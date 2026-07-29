package com.mewcode.prompt;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Dynamic, non-cacheable context about the local execution environment. */
public record Environment(String workingDir, String platform, String date, String gitStatus,
                          String version, String model) {
    public Environment {
        workingDir = valueOrEmpty(workingDir);
        platform = valueOrEmpty(platform);
        date = valueOrEmpty(date);
        gitStatus = valueOrEmpty(gitStatus);
        version = valueOrEmpty(version);
        model = valueOrEmpty(model);
    }

    public static Environment gather(String version, String model) {
        String workingDir = valueOrEmpty(java.lang.System.getProperty("user.dir"));
        String platform = valueOrEmpty(java.lang.System.getProperty("os.name"));
        return new Environment(workingDir, platform, LocalDate.now().toString(), resolveGitStatus(workingDir), version, model);
    }

    public String render() {
        List<String> lines = new ArrayList<>();
        append(lines, "Working directory", workingDir);
        append(lines, "Platform", platform);
        append(lines, "Date", date);
        append(lines, "Git status", gitStatus);
        append(lines, "MewCode version", version);
        append(lines, "Model", model);
        return lines.isEmpty() ? "" : "Environment:\n" + String.join("\n", lines);
    }

    private static String resolveGitStatus(String workingDir) {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder("git", "status", "--porcelain")
                    .redirectErrorStream(true);
            if (!workingDir.isBlank()) builder.directory(Path.of(workingDir).toFile());
            process = builder.start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "";
            }
            if (process.exitValue() != 0) return "";
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (output.isEmpty()) return "clean";
            long changed = output.lines().count();
            return changed + " changed file" + (changed == 1 ? "" : "s");
        } catch (Exception ignored) {
            if (ignored instanceof InterruptedException) Thread.currentThread().interrupt();
            return "";
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private static void append(List<String> lines, String key, String value) {
        if (!value.isBlank()) lines.add(key + ": " + value);
    }

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }
}
