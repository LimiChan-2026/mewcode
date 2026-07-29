package com.mewcode.compact.state;

import com.mewcode.compact.CompactConstants;

import java.util.concurrent.locks.ReentrantLock;

/** 跟踪自动摘要连续失败次数，用于熔断。手动 / 紧急压缩路径不读这个字段。 */
public final class AutoCompactTrackingState {

    private final ReentrantLock lock = new ReentrantLock();
    private int consecutiveFailures = 0;

    public void recordSuccess() {
        lock.lock();
        try {
            consecutiveFailures = 0;
        } finally {
            lock.unlock();
        }
    }

    public void recordFailure() {
        lock.lock();
        try {
            consecutiveFailures++;
        } finally {
            lock.unlock();
        }
    }

    public boolean tripped() {
        lock.lock();
        try {
            return consecutiveFailures >= CompactConstants.MAX_CONSECUTIVE_AUTO_COMPACT_FAILURES;
        } finally {
            lock.unlock();
        }
    }

    public void clear() {
        lock.lock();
        try { consecutiveFailures = 0; } finally { lock.unlock(); }
    }
}
