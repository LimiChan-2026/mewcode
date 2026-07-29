package com.mewcode.skills;

import java.nio.file.Path;
import java.util.List;

public record ToolSpec(String name, String description, String inputSchemaJson,
                       List<String> command, Path baseDir) {
    public ToolSpec { command = List.copyOf(command); }
}
