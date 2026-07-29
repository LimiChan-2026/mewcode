package com.mewcode.task;

import com.mewcode.agent.Agent;
import com.mewcode.agent.CancelToken;
import com.mewcode.conversation.ConversationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Mutable, thread-safe-enough lifecycle record owned by {@link Manager}. */
public final class BackgroundTask {
    private final String id;
    private final String name;
    private final Agent subAgent;
    private final ConversationManager conversation;
    private final String task;
    private final Instant startTime;
    private volatile CancelToken cancelToken;
    private final AtomicInteger toolCount = new AtomicInteger();
    private volatile Status status = Status.RUNNING;
    private volatile String result = "";
    private volatile Throwable error;
    private volatile Instant endTime;
    private volatile Usage usage = Usage.ZERO;
    private volatile String lastActivity = "";

    BackgroundTask(String id, String name, Agent subAgent, ConversationManager conversation,
                   String task, CancelToken cancelToken) {
        this.id = Objects.requireNonNull(id);
        this.name = name == null ? "" : name;
        this.subAgent = Objects.requireNonNull(subAgent);
        this.conversation = Objects.requireNonNull(conversation);
        this.task = task == null ? "" : task;
        this.cancelToken = Objects.requireNonNull(cancelToken);
        this.startTime = Instant.now();
    }

    public String id() { return id; }
    public String name() { return name; }
    public Agent subAgent() { return subAgent; }
    public ConversationManager conversation() { return conversation; }
    public String task() { return task; }
    public Status status() { return status; }
    public String result() { return result; }
    public Throwable error() { return error; }
    public Instant startTime() { return startTime; }
    public Instant endTime() { return endTime; }
    public CancelToken cancelToken() { return cancelToken; }
    public Usage usage() { return usage; }
    public int toolCount() { return toolCount.get(); }
    public String lastActivity() { return lastActivity; }

    synchronized void markRunning(CancelToken nextCancel) {
        cancelToken = Objects.requireNonNull(nextCancel);
        status = Status.RUNNING;
        result = "";
        error = null;
        endTime = null;
    }

    synchronized void complete(String text) {
        result = text == null ? "" : text;
        status = Status.COMPLETED;
        endTime = Instant.now();
        notifyAll();
    }

    synchronized void fail(Throwable throwable) {
        error = throwable;
        status = Status.FAILED;
        endTime = Instant.now();
        notifyAll();
    }

    synchronized void cancel() {
        status = Status.CANCELLED;
        endTime = Instant.now();
        notifyAll();
    }

    boolean awaitTerminal(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (this) {
            while (status == Status.RUNNING) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) return false;
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            return true;
        }
    }

    void recordTool(String toolName) {
        toolCount.incrementAndGet();
        lastActivity = toolName == null ? "" : toolName;
    }

    synchronized void addUsage(long input, long output, long cacheWrite, long cacheRead) {
        usage = usage.plus(input, output, cacheWrite, cacheRead);
    }

    void applyPartial(PartialState partial) {
        if (partial == null) return;
        toolCount.set(Math.max(0, partial.toolCount()));
        lastActivity = partial.lastActivity();
        usage = partial.usage();
        result = partial.lastAssistantText();
    }
}
