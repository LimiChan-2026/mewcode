package com.mewcode.hook;

import com.mewcode.permission.Matcher;
import com.mewcode.permission.Matchers;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Loads project then user hook declarations, reporting invalid entries without aborting startup. */
public final class HookLoader {
    private HookLoader() { }
    public static HookEngine load(Path projectRoot) {
        return load(projectRoot, false);
    }
    public static HookEngine load(Path projectRoot, boolean allowProjectConfig) {
        Path root = projectRoot == null ? Path.of("").toAbsolutePath() : projectRoot.toAbsolutePath();
        List<HookRule> rules = new ArrayList<>(); List<String> sources = new ArrayList<>(); Set<String> names = new java.util.HashSet<>();
        if (allowProjectConfig) {
            loadFile(root.resolve(".mewcode/hooks.yaml"), rules, sources, names);
        }
        loadFile(Path.of(System.getProperty("user.home", "."), ".mewcode/hooks.yaml"), rules, sources, names);
        return new HookEngine(rules, sources);
    }
    private static void loadFile(Path source, List<HookRule> rules, List<String> sources, Set<String> names) {
        if (!Files.isRegularFile(source)) return;
        sources.add(source.toAbsolutePath().normalize().toString());
        try (InputStream input = Files.newInputStream(source)) {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
            if (!(loaded instanceof Map<?, ?> root) || !(root.get("hooks") instanceof List<?> hooks)) {
                System.err.printf("hooks %s: top-level hooks array required%n", source); return;
            }
            int index = 0;
            for (Object raw : hooks) {
                index++;
                try {
                    if (!(raw instanceof Map<?, ?> map)) throw new IllegalArgumentException("hook must be an object");
                    HookRule rule = compile(asMap(map), source.toString());
                    if (!names.add(rule.name())) throw new IllegalArgumentException("duplicate hook name \"" + rule.name() + "\"");
                    rules.add(rule);
                } catch (Exception error) { System.err.printf("hook %s#%d: %s, skipped%n", source, index, error.getMessage()); }
            }
        } catch (Exception error) { System.err.printf("hooks %s load failed: %s%n", source, error.getMessage()); }
    }
    private static HookRule compile(Map<String, Object> raw, String source) throws Exception {
        String name = required(raw, "name");
        String eventName = required(raw, "event");
        Event event = Event.parse(eventName).orElseThrow(() -> new IllegalArgumentException("unknown event \"" + eventName + "\""));
        boolean async = bool(raw.get("async"));
        if (async && event.isBlocking()) throw new IllegalArgumentException("async not allowed for blocking events");
        Object actionValue = raw.get("action"); if (!(actionValue instanceof Map<?, ?> actionMap)) throw new IllegalArgumentException("action is required");
        Action action = action(asMap(actionMap));
        return new HookRule(name, event, condition(raw.get("if")), action, bool(raw.get("only_once")), async,
                duration(raw.get("timeout")), source);
    }
    private static Condition condition(Object value) throws Exception {
        if (value == null) return null; if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException("if must be an object");
        Map<String, Object> raw = asMap(map); boolean all = raw.containsKey("all_of"), any = raw.containsKey("any_of");
        if (all == any) throw new IllegalArgumentException("if must contain exactly one of all_of or any_of");
        Object atomValue = raw.get(all ? "all_of" : "any_of"); if (!(atomValue instanceof List<?> atoms)) throw new IllegalArgumentException("condition value must be an array");
        List<AtomCondition> result = new ArrayList<>();
        for (Object atom : atoms) {
            if (!(atom instanceof Map<?, ?> atomMap)) throw new IllegalArgumentException("condition atom must be an object");
            Map<String, Object> entry = asMap(atomMap); Object matchValue = entry.get("match");
            if (!(matchValue instanceof Map<?, ?> matchMap)) throw new IllegalArgumentException("condition match is required");
            result.add(new AtomCondition(required(entry, "field"), matcher(asMap(matchMap))));
        }
        return new Condition(all ? CombineMode.ALL_OF : CombineMode.ANY_OF, result);
    }
    private static Matcher matcher(Map<String, Object> raw) throws Exception {
        String type = required(raw, "type");
        return switch (type) {
            case "exact" -> Matchers.compile("=" + required(raw, "value"), false);
            case "glob" -> Matchers.compile(required(raw, "value"), false);
            case "regex" -> Matchers.compile("~" + required(raw, "value"), false);
            case "not" -> { Object inner = raw.get("inner"); if (!(inner instanceof Map<?, ?> map)) throw new IllegalArgumentException("not matcher requires inner"); yield Matchers.compile("!" + source(asMap(map)), false); }
            default -> throw new IllegalArgumentException("unknown matcher type \"" + type + "\"");
        };
    }
    private static String source(Map<String, Object> raw) throws Exception {
        return switch (required(raw, "type")) {
            case "exact" -> "=" + required(raw, "value"); case "glob" -> required(raw, "value");
            case "regex" -> "~" + required(raw, "value"); case "not" -> { Object inner = raw.get("inner"); if (!(inner instanceof Map<?, ?> map)) throw new IllegalArgumentException("not matcher requires inner"); yield "!" + source(asMap(map)); }
            default -> throw new IllegalArgumentException("unknown matcher type");
        };
    }
    private static Action action(Map<String, Object> raw) throws Exception {
        return switch (required(raw, "type")) {
            case "shell" -> new Action.Shell(required(raw, "command")); case "prompt" -> new Action.Prompt(required(raw, "text"));
            case "http" -> new Action.Http(required(raw, "url"), string(raw.get("method")), strings(raw.get("headers")), string(raw.get("body")));
            case "subagent" -> new Action.Subagent(required(raw, "agent_name"), required(raw, "prompt"));
            default -> throw new IllegalArgumentException("unknown action type");
        };
    }
    private static Duration duration(Object value) {
        if (!(value instanceof String text) || text.isBlank()) return Duration.ofSeconds(30);
        if (text.endsWith("ms")) return Duration.ofMillis(Long.parseLong(text.substring(0, text.length() - 2)));
        if (text.endsWith("s")) return Duration.ofSeconds(Long.parseLong(text.substring(0, text.length() - 1)));
        if (text.endsWith("m")) return Duration.ofMinutes(Long.parseLong(text.substring(0, text.length() - 1)));
        throw new IllegalArgumentException("invalid timeout " + text);
    }
    private static String required(Map<String, Object> raw, String field) { String value = string(raw.get(field)); if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required"); return value; }
    private static String string(Object value) { return value instanceof String text ? text : null; }
    private static boolean bool(Object value) { return value instanceof Boolean flag && flag; }
    private static Map<String, String> strings(Object value) { if (!(value instanceof Map<?, ?> map)) return Map.of(); Map<String, String> result = new LinkedHashMap<>(); map.forEach((key, item) -> result.put(String.valueOf(key), String.valueOf(item))); return result; }
    private static Map<String, Object> asMap(Map<?, ?> map) { Map<String, Object> result = new LinkedHashMap<>(); map.forEach((key, value) -> result.put(String.valueOf(key), value)); return result; }
}
