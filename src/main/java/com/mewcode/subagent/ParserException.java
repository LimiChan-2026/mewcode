package com.mewcode.subagent;

/** Raised when an agent Markdown definition cannot be parsed. */
public final class ParserException extends Exception {
    public ParserException(String message) {
        super(message);
    }

    public ParserException(String message, Throwable cause) {
        super(message, cause);
    }
}
