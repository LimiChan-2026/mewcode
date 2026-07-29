package com.mewcode.agent;

import com.mewcode.compact.Recovery;
import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.skills.ActiveSkills;
import com.mewcode.hook.HookEngine;

import java.util.ArrayList;
import java.util.List;

import java.util.concurrent.locks.ReentrantLock;

/**
 * TUI Model 跨 run 持有的长生命周期状态容器。
 * compact 是逻辑层，对状态零持有、可重入。
 */
public final class SessionRuntime {

    public final ContentReplacementState replacement;
    public final Recovery.RecoveryState recovery;
    public final AutoCompactTrackingState autoTracking;
    public volatile SessionContext session;
    public volatile int contextWindow;
    public final ActiveSkills activeSkills = new ActiveSkills();
    public volatile HookEngine hookEngine;
    private final List<String> pendingReminders = new ArrayList<>();

    private final ReentrantLock anchorLock = new ReentrantLock();
    private long usageAnchor;   // 主对话路径 Stream 真实 usage 之和；摘要请求不更新
    private int anchorMsgLen;   // anchor 当时 conversation.size()
    private long turnCount;

    public SessionRuntime(
            ContentReplacementState replacement,
            Recovery.RecoveryState recovery,
            AutoCompactTrackingState autoTracking,
            SessionContext session,
            int contextWindow) {
        this.replacement = replacement;
        this.recovery = recovery;
        this.autoTracking = autoTracking;
        this.session = session;
        this.contextWindow = contextWindow;
    }

    public long getUsageAnchor() {
        anchorLock.lock();
        try { return usageAnchor; } finally { anchorLock.unlock(); }
    }

    public int getAnchorMsgLen() {
        anchorLock.lock();
        try { return anchorMsgLen; } finally { anchorLock.unlock(); }
    }

    public void updateAnchor(long anchor, int msgLen) {
        anchorLock.lock();
        try {
            this.usageAnchor = anchor;
            this.anchorMsgLen = msgLen;
        } finally {
            anchorLock.unlock();
        }
    }

    public synchronized long incrementTurnCount() { return ++turnCount; }
    public synchronized long turnCount() { return turnCount; }

    public synchronized void appendReminders(List<String> prompts) {
        if (prompts != null) pendingReminders.addAll(prompts.stream().filter(prompt -> prompt != null && !prompt.isBlank()).toList());
    }

    public synchronized List<String> takeReminders() {
        List<String> result = List.copyOf(pendingReminders);
        pendingReminders.clear();
        return result;
    }

    /** Starts compact accounting afresh after the UI creates a new persisted session. */
    public void resetForNewSession(SessionContext newSession) {
        anchorLock.lock();
        try {
            replacement.clear();
            recovery.clear();
            autoTracking.clear();
            activeSkills.clear();
            pendingReminders.clear();
            if (hookEngine != null) hookEngine.resetForNewSession();
            session = newSession;
            usageAnchor = 0;
            anchorMsgLen = 0;
        } finally { anchorLock.unlock(); }
        synchronized (this) { turnCount = 0; }
    }
}
