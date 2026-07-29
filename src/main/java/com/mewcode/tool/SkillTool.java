package com.mewcode.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Adapter for a Skill tool.json process declaration. */
public final class SkillTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String name, description, schemaJson; private final List<String> command; private final Path baseDir;
    public SkillTool(String name, String description, String schemaJson, List<String> command, Path baseDir) {
        this.name = name; this.description = description; this.schemaJson = schemaJson; this.command = List.copyOf(command); this.baseDir = baseDir;
    }
    @Override public String name() { return name; }
    @Override public String description() { return description; }
    @Override public boolean readOnly() { return false; }
    @Override @SuppressWarnings("unchecked") public Map<String, Object> schema() {
        try { return JSON.readValue(schemaJson, Map.class); } catch (Exception e) { return Map.of("type", "object", "properties", Map.of()); }
    }
    @Override public ToolResult execute(Map<String, Object> arguments) {
        try {
            List<String> argv = new java.util.ArrayList<>(command);
            Path program = Path.of(argv.getFirst());
            if (!program.isAbsolute()) argv.set(0, baseDir.resolve(program).normalize().toString());
            Process process = new ProcessBuilder(argv).directory(baseDir.toFile()).redirectErrorStream(true).start();
            try (OutputStream stdin = process.getOutputStream()) { stdin.write(JSON.writeValueAsBytes(arguments)); }
            boolean done = process.waitFor(30, TimeUnit.SECONDS);
            if (!done) { process.destroyForcibly(); return ToolResult.error("工具执行超时"); }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return process.exitValue() == 0 ? ToolResult.ok(output) : ToolResult.error("[exit " + process.exitValue() + "] " + output);
        } catch (Exception e) { return ToolResult.error("专属工具执行失败: " + e.getMessage()); }
    }
}
