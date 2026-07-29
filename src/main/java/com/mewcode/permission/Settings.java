package com.mewcode.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.llm.ToolCall;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The safe, narrowly-scoped contents of one permission settings file. */
public record Settings(String defaultMode, List<String> allow, List<String> deny) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public Settings {
        allow = allow == null ? List.of() : List.copyOf(allow);
        deny = deny == null ? List.of() : List.copyOf(deny);
    }

    static Settings empty() {
        return new Settings(null, List.of(), List.of());
    }

    static Settings load(Path path) {
        if (path == null || !Files.isRegularFile(path)) return empty();
        try (var input = Files.newInputStream(path)) {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
            if (!(loaded instanceof Map<?, ?> root)) return empty();
            String defaultMode = string(root.get("defaultMode"));
            Object permissions = root.get("permissions");
            if (!(permissions instanceof Map<?, ?> entries)) return new Settings(defaultMode, List.of(), List.of());
            return new Settings(defaultMode, strings(entries.get("allow")), strings(entries.get("deny")));
        } catch (IOException | RuntimeException ignored) {
            return empty();
        }
    }

    static RuleSet rules(Settings settings) {
        List<Rule> allow = new ArrayList<>();
        for (String value : settings.allow()) Rule.parse(value, true).ifPresent(allow::add);
        List<Rule> deny = new ArrayList<>();
        for (String value : settings.deny()) Rule.parse(value, false).ifPresent(deny::add);
        return new RuleSet(allow, deny);
    }

    private static String string(Object value) {
        return value instanceof String string ? string : null;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }

    static String friendlyName(String internal) {
        return switch (normal(internal)) {
            case "bash" -> "Bash";
            case "readfile", "read_file" -> "Read";
            case "writefile", "write_file" -> "Write";
            case "editfile", "edit_file" -> "Edit";
            case "glob" -> "Glob";
            case "grep" -> "Grep";
            default -> internal == null ? "" : internal;
        };
    }

    static Category categorize(String internal, boolean readOnly) {
        if (readOnly) return Category.READ;
        return switch (normal(internal)) {
            case "writefile", "write_file", "editfile", "edit_file" -> Category.WRITE;
            default -> Category.EXEC;
        };
    }

    static TargetInfo target(ToolCall call) {
        String internal = normal(call.name());
        try {
            JsonNode root = JSON.readTree(call.arguments());
            if (root == null || !root.isObject()) return invalidFileOrUnknown(internal);
            if (isFileTool(internal)) {
                JsonNode value = root.get("path");
                if (value == null || !value.isTextual()) {
                    return "glob".equals(internal) || "grep".equals(internal)
                            ? new TargetInfo(".", true, true) : new TargetInfo("", true, false);
                }
                return new TargetInfo(value.asText(), true, true);
            }
            if ("bash".equals(internal)) {
                JsonNode command = root.get("command");
                return command != null && command.isTextual()
                        ? new TargetInfo(command.asText(), false, true) : new TargetInfo("", false, false);
            }
            return new TargetInfo("", false, false);
        } catch (Exception ignored) {
            return invalidFileOrUnknown(internal);
        }
    }

    private static TargetInfo invalidFileOrUnknown(String internal) {
        return isFileTool(internal) ? new TargetInfo("", true, false) : new TargetInfo("", false, false);
    }

    private static boolean isFileTool(String internal) {
        return switch (internal) {
            case "readfile", "read_file", "writefile", "write_file", "editfile", "edit_file", "glob", "grep" -> true;
            default -> false;
        };
    }

    private static String normal(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    record TargetInfo(String target, boolean file, boolean valid) { }
}
