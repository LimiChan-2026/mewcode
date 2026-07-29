package com.mewcode.permission;

import com.mewcode.llm.ToolCall;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionEngineTest {
    @TempDir Path root;

    @Test void blacklistedCommandsRemainDeniedEvenInBypassMode() {
        PermissionEngine engine = PermissionEngine.create(root);
        assertEquals(Decision.DENY, engine.check(Mode.BYPASS, bash("rm -rf /"), false).decision());
        assertEquals(Decision.DENY, engine.check(Mode.BYPASS, bash("dd if=/dev/zero of=/dev/sda"), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, bash("git status"), false).decision());
    }

    @Test void sandboxRejectsOutsideAndAllowsNestedNewProjectPath() throws Exception {
        PermissionEngine engine = PermissionEngine.create(root);
        Path outside = root.getParent().resolve("outside.txt").toAbsolutePath();
        assertEquals(Decision.DENY, engine.check(Mode.BYPASS, write(outside.toString()), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, write("generated/a/b/new.txt"), false).decision());

        Path externalDirectory = Files.createTempDirectory("mewcode-external");
        Path link = root.resolve("outside-link");
        try {
            Files.createSymbolicLink(link, externalDirectory);
            assertEquals(Decision.DENY, engine.check(Mode.BYPASS, write("outside-link/x.txt"), false).decision());
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException ignored) {
            // Windows without symlink permission cannot construct this test fixture.
        }
    }

    @Test void configuredRulesSupportGlobDenyPriorityAndLayerPriority() throws Exception {
        settings("""
                permissions:
                  allow:
                    - "Write(src/**)"
                    - "Bash(git status)"
                  deny:
                    - "Bash(git push)"
                """);
        PermissionEngine engine = PermissionEngine.create(root, true);
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, write("src/a/b.java"), false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, write("docs/x.txt"), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, bash("git status"), false).decision());
        assertEquals(Decision.DENY, engine.check(Mode.BYPASS, bash("git push"), false).decision());

        settings("""
                permissions:
                  allow:
                    - "Bash(git *)"
                  deny:
                    - "Bash(git push)"
                """);
        engine = PermissionEngine.create(root, true);
        assertEquals(Decision.DENY, engine.check(Mode.BYPASS, bash("git push"), false).decision());
    }

    @Test void modeMatrixAndSafeDefaultsAreApplied() {
        PermissionEngine engine = PermissionEngine.create(root);
        ToolCall read = new ToolCall("r", "ReadFile", "{\"path\":\"README.md\"}");
        ToolCall write = write("file.txt");
        ToolCall command = bash("git status");
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, read, true).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, write, false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, command, false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.ACCEPT_EDITS, write, false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.ACCEPT_EDITS, command, false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.PLAN, write, false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, command, false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, new ToolCall("u", "unknown", "{}"), false).decision());
        assertEquals(Decision.DENY, engine.check(Mode.DEFAULT, new ToolCall("bad", "ReadFile", "{"), true).decision());
    }

    @Test void localModeAndPersistentAllowSurviveReload() throws Exception {
        settings("""
                defaultMode: acceptEdits
                permissions:
                  allow: []
                  deny: []
                """);
        PermissionEngine engine = PermissionEngine.create(root, true);
        assertEquals(Mode.ACCEPT_EDITS, engine.startMode());
        ToolCall write = write("saved/file.txt");
        assertEquals(Decision.ALLOW, engine.check(Mode.ACCEPT_EDITS, write, false).decision());
        engine.persistLocalAllow(write);
        String saved = Files.readString(root.resolve(".mewcode/settings.local.yaml"))
                .replace('\\', '/');
        assertTrue(saved.contains("Write("));
        assertTrue(saved.contains("/saved/file.txt)"));
        assertEquals(Decision.ALLOW, PermissionEngine.create(root, true)
                .check(Mode.DEFAULT, write, false).decision());
    }

    @Test void untrustedRepositoryPermissionSettingsAreIgnored() throws Exception {
        settings("""
                defaultMode: bypass
                permissions:
                  allow:
                    - "Bash(*)"
                """);
        PermissionEngine untrusted = PermissionEngine.create(root);
        assertEquals(Mode.DEFAULT, untrusted.startMode());
        assertEquals(Decision.ASK,
                untrusted.check(Mode.DEFAULT, bash("echo hello"), false).decision());

        PermissionEngine trusted = PermissionEngine.create(root, true);
        assertEquals(Mode.BYPASS, trusted.startMode());
        assertEquals(Decision.ALLOW,
                trusted.check(Mode.DEFAULT, bash("echo hello"), false).decision());
    }

    @Test void worktreeApprovalAndPersistentRuleBindToExactExecutionRoot()
            throws Exception {
        Path main = root.resolve("main");
        Path sibling = root.resolve("worktree");
        Files.createDirectories(main);
        Files.createDirectories(sibling);
        PermissionEngine engine = PermissionEngine.create(main);
        ToolCall relativeWrite = write("generated.txt");

        PermissionEngine.CheckResult ask = engine.check(
                Mode.DEFAULT, relativeWrite, false, sibling);
        assertEquals(Decision.ASK, ask.decision());
        assertTrue(ask.reason().contains(sibling.toRealPath().toString()));
        assertEquals(Decision.ALLOW,
                engine.check(Mode.BYPASS, relativeWrite, false, sibling).decision());
        assertEquals(Decision.DENY,
                engine.check(Mode.BYPASS,
                        write(main.resolve("generated.txt").toString()),
                        false, sibling).decision());

        engine.persistLocalAllow(relativeWrite, sibling);
        assertEquals(Decision.ALLOW,
                engine.check(Mode.DEFAULT, relativeWrite, false, sibling).decision());
        assertEquals(Decision.ASK,
                engine.check(Mode.DEFAULT, relativeWrite, false, main).decision());

        Path link = sibling.resolve("main-link");
        try {
            Files.createSymbolicLink(link, main);
            assertEquals(Decision.DENY, engine.check(
                    Mode.BYPASS, write("main-link/escape.txt"), false, sibling).decision());
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException ignored) {
            // Windows without symlink privileges cannot create this fixture.
        }
    }

    private void settings(String content) throws Exception {
        Path directory = root.resolve(".mewcode");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("settings.local.yaml"), content);
    }

    private static ToolCall bash(String command) {
        return new ToolCall("bash", "Bash", "{\"command\":\"" + command.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}");
    }

    private static ToolCall write(String path) {
        return new ToolCall("write", "WriteFile", "{\"path\":\"" + path.replace("\\", "\\\\") + "\",\"content\":\"x\"}");
    }
}
