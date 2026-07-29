package com.mewcode.compact;

/** 上下文压缩过程中的 checked exception 基类。 */
public class CompactException extends Exception {

    public CompactException(String message) {
        super(message);
    }

    public CompactException(String message, Throwable cause) {
        super(message, cause);
    }
}
