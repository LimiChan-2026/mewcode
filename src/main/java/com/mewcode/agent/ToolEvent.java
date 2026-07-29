package com.mewcode.agent;

public record ToolEvent(String name, String argumentsPreview, Phase phase, String result, boolean isError) { }

