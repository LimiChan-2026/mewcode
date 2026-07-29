package com.mewcode.team.backend.inprocess;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.task.Manager;
import com.mewcode.task.Status;
import com.mewcode.team.backend.SpawnRequest;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InProcessBackendTest {
    @Test
    void spawnUsesRequestedAgentIdAndRunsToCompletion() throws Exception {
        try (Manager tasks = new Manager()) {
            Agent agent = Agent.builder()
                    .client(new ReplyClient())
                    .registry(new ToolRegistry())
                    .allowedTools(List.of())
                    .subAgent("alice", false)
                    .build();
            var result = new InProcessBackend(tasks).spawn(new SpawnRequest(
                    "demo", "alice", "agent-explicit", "", "", "general-purpose",
                    "inherit", "do work", false, agent,
                    new ConversationManager(), tasks));

            assertEquals("", result.paneId());
            assertEquals("agent-explicit", result.agentId());
            var task = tasks.get("agent-explicit").orElseThrow();
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (task.status() == Status.RUNNING && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(Status.COMPLETED, task.status());
            assertEquals("done", task.result());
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
