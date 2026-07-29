package com.mewcode.skills;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public final class Skill {
    private final SkillMeta meta;
    private volatile String promptBody;
    private final Path sourceDir;
    private final SkillSource source;
    private final List<ToolSpec> toolSpecs;

    public Skill(SkillMeta meta, String promptBody, Path sourceDir, SkillSource source, List<ToolSpec> toolSpecs) {
        this.meta = Objects.requireNonNull(meta); this.promptBody = promptBody == null ? "" : promptBody;
        this.sourceDir = Objects.requireNonNull(sourceDir).toAbsolutePath(); this.source = Objects.requireNonNull(source);
        this.toolSpecs = toolSpecs == null ? List.of() : List.copyOf(toolSpecs);
    }
    public SkillMeta meta() { return meta; }
    public String promptBody() { return promptBody; }
    public void setPromptBody(String body) { promptBody = body == null ? "" : body; }
    public Path sourceDir() { return sourceDir; }
    public SkillSource source() { return source; }
    public List<ToolSpec> toolSpecs() { return toolSpecs; }
}
