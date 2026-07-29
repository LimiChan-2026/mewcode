package com.mewcode.agent;

/** 压缩状态事件，TUI 据此渲染"正在压缩上下文..."等状态提示。 */
public record CompactEvent(
        CompactPhase phase,
        long before,
        long after,
        Throwable error
) implements AgentEvent {}
