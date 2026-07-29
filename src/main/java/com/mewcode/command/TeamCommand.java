package com.mewcode.command;

import com.mewcode.team.TeamManager;

/** Local inspection and emergency-control commands for durable Teams. */
public final class TeamCommand {
    private TeamCommand() { }
    public static void handle(Ui ui, TeamManager manager, String arguments) throws Exception {
        if (manager == null) { ui.error("Team 功能未启用"); return; }
        String[] words = arguments == null || arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        if (words.length == 0 || "list".equals(words[0])) {
            var teams = manager.list();
            ui.println(teams.isEmpty() ? "没有 Team" : teams.stream().map(t -> {
                long active = t.members().stream().filter(m -> !Boolean.FALSE.equals(m.isActive())).count();
                return t.sanitizedName() + "  " + t.backend().wireValue() + "  " + t.members().size() + " 成员  [" + active + "/" + t.members().size() + "] 活跃";
            }).collect(java.util.stream.Collectors.joining("\n")));
            return;
        }
        if ("info".equals(words[0]) && words.length == 2) {
            var team = manager.get(words[1]).orElseThrow(() -> new IllegalArgumentException("Team 不存在: " + words[1]));
            String members = team.members().stream().map(m -> m.name() + "  " + m.agentId() + "  " + m.backendType().wireValue() + "  active=" + m.isActive() + "\n  " + m.worktreePath()).collect(java.util.stream.Collectors.joining("\n"));
            ui.println(team.sanitizedName() + "\n配置: " + team.configPath() + "\n" + members); return;
        }
        if ("delete".equals(words[0]) && words.length >= 2) { manager.delete(words[1], words.length == 3 && "--force".equals(words[2])); ui.println("已删除 Team: " + words[1]); return; }
        ui.println("用法：/team list | info <name> | delete <name> [--force]");
    }
}
