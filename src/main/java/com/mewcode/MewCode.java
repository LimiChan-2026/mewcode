package com.mewcode;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.AgentTool;
import com.mewcode.agent.CancelToken;
import com.mewcode.agent.Phase;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.cli.TeamMemberRunner;
import com.mewcode.compact.Recovery;
import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.config.AppConfig;
import com.mewcode.config.ConfigException;
import com.mewcode.config.ConfigLoader;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.instructions.Loader;
import com.mewcode.llm.LlmClient;
import com.mewcode.memory.Manager;
import com.mewcode.mcp.McpConfig;
import com.mewcode.mcp.McpManager;
import com.mewcode.permission.Mode;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.hook.HookLoader;
import com.mewcode.hook.Event;
import com.mewcode.hook.Payload;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.LoadSkillTool;
import com.mewcode.tool.InstallSkillTool;
import com.mewcode.task.SendMessageTool;
import com.mewcode.task.TaskGetTool;
import com.mewcode.task.TaskListTool;
import com.mewcode.task.TaskStopTool;
import com.mewcode.skills.Catalog;
import com.mewcode.skills.Executor;
import com.mewcode.tui.MewCodeModel;
import com.mewcode.tui.TerminalSanitizer;
import com.mewcode.tui.tea.Program;
import com.mewcode.session.SessionCleaner;
import com.mewcode.session.SessionLoader;
import com.mewcode.session.Writer;
import com.mewcode.security.RepositoryTrust;
import com.mewcode.security.SecureFiles;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.team.TeamManager;
import com.mewcode.team.Team;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.team.tools.TeamCreateTool;
import com.mewcode.team.tools.TeamDeleteTool;
import com.mewcode.coordinator.Coordinator;

import java.io.IOException;
import java.util.List;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.BlockingQueue;

public final class MewCode {
    private static final String VERSION = "0.5.0";
    private MewCode() { }

    public static void main(String[] args) {
        // MCP SDK logs via SLF4J; keep only warnings and errors on stderr unless overridden.
        if (System.getProperty("org.slf4j.simpleLogger.defaultLogLevel") == null) {
            System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
        }
        try {
            Arguments arguments = Arguments.parse(args);
            Path launchWorkspace = Path.of("").toAbsolutePath().normalize();
            Path configPath = resolveFrom(launchWorkspace, arguments.configPath);
            Path workspace = arguments.teamMember
                    ? resolveFrom(launchWorkspace, arguments.worktree).toRealPath()
                    : launchWorkspace.toRealPath();
            if (arguments.teamMember) {
                // Keep libraries that consult user.dir aligned where possible; all security
                // boundaries below still receive the explicit canonical workspace path.
                System.setProperty("user.dir", workspace.toString());
            }
            AppConfig config = ConfigLoader.load(configPath.toString());
            if (configPath.getFileName() != null
                    && !configPath.getFileName().toString().endsWith(".example")) {
                SecureFiles.hardenOwnerOnly(configPath);
                Path configDirectory = configPath.getParent();
                if (configDirectory != null
                        && ".mewcode".equals(String.valueOf(configDirectory.getFileName()))) {
                    SecureFiles.hardenOwnerOnly(configDirectory);
                }
            }
            RepositoryTrust.Status projectTrust = arguments.trustProject
                    ? RepositoryTrust.trust(workspace) : RepositoryTrust.inspect(workspace);
            if (arguments.trustProject) {
                System.err.println("[trust] 已信任当前项目可执行配置：\n"
                        + RepositoryTrust.describe(projectTrust));
            } else if (projectTrust.requiresDecision()) {
                System.err.println("[trust] 项目 MCP/Hook 配置尚未信任，本次已禁用。\n"
                        + RepositoryTrust.describe(projectTrust)
                        + "\n确认后使用 --trust-project 重新启动；配置变化会自动使信任失效。");
            }
            String instructions = new Loader(workspace).load();
            Manager memoryManager = new Manager(workspace.resolve(".mewcode/memory"),
                    Path.of(System.getProperty("user.home")).resolve(".mewcode/memory"), null, "");
            ToolRegistry registry = ToolRegistry.createDefault();
            McpConfig mcpConfig = com.mewcode.mcp.ConfigLoader.loadConfig(
                    workspace, projectTrust.trusted());
            McpManager mcpManager = McpManager.start(mcpConfig, VERSION);
            Runtime.getRuntime().addShutdownHook(new Thread(mcpManager::close, "mcp-shutdown"));
            for (Tool tool : mcpManager.tools()) {
                try {
                    registry.register(tool);
                } catch (IllegalArgumentException e) {
                    System.err.println("[mcp] warn: skip tool " + tool.name() + ": " + e.getMessage());
                }
            }
            PermissionEngine permissions =
                    PermissionEngine.create(workspace, projectTrust.trusted());
            Catalog catalog = Catalog.load(workspace);
            com.mewcode.subagent.Catalog subAgentCatalog =
                    com.mewcode.subagent.Catalog.load(workspace);
            WorktreeManager worktreeManager = tryCreateWorktreeManager(workspace);
            if (worktreeManager != null) {
                WorktreeManager managerForSweep = worktreeManager;
                Thread.ofVirtual().name("mewcode-worktree-sweep").start(() ->
                        managerForSweep.sweepStale(Instant.now().minus(24, ChronoUnit.HOURS)));
            }
            com.mewcode.task.Manager taskManager = new com.mewcode.task.Manager();
            Runtime.getRuntime().addShutdownHook(
                    new Thread(taskManager::close, "subagent-task-shutdown"));
            registry.register(new TaskGetTool(taskManager));
            registry.register(new TaskListTool(taskManager));
            registry.register(new SendMessageTool(taskManager));
            registry.register(new TaskStopTool(taskManager));
            AgentNameRegistry agentNames = new AgentNameRegistry();
            TeamManager teamManager = new TeamManager(Path.of(System.getProperty("user.home")), workspace,
                    worktreeManager, taskManager, agentNames);
            taskManager.onTaskDone(teamManager::handleTaskDone);
            registry.register(new TeamCreateTool(teamManager));
            registry.register(new TeamDeleteTool(teamManager));
            registry.register(new com.mewcode.team.tools.TaskCreateTool(teamManager));
            registry.register(new com.mewcode.team.tools.TaskGetTool(teamManager));
            registry.register(new com.mewcode.team.tools.TaskListTool(teamManager));
            registry.register(new com.mewcode.team.tools.TaskUpdateTool(teamManager));
            registry.register(new com.mewcode.team.tools.SendMessageTool(teamManager));
            AgentTool agentTool = new AgentTool(
                    subAgentCatalog,
                    taskManager,
                    null,
                    config.enableSubAgentBackground(),
                    alias -> resolveModelClient(config.getProviders(), alias), worktreeManager, teamManager);
            registry.register(agentTool);
            // ch08: 构造 SessionRuntime（跨 run 长生命周期状态）
            Team memberTeam = null;
            TeammateInfo memberInfo = null;
            SessionContext session;
            if (arguments.teamMember) {
                memberTeam = teamManager.get(arguments.teamName)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Team 不存在: " + arguments.teamName));
                memberInfo = validateTeamMemberIdentity(
                        memberTeam, arguments, launchWorkspace, workspace);
                Path memberSession = resolveFrom(launchWorkspace, arguments.sessionDir);
                Files.createDirectories(memberSession.resolve("tool-results"));
                session = new SessionContext(
                        arguments.agentId, memberSession, memberSession.resolve("tool-results"));
            } else {
                session = SessionContext.create(workspace);
            }
            Writer writer = Writer.create(session.sessionDir());
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try { writer.close(); } catch (IOException ignored) { }
            }, "session-writer-shutdown"));
            Thread.ofVirtual().name("mewcode-session-cleanup").start(() ->
                    SessionCleaner.cleanExpired(workspace.resolve(".mewcode/sessions"), Duration.ofDays(30)));
            ContentReplacementState replacement = new ContentReplacementState();
            Recovery.RecoveryState recovery = new Recovery.RecoveryState();
            AutoCompactTrackingState autoTracking = new AutoCompactTrackingState();
            int cw = !config.getProviders().isEmpty()
                    ? config.getProviders().getFirst().effectiveContextWindow()
                    : 200000;
            SessionRuntime runtime = new SessionRuntime(
                    replacement, recovery, autoTracking, session, cw);
            runtime.hookEngine = HookLoader.load(workspace, projectTrust.trusted());
            registry.register(new LoadSkillTool(catalog, runtime.activeSkills, registry));
            registry.register(new InstallSkillTool(catalog, workspace));
            for (Catalog.ValidationIssue issue : catalog.validateTools(registry)) {
                System.err.println("skill " + issue.skillName() + ": allowed_tool \"" + issue.toolName() + "\" not registered, skipped");
                catalog.remove(issue.skillName());
            }
            java.util.Set<String> reservedCommands = java.util.Set.of("clear", "compact", "do", "exit", "help", "hooks", "memory",
                    "permission", "plan", "resume", "session", "skill", "status");
            for (String name : catalog.names()) {
                if (reservedCommands.contains(name)) {
                    System.err.println("skill " + name + " skipped: command name is reserved");
                    catalog.remove(name);
                }
            }
            Executor skillExecutor = new Executor(catalog);

            if (arguments.teamMember) {
                runTeamMember(config.getProviders(), arguments, registry, permissions, runtime,
                        writer, memoryManager, instructions, catalog, subAgentCatalog,
                        teamManager, memberTeam, memberInfo, agentTool, workspace);
            } else if (arguments.prompt != null) {
                runPrompt(config.getProviders(), arguments.prompt, registry, permissions, runtime,
                        writer, memoryManager, instructions, catalog, agentTool);
            } else {
                MewCodeModel ui = new MewCodeModel(config.getProviders(), registry, permissions, runtime,
                        writer, memoryManager, instructions, catalog, skillExecutor,
                        taskManager, subAgentCatalog, agentTool);
                ui.setWorktreeManager(worktreeManager);
                ui.setTeamManager(teamManager);
                ui.setCoordinatorMode(Coordinator.isEnabled(config));
                new Program(ui).run();
            }
            dispatchSessionHook(runtime, Event.SESSION_END);
            // The MCP SDK keeps non-daemon pool threads alive even after closeGracefully(); an
            // explicit exit runs the mcp-shutdown hook (bounded close) and then halts them (N7).
            System.exit(0);
        } catch (ConfigException e) {
            System.err.println("配置错误：" + e.getMessage());
            System.exit(1);
        } catch (IllegalArgumentException e) {
            System.err.println("参数错误：" + e.getMessage());
            System.exit(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("请求被中断。");
            System.exit(130);
        } catch (Throwable e) {
            // Any other escape would leave the JVM hanging on the MCP SDK's non-daemon
            // threads with stdio children still alive; exiting runs the mcp-shutdown hook (F11/N7).
            System.err.println("致命错误：" + e);
            e.printStackTrace();
            System.exit(1);
        }
    }

    /** Non-interactive mode enables automation and safe smoke tests without rendering a TUI. */
    private static void runPrompt(List<ProviderConfig> providers, String prompt, ToolRegistry registry,
                                  PermissionEngine permissions, SessionRuntime runtime, Writer writer,
                                  Manager memoryManager, String instructions, Catalog catalog,
                                  AgentTool agentTool)
            throws InterruptedException {
        if (providers.size() != 1) {
            throw new IllegalArgumentException("非交互模式要求配置中恰好有一个 provider。");
        }
        LlmClient client = LlmClient.create(providers.getFirst());
        writer.setModel(client.model());
        memoryManager.setProvider(client, client.model());
        ConversationManager conversation = new ConversationManager(writer::onAppend, writer::onReplace);
        dispatchSessionHook(runtime, Event.SESSION_START);
        conversation.addUserMessage(prompt);
        // Non-interactive invocations have no human approval UI. ASK decisions are surfaced as
        // Approval events and denied by the consumer below; -p never implies BYPASS.
        Agent mainAgent = new Agent(client, registry, VERSION, permissions, runtime,
                memoryManager, instructions, catalog, List.of());
        agentTool.setParent(mainAgent);
        Mode promptMode = nonInteractiveMode(permissions.startMode());
        BlockingQueue<AgentEvent> events = mainAgent.run(
                conversation, promptMode, new CancelToken());
        TerminalSanitizer terminalSanitizer = new TerminalSanitizer();
        while (true) {
            AgentEvent event = events.take();
            if (event instanceof AgentEvent.Text text) {
                System.out.print(terminalSanitizer.sanitizeChunk(text.delta()));
                System.out.flush();
            } else if (event instanceof AgentEvent.Tool tool) {
                var detail = tool.event();
                if (detail.phase() == Phase.START) {
                    System.out.println("\n● "
                            + terminalSanitizer.sanitizeChunk(detail.name())
                            + "(" + terminalSanitizer.sanitizeChunk(
                                    detail.argumentsPreview()) + ")");
                } else {
                    String summary = terminalSanitizer.sanitizeChunk(detail.result())
                            .replaceAll("\\s+", " ").trim();
                    if (summary.length() > 300) summary = summary.substring(0, 297) + "...";
                    System.out.println("  ⎿ " + summary);
                }
            } else if (event instanceof AgentEvent.Iteration iteration) {
                System.out.println("\n[iteration " + iteration.number() + "]");
            } else if (event instanceof AgentEvent.UsageReport usage) {
                System.out.println("[tokens ↑" + usage.inputTokens() + " ↓" + usage.outputTokens()
                        + " cache_write=" + usage.cacheWrite() + " cache_read=" + usage.cacheRead() + "]");
            } else if (event instanceof AgentEvent.Notice notice) {
                System.out.println("\n"
                        + terminalSanitizer.sanitizeChunk(notice.message()));
            } else if (event instanceof com.mewcode.agent.CompactEvent compact) {
                System.out.println("\n◆ " + com.mewcode.tui.Commands.formatCompactNotice(compact));
            } else if (event instanceof AgentEvent.Approval approval) {
                approval.request().respond().offer(com.mewcode.permission.Outcome.DENY_ONCE);
                System.err.println("非交互模式无法确认工具调用，已拒绝。");
            } else if (event instanceof AgentEvent.Done) {
                System.out.println();
                return;
            } else if (event instanceof AgentEvent.Failed error) {
                System.err.println("请求失败："
                        + terminalSanitizer.sanitizeChunk(error.message()));
                System.exit(2);
            }
        }
    }

    /** A plain -p invocation never inherits the fully unguarded BYPASS mode. */
    static Mode nonInteractiveMode(Mode configured) {
        return configured == null || configured == Mode.BYPASS
                ? Mode.DEFAULT : configured;
    }

    /**
     * Worktree support is optional. A normal directory is an expected launch target, so only
     * report failures when Git metadata exists but the repository cannot be initialized.
     */
    static WorktreeManager tryCreateWorktreeManager(Path workspace) {
        if (!Files.exists(workspace.resolve(".git"))) return null;
        try {
            return new WorktreeManager(workspace);
        } catch (IOException error) {
            System.err.println("Worktree 管理器已降级：" + error.getMessage());
            return null;
        }
    }

    private static LlmClient resolveModelClient(List<ProviderConfig> providers, String alias) {
        if (alias == null || alias.isBlank() || "inherit".equalsIgnoreCase(alias)) return null;
        String needle = alias.toLowerCase(java.util.Locale.ROOT);
        return providers.stream()
                .filter(provider -> provider.getName().toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || provider.getModel().toLowerCase(java.util.Locale.ROOT).contains(needle))
                .findFirst()
                .map(LlmClient::create)
                .orElse(null);
    }

    private static void runTeamMember(
            List<ProviderConfig> providers,
            Arguments arguments,
            ToolRegistry registry,
            PermissionEngine permissions,
            SessionRuntime runtime,
            Writer writer,
            Manager memoryManager,
            String instructions,
            Catalog skillCatalog,
            com.mewcode.subagent.Catalog subAgentCatalog,
            TeamManager teamManager,
            Team team,
            TeammateInfo member,
            AgentTool agentTool,
            Path workspace) throws Exception {
        com.mewcode.subagent.Definition definition = subAgentCatalog
                .resolve(arguments.agentType)
                .orElseThrow(() -> new IllegalArgumentException(
                        "未知 Team agent type: " + arguments.agentType));
        String modelAlias = arguments.model.isBlank() ? definition.model() : arguments.model;
        LlmClient client;
        if (modelAlias.isBlank() || "inherit".equalsIgnoreCase(modelAlias)) {
            if (providers.isEmpty()) throw new IllegalArgumentException("没有可用 provider");
            client = LlmClient.create(providers.getFirst());
        } else {
            client = resolveModelClient(providers, modelAlias);
            if (client == null) {
                throw new IllegalArgumentException("找不到 Team member model: " + modelAlias);
            }
        }
        writer.setModel(client.model());
        memoryManager.setProvider(client, client.model());

        List<String> allowed = com.mewcode.tool.ToolFilter.applyAgentToolFilter(
                new com.mewcode.tool.ToolFilter.FilterParams(
                        registry.names(),
                        definition.source().ordinal() + 1,
                        true,
                        false,
                        definition.tools(),
                        definition.disallowedTools(),
                        registry.skillToolNames(),
                        true));
        String teamContext = """

                <team-context>
                Team: %s
                Member: %s
                Agent ID: %s
                Worktree: %s
                Report progress and results with TeamSendMessage. Plain assistant text is not
                delivered to the Lead. Do not create additional Team members.
                </team-context>
                """.formatted(team.sanitizedName(), member.name(), member.agentId(), workspace);
        Agent agent = Agent.builder()
                .client(client)
                .registry(registry)
                .version(VERSION)
                .permissions(permissions)
                .runtime(runtime)
                .memoryManager(memoryManager)
                .instructionText(instructions)
                .catalog(skillCatalog)
                .allowedTools(allowed)
                .systemPrompt(definition.systemPrompt() + teamContext)
                .maxTurns(definition.maxTurns())
                .permissionMode(arguments.planMode ? Mode.PLAN : definition.permissionMode())
                .dontAsk(true)
                .subAgent(member.name(), false)
                .build();
        agent.setToolContext(com.mewcode.tool.ToolContext.withCwd(workspace));
        agentTool.setParent(agent);

        Path archive = runtime.session.sessionDir().resolve("conversation.jsonl");
        List<com.mewcode.conversation.Message> history =
                Files.isRegularFile(archive) && Files.size(archive) > 0
                        ? SessionLoader.load(runtime.session.sessionDir()) : List.of();
        ConversationManager conversation = ConversationManager.fromMessages(
                history, writer::onAppend, writer::onReplace);
        dispatchSessionHook(runtime, Event.SESSION_START);
        new TeamMemberRunner(team, member, agent, conversation, runtime).run();
    }

    private static TeammateInfo validateTeamMemberIdentity(
            Team team, Arguments arguments, Path launchWorkspace, Path actualWorktree)
            throws IOException {
        TeammateInfo member = team.memberByAgentId(arguments.agentId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Team 中不存在 agent-id: " + arguments.agentId));
        if (!member.name().equals(arguments.memberName)) {
            throw new IllegalArgumentException("--member 与 Team 成员记录不匹配");
        }
        if (member.backendType() == com.mewcode.team.BackendType.IN_PROCESS) {
            throw new IllegalArgumentException("in-process Team 成员不能使用 --team-member CLI");
        }
        Path recordedWorktree = resolveFrom(launchWorkspace, member.worktreePath()).toRealPath();
        if (!recordedWorktree.equals(actualWorktree)) {
            throw new IllegalArgumentException("--worktree 与 Team 成员记录不匹配");
        }
        Path requestedSession = resolveFrom(launchWorkspace, arguments.sessionDir);
        Path recordedSession = resolveFrom(launchWorkspace, member.sessionDir());
        if (!recordedSession.equals(requestedSession)) {
            throw new IllegalArgumentException("--session-dir 与 Team 成员记录不匹配");
        }
        return member;
    }

    private static Path resolveFrom(Path root, String value) {
        Path path = Path.of(value);
        return (path.isAbsolute() ? path : root.resolve(path)).toAbsolutePath().normalize();
    }

    private static void dispatchSessionHook(SessionRuntime runtime, Event event) {
        if (runtime == null || runtime.hookEngine == null) return;
        var result = runtime.hookEngine.dispatch(event, new Payload(java.util.Map.of(
                "event", event.wireName(), "session_id", runtime.session == null ? "" : runtime.session.sessionId(),
                "cwd", Path.of("").toAbsolutePath().normalize().toString(), "mode", "default")));
        runtime.appendReminders(result.injectedPrompts());
    }

    private static final class Arguments {
        private final String configPath;
        private final String prompt;
        private final boolean trustProject;
        private final boolean teamMember;
        private final String teamName;
        private final String memberName;
        private final String agentId;
        private final String sessionDir;
        private final String worktree;
        private final String agentType;
        private final String model;
        private final boolean planMode;

        private Arguments(String configPath, String prompt, boolean trustProject,
                          boolean teamMember, String teamName, String memberName,
                          String agentId, String sessionDir, String worktree,
                          String agentType, String model, boolean planMode) {
            this.configPath = configPath;
            this.prompt = prompt;
            this.trustProject = trustProject;
            this.teamMember = teamMember;
            this.teamName = teamName;
            this.memberName = memberName;
            this.agentId = agentId;
            this.sessionDir = sessionDir;
            this.worktree = worktree;
            this.agentType = agentType;
            this.model = model;
            this.planMode = planMode;
        }

        private static Arguments parse(String[] args) {
            String config = ".mewcode/config.yaml";
            String prompt = null;
            boolean trustProject = false;
            boolean teamMember = false;
            String teamName = "";
            String memberName = "";
            String agentId = "";
            String sessionDir = "";
            String worktree = "";
            String agentType = "";
            String model = "";
            boolean planMode = false;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "-p", "--prompt" -> {
                        if (++i >= args.length) throw new IllegalArgumentException(args[i - 1] + " requires text");
                        prompt = args[i];
                    }
                    case "--config" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--config requires a path");
                        config = args[i];
                    }
                    case "--trust-project" -> trustProject = true;
                    case "--team-member" -> teamMember = true;
                    case "--team" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--team requires a value");
                        teamName = args[i];
                    }
                    case "--member" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--member requires a value");
                        memberName = args[i];
                    }
                    case "--agent-id" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--agent-id requires a value");
                        agentId = args[i];
                    }
                    case "--session-dir" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--session-dir requires a path");
                        sessionDir = args[i];
                    }
                    case "--worktree" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--worktree requires a path");
                        worktree = args[i];
                    }
                    case "--agent-type" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--agent-type requires a value");
                        agentType = args[i];
                    }
                    case "--model" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("--model requires a value");
                        model = args[i];
                    }
                    case "--plan-mode" -> planMode = true;
                    case "--help", "-h" -> {
                        System.out.println("Usage: java -jar mewcode.jar [-p prompt] [--config path]"
                                + " [--trust-project]\n"
                                + "       mewcode --team-member --team name --member name"
                                + " --agent-id id --session-dir path --worktree path"
                                + " --agent-type type [--model alias] [--plan-mode]");
                        System.exit(0);
                    }
                    default -> throw new IllegalArgumentException("unknown option " + args[i]);
                }
            }
            if (teamMember) {
                if (prompt != null) {
                    throw new IllegalArgumentException("--team-member 不能与 --prompt 同时使用");
                }
                requireMemberArgument("--team", teamName);
                requireMemberArgument("--member", memberName);
                requireMemberArgument("--agent-id", agentId);
                requireMemberArgument("--session-dir", sessionDir);
                requireMemberArgument("--worktree", worktree);
                requireMemberArgument("--agent-type", agentType);
            } else if (!teamName.isBlank() || !memberName.isBlank() || !agentId.isBlank()
                    || !sessionDir.isBlank() || !worktree.isBlank() || !agentType.isBlank()
                    || !model.isBlank() || planMode) {
                throw new IllegalArgumentException(
                        "Team 成员参数只能与 --team-member 一起使用");
            }
            return new Arguments(config, prompt, trustProject, teamMember, teamName,
                    memberName, agentId, sessionDir, worktree, agentType, model, planMode);
        }

        private static void requireMemberArgument(String option, String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("--team-member requires " + option);
            }
        }
    }
}
