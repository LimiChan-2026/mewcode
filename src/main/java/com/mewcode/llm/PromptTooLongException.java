package com.mewcode.llm;

/** Provider 上下文超长哨兵异常。Agent 主循环通过 instanceof 检测此异常触发紧急压缩。 */
public class PromptTooLongException extends RuntimeException {

    public PromptTooLongException(String message) {
        super(message);
    }

    public PromptTooLongException(String message, Throwable cause) {
        super(message, cause);
    }
}
