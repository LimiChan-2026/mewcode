package com.mewcode.skills;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Strict parser for directory-form Skills. */
public final class SkillParser {
    public static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9-]{0,31}$");
    private static final ObjectMapper JSON = new ObjectMapper();
    private SkillParser() { }

    public static Skill parseSkillDir(Path dir, SkillSource source) throws SkillParseException {
        Path file = dir.resolve("SKILL.md");
        if (!Files.isRegularFile(file)) throw new SkillParseException("no SKILL.md in " + dir);
        try {
            Frontmatter parsed = parse(Files.readString(file));
            List<ToolSpec> specs = Files.isRegularFile(dir.resolve("tool.json"))
                    ? parseTools(Files.readString(dir.resolve("tool.json")), dir.toAbsolutePath()) : List.of();
            return new Skill(parsed.meta(), parsed.body(), dir.toAbsolutePath(), source, specs);
        } catch (IOException e) { throw new SkillParseException("cannot read " + file + ": " + e.getMessage(), e); }
    }

    @SuppressWarnings("unchecked")
    static Frontmatter parse(String text) throws SkillParseException {
        if (text == null || !(text.startsWith("---\n") || text.startsWith("---\r\n")))
            throw new SkillParseException("SKILL.md must begin with YAML frontmatter");
        int startEnd = text.indexOf('\n');
        int end = text.indexOf("\n---", startEnd + 1);
        if (end < 0) throw new SkillParseException("SKILL.md frontmatter is not closed");
        int bodyStart = text.indexOf('\n', end + 1);
        if (bodyStart < 0) bodyStart = text.length(); else bodyStart++;
        try {
            Object value = new Yaml().load(text.substring(startEnd + 1, end));
            if (!(value instanceof Map<?, ?> raw)) throw new SkillParseException("frontmatter must be a map");
            Map<String, Object> map = (Map<String, Object>) raw;
            String name = string(map.get("name")); String description = string(map.get("description"));
            if (!NAME.matcher(name).matches()) throw new SkillParseException("invalid skill name: " + name);
            if (description.isBlank()) throw new SkillParseException("skill description is required");
            List<String> allowed = new ArrayList<>();
            Object tools = map.get("allowed_tools");
            if (tools instanceof List<?> list) for (Object item : list) allowed.add(string(item));
            String mode = string(map.get("mode"));
            if (!mode.isBlank() && !mode.equals("inline") && !mode.equals("fork")) {
                System.err.println("skill " + name + ": unknown mode " + mode + ", using inline"); mode = "inline";
            }
            String context = string(map.get("fork_context"));
            if (!context.isBlank() && !List.of("none", "recent", "full").contains(context))
                throw new SkillParseException("invalid fork_context: " + context);
            return new Frontmatter(new SkillMeta(name, description, allowed, mode, context, string(map.get("model"))),
                    text.substring(bodyStart));
        } catch (SkillParseException e) { throw e; }
        catch (Exception e) { throw new SkillParseException("invalid frontmatter: " + e.getMessage(), e); }
    }

    static List<ToolSpec> parseTools(String text, Path dir) throws SkillParseException {
        try {
            JsonNode nodes = JSON.readTree(text).path("tools");
            if (!nodes.isArray()) throw new SkillParseException("tool.json tools must be an array");
            List<ToolSpec> result = new ArrayList<>();
            for (JsonNode node : nodes) {
                String name = node.path("name").asText();
                if (!NAME.matcher(name).matches()) throw new SkillParseException("invalid tool name: " + name);
                List<String> command = new ArrayList<>();
                for (JsonNode part : node.path("command")) command.add(part.asText());
                if (command.isEmpty() || command.getFirst().isBlank()) throw new SkillParseException("tool command is required: " + name);
                result.add(new ToolSpec(name, node.path("description").asText(), node.path("input_schema").toString(), command, dir));
            }
            return List.copyOf(result);
        } catch (SkillParseException e) { throw e; }
        catch (Exception e) { throw new SkillParseException("invalid tool.json: " + e.getMessage(), e); }
    }
    private static String string(Object value) { return value == null ? "" : value.toString(); }
    record Frontmatter(SkillMeta meta, String body) { }
}
