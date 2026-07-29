package com.mewcode.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;
import java.util.List;

/** One append-only JSONL conversation record. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Entry(String type, String role, String content,
                    @JsonProperty("tool_calls") List<ToolCall> toolCalls,
                    @JsonProperty("tool_results") List<ToolResponse> toolResults,
                    long ts, String model) { }
