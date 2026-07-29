package com.mewcode.cli;

import com.mewcode.agent.Agent;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.compact.Recovery;
import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.permission.Mode;
import com.mewcode.task.Manager;
import com.mewcode.team.BackendType;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamMemberRunnerTest {
    @TempDir Path temp;

    @Test
    void shutdownRequestExitsLoopUpdatesRosterAndAcknowledgesLead() throws Exception {
        Path home = temp.resolve("home");
        Path project = temp.resolve("project");
        java.nio.file.Files.createDirectories(project);
        try (Manager tasks = new Manager()) {
            TeamManager teams = new TeamManager(
                    home, project, null, tasks, new AgentNameRegistry());
            var team = teams.create("demo", "test");
            Path sessionDir = project.resolve(".mewcode/sessions/agent-1");
            var member = new TeammateInfo(
                    "alice", "agent-1", "general-purpose", "inherit",
                    project.toString(), "", BackendType.TMUX, "%1",
                    true, false, sessionDir.toString());
            team.addMember(member);

            Mailbox mailbox = new Mailbox(team.mailboxDir());
            mailbox.write("agent-1", new Message(
                    "lead", "alice", MessageType.SHUTDOWN_REQUEST,
                    "shutdown alice", "", Map.of(), 0, false));

            SessionContext session = new SessionContext(
                    "agent-1", sessionDir, sessionDir.resolve("tool-results"));
            java.nio.file.Files.createDirectories(session.spillDir());
            SessionRuntime runtime = new SessionRuntime(
                    new ContentReplacementState(), new Recovery.RecoveryState(),
                    new AutoCompactTrackingState(), session, 128_000);
            Agent agent = Agent.builder()
                    .client(new NeverCalledClient())
                    .registry(new ToolRegistry())
                    .subAgent("alice", false)
                    .build();

            new TeamMemberRunner(
                    team, member, agent, new ConversationManager(), runtime).run();

            assertFalse(team.memberByName("alice").orElseThrow().isActive());
            List<Message> leadMessages = mailbox.read("lead");
            assertTrue(leadMessages.stream().anyMatch(message ->
                    message.type() == MessageType.SHUTDOWN_RESPONSE
                            && "alice".equals(message.from())));
            assertTrue(mailbox.readUnread("agent-1").messages().isEmpty());
            assertTrue(mailbox.read("agent-1").getFirst().read());
        }
    }

    @Test
    void approvedPlanSwitchesModeRunsTaskAndThenShutsDown() throws Exception {
        Path home = temp.resolve("plan-home");
        Path project = temp.resolve("plan-project");
        java.nio.file.Files.createDirectories(project);
        try (Manager tasks = new Manager()) {
            TeamManager teams = new TeamManager(
                    home, project, null, tasks, new AgentNameRegistry());
            var team = teams.create("plan-test", "test");
            Path sessionDir = project.resolve(".mewcode/sessions/agent-plan");
            var member = new TeammateInfo(
                    "planner", "agent-plan", "planner", "inherit",
                    project.toString(), "", BackendType.TMUX, "%2",
                    true, true, sessionDir.toString());
            team.addMember(member);

            Mailbox mailbox = new Mailbox(team.mailboxDir());
            mailbox.write("agent-plan", new Message(
                    "lead", "planner", MessageType.PLAN_APPROVAL_RESPONSE,
                    "plan approved", "执行已批准的计划", Map.of("approve", true), 0, false));

            SessionContext session = new SessionContext(
                    "agent-plan", sessionDir, sessionDir.resolve("tool-results"));
            java.nio.file.Files.createDirectories(session.spillDir());
            SessionRuntime runtime = new SessionRuntime(
                    new ContentReplacementState(), new Recovery.RecoveryState(),
                    new AutoCompactTrackingState(), session, 128_000);
            AtomicReference<Request> request = new AtomicReference<>();
            Agent agent = Agent.builder()
                    .client(new ShutdownAfterOneClient(mailbox, request))
                    .registry(new ToolRegistry())
                    .runtime(runtime)
                    .permissionMode(Mode.PLAN)
                    .subAgent("planner", false)
                    .build();

            new TeamMemberRunner(
                    team, member, agent, new ConversationManager(), runtime).run();

            assertEquals(Mode.DEFAULT, agent.permissionMode());
            assertTrue(request.get().messages().stream().anyMatch(message ->
                    message.content().contains("执行已批准的计划")));
            assertTrue(request.get().reminder().contains("<incoming-messages>"));
            assertTrue(mailbox.read("lead").stream().anyMatch(message ->
                    message.type() == MessageType.SHUTDOWN_RESPONSE));
        }
    }

    private static final class NeverCalledClient implements LlmClient {
        @Override public BlockingQueue<StreamEvent> stream(Request request) {
            throw new AssertionError("shutdown must not call the model");
        }
        @Override public String model() { return "test"; }
    }

    private static final class ShutdownAfterOneClient implements LlmClient {
        private final Mailbox mailbox;
        private final AtomicReference<Request> request;

        private ShutdownAfterOneClient(Mailbox mailbox, AtomicReference<Request> request) {
            this.mailbox = mailbox;
            this.request = request;
        }

        @Override public BlockingQueue<StreamEvent> stream(Request value) {
            request.set(value);
            try {
                mailbox.write("agent-plan", new Message(
                        "lead", "planner", MessageType.SHUTDOWN_REQUEST,
                        "shutdown planner", "", Map.of(), 0, false));
            } catch (Exception error) {
                throw new AssertionError(error);
            }
            BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
            events.add(new StreamEvent.TextDelta("done"));
            events.add(new StreamEvent.StreamEnd("stop", 0, 0));
            return events;
        }

        @Override public String model() { return "test"; }
    }
}
