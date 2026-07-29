package com.mewcode.llm;

/** A tool result paired to the provider's tool-call id. */
public record ToolResponse(String toolCallId, String content, boolean isError) { }

