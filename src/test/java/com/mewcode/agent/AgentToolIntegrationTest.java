package com.mewcode.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.permission.Mode;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.subagent.Catalog;
import com.mewcode.task.Manager;
import com.mewcode.task.Status;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentToolIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void mainAgentReceivesDefinitionChildFinalText(@TempDir Path root) throws Exception {
        try (Manager manager = new Manager()) {
            DefinitionClient client = new DefinitionClient();
            ToolRegistry registry = ToolRegistry.createDefault();
            Agent parent = new Agent(client, registry, "test", PermissionEngine.create(root));
            AgentTool tool = new AgentTool(Catalog.load(root), manager, parent, true);
            registry.register(tool);
            ConversationManager conversation = new ConversationManager();
            conversation.addUserMessage("delegate");

            collect(parent.run(conversation, Mode.BYPASS, new CancelToken()));

            String toolResult = conversation.getMessages().stream()
                    .flatMap(message -> message.toolResults().stream())
                    .filter(result -> result.toolCallId().equals("delegate"))
                    .findFirst().orElseThrow().content();
            assertEquals("explore-result", toolResult);
            assertEquals("main-final", conversation.getMessages().getLast().content());
            assertTrue(client.childRequest.get().tools().stream()
                    .noneMatch(definition -> definition.name().equals("Agent")));
        }
    }

    @Test
    void forkChildKeepsAgentToolButNestedCallIsBlocked(@TempDir Path root) throws Exception {
        try (Manager manager = new Manager()) {
            ForkClient client = new ForkClient();
            ToolRegistry registry = ToolRegistry.createDefault();
            Agent parent = new Agent(client, registry, "test", PermissionEngine.create(root));
            registry.register(new AgentTool(Catalog.load(root), manager, parent, true));
            ConversationManager conversation = new ConversationManager();
            conversation.addUserMessage("fork");

            collect(parent.run(conversation, Mode.BYPASS, new CancelToken()));
            String launchJson = conversation.getMessages().stream()
                    .flatMap(message -> message.toolResults().stream())
                    .filter(result -> result.toolCallId().equals("fork-call"))
                    .findFirst().orElseThrow().content();
            String taskId = JSON.readTree(launchJson).path("task_id").asText();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (manager.get(taskId).orElseThrow().status() == Status.RUNNING
                    && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }

            var task = manager.get(taskId).orElseThrow();
            assertEquals(Status.COMPLETED, task.status());
            assertTrue(task.result().startsWith("Scope:"));
            assertTrue(client.forkRequest.get().tools().stream()
                    .anyMatch(definition -> definition.name().equals("Agent")));
            assertEquals(client.mainRequest.get().system().stable(),
                    client.forkRequest.get().system().stable());
            assertTrue(task.conversation().getMessages().stream()
                    .flatMap(message -> message.toolResults().stream())
                    .anyMatch(result -> result.content().contains("Fork 子 Agent 不能再启动 Agent")));
        }
    }

    private static List<AgentEvent> collect(BlockingQueue<AgentEvent> events) throws Exception {
        List<AgentEvent> result = new ArrayList<>();
        while (true) {
            AgentEvent event = events.poll(5, TimeUnit.SECONDS);
            if (event == null) throw new AssertionError("agent did not finish");
            result.add(event);
            if (event instanceof AgentEvent.Done || event instanceof AgentEvent.Failed) return result;
        }
    }

    private static StreamEvent tool(String id, String arguments) {
        return new StreamEvent.ToolCallComplete(new ToolCall(id, "Agent", arguments));
    }

    private static BlockingQueue<StreamEvent> events(StreamEvent... values) {
        BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
        queue.addAll(List.of(values));
        return queue;
    }

    private static final class DefinitionClient implements LlmClient {
        private final AtomicInteger mainRequests = new AtomicInteger();
        private final AtomicReference<Request> childRequest = new AtomicReference<>();

        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            if (request.system().stable().contains("文件搜索专家")) {
                childRequest.set(request);
                return events(new StreamEvent.TextDelta("explore-result"),
                        new StreamEvent.StreamEnd("stop", 0, 0));
            }
            return mainRequests.incrementAndGet() == 1
                    ? events(tool("delegate", """
                            {"prompt":"inspect","description":"inspect","subagent_type":"Explore"}
                            """), new StreamEvent.StreamEnd("tool_calls", 0, 0))
                    : events(new StreamEvent.TextDelta("main-final"),
                            new StreamEvent.StreamEnd("stop", 0, 0));
        }

        @Override public String model() { return "test"; }
    }

    private static final class ForkClient implements LlmClient {
        private final AtomicInteger mainRequests = new AtomicInteger();
        private final AtomicInteger forkRequests = new AtomicInteger();
        private final AtomicReference<Request> mainRequest = new AtomicReference<>();
        private final AtomicReference<Request> forkRequest = new AtomicReference<>();

        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            if (Fork.isForkContext(request.messages())) {
                forkRequest.set(request);
                return forkRequests.incrementAndGet() == 1
                        ? events(tool("nested", """
                                {"prompt":"nested","description":"nested","subagent_type":"Plan"}
                                """), new StreamEvent.StreamEnd("tool_calls", 0, 0))
                        : events(new StreamEvent.TextDelta("Scope: nested launch was blocked"),
                                new StreamEvent.StreamEnd("stop", 0, 0));
            }
            mainRequest.compareAndSet(null, request);
            return mainRequests.incrementAndGet() == 1
                    ? events(tool("fork-call", """
                            {"prompt":"try nested","description":"fork work","name":"fork-worker"}
                            """), new StreamEvent.StreamEnd("tool_calls", 0, 0))
                    : events(new StreamEvent.TextDelta("main-continued"),
                            new StreamEvent.StreamEnd("stop", 0, 0));
        }

        @Override public String model() { return "test"; }
    }
}
