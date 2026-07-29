package com.mewcode.mcp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The normalized in-memory form of {@code mcp_servers}: merged, expanded and validated. */
public record McpConfig(Map<String, ServerConfig> servers) {
    public McpConfig {
        servers = servers == null
                ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(servers));
    }

    public static McpConfig empty() {
        return new McpConfig(Map.of());
    }

    /** One MCP server definition. Exactly one transport applies, selected by {@code type}. */
    public record ServerConfig(String type, String command, List<String> args, Map<String, String> env,
                               String url, Map<String, String> headers,
                               List<String> readOnlyTools) {
        public static final String TYPE_STDIO = "stdio";
        public static final String TYPE_HTTP = "http";

        public ServerConfig {
            args = args == null ? List.of() : List.copyOf(args);
            env = env == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(env));
            headers = headers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
            readOnlyTools = readOnlyTools == null ? List.of() : List.copyOf(readOnlyTools);
        }

        public ServerConfig(String type, String command, List<String> args, Map<String, String> env,
                            String url, Map<String, String> headers) {
            this(type, command, args, env, url, headers, List.of());
        }
    }
}
