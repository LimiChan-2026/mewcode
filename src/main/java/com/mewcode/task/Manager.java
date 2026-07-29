package com.mewcode.task;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.ApprovalRequest;
import com.mewcode.agent.CancelToken;
import com.mewcode.agent.Phase;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.permission.Outcome;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Owns in-memory background sub-agent tasks for the current process. */
public final class Manager implements AutoCloseable {
    private final Object lock = new Object();
    private final Map<String, BackgroundTask> tasks = new LinkedHashMap<>();
    private final Map<String, String> byName = new LinkedHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final java.util.concurrent.ExecutorService doneExecutor =
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
    private final SubmissionPublisher<String> donePublisher =
            new SubmissionPublisher<>(doneExecutor, 32);
    private final BlockingQueue<ApprovalRequest> approvals = new java.util.concurrent.LinkedBlockingQueue<>();
    private final List<java.util.function.Consumer<String>> taskDoneCallbacks = new java.util.concurrent.CopyOnWriteArrayList<>();

    public String launch(Agent agent, ConversationManager conversation, String name, String taskText) {
        return launchWithId(null, agent, conversation, name, taskText);
    }

    public String launchWithId(String requestedId, Agent agent, ConversationManager conversation,
                               String name, String taskText) {
        BackgroundTask task = register(
                requestedId, agent, conversation, name, taskText, new CancelToken());
        Thread.ofVirtual().name("mewcode-task-" + task.id()).start(() ->
                runTask(task, taskText));
        return task.id();
    }

    public String adoptRunning(Agent agent, ConversationManager conversation, String name,
                               String taskText, CancelToken cancel,
                               CompletableFuture<String> running,
                               SubmissionPublisher<AgentEvent> events,
                               PartialState partial) {
        BackgroundTask task = register(null, agent, conversation, name, taskText, cancel);
        task.applyPartial(partial);
        if (events != null) subscribeEvents(events, task);
        running.whenComplete((text, error) -> finishFuture(task, text, error));
        return task.id();
    }

    public Optional<BackgroundTask> get(String id) {
        synchronized (lock) {
            return Optional.ofNullable(tasks.get(id));
        }
    }

    public List<BackgroundTask> list() {
        synchronized (lock) {
            return tasks.values().stream()
                    .sorted(Comparator.comparing(BackgroundTask::startTime))
                    .toList();
        }
    }

    public boolean stop(String id) {
        BackgroundTask task;
        synchronized (lock) {
            task = tasks.get(id);
        }
        if (task == null) return false;
        task.cancelToken().cancel();
        return true;
    }

    public String sendMessage(String name, String message)
            throws TaskNotFoundException, TaskBusyException {
        BackgroundTask task = byName(name).orElseThrow(() -> new TaskNotFoundException(name));
        synchronized (task) {
            if (task.status() == Status.RUNNING) throw new TaskBusyException(name);
            task.markRunning(new CancelToken());
        }
        Thread.ofVirtual().name("mewcode-task-resume-" + task.id()).start(() ->
                runTask(task, message));
        return task.id();
    }

    public Flow.Publisher<String> subscribeDone() {
        return donePublisher;
    }

    /** Registers a non-blocking notification fired once a background task reaches a terminal state. */
    public void onTaskDone(java.util.function.Consumer<String> callback) {
        if (callback != null) taskDoneCallbacks.add(callback);
    }

    public ApprovalRequest pollApproval() {
        return approvals.poll();
    }

    public Optional<Outcome> upgradeApproval(String agentName, CancelToken cancel,
                                             ApprovalRequest request) {
        String label = agentName == null || agentName.isBlank() ? "SubAgent" : agentName;
        ApprovalRequest forwarded = new ApprovalRequest(
                request.name(),
                request.arguments(),
                "[来自 SubAgent " + label + "] " + request.reason(),
                request.respond());
        approvals.offer(forwarded);
        cancel.onCancel(() -> request.respond().offer(Outcome.DENY_ONCE));
        try {
            Outcome outcome = request.respond().take();
            return Optional.of(cancel.isCancelled() ? Outcome.DENY_ONCE : outcome);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Optional.of(Outcome.DENY_ONCE);
        }
    }

    private BackgroundTask register(String requestedId, Agent agent,
                                    ConversationManager conversation, String name,
                                    String taskText, CancelToken cancel) {
        String id = requestedId == null || requestedId.isBlank()
                ? "task_%08x".formatted(ids.incrementAndGet()) : requestedId;
        BackgroundTask task = new BackgroundTask(id, name, agent, conversation, taskText, cancel);
        synchronized (lock) {
            if (tasks.containsKey(id)) throw new IllegalArgumentException("task id 已存在: " + id);
            tasks.put(id, task);
            if (name != null && !name.isBlank()) byName.put(name, id);
        }
        return task;
    }

    private Optional<BackgroundTask> byName(String name) {
        synchronized (lock) {
            String id = byName.get(name);
            return Optional.ofNullable(id == null ? null : tasks.get(id));
        }
    }

    private void runTask(BackgroundTask task, String prompt) {
        SubmissionPublisher<AgentEvent> events = new SubmissionPublisher<>(Runnable::run, 64);
        subscribeEvents(events, task);
        try {
            String result = task.subAgent().runToCompletion(
                    task.cancelToken(), task.conversation(), prompt, events);
            task.complete(result);
        } catch (CancellationException error) {
            task.cancel();
        } catch (Throwable error) {
            task.fail(error);
        } finally {
            events.close();
            publishDone(task.id());
        }
    }

    private void finishFuture(BackgroundTask task, String text, Throwable error) {
        if (task.cancelToken().isCancelled() || error instanceof CancellationException) {
            task.cancel();
        } else if (error != null) {
            Throwable cause = error instanceof java.util.concurrent.CompletionException
                    && error.getCause() != null ? error.getCause() : error;
            task.fail(cause);
        } else {
            task.complete(text);
        }
        publishDone(task.id());
    }

    private static void subscribeEvents(SubmissionPublisher<AgentEvent> events, BackgroundTask task) {
        events.subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override public void onNext(AgentEvent event) {
                if (event instanceof AgentEvent.Tool tool && tool.event().phase() == Phase.START) {
                    task.recordTool(tool.event().name());
                } else if (event instanceof AgentEvent.UsageReport usage) {
                    task.addUsage(usage.inputTokens(), usage.outputTokens(),
                            usage.cacheWrite(), usage.cacheRead());
                }
            }

            @Override public void onError(Throwable throwable) { }
            @Override public void onComplete() { }
        });
    }

    private void publishDone(String id) {
        for (java.util.function.Consumer<String> callback : taskDoneCallbacks) {
            try { callback.accept(id); } catch (RuntimeException ignored) { }
        }
        try {
            int lag = donePublisher.offer(id, 0, TimeUnit.MILLISECONDS, (subscriber, item) -> false);
            if (lag < 0) System.err.println("task manager: notification dropped for " + id);
        } catch (IllegalStateException ignored) {
            // The application is already shutting down.
        }
    }

    public static String notification(BackgroundTask task) {
        String name = task.name().isBlank() ? "" : " (name=\"" + task.name() + "\")";
        String result = switch (task.status()) {
            case COMPLETED -> task.result();
            case FAILED -> task.error() == null ? "unknown error" : safeMessage(task.error());
            case CANCELLED -> "cancelled";
            case RUNNING -> "still running";
        };
        return """
                <task-notification>
                Task %s%s: %s
                Result: %s
                </task-notification>
                """.formatted(task.id(), name, task.status().name().toLowerCase(), result).stripTrailing();
    }

    private static String safeMessage(Throwable throwable) {
        return throwable.getMessage() == null
                ? throwable.getClass().getSimpleName() : throwable.getMessage();
    }

    @Override
    public void close() {
        List<BackgroundTask> snapshot = new ArrayList<>(list());
        snapshot.forEach(task -> task.cancelToken().cancel());
        ApprovalRequest approval;
        while ((approval = approvals.poll()) != null) {
            approval.respond().offer(Outcome.DENY_ONCE);
        }
        donePublisher.close();
        doneExecutor.shutdown();
    }
}
