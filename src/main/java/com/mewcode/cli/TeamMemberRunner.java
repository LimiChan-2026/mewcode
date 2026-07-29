package com.mewcode.cli;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.CancelToken;
import com.mewcode.agent.Phase;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.permission.Mode;
import com.mewcode.team.Team;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.mailbox.ReadUnreadResult;
import com.mewcode.tui.TerminalSanitizer;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;

/**
 * Autonomous, non-TUI loop used by tmux/iTerm2 teammates.
 * Prompts arrive only through the durable mailbox; stdin is a wake-up signal.
 */
public final class TeamMemberRunner {
    private static final Duration FALLBACK_POLL = Duration.ofSeconds(2);

    private final Team team;
    private final TeammateInfo member;
    private final Agent agent;
    private final ConversationManager conversation;
    private final SessionRuntime runtime;
    private final Mailbox mailbox;
    private final ArrayBlockingQueue<Object> wakeQueue = new ArrayBlockingQueue<>(1);
    private final TerminalSanitizer terminal = new TerminalSanitizer();

    public TeamMemberRunner(Team team, TeammateInfo member, Agent agent,
                            ConversationManager conversation, SessionRuntime runtime)
            throws IOException {
        this.team = java.util.Objects.requireNonNull(team);
        this.member = java.util.Objects.requireNonNull(member);
        this.agent = java.util.Objects.requireNonNull(agent);
        this.conversation = java.util.Objects.requireNonNull(conversation);
        this.runtime = java.util.Objects.requireNonNull(runtime);
        this.mailbox = new Mailbox(team.mailboxDir());
    }

    public void run() throws IOException, InterruptedException {
        System.out.printf("[team-member] %s · team=%s · agent=%s · cwd=%s%n",
                terminal.sanitizeChunk(member.name()),
                terminal.sanitizeChunk(team.sanitizedName()),
                terminal.sanitizeChunk(member.agentId()),
                terminal.sanitizeChunk(agent.toolContext().resolvePath("").toString()));
        startStdinWakeReader();

        while (Files.isDirectory(team.mailboxDir())) {
            ReadUnreadResult unread = mailbox.readUnread(member.agentId());
            if (unread.messages().isEmpty()) {
                wakeQueue.poll(FALLBACK_POLL.toMillis(), TimeUnit.MILLISECONDS);
                continue;
            }

            mailbox.markRead(member.agentId(), unread.indices());
            Incoming incoming = decode(unread.messages());
            if (incoming.shutdown()) {
                acknowledgeShutdown();
                team.setMemberActive(member.name(), false);
                return;
            }
            if (incoming.approved()) agent.setPermissionMode(Mode.DEFAULT);
            if (incoming.task().isBlank()) continue;

            runtime.appendReminders(List.of(incoming.reminder()));
            team.setMemberActive(member.name(), true);
            runTurn(incoming.task());
            team.setMemberActive(member.name(), false);
            notifyLead(member.name() + " idle", "agent " + member.agentId()
                    + " finished work and is available for another task");
        }
    }

    private void runTurn(String task) {
        try (SubmissionPublisher<AgentEvent> events =
                     new SubmissionPublisher<>(Runnable::run, 64)) {
            events.subscribe(new LogSubscriber());
            try {
                agent.runToCompletion(new CancelToken(), conversation, task, events);
            } catch (Exception error) {
                String message = error.getMessage() == null
                        ? error.getClass().getSimpleName() : error.getMessage();
                System.err.println("[team-member] " + terminal.sanitizeChunk(message));
                try {
                    notifyLead(member.name() + " failed", message);
                } catch (IOException notifyError) {
                    System.err.println("[team-member] 无法通知 Lead: "
                            + terminal.sanitizeChunk(notifyError.getMessage()));
                }
            }
        }
    }

    private Incoming decode(List<Message> messages) {
        List<String> tasks = new ArrayList<>();
        List<String> rendered = new ArrayList<>();
        boolean shutdown = false;
        boolean approved = false;
        for (Message message : messages) {
            rendered.add("[%s/%s] %s: %s".formatted(
                    message.type().wireValue(), message.summary(),
                    message.from(), message.content()));
            if (message.type() == MessageType.SHUTDOWN_REQUEST) {
                shutdown = true;
            } else if (message.type() == MessageType.PLAN_APPROVAL_RESPONSE) {
                boolean approve = Boolean.TRUE.equals(message.payload().get("approve"));
                if (approve) {
                    approved = true;
                    tasks.add(message.content().isBlank()
                            ? "计划已获 Lead 批准，请开始执行已批准的计划。"
                            : message.content());
                } else {
                    Object feedback = message.payload().get("feedback");
                    String detail = message.content().isBlank() && feedback != null
                            ? String.valueOf(feedback) : message.content();
                    tasks.add("计划被 Lead 驳回，请根据反馈修订并重新提交。"
                            + (detail.isBlank() ? "" : "\n反馈：" + detail));
                }
            } else if (message.type() == MessageType.TEXT && !message.content().isBlank()) {
                tasks.add(message.content());
            }
        }
        String reminder = "<incoming-messages>\n"
                + String.join("\n", rendered) + "\n</incoming-messages>";
        return new Incoming(String.join("\n\n", tasks), reminder, shutdown, approved);
    }

    private void acknowledgeShutdown() throws IOException {
        notifyLead(member.name() + " shutdown",
                "agent " + member.agentId() + " accepted the shutdown request",
                MessageType.SHUTDOWN_RESPONSE, Map.of("accepted", true));
    }

    private void notifyLead(String summary, String content) throws IOException {
        notifyLead(summary, content, MessageType.TEXT, Map.of());
    }

    private void notifyLead(String summary, String content, MessageType type,
                            Map<String, Object> payload) throws IOException {
        mailbox.write(team.leadAgentId(), new Message(
                member.name(), "lead", type, summary, content, payload, 0, false));
    }

    private void startStdinWakeReader() {
        Thread.ofVirtual().name("mewcode-team-member-stdin").start(() -> {
            try (var reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8))) {
                while (reader.readLine() != null) wakeQueue.offer(Boolean.TRUE);
            } catch (IOException ignored) {
                // The two-second fallback poll keeps the teammate responsive after stdin closes.
            }
        });
    }

    private record Incoming(String task, String reminder, boolean shutdown, boolean approved) { }

    private final class LogSubscriber implements Flow.Subscriber<AgentEvent> {
        private Flow.Subscription subscription;

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            subscription.request(Long.MAX_VALUE);
        }

        @Override public void onNext(AgentEvent event) {
            if (event instanceof AgentEvent.Text text) {
                System.out.print(terminal.sanitizeChunk(text.delta()));
                System.out.flush();
            } else if (event instanceof AgentEvent.Tool tool) {
                var detail = tool.event();
                if (detail.phase() == Phase.START) {
                    System.out.println("\n● " + terminal.sanitizeChunk(detail.name())
                            + "(" + terminal.sanitizeChunk(detail.argumentsPreview()) + ")");
                } else {
                    System.out.println("  ⎿ " + terminal.sanitizeChunk(detail.result()));
                }
            } else if (event instanceof AgentEvent.Done) {
                System.out.println("\n────────────────────────────────────────");
            } else if (event instanceof AgentEvent.Failed failed) {
                System.err.println("[team-member] "
                        + terminal.sanitizeChunk(failed.message()));
            }
        }

        @Override public void onError(Throwable throwable) {
            System.err.println("[team-member] event stream failed: "
                    + terminal.sanitizeChunk(String.valueOf(throwable.getMessage())));
        }

        @Override public void onComplete() { }
    }
}
