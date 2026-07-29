package com.mewcode.worktree;

/** Validates user supplied worktree names before they are used in a path or branch name. */
public final class WorktreeSlug {
    private WorktreeSlug() { }

    public static void validate(String name) {
        if (name == null || name.isEmpty()) throw invalid("名称不能为空");
        if (name.length() > 64) throw invalid("名称不能超过 64 个字符");
        if (name.startsWith("/") || name.endsWith("/") || name.contains("//")) {
            throw invalid("名称不能以 / 开头或结尾，也不能包含连续的 //");
        }
        for (String part : name.split("/")) {
            if (part.equals(".") || part.equals("..")) throw invalid("名称不能包含 . 或 .. 段");
            if (!part.matches("[a-zA-Z0-9._-]+")) throw invalid("名称只能包含字母、数字、点、下划线、短横线和 /");
        }
    }

    public static String flatten(String name) {
        validate(name);
        return name.replace('/', '+');
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("无效的 worktree 名称：" + reason);
    }
}
