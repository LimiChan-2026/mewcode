package com.mewcode.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void listAndGetExposeTaskFields() throws Exception {
        try (Manager manager = new Manager()) {
            String id = manager.launch(agent(), new ConversationManager(), "worker", "work");
            awaitTerminal(manager, id);
            JsonNode list = JSON.readTree(new TaskListTool(manager).execute(Map.of()).content());
            assertEquals(id, list.get(0).path("id").asText());
            assertTrue(list.get(0).has("tool_count"));

            JsonNode get = JSON.readTree(new TaskGetTool(manager)
                    .execute(Map.of("task_id", id)).content());
            assertEquals("completed", get.path("status").asText());
            assertEquals("ok", get.path("result").asText());
            assertTrue(new TaskGetTool(manager)
                    .execute(Map.of("task_id", "missing")).isError());
        }
    }

    @Test
    void stopAndSendMessageDelegateToManager() throws Exception {
        try (Manager manager = new Manager()) {
            LlmClient waiting = new LlmClient() {
                @Override public BlockingQueue<StreamEvent> stream(Request request) {
                    return new LinkedBlockingQueue<>();
                }
                @Override public String model() { return "waiting"; }
            };
            String slow = manager.launch(agent(waiting), new ConversationManager(), "slow", "wait");
            assertFalse(new TaskStopTool(manager)
                    .execute(Map.of("task_id", slow)).isError());
            awaitTerminal(manager, slow);

            String ready = manager.launch(agent(), new ConversationManager(), "ready", "first");
            awaitTerminal(manager, ready);
            var resumed = new SendMessageTool(manager)
                    .execute(Map.of("name", "ready", "message", "again"));
            assertFalse(resumed.isError());
            assertEquals("resumed", JSON.readTree(resumed.content()).path("status").asText());
        }
    }

    @Test
    void allTaskToolsAreSystemTools() {
        try (Manager manager = new Manager()) {
            List<Tool> tools = List.of(new TaskListTool(manager), new TaskGetTool(manager),
                    new TaskStopTool(manager), new SendMessageTool(manager));
            assertTrue(tools.stream().allMatch(Tool::isSystem));
        }
    }

    @Test
    void getDefaultsToWaitingWhileFalseReturnsImmediateSnapshot() throws Exception {
        try (Manager manager = new Manager()) {
            BlockingQueue<StreamEvent> stream = new LinkedBlockingQueue<>();
            CountDownLatch requested = new CountDownLatch(1);
            LlmClient delayed = new LlmClient() {
                @Override public BlockingQueue<StreamEvent> stream(Request request) {
                    requested.countDown();
                    return stream;
                }
                @Override public String model() { return "delayed"; }
            };
            String id = manager.launch(agent(delayed), new ConversationManager(), "delayed", "work");
            assertTrue(requested.await(3, TimeUnit.SECONDS));

            JsonNode snapshot = JSON.readTree(new TaskGetTool(manager).execute(Map.of(
                    "task_id", id, "wait_for_completion", false)).content());
            assertEquals("running", snapshot.path("status").asText());

            CompletableFuture<com.mewcode.tool.ToolResult> waiting = CompletableFuture.supplyAsync(
                    () -> new TaskGetTool(manager).execute(Map.of("task_id", id)));
            Thread.sleep(50);
            assertFalse(waiting.isDone(), "默认 TaskGet 应等待后台任务终止");

            stream.add(new StreamEvent.TextDelta("done"));
            stream.add(new StreamEvent.StreamEnd("stop", 0, 0));
            JsonNode completed = JSON.readTree(waiting.get(3, TimeUnit.SECONDS).content());
            assertEquals("completed", completed.path("status").asText());
            assertEquals("done", completed.path("result").asText());
        }
    }

    private static Agent agent() {
        return agent(new LlmClient() {
            @Override public BlockingQueue<StreamEvent> stream(Request request) {
                BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
                queue.add(new StreamEvent.TextDelta("ok"));
                queue.add(new StreamEvent.StreamEnd("stop", 0, 0));
                return queue;
            }
            @Override public String model() { return "test"; }
        });
    }

    private static Agent agent(LlmClient client) {
        return Agent.builder().client(client).registry(new ToolRegistry())
                .subAgent("test", false).build();
    }

    private static BackgroundTask awaitTerminal(Manager manager, String id) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            BackgroundTask task = manager.get(id).orElseThrow();
            if (task.status() != Status.RUNNING) return task;
            Thread.sleep(10);
        }
        throw new AssertionError("task did not finish");
    }
}
