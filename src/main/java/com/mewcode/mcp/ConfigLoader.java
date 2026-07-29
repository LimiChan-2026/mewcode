package com.mewcode.mcp;

import com.mewcode.mcp.McpConfig.ServerConfig;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads {@code mcp_servers} from the user layer ({@code ~/.mewcode/config.yaml}) and the project
 * layer ({@code <root>/.mewcode.yaml}). Every failure degrades to "fewer servers" with a stderr
 * warning; this loader never throws and never blocks startup.
 */
public final class ConfigLoader {
    private static final Pattern VAR = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)\\}");

    private ConfigLoader() { }

    /** A server definition exactly as written in one YAML file; null fields mean "absent". */
    record RawServer(String type, String command, List<String> args, Map<String, String> env,
                     String url, Map<String, String> headers, List<String> readOnlyTools) {
        RawServer(String type, String command, List<String> args, Map<String, String> env,
                  String url, Map<String, String> headers) {
            this(type, command, args, env, url, headers, null);
        }
    }

    record Expansion(String out, List<String> undefined) { }

    public static McpConfig loadConfig(Path root) {
        return loadConfig(root, false);
    }

    public static McpConfig loadConfig(Path root, boolean allowProjectConfig) {
        String home = System.getProperty("user.home", "");
        Path userFile = home.isBlank() ? null : Path.of(home, ".mewcode", "config.yaml");
        Path projectFile = allowProjectConfig
                ? (root == null ? Path.of(".mewcode.yaml") : root.resolve(".mewcode.yaml"))
                : null;
        return loadConfig(userFile, projectFile);
    }

    static McpConfig loadConfig(Path userFile, Path projectFile) {
        Map<String, RawServer> user = expandAll(loadFile(userFile));
        Map<String, RawServer> project = expandAll(loadFile(projectFile));
        Map<String, RawServer> merged = mergeServers(user, project);
        Map<String, ServerConfig> servers = new LinkedHashMap<>();
        merged.forEach((name, raw) -> validateServer(name, raw).ifPresent(cfg -> servers.put(name, cfg)));
        return new McpConfig(servers);
    }

    static Map<String, RawServer> loadFile(Path path) {
        if (path == null || !Files.isRegularFile(path)) return Map.of();
        try (var input = Files.newInputStream(path)) {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
            if (loaded == null) return Map.of();
            if (!(loaded instanceof Map<?, ?> document)) {
                warn("skip config file " + path + ": top level is not a map");
                return Map.of();
            }
            Object section = document.get("mcp_servers");
            if (section == null) return Map.of();
            if (!(section instanceof Map<?, ?> entries)) {
                warn("mcp_servers in " + path + " is not a map; ignoring the file");
                return Map.of();
            }
            Map<String, RawServer> servers = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : entries.entrySet()) {
                String name = String.valueOf(entry.getKey());
                if (!(entry.getValue() instanceof Map<?, ?> body)) {
                    warn("skip server " + name + ": definition is not a map");
                    continue;
                }
                servers.put(name, bind(name, body));
            }
            return servers;
        } catch (Exception e) {
            warn("skip config file " + path + ": " + message(e));
            return Map.of();
        }
    }

    private static RawServer bind(String name, Map<?, ?> body) {
        return new RawServer(
                string(body.get("type")),
                string(body.get("command")),
                stringList(name, "args", body.get("args")),
                stringMap(name, "env", body.get("env")),
                string(body.get("url")),
                stringMap(name, "headers", body.get("headers")),
                stringList(name, "read_only_tools", body.get("read_only_tools")));
    }

    static Expansion expandVars(String value) {
        if (value == null) return new Expansion(null, List.of());
        Matcher matcher = VAR.matcher(value);
        StringBuilder out = new StringBuilder();
        List<String> undefined = new ArrayList<>();
        while (matcher.find()) {
            String variable = matcher.group(1);
            String resolved = System.getenv(variable);
            if (resolved == null) {
                undefined.add(variable);
                resolved = "";
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(resolved));
        }
        matcher.appendTail(out);
        return new Expansion(out.toString(), undefined);
    }

    /** Expands {@code ${VAR}} in env/headers values only; command/args/names stay literal. */
    static RawServer applyExpansion(String name, RawServer server) {
        Set<String> undefined = new LinkedHashSet<>();
        Map<String, String> env = expandValues(server.env(), undefined);
        Map<String, String> headers = expandValues(server.headers(), undefined);
        for (String variable : undefined) {
            warn("undefined env var ${" + variable + "} referenced by server " + name);
        }
        return new RawServer(server.type(), server.command(), server.args(), env, server.url(), headers,
                server.readOnlyTools());
    }

    static Map<String, RawServer> mergeServers(Map<String, RawServer> user, Map<String, RawServer> project) {
        Map<String, RawServer> merged = new LinkedHashMap<>(user);
        merged.putAll(project);
        return merged;
    }

    static Optional<ServerConfig> validateServer(String name, RawServer server) {
        String type = server.type();
        if (!ServerConfig.TYPE_STDIO.equals(type) && !ServerConfig.TYPE_HTTP.equals(type)) {
            warn("skip server " + name + ": type must be stdio or http, got " + (type == null ? "nothing" : type));
            return Optional.empty();
        }
        if (ServerConfig.TYPE_STDIO.equals(type) && blank(server.command())) {
            warn("skip server " + name + ": stdio server requires command");
            return Optional.empty();
        }
        if (ServerConfig.TYPE_HTTP.equals(type)) {
            if (blank(server.url())) {
                warn("skip server " + name + ": http server requires url");
                return Optional.empty();
            }
            if (!validHttpUrl(server.url())) {
                warn("skip server " + name + ": url must be a full http(s) URL, got " + server.url());
                return Optional.empty();
            }
        }
        return Optional.of(new ServerConfig(type, server.command(), server.args(), server.env(),
                server.url(), server.headers(), server.readOnlyTools()));
    }

    private static boolean validHttpUrl(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getRawAuthority() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Map<String, RawServer> expandAll(Map<String, RawServer> servers) {
        Map<String, RawServer> expanded = new LinkedHashMap<>();
        servers.forEach((name, raw) -> expanded.put(name, applyExpansion(name, raw)));
        return expanded;
    }

    private static Map<String, String> expandValues(Map<String, String> values, Set<String> undefined) {
        if (values == null) return null;
        Map<String, String> expanded = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            Expansion expansion = expandVars(value);
            undefined.addAll(expansion.undefined());
            expanded.put(key, expansion.out());
        });
        return expanded;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> stringList(String name, String field, Object value) {
        if (value == null) return null;
        if (!(value instanceof List<?> list)) {
            warn("server " + name + ": " + field + " is not a list; ignoring it");
            return null;
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) result.add(String.valueOf(item));
        return result;
    }

    private static Map<String, String> stringMap(String name, String field, Object value) {
        if (value == null) return null;
        if (!(value instanceof Map<?, ?> map)) {
            warn("server " + name + ": " + field + " is not a map; ignoring it");
            return null;
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, item) -> result.put(String.valueOf(key), item == null ? "" : String.valueOf(item)));
        return result;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String message(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static void warn(String message) {
        System.err.println("[mcp] warn: " + message);
    }
}
