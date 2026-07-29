package com.mewcode.worktree;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

final class GitHelper {
    private GitHelper() { }

    static ProcessBuilder gitProcess(Path directory, String... args) {
        String[] command = new String[args.length + 1];
        command[0] = "git";
        System.arraycopy(args, 0, command, 1, args.length);
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile());
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GIT_ASKPASS", "");
        builder.redirectInput(ProcessBuilder.Redirect.from(new File(
                System.getProperty("os.name", "").startsWith("Windows") ? "NUL" : "/dev/null")));
        return builder;
    }

    static String runGit(Path directory, String... args) throws IOException {
        try {
            Process process = gitProcess(directory, args).start();
            String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            int exit = process.waitFor();
            if (exit != 0) throw new IOException("git " + String.join(" ", args) + " 失败：" + stderr.strip());
            return stdout.strip();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("git 命令被中断", error);
        }
    }

    static boolean hasWorktreeChanges(Path path, String baseCommit) {
        try {
            if (!runGit(path, "status", "--porcelain").isBlank()) return true;
            return Integer.parseInt(runGit(path, "rev-list", "--count", baseCommit + "..HEAD").trim()) > 0;
        } catch (Exception ignored) { return true; }
    }

    /** Resolves a linked worktree HEAD without starting a git process. */
    static Optional<String> resolveHeadShaFromFS(Path worktreePath) {
        try {
            Path dotGit = worktreePath.resolve(".git");
            Path gitDir;
            if (Files.isDirectory(dotGit)) gitDir = dotGit;
            else {
                String line = Files.readString(dotGit).trim();
                if (!line.startsWith("gitdir:")) return Optional.empty();
                Path raw = Path.of(line.substring("gitdir:".length()).trim());
                gitDir = raw.isAbsolute() ? raw : dotGit.getParent().resolve(raw).normalize();
            }
            String head = Files.readString(gitDir.resolve("HEAD")).trim();
            if (head.matches("[0-9a-fA-F]{40}")) return Optional.of(head);
            if (!head.startsWith("ref:")) return Optional.empty();
            String ref = head.substring(4).trim();
            Path refFile = gitDir.resolve(ref);
            if (Files.isRegularFile(refFile)) return Optional.of(Files.readString(refFile).trim());
            Path common = gitDir.resolve("commondir");
            if (Files.isRegularFile(common)) {
                Path commonDir = gitDir.resolve(Files.readString(common).trim()).normalize();
                refFile = commonDir.resolve(ref);
                if (Files.isRegularFile(refFile)) return Optional.of(Files.readString(refFile).trim());
                Path packed = commonDir.resolve("packed-refs");
                if (Files.isRegularFile(packed)) {
                    return Files.lines(packed).filter(line -> line.endsWith(" " + ref))
                            .map(line -> line.substring(0, line.indexOf(' '))).findFirst();
                }
            }
        } catch (Exception ignored) { }
        return Optional.empty();
    }
}
