package com.mewcode.agent;

public sealed interface AgentEvent permits AgentEvent.Text, AgentEvent.Tool, AgentEvent.UsageReport,
        AgentEvent.Iteration, AgentEvent.Notice, AgentEvent.Approval, AgentEvent.Done, AgentEvent.Failed,
        CompactEvent {
    record Text(String delta) implements AgentEvent { }
    record Tool(ToolEvent event) implements AgentEvent { }
    record UsageReport(long inputTokens, long outputTokens, long cacheWrite, long cacheRead) implements AgentEvent {
        public UsageReport(long inputTokens, long outputTokens) {
            this(inputTokens, outputTokens, 0, 0);
        }
    }
    record Iteration(int number) implements AgentEvent { }
    record Notice(String message) implements AgentEvent { }
    record Approval(ApprovalRequest request) implements AgentEvent { }
    record Done() implements AgentEvent { }
    record Failed(String message) implements AgentEvent { }
}
