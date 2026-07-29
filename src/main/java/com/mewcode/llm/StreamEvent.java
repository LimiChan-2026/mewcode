package com.mewcode.llm;

public sealed interface StreamEvent permits StreamEvent.TextDelta, StreamEvent.ThinkingDelta,
        StreamEvent.ToolCallComplete, StreamEvent.UsageEvent, StreamEvent.StreamEnd, StreamEvent.Error {
    record TextDelta(String text) implements StreamEvent { }
    record ThinkingDelta(String text) implements StreamEvent { }
    record ToolCallComplete(ToolCall call) implements StreamEvent { }
    record UsageEvent(Usage usage) implements StreamEvent { }
    record StreamEnd(String stopReason, int inputTokens, int outputTokens) implements StreamEvent { }
    /** cause 非 null 时携带类型化错误（如 {@link PromptTooLongException}），供调用方 instanceof 判断。 */
    record Error(String message, Throwable cause) implements StreamEvent {
        public Error(String message) {
            this(message, null);
        }
    }
}
