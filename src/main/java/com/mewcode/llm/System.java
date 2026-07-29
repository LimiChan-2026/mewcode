package com.mewcode.llm;

/** Stable cacheable instructions and dynamic environment context for one request. */
public record System(String stable, String environment) {
    public System {
        stable = stable == null ? "" : stable;
        environment = environment == null ? "" : environment;
    }
}
