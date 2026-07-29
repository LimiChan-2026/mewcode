package com.mewcode.llm;

/** A complete protocol-independent tool call reconstructed from streaming fragments. */
public record ToolCall(String id, String name, String arguments) {
    public ToolCall {
        id = id == null || id.isBlank() ? "call-unknown" : id;
        name = name == null ? "" : name;
        arguments = arguments == null || arguments.isBlank() ? "{}" : arguments;
    }
}

