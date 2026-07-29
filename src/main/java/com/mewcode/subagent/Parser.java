package com.mewcode.subagent;

import com.mewcode.permission.Mode;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Parses Markdown agent definitions with YAML frontmatter. */
public final class Parser {
    static final Pattern AGENT_NAME_REGEX = Pattern.compile("^[A-Za-z][A-Za-z0-9-_]{0,31}$");
    private static final char UTF8_BOM = '\ufeff';
    private static final Set<String> MODELS = Set.of("inherit", "haiku", "sonnet", "opus");

    private Parser() { }

    public static Definition parseDefinition(byte[] data, String filePath, Source source)
            throws ParserException {
        String text = new String(data == null ? new byte[0] : data, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == UTF8_BOM) text = text.substring(1);
        Frontmatter parsed = parseFrontmatterAndBody(text);
        Map<?, ?> values = parsed.values();

        String name = string(values.get("name"));
        if (!AGENT_NAME_REGEX.matcher(name).matches()) {
            throw new ParserException("invalid or missing agent name: " + name);
        }
        String description = string(values.get("description"));
        if (description.isBlank()) throw new ParserException("agent description is required");

        String model = string(values.get("model")).toLowerCase(Locale.ROOT);
        if (model.isBlank()) model = "inherit";
        if (!MODELS.contains(model)) {
            warn(filePath, "unknown model \"" + model + "\", defaulting to inherit");
            model = "inherit";
        }

        String rawMode = string(values.get("permissionMode"));
        boolean dontAsk = "dontask".equalsIgnoreCase(rawMode);
        Mode mode = Mode.DEFAULT;
        if (!rawMode.isBlank() && !dontAsk) {
            var parsedMode = Mode.parse(rawMode);
            if (parsedMode.isPresent()) mode = parsedMode.get();
            else warn(filePath, "unknown permissionMode \"" + rawMode + "\", defaulting to default");
        }

        String isolation = string(values.get("isolation")).toLowerCase(Locale.ROOT);
        if (!isolation.isEmpty() && !"worktree".equals(isolation)) {
            warn(filePath, "unknown isolation \"" + isolation + "\", defaulting to none");
            isolation = "";
        }

        return new Definition(
                name,
                description,
                strings(values.get("tools"), "tools"),
                strings(values.get("disallowedTools"), "disallowedTools"),
                model,
                integer(values.get("maxTurns"), "maxTurns"),
                mode,
                dontAsk,
                bool(values.get("background"), "background"),
                isolation,
                parsed.body(),
                filePath,
                source);
    }

    public static Definition parseFile(Path path, Source source) throws IOException, ParserException {
        return parseDefinition(Files.readAllBytes(path), path.toAbsolutePath().toString(), source);
    }

    private static Frontmatter parseFrontmatterAndBody(String text) throws ParserException {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        if (!normalized.startsWith("---\n")) {
            throw new ParserException("definition must start with YAML frontmatter");
        }
        int end = -1;
        int searchFrom = 4;
        while (true) {
            int candidate = normalized.indexOf("\n---", searchFrom);
            if (candidate < 0) break;
            int afterMarker = candidate + 4;
            if (afterMarker == normalized.length() || normalized.charAt(afterMarker) == '\n') {
                end = candidate;
                break;
            }
            searchFrom = afterMarker;
        }
        if (end < 0) throw new ParserException("frontmatter is not closed");
        int bodyStart = end + 4;
        if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') bodyStart++;
        Object loaded;
        try {
            loaded = new Yaml().load(normalized.substring(4, end));
        } catch (YAMLException error) {
            throw new ParserException("invalid frontmatter: " + error.getMessage(), error);
        }
        if (!(loaded instanceof Map<?, ?> map)) {
            throw new ParserException("frontmatter must be a YAML mapping");
        }
        return new Frontmatter(map, normalized.substring(bodyStart).stripLeading());
    }

    private static List<String> strings(Object value, String field) throws ParserException {
        if (value == null) return List.of();
        if (!(value instanceof List<?> list)) throw new ParserException(field + " must be a string array");
        List<String> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof String text) || text.isBlank()) {
                throw new ParserException(field + " must contain non-empty strings");
            }
            result.add(text.trim());
        }
        return List.copyOf(result);
    }

    private static int integer(Object value, String field) throws ParserException {
        if (value == null) return 0;
        if (value instanceof Number number) {
            int result = number.intValue();
            if (result < 0) throw new ParserException(field + " must be non-negative");
            return result;
        }
        try {
            int result = Integer.parseInt(String.valueOf(value).trim());
            if (result < 0) throw new NumberFormatException();
            return result;
        } catch (NumberFormatException error) {
            throw new ParserException(field + " must be a non-negative integer");
        }
    }

    private static boolean bool(Object value, String field) throws ParserException {
        if (value == null) return false;
        if (value instanceof Boolean bool) return bool;
        if ("true".equalsIgnoreCase(String.valueOf(value))) return true;
        if ("false".equalsIgnoreCase(String.valueOf(value))) return false;
        throw new ParserException(field + " must be a boolean");
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static void warn(String filePath, String message) {
        System.err.println("subagent " + filePath + ": " + message);
    }

    private record Frontmatter(Map<?, ?> values, String body) { }
}
