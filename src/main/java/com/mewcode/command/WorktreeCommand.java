package com.mewcode.command;

import java.util.Arrays;

/** Parser and handler for the argument-bearing /worktree command family. */
public final class WorktreeCommand {
    private WorktreeCommand() { }

    public static void handle(Ui ui, String arguments) throws Exception {
        WorktreeAccessor accessor = ui.worktreeAccessor();
        if (accessor == null) { ui.error("当前目录不是 Git 仓库，Worktree 功能未启用"); return; }
        String[] words = arguments == null || arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        if (words.length == 0) { usage(ui); return; }
        switch (words[0]) {
            case "create" -> {
                if (words.length != 2) { usage(ui); return; }
                WorktreeSummary result = accessor.create(words[1]);
                ui.println("Worktree 已创建：" + result.path() + "（分支 " + result.branch() + "）");
            }
            case "list" -> {
                if (words.length != 1) { usage(ui); return; }
                var values = accessor.list();
                ui.println(values.isEmpty() ? "没有 worktree" : values.stream().map(value -> value.name() + "  "
                        + value.path() + "  " + value.branch() + (value.active() ? "  [active]" : "")
                        + (value.manual() ? "  [manual]" : "")).collect(java.util.stream.Collectors.joining("\n")));
            }
            case "enter" -> {
                if (words.length != 2) { usage(ui); return; }
                ui.println("已进入 " + words[1] + "：" + accessor.enter(words[1]));
            }
            case "exit" -> {
                boolean remove = contains(words, "--remove");
                boolean discard = contains(words, "--discard");
                if (!validExit(words)) { usage(ui); return; }
                var result = accessor.exit(remove, discard);
                ui.println(result.removed() ? "已退出并删除 worktree：" + result.path() : "已退出 worktree：" + result.path());
            }
            case "remove" -> {
                if (words.length < 2 || words.length > 3 || (words.length == 3 && !"--discard".equals(words[2]))) { usage(ui); return; }
                accessor.remove(words[1], words.length == 3);
                ui.println("已删除 worktree：" + words[1]);
            }
            default -> usage(ui);
        }
    }

    public static void usage(Ui ui) {
        ui.println("用法：/worktree create <名称> | list | enter <名称> | exit [--remove] [--discard] | remove <名称> [--discard]");
    }

    private static boolean contains(String[] words, String value) { return Arrays.asList(words).contains(value); }
    private static boolean validExit(String[] words) {
        return Arrays.stream(words).skip(1).allMatch(value -> "--remove".equals(value) || "--discard".equals(value));
    }
}
