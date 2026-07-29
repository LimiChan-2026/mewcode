package com.mewcode.hook;

import java.time.Duration;

public record HookRule(String name, Event event, Condition condition, Action action, boolean onlyOnce,
                       boolean async, Duration timeout, String source) {
    public HookRule { timeout = timeout == null ? Duration.ofSeconds(30) : timeout; }
}
