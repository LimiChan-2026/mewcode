package com.mewcode.task;

/** Accumulated provider token usage for one background task. */
public record Usage(long input, long output, long cacheWrite, long cacheRead) {
    public static final Usage ZERO = new Usage(0, 0, 0, 0);

    public Usage plus(long inputDelta, long outputDelta, long cacheWriteDelta, long cacheReadDelta) {
        return new Usage(input + inputDelta, output + outputDelta,
                cacheWrite + cacheWriteDelta, cacheRead + cacheReadDelta);
    }
}
