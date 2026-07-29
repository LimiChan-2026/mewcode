package com.mewcode.worktree;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/** Lifecycle manager for the repository-local worktree copies used by isolated agents. */
public final class WorktreeManager {
    private static final List<String> DEFAULT_SYMLINK_DIRS = List.of("node_modules", ".venv", "vendor");
    private final Path repoRoot;
    private final Path worktreeDir;
    private final Path sessionFile;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Worktree> active = new HashMap<>();
    private WorktreeSession currentSession;

    public WorktreeManager(Path repoRoot) throws IOException {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        String topLevel = GitHelper.runGit(this.repoRoot, "rev-parse", "--show-toplevel");
        if (!this.repoRoot.equals(Path.of(topLevel).toAbsolutePath().normalize())) {
            throw new IOException("worktree 根目录必须是 Git 仓库根目录");
        }
        this.worktreeDir = this.repoRoot.resolve(".mewcode/worktrees");
        this.sessionFile = this.repoRoot.resolve(".mewcode/worktree_session.json");
        Files.createDirectories(worktreeDir);
        loadSession();
        restoreActive();
    }

    public Worktree create(String name, String baseRef, boolean manual) throws IOException {
        WorktreeSlug.validate(name);
        lock.lock();
        try {
            if (active.containsKey(name)) throw new IOException("worktree 已存在：" + name);
            String flat = WorktreeSlug.flatten(name);
            Path path = worktreeDir.resolve(flat);
            String branch = "worktree-" + flat;
            if (Files.exists(path)) {
                String head = GitHelper.resolveHeadShaFromFS(path)
                        .orElseThrow(() -> new IOException("无法快速恢复已有 worktree：" + path));
                Worktree recovered = new Worktree(name, path.toAbsolutePath(), branch, baseRef, head, Instant.now(), manual);
                active.put(name, recovered);
                return recovered;
            }
            try {
                GitHelper.runGit(repoRoot, "worktree", "add", "-B", branch, path.toString(),
                        baseRef == null || baseRef.isBlank() ? "HEAD" : baseRef);
            } catch (IOException error) {
                deleteIfEmpty(path);
                throw error;
            }
            PostCreationSetup.run(repoRoot, path, DEFAULT_SYMLINK_DIRS);
            String head = GitHelper.runGit(path, "rev-parse", "HEAD");
            Worktree created = new Worktree(name, path.toAbsolutePath(), branch,
                    baseRef == null || baseRef.isBlank() ? "HEAD" : baseRef, head, Instant.now(), manual);
            active.put(name, created);
            return created;
        } finally { lock.unlock(); }
    }

    public WorktreeSession enter(String name) throws IOException {
        lock.lock();
        try {
            Worktree worktree = require(name);
            String branch = safeGit("rev-parse", "--abbrev-ref", "HEAD");
            String head = safeGit("rev-parse", "HEAD");
            WorktreeSession session = new WorktreeSession(Path.of("").toAbsolutePath().normalize().toString(),
                    worktree.path().toString(), name, branch, head, UUID.randomUUID().toString(), false);
            currentSession = session;
            SessionStore.save(sessionFile, session);
            return session;
        } finally { lock.unlock(); }
    }

    public ExitReport exit(String name, ExitAction action, ExitOptions options) throws IOException {
        lock.lock();
        try {
            if (currentSession == null || !currentSession.worktreeName().equals(name)) {
                throw new IOException("只能退出当前 worktree 会话");
            }
            Worktree worktree = require(name);
            ExitOptions safeOptions = options == null ? new ExitOptions(false) : options;
            if (action == ExitAction.REMOVE && !safeOptions.discardChanges()
                    && GitHelper.hasWorktreeChanges(worktree.path(), worktree.headCommit())) {
                throw new WorktreeHasChangesException();
            }
            currentSession = null;
            SessionStore.save(sessionFile, null);
            if (action == ExitAction.REMOVE) removeUnchecked(worktree);
            return new ExitReport(action == ExitAction.REMOVE, worktree.path().toString(), worktree.branch());
        } finally { lock.unlock(); }
    }

    public void remove(String name, ExitOptions options) throws IOException {
        lock.lock();
        try {
            Worktree worktree = require(name);
            ExitOptions safeOptions = options == null ? new ExitOptions(false) : options;
            if (!safeOptions.discardChanges() && GitHelper.hasWorktreeChanges(worktree.path(), worktree.headCommit())) {
                throw new WorktreeHasChangesException();
            }
            if (currentSession != null && currentSession.worktreeName().equals(name)) {
                currentSession = null;
                SessionStore.save(sessionFile, null);
            }
            removeUnchecked(worktree);
        } finally { lock.unlock(); }
    }

    public AutoCleanupReport autoCleanup(String name) throws IOException {
        lock.lock();
        try {
            Worktree worktree = require(name);
            if (worktree.manual() || GitHelper.hasWorktreeChanges(worktree.path(), worktree.headCommit())) {
                return new AutoCleanupReport(true, worktree.path().toString(), worktree.branch());
            }
            removeUnchecked(worktree);
            return new AutoCleanupReport(false, worktree.path().toString(), worktree.branch());
        } finally { lock.unlock(); }
    }

    public List<String> sweepStale(Instant cutoff) {
        List<String> removed = new ArrayList<>();
        try (Stream<Path> entries = Files.list(worktreeDir)) {
            for (Path path : entries.filter(Files::isDirectory).toList()) {
                String name = path.getFileName().toString();
                if (!WorktreeNaming.EPHEMERAL_PATTERN.matcher(name).matches()) continue;
                if (Files.getLastModifiedTime(path).toInstant().isAfter(cutoff)) continue;
                if (currentSession != null && Path.of(currentSession.worktreePath()).equals(path.toAbsolutePath())) continue;
                String head = GitHelper.resolveHeadShaFromFS(path).orElse("HEAD");
                if (GitHelper.hasWorktreeChanges(path, head)) continue;
                try {
                    if (!GitHelper.runGit(path, "rev-list", "--max-count=1", "HEAD", "--not", "--remotes").isBlank()) continue;
                    lock.lock();
                    try {
                        Worktree wt = active.computeIfAbsent(name, ignored -> new Worktree(name, path.toAbsolutePath(),
                                "worktree-" + name, "HEAD", head, Instant.now(), false));
                        removeUnchecked(wt);
                        removed.add(name);
                    } finally { lock.unlock(); }
                } catch (Exception ignored) { /* fail closed: retain the worktree */ }
            }
        } catch (IOException ignored) { }
        return List.copyOf(removed);
    }

    public List<Worktree> list() {
        lock.lock();
        try { return active.values().stream().sorted(Comparator.comparing(Worktree::name)).toList(); }
        finally { lock.unlock(); }
    }

    public Optional<Worktree> get(String name) {
        lock.lock();
        try { return Optional.ofNullable(active.get(name)); }
        finally { lock.unlock(); }
    }

    public WorktreeSession currentSession() {
        lock.lock();
        try { return currentSession; }
        finally { lock.unlock(); }
    }

    public Path repoRoot() { return repoRoot; }

    private void loadSession() throws IOException {
        try { currentSession = SessionStore.load(sessionFile).orElse(null); }
        catch (IOException error) {
            System.err.println("worktree session 无法读取，已清空：" + error.getMessage());
            SessionStore.save(sessionFile, null);
            currentSession = null;
        }
        if (currentSession != null && !Files.isDirectory(Path.of(currentSession.worktreePath()))) {
            System.err.println("worktree session worktree 已不存在，已清空");
            SessionStore.save(sessionFile, null);
            currentSession = null;
        }
    }

    private void restoreActive() throws IOException {
        try (Stream<Path> entries = Files.list(worktreeDir)) {
            for (Path path : entries.filter(Files::isDirectory).toList()) {
                GitHelper.resolveHeadShaFromFS(path).ifPresent(head -> {
                    String flat = path.getFileName().toString();
                    active.put(flat, new Worktree(flat, path.toAbsolutePath(), "worktree-" + flat,
                            "HEAD", head, Instant.now(), false));
                });
            }
        }
    }

    private Worktree require(String name) throws IOException {
        Worktree worktree = active.get(name);
        if (worktree == null) throw new IOException("worktree 不存在：" + name);
        return worktree;
    }

    private void removeUnchecked(Worktree worktree) throws IOException {
        GitHelper.runGit(repoRoot, "worktree", "remove", "--force", worktree.path().toString());
        try { Thread.sleep(100); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        GitHelper.runGit(repoRoot, "branch", "-D", worktree.branch());
        active.remove(worktree.name());
    }

    private String safeGit(String... args) {
        try { return GitHelper.runGit(repoRoot, args); } catch (IOException ignored) { return ""; }
    }

    private static void deleteIfEmpty(Path path) {
        try { if (Files.isDirectory(path)) Files.delete(path); } catch (IOException ignored) { }
    }
}
