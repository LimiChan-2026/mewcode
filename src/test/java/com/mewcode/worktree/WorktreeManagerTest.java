package com.mewcode.worktree;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorktreeManagerTest {
    @TempDir Path temp;

    @Test void createsNestedWorktreeAndProtectsChangesOnRemoval() throws Exception {
        initRepo(temp);
        WorktreeManager manager = new WorktreeManager(temp);
        Worktree tree = manager.create("team/alice", "HEAD", true);
        assertEquals(temp.resolve(".mewcode/worktrees/team+alice").toAbsolutePath(), tree.path());
        assertEquals("worktree-team+alice", tree.branch());
        assertFalse(Files.exists(tree.path().resolve("missing.txt")));

        manager.enter(tree.name());
        Files.writeString(tree.path().resolve("changed.txt"), "changed");
        assertThrows(WorktreeHasChangesException.class,
                () -> manager.exit(tree.name(), ExitAction.REMOVE, new ExitOptions(false)));
        assertEquals(tree.path(), manager.get(tree.name()).orElseThrow().path());
        manager.exit(tree.name(), ExitAction.REMOVE, new ExitOptions(true));
        assertFalse(Files.exists(tree.path()));
    }

    private static void initRepo(Path root) throws Exception {
        git(root, "init");
        git(root, "config", "user.email", "test@example.com");
        git(root, "config", "user.name", "Test User");
        Files.writeString(root.resolve("README.md"), "test\n");
        git(root, "add", "README.md");
        git(root, "commit", "-m", "initial");
    }

    private static void git(Path directory, String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = "git";
        System.arraycopy(args, 0, command, 1, args.length);
        Process process = new ProcessBuilder(command).directory(directory.toFile()).start();
        int exit = process.waitFor();
        if (exit != 0) throw new IOException(new String(process.getErrorStream().readAllBytes()));
    }
}
