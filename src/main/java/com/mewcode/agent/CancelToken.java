package com.mewcode.agent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** Thread-safe per-turn cancellation signal with lightweight cancellation hooks. */
public final class CancelToken {
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final List<Runnable> hooks = new CopyOnWriteArrayList<>();

    public boolean isCancelled() { return cancelled.get(); }

    public void cancel() {
        if (!cancelled.compareAndSet(false, true)) return;
        for (Runnable hook : hooks) {
            try { hook.run(); } catch (RuntimeException ignored) { }
        }
    }

    public void onCancel(Runnable hook) {
        if (isCancelled()) hook.run();
        else {
            hooks.add(hook);
            if (isCancelled() && hooks.remove(hook)) hook.run();
        }
    }
}

