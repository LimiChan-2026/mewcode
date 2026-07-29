package com.mewcode.tui;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentTool;
import com.mewcode.agent.ApprovalRequest;
import com.mewcode.agent.CancelToken;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.compact.Recovery;
import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.task.Manager;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tui.tea.KeyPressMessage;
import com.mewcode.tui.tea.WindowSizeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubAgentIntegrationTest {
    @Test
    void completedTaskIsInjectedAsPendingReminder(@TempDir Path root) throws Exception {
        try (Manager manager = new Manager()) {
            Fixture fixture = fixture(root, manager);
            fixture.model().init();
            String id = manager.launch(child(), new ConversationManager(), "worker", "work");

            List<String> reminders = List.of();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (reminders.isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(10);
                reminders = fixture.runtime().takeReminders();
            }
            assertTrue(reminders.stream().anyMatch(value ->
                    value.contains("<task-notification>")
                            && value.contains(id)
                            && value.contains("result")));
        }
    }

    @Test
    void backgroundApprovalIsShownAndReturned(@TempDir Path root) throws Exception {
        try (Manager manager = new Manager()) {
            Fixture fixture = fixture(root, manager);
            fixture.model().init();
            BlockingQueue<Outcome> response = new ArrayBlockingQueue<>(1);
            ApprovalRequest request = new ApprovalRequest(
                    "Bash", "echo test", "execution requires confirmation", response);
            CompletableFuture<Outcome> outcome = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> outcome.complete(manager
                    .upgradeApproval("ask-bash", new CancelToken(), request)
                    .orElse(Outcome.DENY_ONCE)));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!fixture.model().view().contains("ask-bash") && System.nanoTime() < deadline) {
                fixture.model().update(new WindowSizeMessage(100, 30));
                Thread.sleep(10);
            }
            assertTrue(fixture.model().view().contains("[来自 SubAgent ask-bash]"));
            fixture.model().update(KeyPressMessage.named("enter"));
            assertEquals(Outcome.ALLOW_ONCE, outcome.get(3, TimeUnit.SECONDS));
        }
    }

    private static Fixture fixture(Path root, Manager manager) throws Exception {
        ToolRegistry registry = ToolRegistry.createDefault();
        var subCatalog = com.mewcode.subagent.Catalog.load(root);
        AgentTool tool = new AgentTool(subCatalog, manager, null, true);
        registry.register(tool);
        SessionRuntime runtime = new SessionRuntime(
                new ContentReplacementState(),
                new Recovery.RecoveryState(),
                new AutoCompactTrackingState(),
                SessionContext.create(root),
                128_000);
        MewCodeModel model = new MewCodeModel(
                List.of(provider()),
                registry,
                PermissionEngine.create(root),
                runtime,
                null,
                null,
                "",
                null,
                null,
                manager,
                subCatalog,
                tool);
        return new Fixture(model, runtime);
    }

    private static Agent child() {
        return Agent.builder().client(new LlmClient() {
            @Override public BlockingQueue<StreamEvent> stream(Request request) {
                BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
                events.add(new StreamEvent.TextDelta("result"));
                events.add(new StreamEvent.StreamEnd("stop", 0, 0));
                return events;
            }
            @Override public String model() { return "test"; }
        }).registry(new ToolRegistry()).subAgent("test", false).build();
    }

    private static ProviderConfig provider() {
        ProviderConfig provider = new ProviderConfig();
        provider.setName("test");
        provider.setProtocol("openai");
        provider.setBaseUrl("https://example.test/v1");
        provider.setApiKey("test");
        provider.setModel("test-model");
        provider.setContextWindow(128_000);
        return provider;
    }

    private record Fixture(MewCodeModel model, SessionRuntime runtime) { }
}
