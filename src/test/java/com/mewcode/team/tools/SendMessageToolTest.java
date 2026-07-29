package com.mewcode.team.tools;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.permission.Mode;
import com.mewcode.task.Manager;
import com.mewcode.task.Status;
import com.mewcode.team.BackendType;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SendMessageToolTest {
    @TempDir Path temp;

    @Test
    void resumesIdleInProcessMemberAndAppliesPlanApproval() throws Exception {
        AgentNameRegistry names = new AgentNameRegistry();
        try (Manager tasks = new Manager()) {
            TeamManager teams = new TeamManager(
                    temp.resolve("home"), temp, null, tasks, names);
            var team = teams.create("demo", "");
            var member = new TeammateInfo(
                    "alice", "agent-123", "general-purpose", "inherit",
                    "", "", BackendType.IN_PROCESS, "", true, true, "");
            team.addMember(member);
            names.register("alice", "agent-123");

            BlockingSecondClient client = new BlockingSecondClient();
            Agent agent = Agent.builder()
                    .client(client)
                    .registry(new ToolRegistry())
                    .permissionMode(Mode.PLAN)
                    .subAgent("alice", false)
                    .build();
            tasks.launchWithId("agent-123", agent, new ConversationManager(),
                    "alice", "initial");
            awaitStatus(tasks, "agent-123", Status.COMPLETED);

            SendMessageTool tool = new SendMessageTool(teams);
            var resumed = tool.execute(Map.of(
                    "teamName", "demo",
                    "to", "alice",
                    "summary", "continue task",
                    "message", "second task"));
            assertFalse(resumed.isError());
            assertTrue(client.secondStarted.await(2, TimeUnit.SECONDS));
            assertEquals(Status.RUNNING, tasks.get("agent-123").orElseThrow().status());
            assertTrue(new Mailbox(team.mailboxDir()).read("agent-123").stream()
                    .anyMatch(message -> message.content().equals("second task")));

            client.releaseSecond.countDown();
            awaitStatus(tasks, "agent-123", Status.COMPLETED);
            var approved = tool.execute(Map.of(
                    "teamName", "demo",
                    "to", "alice",
                    "type", MessageType.PLAN_APPROVAL_RESPONSE.wireValue(),
                    "payload", Map.of("approve", true)));
            assertFalse(approved.isError());
            assertEquals(Mode.DEFAULT, agent.permissionMode());
        }
    }

    private static void awaitStatus(Manager tasks, String id, Status expected)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (tasks.get(id).orElseThrow().status() != expected
                && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(expected, tasks.get(id).orElseThrow().status());
    }

    private static final class BlockingSecondClient implements LlmClient {
        private final AtomicInteger calls = new AtomicInteger();
        private final CountDownLatch secondStarted = new CountDownLatch(1);
        private final CountDownLatch releaseSecond = new CountDownLatch(1);

        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            if (calls.incrementAndGet() == 2) {
                secondStarted.countDown();
                try {
                    if (!releaseSecond.await(3, TimeUnit.SECONDS)) {
                        throw new AssertionError("second turn was not released");
                    }
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                }
            }
            BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
            events.add(new StreamEvent.TextDelta("done"));
            events.add(new StreamEvent.StreamEnd("stop", 0, 0));
            return events;
        }

        @Override public String model() { return "test"; }
    }
}
