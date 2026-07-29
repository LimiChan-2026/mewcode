package com.mewcode.compact.state;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 会话级的"工具结果替换决策账本"。
 *
 * seenIds 记录已经决策过的 toolUseId，无论决策是替换还是保留原文。
 * replacements 只保存"决定替换"那一支的预览字符串，键是 toolUseId。
 * 同一个 toolUseId 一旦进入 seenIds 就再也不会被重新评估，保证 prompt cache 稳定。
 */
public final class ContentReplacementState {

    private final ReentrantLock lock = new ReentrantLock();
    private final Set<String> seenIds = new HashSet<>();
    private final Map<String, String> replacements = new HashMap<>();

    public enum Decision { KEPT, REPLACED, SKIP }

    public record DecisionResult(Decision decision, String preview) {}

    /**
     * decideOnce 在持锁状态下完成"查账本 → 决策 → 写账本"原子操作。
     *
     * 若 id 已 Seen：直接返回账本中存量结果（KEPT 返回 original，REPLACED 返回 replacements[id]）。
     * 若 id 未 Seen：调 decide.get() 回调（仍在持锁状态）：
     *   - 回调返回 KEPT → 写 seenIds，不写 replacements；返回 original。
     *   - 回调返回 REPLACED → 写 seenIds + replacements；返回 preview。
     *   - 回调返回 SKIP → 既不写 seenIds 也不写 replacements；返回 original，下一轮重试。
     */
    public String decideOnce(String id, String original, Supplier<DecisionResult> decide) {
        lock.lock();
        try {
            if (seenIds.contains(id)) {
                return replacements.getOrDefault(id, original);
            }
            DecisionResult r = decide.get();
            return switch (r.decision()) {
                case KEPT -> {
                    seenIds.add(id);
                    yield original;
                }
                case REPLACED -> {
                    seenIds.add(id);
                    replacements.put(id, r.preview());
                    yield r.preview();
                }
                case SKIP -> original;
            };
        } finally {
            lock.unlock();
        }
    }

    public void clear() {
        lock.lock();
        try { seenIds.clear(); replacements.clear(); } finally { lock.unlock(); }
    }
}
