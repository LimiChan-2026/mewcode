package com.mewcode.permission;

/** Raised when a configured matcher is invalid. */
public final class MatcherCompileException extends Exception {
    public MatcherCompileException(String message) { super(message); }
    public MatcherCompileException(String message, Throwable cause) { super(message, cause); }
}
