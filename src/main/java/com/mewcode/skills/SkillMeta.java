package com.mewcode.skills;

import java.util.List;

public record SkillMeta(String name, String description, List<String> allowedTools,
                        String mode, String forkContext, String model) {
    public SkillMeta {
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        mode = "fork".equals(mode) ? "fork" : "inline";
        forkContext = switch (forkContext == null ? "none" : forkContext) {
            case "none", "recent", "full" -> forkContext == null ? "none" : forkContext;
            default -> "none";
        };
    }
    public boolean isFork() { return "fork".equals(mode); }
}
