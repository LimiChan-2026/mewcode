package com.mewcode.compact;

import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.ContentReplacementState.Decision;
import com.mewcode.compact.state.ContentReplacementState.DecisionResult;
import com.mewcode.compact.state.SessionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateTest {
    @TempDir Path workspace;

    @Test void sessionContextCreatesDirectoryWithExpectedIdShape() throws Exception {
        SessionContext session = SessionContext.create(workspace);
        assertTrue(session.sessionId().matches("\\d{8}-\\d{6}-[0-9a-f]{4}"),
                "sessionId 应形如 YYYYMMDD-HHMMSS-xxxx: " + session.sessionId());
        assertTrue(Files.isDirectory(session.sessionDir()));
        assertTrue(Files.isDirectory(session.spillDir()));
        assertTrue(session.spillDir().toString().contains(session.sessionId()));

        SessionContext second = SessionContext.create(workspace);
        assertNotEquals(session.sessionId(), second.sessionId(), "两次 create 应得到不同会话 id");
    }

    @Test void decideOnceFreezesKeptDecision() {
        ContentReplacementState state = new ContentReplacementState();
        assertEquals("原文", state.decideOnce("id-1", "原文",
                () -> new DecisionResult(Decision.KEPT, null)));
        // 冻结后回调不应再被调用
        assertEquals("原文", state.decideOnce("id-1", "原文", () -> {
            throw new AssertionError("已决策的 id 不应再触发回调");
        }));
    }

    @Test void decideOnceFreezesReplacedPreviewAsSameReference() {
        ContentReplacementState state = new ContentReplacementState();
        String preview = "[preview] 替换体";
        assertEquals(preview, state.decideOnce("id-2", "原文",
                () -> new DecisionResult(Decision.REPLACED, preview)));
        String second = state.decideOnce("id-2", "原文", () -> {
            throw new AssertionError("已决策的 id 不应再触发回调");
        });
        assertSame(preview, second, "同一 id 每轮都应复用同一份预览字符串引用");
    }

    @Test void decideOnceSkipLeavesLedgerUntouchedForRetry() {
        ContentReplacementState state = new ContentReplacementState();
        assertEquals("原文", state.decideOnce("id-3", "原文",
                () -> new DecisionResult(Decision.SKIP, null)));
        // SKIP 未写账本：下一次仍会走回调，可改判 REPLACED
        AtomicInteger invoked = new AtomicInteger();
        String result = state.decideOnce("id-3", "原文", () -> {
            invoked.incrementAndGet();
            return new DecisionResult(Decision.REPLACED, "预览");
        });
        assertEquals(1, invoked.get());
        assertEquals("预览", result);
    }

    @Test void recoveryStateSnapshotIsSortedNewestFirstAndImmutable() {
        Recovery.RecoveryState state = new Recovery.RecoveryState();
        state.recordFile(workspace.resolve("a.txt").toString(), "aaa");
        state.recordFile(workspace.resolve("b.txt").toString(), "bbb");
        state.recordFile(workspace.resolve("a.txt").toString(), "aaa-v2");
        List<Recovery.FileReadRecord> snapshot = state.snapshot();
        assertEquals(2, snapshot.size(), "同一路径应只保留一条最新记录");
        assertTrue(snapshot.get(0).timestamp().compareTo(snapshot.get(1).timestamp()) >= 0,
                "快照应按时间戳倒序");
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add(snapshot.get(0)));
    }

    @Test void recoveryStateSurvivesConcurrentRecordAndSnapshot() throws Exception {
        Recovery.RecoveryState state = new Recovery.RecoveryState();
        int threads = 50;
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            int n = i;
            Thread.startVirtualThread(() -> {
                try {
                    state.recordFile(workspace.resolve("f" + (n % 7) + ".txt").toString(), "c" + n);
                    state.snapshot();
                } finally {
                    done.countDown();
                }
            });
        }
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(7, state.snapshot().size());
    }

    @Test void autoTrackingTripsAfterThreeConsecutiveFailuresAndSuccessResets() {
        AutoCompactTrackingState tracking = new AutoCompactTrackingState();
        tracking.recordFailure();
        tracking.recordFailure();
        assertFalse(tracking.tripped());
        tracking.recordSuccess();
        tracking.recordFailure();
        tracking.recordFailure();
        assertFalse(tracking.tripped(), "成功应清零连续失败计数");
        tracking.recordFailure();
        assertTrue(tracking.tripped());
        tracking.recordSuccess();
        assertFalse(tracking.tripped(), "熔断后一次成功应立即恢复");
    }

    @Test void autoTrackingConcurrentAccessDoesNotCorruptState() throws Exception {
        AutoCompactTrackingState tracking = new AutoCompactTrackingState();
        int threads = 60;
        CountDownLatch done = new CountDownLatch(threads);
        List<Thread> started = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int n = i;
            started.add(Thread.startVirtualThread(() -> {
                try {
                    if (n % 3 == 0) tracking.recordSuccess();
                    else if (n % 3 == 1) tracking.recordFailure();
                    else tracking.tripped();
                } finally {
                    done.countDown();
                }
            }));
        }
        assertTrue(done.await(10, TimeUnit.SECONDS));
        // 收尾到确定状态：连续 3 次失败必然跳闸
        tracking.recordFailure();
        tracking.recordFailure();
        tracking.recordFailure();
        assertTrue(tracking.tripped());
    }
}
