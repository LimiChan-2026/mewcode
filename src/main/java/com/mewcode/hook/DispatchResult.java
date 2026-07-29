package com.mewcode.hook;

import java.util.List;

public record DispatchResult(boolean blocked, String reason, String blockingHookName, List<String> injectedPrompts) {
    public DispatchResult { injectedPrompts = injectedPrompts == null ? List.of() : List.copyOf(injectedPrompts); }
    public static DispatchResult empty() { return new DispatchResult(false, "", "", List.of()); }
}
