package com.mewcode.task;

import com.mewcode.agent.Agent;
import com.mewcode.agent.CancelToken;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManagerTest {
    @Test
    void launchCompletesAndPublishesDone() throws Exception {
        try (Manager manager = new Manager()) {
            CountDownLatch done = subscribe(manager);
            Agent agent = agent(new ReplyClient());
            String id = manager.launch(agent, new ConversationManager(), "worker", "work");
            assertTrue(done.await(3, TimeUnit.SECONDS));
            BackgroundTask task = manager.get(id).orElseThrow();
            assertEquals(Status.COMPLETED, task.status());
            assertEquals("reply-1", task.result());
            assertTrue(Manager.notification(task).contains("<task-notification>"));
        }
    }

    @Test
    void launchFailureIsContained() throws Exception {
        try (Manager manager = new Manager()) {
            LlmClient broken = new LlmClient() {
                @Override public BlockingQueue<StreamEvent> stream(Request request) {
                    throw new IllegalStateException("provider exploded");
                }
                @Override public String model() { return "broken"; }
            };
            String id = manager.launch(agent(broken), new ConversationManager(), "", "fail");
            BackgroundTask task = awaitTerminal(manager, id);
            assertEquals(Status.FAILED, task.status());
            assertNotNull(task.error());
            assertTrue(Manager.notification(task).contains("provider exploded"));
        }
    }

    @Test
    void stopCancelsRunningTask() throws Exception {
        try (Manager manager = new Manager()) {
            LlmClient waiting = new LlmClient() {
                @Override public BlockingQueue<StreamEvent> stream(Request request) {
                    return new LinkedBlockingQueue<>();
                }
                @Override public String model() { return "waiting"; }
            };
            String id = manager.launch(agent(waiting), new ConversationManager(), "slow", "wait");
            assertTrue(manager.stop(id));
            assertEquals(Status.CANCELLED, awaitTerminal(manager, id).status());
        }
    }

    @Test
    void sendMessageReusesCompletedNamedTask() throws Exception {
        try (Manager manager = new Manager()) {
            ReplyClient client = new ReplyClient();
            String id = manager.launch(agent(client), new ConversationManager(), "worker", "first");
            awaitTerminal(manager, id);
            assertEquals(id, manager.sendMessage("worker", "second"));
            BackgroundTask task = awaitTerminal(manager, id);
            assertEquals(Status.COMPLETED, task.status());
            assertEquals("reply-2", task.result());
            assertTrue(task.conversation().getMessages().stream()
                    .anyMatch(message -> message.content().equals("second")));
        }
    }

    @Test
    void laterTaskWithSameNameWins() throws Exception {
        try (Manager manager = new Manager()) {
            String first = manager.launch(agent(new ReplyClient()), new ConversationManager(), "same", "one");
            String second = manager.launch(agent(new ReplyClient()), new ConversationManager(), "same", "two");
            awaitTerminal(manager, first);
            awaitTerminal(manager, second);
            assertEquals(second, manager.sendMessage("same", "again"));
        }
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
        throw new AssertionError("task did not finish: " + id);
    }

    private static CountDownLatch subscribe(Manager manager) {
        CountDownLatch done = new CountDownLatch(1);
        manager.subscribeDone().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }
            @Override public void onNext(String item) { done.countDown(); }
            @Override public void onError(Throwable throwable) { done.countDown(); }
            @Override public void onComplete() { }
        });
        return done;
    }

    private static final class ReplyClient implements LlmClient {
        private final AtomicInteger requests = new AtomicInteger();
        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            int count = requests.incrementAndGet();
            BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
            queue.add(new StreamEvent.TextDelta("reply-" + count));
            queue.add(new StreamEvent.StreamEnd("stop", 0, 0));
            return queue;
        }
        @Override public String model() { return "test"; }
    }
}
