package com.mewcode.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.subagent.Catalog;
import com.mewcode.task.Manager;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentToolTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void exposesStableSchemaAndValidation(@TempDir Path root) {
        try (Manager manager = new Manager()) {
            AgentTool tool = tool(root, manager, new ReplyClient(), true);
            assertEquals("Agent", tool.name());
            assertEquals(List.of("prompt", "description"),
                    tool.schema().get("required"));
            Map<?, ?> properties = (Map<?, ?>) tool.schema().get("properties");
            assertTrue(properties.keySet().containsAll(List.of(
                    "prompt", "description", "subagent_type", "model",
                    "run_in_background", "name")));
            assertTrue(tool.timeout().compareTo(Duration.ofSeconds(120)) > 0);
            assertTrue(tool.execute(Map.of()).isError());
            assertTrue(tool.execute(Map.of(
                    "prompt", "work", "description", "test",
                    "subagent_type", "missing")).isError());
        }
    }

    @Test
    void definitionRunReturnsFinalTextAndFiltersAgentTool(@TempDir Path root) {
        try (Manager manager = new Manager()) {
            ReplyClient client = new ReplyClient();
            ToolRegistry registry = ToolRegistry.createDefault();
            Catalog catalog = Catalog.load(root);
            Agent parent = parent(client, registry, root);
            AgentTool tool = new AgentTool(catalog, manager, parent, true);
            registry.register(tool);

            var result = tool.execute(Map.of(
                    "prompt", "inspect",
                    "description", "inspect files",
                    "subagent_type", "Explore"));
            assertFalse(result.isError());
            assertEquals("child-result", result.content());
            assertTrue(client.lastRequest.get().tools().stream()
                    .noneMatch(definition -> definition.name().equals("Agent")));
            assertTrue(client.lastRequest.get().system().stable().contains("文件搜索专家"));
        }
    }

    @Test
    void explicitBackgroundReturnsTaskIdImmediately(@TempDir Path root) throws Exception {
        try (Manager manager = new Manager()) {
            AgentTool tool = tool(root, manager, new ReplyClient(), true);
            var result = tool.execute(Map.of(
                    "prompt", "work",
                    "description", "background work",
                    "subagent_type", "general-purpose",
                    "run_in_background", true,
                    "name", "worker"));
            assertFalse(result.isError());
            JsonNode json = JSON.readTree(result.content());
            assertEquals("async_launched", json.path("status").asText());
            String id = json.path("task_id").asText();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (manager.get(id).orElseThrow().status() == com.mewcode.task.Status.RUNNING
                    && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(com.mewcode.task.Status.COMPLETED,
                    manager.get(id).orElseThrow().status());
        }
    }

    @Test
    void disabledBackgroundRejectsExplicitAndForkModes(@TempDir Path root) {
        try (Manager manager = new Manager()) {
            AgentTool tool = tool(root, manager, new ReplyClient(), false);
            assertTrue(tool.execute(Map.of(
                    "prompt", "work", "description", "background",
                    "subagent_type", "general-purpose",
                    "run_in_background", true)).isError());
            assertTrue(tool.execute(Map.of(
                    "prompt", "fork", "description", "fork")).isError());
        }
    }

    @Test
    void modelOverrideUsesConfiguredResolver(@TempDir Path root) {
        try (Manager manager = new Manager()) {
            ReplyClient parentClient = new ReplyClient();
            LlmClient opusClient = new LlmClient() {
                @Override public BlockingQueue<StreamEvent> stream(Request request) {
                    BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
                    events.add(new StreamEvent.TextDelta("opus-result"));
                    events.add(new StreamEvent.StreamEnd("stop", 0, 0));
                    return events;
                }
                @Override public String model() { return "opus-model"; }
            };
            ToolRegistry registry = ToolRegistry.createDefault();
            Agent parent = parent(parentClient, registry, root);
            AgentTool tool = new AgentTool(
                    Catalog.load(root), manager, parent, true,
                    alias -> "opus".equals(alias) ? opusClient : null);
            registry.register(tool);

            var result = tool.execute(Map.of(
                    "prompt", "work", "description", "model override",
                    "subagent_type", "general-purpose", "model", "opus"));
            assertEquals("opus-result", result.content());
        }
    }

    private static AgentTool tool(Path root, Manager manager, LlmClient client, boolean background) {
        ToolRegistry registry = ToolRegistry.createDefault();
        Agent parent = parent(client, registry, root);
        AgentTool tool = new AgentTool(Catalog.load(root), manager, parent, background);
        registry.register(tool);
        return tool;
    }

    private static Agent parent(LlmClient client, ToolRegistry registry, Path root) {
        return Agent.builder().client(client).registry(registry)
                .permissions(PermissionEngine.create(root)).build();
    }

    private static final class ReplyClient implements LlmClient {
        private final AtomicReference<Request> lastRequest = new AtomicReference<>();
        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            lastRequest.set(request);
            BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
            queue.add(new StreamEvent.TextDelta("child-result"));
            queue.add(new StreamEvent.StreamEnd("stop", 0, 0));
            return queue;
        }
        @Override public String model() { return "test"; }
    }
}
