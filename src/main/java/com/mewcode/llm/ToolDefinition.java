package com.mewcode.llm;

import java.util.Map;

/** Tool metadata and JSON Schema sent to an LLM provider. */
public record ToolDefinition(String name, String description, Map<String, Object> inputSchema) { }

