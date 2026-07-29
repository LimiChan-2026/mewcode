package com.mewcode.agent;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.permission.Mode;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.skills.Catalog;
import com.mewcode.tool.ToolRegistry;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SubmissionPublisher;

/** Shared child-Agent construction used by the Agent tool and Skill fork path. */
public final class LaunchFork {
    private LaunchFork() { }

    public static Agent create(Options options) {
        Agent.Builder builder = Agent.builder()
                .client(options.client())
                .registry(options.registry())
                .version(options.version())
                .permissions(options.permissions())
                .runtime(options.runtime())
                .instructionText(options.instructionText())
                .catalog(options.skillCatalog())
                .allowedTools(options.allowedTools())
                .systemPrompt(options.systemPrompt())
                .maxTurns(options.maxTurns())
                .permissionMode(options.permissionMode())
                .dontAsk(options.dontAsk())
                .approvalUpgrader(options.approvalUpgrader())
                .subAgent(options.name(), options.fork());
        return builder.build();
    }

    public static String launch(CancelToken cancel, ConversationManager conversation, String task,
                                SubmissionPublisher<AgentEvent> events, Options options) throws Exception {
        return create(options).runToCompletion(cancel, conversation, task, events);
    }

    /**
     * Bridges run-to-completion back into the queue-based TUI event contract used by Skill forks.
     */
    public static BlockingQueue<AgentEvent> launchEvents(
            CancelToken cancel, ConversationManager conversation, String task, Options options) {
        BlockingQueue<AgentEvent> output = new LinkedBlockingQueue<>();
        SubmissionPublisher<AgentEvent> events = new SubmissionPublisher<>(Runnable::run, 64);
        events.subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }
            @Override public void onNext(AgentEvent item) { output.offer(item); }
            @Override public void onError(Throwable throwable) {
                output.offer(new AgentEvent.Failed(safeMessage(throwable)));
            }
            @Override public void onComplete() { }
        });
        Thread.ofVirtual().name("mewcode-skill-subagent").start(() -> {
            try {
                launch(cancel, conversation, task, events, options);
            } catch (java.util.concurrent.CancellationException ignored) {
                // The underlying Agent already emitted the cancellation events.
            } catch (Exception error) {
                // Failed is normally forwarded by runToCompletion; this covers setup failures.
                if (!(error instanceof IllegalStateException)) {
                    output.offer(new AgentEvent.Failed(safeMessage(error)));
                }
            } finally {
                events.close();
            }
        });
        return output;
    }

    private static String safeMessage(Throwable throwable) {
        return throwable.getMessage() == null
                ? throwable.getClass().getSimpleName() : throwable.getMessage();
    }

    public record Options(
            LlmClient client,
            ToolRegistry registry,
            String version,
            PermissionEngine permissions,
            SessionRuntime runtime,
            String instructionText,
            Catalog skillCatalog,
            List<String> allowedTools,
            String systemPrompt,
            int maxTurns,
            Mode permissionMode,
            boolean dontAsk,
            ApprovalUpgrader approvalUpgrader,
            String name,
            boolean fork) {
        public Options {
            allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
            systemPrompt = systemPrompt == null ? "" : systemPrompt;
            instructionText = instructionText == null ? "" : instructionText;
            permissionMode = permissionMode == null ? Mode.DEFAULT : permissionMode;
            approvalUpgrader = approvalUpgrader == null ? ApprovalUpgrader.DEFAULT : approvalUpgrader;
            name = name == null ? "" : name;
            version = version == null ? "" : version;
        }
    }
}
