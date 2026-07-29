package com.mewcode.agent;

/** Indicates that a run-to-completion child Agent exhausted its configured turn budget. */
public final class MaxTurnsReachedException extends Exception {
    private final String finalText;

    public MaxTurnsReachedException(String finalText, int maxTurns) {
        super("达到最大轮数 " + maxTurns + (finalText == null || finalText.isBlank() ? "" : ": " + finalText));
        this.finalText = finalText == null ? "" : finalText;
    }

    public String finalText() {
        return finalText;
    }
}
