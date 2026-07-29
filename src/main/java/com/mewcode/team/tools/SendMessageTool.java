package com.mewcode.team.tools;

import com.mewcode.agent.Agent;
import com.mewcode.permission.Mode;
import com.mewcode.task.Status;
import com.mewcode.team.BackendType;
import com.mewcode.team.MemberNotFoundException;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.backend.BackendFactory;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Team-scoped messaging; deliberately namespaced away from the ch13 SendMessage tool. */
public final class SendMessageTool implements Tool {
    private final TeamManager manager;

    public SendMessageTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override public String name() { return "TeamSendMessage"; }
    @Override public String description() { return "向同一 Team 的成员发送消息或广播。"; }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "to", TeamToolSupport.str("to", "成员名、agentId 或 *"),
                        "summary", TeamToolSupport.str("summary", "5-10 词摘要"),
                        "message", TeamToolSupport.str("message", "消息内容"),
                        "type", TeamToolSupport.str("type", "消息类型"),
                        "payload", Map.of("type", "object"),
                        "teamName", TeamToolSupport.str("teamName", "团队名称")),
                "required", List.of("to"),
                "additionalProperties", false);
    }

    @Override public boolean readOnly() { return false; }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        try {
            Team team = TeamToolSupport.team(manager, arguments);
            String to = TeamToolSupport.text(arguments, "to");
            String summary = TeamToolSupport.text(arguments, "summary");
            String content = TeamToolSupport.text(arguments, "message");
            MessageType type = TeamToolSupport.text(arguments, "type").isBlank()
                    ? MessageType.TEXT
                    : MessageType.fromWire(TeamToolSupport.text(arguments, "type"));
            Map<String, Object> payload = arguments.get("payload") instanceof Map<?, ?> raw
                    ? stringKeyMap(raw) : Map.of();
            Agent.ExecutionContext caller = Agent.currentExecutionContext();
            String sender = caller == null || caller.name().isBlank() ? "lead" : caller.name();
            if (type == MessageType.PLAN_APPROVAL_RESPONSE && !"lead".equals(sender)) {
                return ToolResult.error("只有 Team Lead 可以批准或驳回计划");
            }
            List<TeammateInfo> targets = resolveTargets(team, to, sender);
            if (type == MessageType.SHUTDOWN_RESPONSE
                    && targets.stream().anyMatch(target -> !"lead".equals(target.name()))) {
                return ToolResult.error("shutdown_response 只能发给 Team Lead");
            }
            if (type == MessageType.TEXT && summary.isBlank()) {
                return ToolResult.error("text 消息必须提供 summary");
            }

            Mailbox mailbox = new Mailbox(team.mailboxDir());
            for (TeammateInfo target : targets) {
                mailbox.write(target.agentId(), new Message(
                        sender, target.name(), type, summary, content, payload, 0, false));
                deliver(team, target, type, payload, content);
            }
            return TeamToolSupport.json(Map.of(
                    "deliveredTo", targets.stream().map(TeammateInfo::agentId).toList(),
                    "timestamp", System.currentTimeMillis()));
        } catch (Exception error) {
            return ToolResult.error(error.getMessage());
        }
    }

    private List<TeammateInfo> resolveTargets(Team team, String to, String sender) {
        if ("*".equals(to)) {
            return team.members().stream().filter(member -> !member.name().equals(sender)).toList();
        }
        String agentId = manager.registry().resolve(to).orElse(to);
        return List.of(team.memberByAgentId(agentId)
                .orElseThrow(() -> new MemberNotFoundException(to)));
    }

    private void deliver(Team team, TeammateInfo target, MessageType type,
                         Map<String, Object> payload, String content) throws Exception {
        if (target.backendType() != BackendType.IN_PROCESS) {
            BackendFactory.create(target.backendType(), manager.taskManager())
                    .wake(target.paneId(), target.agentId());
            return;
        }
        manager.taskManager().get(target.agentId()).ifPresent(task -> {
            if (type == MessageType.PLAN_APPROVAL_RESPONSE
                    && Boolean.TRUE.equals(payload.get("approve"))) {
                task.subAgent().setPermissionMode(Mode.DEFAULT);
            }
            if (task.status() != Status.RUNNING && !content.isBlank()) {
                try {
                    team.setMemberActive(target.name(), true);
                    manager.taskManager().sendMessage(target.name(), content);
                } catch (Exception error) {
                    throw new ResumeFailure(error);
                }
            }
        });
    }

    private static Map<String, Object> stringKeyMap(Map<?, ?> source) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return Map.copyOf(result);
    }

    private static final class ResumeFailure extends RuntimeException {
        private ResumeFailure(Throwable cause) { super(cause.getMessage(), cause); }
    }
}
