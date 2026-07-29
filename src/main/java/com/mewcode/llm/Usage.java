package com.mewcode.llm;

/** Token usage reported for one provider request, including provider cache statistics when available. */
public record Usage(long inputTokens, long outputTokens, long cacheWrite, long cacheRead) {
    public Usage(long inputTokens, long outputTokens) {
        this(inputTokens, outputTokens, 0, 0);
    }
}
