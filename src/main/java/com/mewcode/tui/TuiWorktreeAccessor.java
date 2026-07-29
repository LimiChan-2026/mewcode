package com.mewcode.tui;

import com.mewcode.command.WorktreeAccessor;
import com.mewcode.command.WorktreeSummary;
import com.mewcode.worktree.ExitAction;
import com.mewcode.worktree.ExitOptions;
import com.mewcode.worktree.ExitReport;
import com.mewcode.worktree.WorktreeManager;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

final class TuiWorktreeAccessor implements WorktreeAccessor {
    private final WorktreeManager manager;
    private final Consumer<Path> activeCwd;
    TuiWorktreeAccessor(WorktreeManager manager, Consumer<Path> activeCwd) {
        this.manager = manager; this.activeCwd = activeCwd;
    }
    @Override public WorktreeSummary create(String name) throws IOException {
        var wt = manager.create(name, "HEAD", true);
        return summary(wt, false);
    }
    @Override public List<WorktreeSummary> list() {
        String active = manager.currentSession() == null ? "" : manager.currentSession().worktreeName();
        return manager.list().stream().map(wt -> new WorktreeSummary(wt.name(), wt.path().toString(), wt.branch(),
                wt.name().equals(active), wt.manual())).toList();
    }
    @Override public String enter(String name) throws IOException {
        var session = manager.enter(name);
        activeCwd.accept(Path.of(session.worktreePath()));
        return session.worktreePath();
    }
    @Override public ExitReport exit(boolean remove, boolean discard) throws IOException {
        var session = manager.currentSession();
        if (session == null) throw new IOException("当前没有 worktree 会话");
        var result = manager.exit(session.worktreeName(), remove ? ExitAction.REMOVE : ExitAction.KEEP,
                new ExitOptions(discard));
        activeCwd.accept(Path.of(session.originalCwd()));
        return result;
    }
    @Override public void remove(String name, boolean discard) throws IOException {
        var session = manager.currentSession();
        manager.remove(name, new ExitOptions(discard));
        if (session != null && session.worktreeName().equals(name)) {
            activeCwd.accept(Path.of(session.originalCwd()));
        }
    }
    private static WorktreeSummary summary(com.mewcode.worktree.Worktree wt, boolean active) {
        return new WorktreeSummary(wt.name(), wt.path().toString(), wt.branch(), active, wt.manual());
    }
}
