package com.mewcode.agent;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunToCompletionTest {
    @Test
    void returnsFinalAssistantTextAndUsesSystemOverride() throws Exception {
        ScriptedClient client = new ScriptedClient(request ->
                List.of(new StreamEvent.TextDelta("ok"), end("stop")));
        Agent agent = Agent.builder()
                .client(client)
                .registry(new ToolRegistry())
                .systemPrompt("child role")
                .maxTurns(4)
                .subAgent("test", false)
                .build();
        ConversationManager conversation = new ConversationManager();

        assertEquals("ok", agent.runToCompletion(new CancelToken(), conversation, "do work"));
        assertEquals("child role", client.lastRequest.system().stable());
        assertEquals(4, agent.configuredMaxTurns());
    }

    @Test
    void executesToolsUntilNaturalCompletion() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Echo", true, args -> {
            executions.incrementAndGet();
            return ToolResult.ok("echo");
        }));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(toolCall("call-1", "Echo", "{}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        Agent agent = Agent.builder().client(client).registry(registry)
                .allowedTools(List.of("Echo")).subAgent("test", false).build();

        assertEquals("done", agent.runToCompletion(new CancelToken(), new ConversationManager(), "run"));
        assertEquals(1, executions.get());
        assertEquals(2, client.requests.get());
    }

    @Test
    void maxTurnsRaisesSpecificException() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("Echo", true, args -> ToolResult.ok("echo")));
        ScriptedClient client = new ScriptedClient(request ->
                List.of(toolCall("call-" + request, "Echo", "{}"), end("tool_calls")));
        Agent agent = Agent.builder().client(client).registry(registry)
                .allowedTools(List.of("Echo")).maxTurns(2).subAgent("test", false).build();

        MaxTurnsReachedException error = assertThrows(MaxTurnsReachedException.class,
                () -> agent.runToCompletion(new CancelToken(), new ConversationManager(), "loop"));
        assertTrue(error.getMessage().contains("2"));
        assertEquals(2, client.requests.get());
    }

    @Test
    void dontAskAllowsDelegatedSideEffectWithoutApproval(@TempDir Path root) throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("WriteFile", false, args -> {
            executions.incrementAndGet();
            return ToolResult.ok("written");
        }));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(toolCall("write", "WriteFile", "{\"path\":\"out.txt\"}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        Agent agent = Agent.builder().client(client).registry(registry)
                .permissions(PermissionEngine.create(root))
                .allowedTools(List.of("WriteFile"))
                .dontAsk(true).subAgent("auto", false).build();

        assertEquals("done", agent.runToCompletion(new CancelToken(), new ConversationManager(), "write"));
        assertEquals(1, executions.get());
    }

    @Test
    void approvalUpgraderHandlesAsk(@TempDir Path root) throws Exception {
        AtomicBoolean upgraded = new AtomicBoolean();
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("WriteFile", false, args -> ToolResult.ok("written")));
        ScriptedClient client = new ScriptedClient(request -> request == 1
                ? List.of(toolCall("write", "WriteFile", "{\"path\":\"out.txt\"}"), end("tool_calls"))
                : List.of(new StreamEvent.TextDelta("done"), end("stop")));
        Agent agent = Agent.builder().client(client).registry(registry)
                .permissions(PermissionEngine.create(root))
                .allowedTools(List.of("WriteFile"))
                .approvalUpgrader((cancel, request) -> {
                    upgraded.set(true);
                    return java.util.Optional.of(Outcome.ALLOW_ONCE);
                })
                .subAgent("ask", false).build();

        assertEquals("done", agent.runToCompletion(new CancelToken(), new ConversationManager(), "write"));
        assertTrue(upgraded.get());
    }

    @Test
    void forwardsEventsToPublisher() throws Exception {
        ScriptedClient client = new ScriptedClient(request ->
                List.of(new StreamEvent.TextDelta("ok"), end("stop")));
        Agent agent = Agent.builder().client(client).registry(new ToolRegistry())
                .subAgent("events", false).build();
        SubmissionPublisher<AgentEvent> publisher = new SubmissionPublisher<>();
        List<AgentEvent> events = java.util.Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        publisher.subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }
            @Override public void onNext(AgentEvent item) {
                events.add(item);
                if (item instanceof AgentEvent.Done) done.countDown();
            }
            @Override public void onError(Throwable throwable) { done.countDown(); }
            @Override public void onComplete() { }
        });

        agent.runToCompletion(new CancelToken(), new ConversationManager(), "work", publisher);
        assertTrue(done.await(3, TimeUnit.SECONDS));
        publisher.close();
        assertTrue(events.stream().anyMatch(AgentEvent.Text.class::isInstance));
        assertTrue(events.stream().anyMatch(AgentEvent.Done.class::isInstance));
    }

    private static Tool tool(String name, boolean readOnly,
                             java.util.function.Function<Map<String, Object>, ToolResult> body) {
        return new Tool() {
            @Override public String name() { return name; }
            @Override public String description() { return name; }
            @Override public Map<String, Object> schema() { return Map.of("type", "object"); }
            @Override public boolean readOnly() { return readOnly; }
            @Override public ToolResult execute(Map<String, Object> arguments) { return body.apply(arguments); }
        };
    }

    private static StreamEvent toolCall(String id, String name, String arguments) {
        return new StreamEvent.ToolCallComplete(new ToolCall(id, name, arguments));
    }

    private static StreamEvent end(String reason) {
        return new StreamEvent.StreamEnd(reason, 0, 0);
    }

    private static final class ScriptedClient implements LlmClient {
        private final java.util.function.IntFunction<List<StreamEvent>> script;
        private final AtomicInteger requests = new AtomicInteger();
        private volatile Request lastRequest;

        private ScriptedClient(java.util.function.IntFunction<List<StreamEvent>> script) {
            this.script = script;
        }

        @Override
        public BlockingQueue<StreamEvent> stream(Request request) {
            lastRequest = request;
            BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
            queue.addAll(script.apply(requests.incrementAndGet()));
            return queue;
        }

        @Override public String model() { return "test-model"; }
    }
}
