package com.mewcode.command;

import java.util.List;

/** Registers the complete built-in command set from one source of truth. */
public final class Builtins {
    private Builtins() { }

    public static void registerAll(CommandRegistry registry) {
        register(registry, "hooks", "List loaded hooks", Kind.LOCAL, BuiltinLocal.hooks());
        register(registry, "clear", "结束当前会话并开启新会话", Kind.UI, BuiltinUi.clear());
        register(registry, "compact", "手动压缩当前上下文", Kind.UI, BuiltinUi.compact());
        register(registry, "do", "按当前计划开始执行", Kind.PROMPT, BuiltinPrompt.doRun());
        register(registry, "exit", "关闭 MewCode", Kind.UI, BuiltinUi.exit());
        register(registry, "help", "显示可用命令", Kind.LOCAL, BuiltinLocal.help(registry));
        register(registry, "memory", "列出已加载的记忆文件", Kind.LOCAL, BuiltinLocal.memory());
        register(registry, "permission", "显示当前权限模式", Kind.LOCAL, BuiltinLocal.permission());
        register(registry, "plan", "切换到计划模式", Kind.UI, BuiltinUi.plan());
        register(registry, "resume", "恢复历史会话", Kind.UI, BuiltinUi.resume());
        register(registry, "session", "显示当前会话信息", Kind.LOCAL, BuiltinLocal.session());
        register(registry, "skill", "列出已加载的 Skill", Kind.LOCAL, BuiltinSkill.list());
        register(registry, "status", "显示运行状态", Kind.LOCAL, BuiltinLocal.status());
        registry.register(new Command("worktree", List.of(), "管理隔离 Git Worktree", Kind.LOCAL,
                true, WorktreeCommand::usage));
    }

    private static void register(CommandRegistry registry, String name, String description, Kind kind,
                                 Command.Handler handler) {
        registry.register(new Command(name, List.of(), description, kind, false, handler));
    }
}
