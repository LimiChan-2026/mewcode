package com.mewcode.team;

import com.mewcode.task.Manager;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.registry.AgentNameRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamManagerTest {
    @TempDir Path temp;

    @Test
    void createsSanitizesPersistsAndSuffixesTeams() throws Exception {
        Path home = temp.resolve("home");
        Path project = temp.resolve("project");
        Files.createDirectories(project);
        try (Manager tasks = new Manager()) {
            TeamManager manager = new TeamManager(
                    home, project, null, tasks, new AgentNameRegistry());
            assertNotNull(manager);

            Team demo = manager.create("demo", "");
            Team sanitized = manager.create("foo bar/baz", "");
            Team duplicate = manager.create("demo", "");

            assertTrue(Files.isRegularFile(
                    home.resolve(".mewcode/teams/demo/config.json")));
            assertEquals("foo-bar-baz", sanitized.sanitizedName());
            assertTrue(Files.isDirectory(
                    home.resolve(".mewcode/teams/foo-bar-baz")));
            assertEquals("demo-2", duplicate.sanitizedName());
            assertEquals("demo", demo.sanitizedName());
        }
    }

    @Test
    void rosterMutationReloadsDiskAndPreservesConcurrentMember() throws Exception {
        Path home = temp.resolve("home");
        Path project = temp.resolve("project");
        Files.createDirectories(project);
        try (Manager firstTasks = new Manager(); Manager secondTasks = new Manager()) {
            TeamManager first = new TeamManager(
                    home, project, null, firstTasks, new AgentNameRegistry());
            Team firstView = first.create("demo", "");
            TeamManager second = new TeamManager(
                    home, project, null, secondTasks, new AgentNameRegistry());
            Team staleView = second.get("demo").orElseThrow();

            firstView.addMember(new TeammateInfo(
                    "alice", "agent-123", "general-purpose", "inherit",
                    "", "", BackendType.IN_PROCESS, "", true, false, ""));
            assertTrue(staleView.setMemberActive("alice", false));

            TeamManager reloaded = new TeamManager(
                    home, project, null, secondTasks, new AgentNameRegistry());
            TeammateInfo alice = reloaded.get("demo").orElseThrow()
                    .memberByName("alice").orElseThrow();
            assertFalse(alice.isActive());
        }
    }

    @Test
    void corruptTeamIsSkippedWithoutPreventingStartup() throws Exception {
        Path home = temp.resolve("home");
        Path corrupt = home.resolve(".mewcode/teams/broken");
        Files.createDirectories(corrupt);
        Files.writeString(corrupt.resolve("config.json"), "{not-json");
        try (Manager tasks = new Manager()) {
            TeamManager manager = new TeamManager(
                    home, temp, null, tasks, new AgentNameRegistry());
            assertTrue(manager.list().isEmpty());
        }
    }

    @Test
    void completedInProcessMemberBecomesIdleAndNotifiesLead() throws Exception {
        Path home = temp.resolve("callback-home");
        AgentNameRegistry registry = new AgentNameRegistry();
        try (Manager tasks = new Manager()) {
            TeamManager manager = new TeamManager(
                    home, temp, null, tasks, registry);
            Team team = manager.create("demo", "");
            team.addMember(new TeammateInfo(
                    "alice", "agent-123", "general-purpose", "inherit",
                    "", "", BackendType.IN_PROCESS, "", true, false, ""));
            registry.register("alice", "agent-123");

            manager.handleTaskDone("agent-123");

            assertFalse(team.memberByName("alice").orElseThrow().isActive());
            assertTrue(new Mailbox(team.mailboxDir()).read("lead").stream()
                    .anyMatch(message -> message.summary().equals("alice idle")));
        }
    }
}
