package com.mewcode.agent;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.subagent.Definition;
import com.mewcode.tool.ToolContext;
import com.mewcode.worktree.AutoCleanupReport;
import com.mewcode.worktree.Worktree;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.worktree.WorktreeNaming;
import java.nio.file.Path;
import java.util.concurrent.SubmissionPublisher;

/** Runs a child Agent in a disposable repository worktree. */
final class AgentWorktreeRunner {
    private final WorktreeManager manager;
    AgentWorktreeRunner(WorktreeManager manager) { this.manager = manager; }

    static String buildWorktreeNotice(Path parentCwd, Path worktreePath) {
        return "<worktree-context>\n"
                + "你当前在一个独立的 Git Worktree 副本中工作，与父 Agent 隔离。\n"
                + "- 父目录: " + parentCwd + "\n"
                + "- 你的工作目录: " + worktreePath + "\n"
                + "- 父 Agent 提到的绝对路径基于父目录；请替换前缀后再访问。\n"
                + "- 编辑文件前，必须在本地 Worktree 中重新读取一次目标文件。\n"
                + "</worktree-context>";
    }

    String execute(ToolContext context, Definition definition, Agent child,
                   ConversationManager conversation, String prompt,
                   CancelToken cancel, SubmissionPublisher<AgentEvent> events) throws Exception {
        String name = WorktreeNaming.randomAgentName();
        Worktree worktree = manager.create(name, "HEAD", false);
        String result = "";
        Throwable failure = null;
        try {
            Path parent = context.resolvePath("");
            child.setToolContext(context.at(worktree.path()));
            result = child.runToCompletion(cancel, conversation,
                    buildWorktreeNotice(parent, worktree.path()) + "\n\n" + prompt, events);
        } catch (Throwable error) {
            failure = error;
            throw error;
        } finally {
            try {
                AutoCleanupReport report = manager.autoCleanup(name);
                if (report.kept() && failure == null) {
                    result += "\n[Worktree 保留在 " + report.path() + "，分支 " + report.branch() + "]";
                }
            } catch (Exception cleanupError) {
                if (failure == null) throw cleanupError;
                failure.addSuppressed(cleanupError);
            }
        }
        return result;
    }
}
