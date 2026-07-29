package com.mewcode.llm;

import com.mewcode.config.ProviderConfig;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmCancellationTest {
    @Test
    void openAiCancellationTargetsOnlyRequestedStream() throws Exception {
        verifyTargetedCancellation(new OpenAiClient(provider("openai")));
    }

    @Test
    void anthropicCancellationTargetsOnlyRequestedStream() throws Exception {
        verifyTargetedCancellation(new AnthropicClient(provider("anthropic")));
    }

    @SuppressWarnings("unchecked")
    private static void verifyTargetedCancellation(LlmClient client) throws Exception {
        Field field = client.getClass().getDeclaredField("requests");
        field.setAccessible(true);
        ConcurrentHashMap<BlockingQueue<StreamEvent>, Thread> requests =
                (ConcurrentHashMap<BlockingQueue<StreamEvent>, Thread>) field.get(client);
        BlockingQueue<StreamEvent> firstStream = new LinkedBlockingQueue<>();
        BlockingQueue<StreamEvent> secondStream = new LinkedBlockingQueue<>();
        AtomicBoolean firstInterrupted = new AtomicBoolean();
        AtomicBoolean secondInterrupted = new AtomicBoolean();
        CountDownLatch started = new CountDownLatch(2);
        Thread first = worker(started, firstInterrupted);
        Thread second = worker(started, secondInterrupted);
        requests.put(firstStream, first);
        requests.put(secondStream, second);
        first.start();
        second.start();
        assertTrue(started.await(2, TimeUnit.SECONDS));
        try {
            client.cancel(firstStream);
            long deadline = java.lang.System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (!firstInterrupted.get() && java.lang.System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertTrue(firstInterrupted.get());
            assertFalse(secondInterrupted.get(),
                    "cancelling one request must not interrupt another Agent's stream");
        } finally {
            first.interrupt();
            second.interrupt();
            first.join(1_000);
            second.join(1_000);
        }
    }

    private static Thread worker(CountDownLatch started, AtomicBoolean interrupted) {
        return Thread.ofVirtual().unstarted(() -> {
            started.countDown();
            while (!Thread.currentThread().isInterrupted()) {
                LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
            }
            interrupted.set(true);
        });
    }

    private static ProviderConfig provider(String protocol) {
        ProviderConfig config = new ProviderConfig();
        config.setProtocol(protocol);
        config.setApiKey("test-key");
        config.setModel("test-model");
        config.setBaseUrl("http://127.0.0.1:1");
        return config;
    }
}
