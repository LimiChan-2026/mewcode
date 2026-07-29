package com.mewcode.team;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentTool;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.subagent.Catalog;
import com.mewcode.task.Manager;
import com.mewcode.task.Status;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.worktree.WorktreeManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentToolTeamIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path temp;

    @Test
    void teamLaunchUsesBackendWorktreeRosterAndRequestedIdentity() throws Exception {
        Path repository = temp.resolve("repository");
        initializeRepository(repository);
        WorktreeManager worktrees = new WorktreeManager(repository);
        AgentNameRegistry names = new AgentNameRegistry();
        try (Manager tasks = new Manager()) {
            TeamManager teams = new TeamManager(
                    temp.resolve("home"), repository, worktrees, tasks, names,
                    BackendType.IN_PROCESS);
            tasks.onTaskDone(teams::handleTaskDone);
            Team team = teams.create("demo", "");

            ToolRegistry registry = ToolRegistry.createDefault();
            Agent parent = Agent.builder()
                    .client(new ReplyClient())
                    .registry(registry)
                    .permissions(PermissionEngine.create(repository))
                    .build();
            AgentTool tool = new AgentTool(
                    Catalog.load(repository), tasks, parent, true,
                    ignored -> null, worktrees, teams);
            registry.register(tool);

            var result = tool.execute(Map.of(
                    "teamName", "demo",
                    "prompt", "inspect the worktree",
                    "description", "team launch",
                    "subagent_type", "general-purpose",
                    "name", "alice"));
            assertFalse(result.isError(), result.content());
            JsonNode response = JSON.readTree(result.content());
            assertEquals("alice", response.path("memberName").asText());
            assertEquals("in-process", response.path("backend").asText());
            String agentId = response.path("agentId").asText();
            assertTrue(agentId.startsWith("agent-"));

            awaitTerminal(tasks, agentId);
            TeammateInfo alice = team.memberByName("alice").orElseThrow();
            assertEquals(agentId, alice.agentId());
            assertEquals(BackendType.IN_PROCESS, alice.backendType());
            assertTrue(alice.worktreePath().replace('\\', '/')
                    .endsWith("/.mewcode/worktrees/team-demo+alice"));
            assertTrue(Files.isDirectory(Path.of(alice.worktreePath())));
            assertTrue(Files.readString(team.configPath()).contains("\"alice\""));
            assertFalse(alice.isActive());

            teams.delete("demo", true);
            assertFalse(Files.exists(Path.of(alice.worktreePath())));
        }
    }

    private static void awaitTerminal(Manager tasks, String id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (tasks.get(id).orElseThrow().status() == Status.RUNNING
                && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(Status.COMPLETED, tasks.get(id).orElseThrow().status());
    }

    private static void initializeRepository(Path repository) throws Exception {
        Files.createDirectories(repository);
        run(repository, "git", "init");
        Files.writeString(repository.resolve("README.md"), "demo");
        run(repository, "git", "add", "README.md");
        run(repository, "git", "-c", "user.name=MewCode Test",
                "-c", "user.email=mewcode@example.invalid",
                "commit", "-m", "initial");
    }

    private static void run(Path directory, String... command) throws Exception {
        Process process = new ProcessBuilder(command)
                .directory(directory.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new AssertionError(String.join(" ", command) + "\n" + output);
        }
    }

    private static final class ReplyClient implements LlmClient {
        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
            events.add(new StreamEvent.TextDelta("done"));
            events.add(new StreamEvent.StreamEnd("stop", 0, 0));
            return events;
        }
        @Override public String model() { return "test"; }
    }
}
