package com.mewcode.mcp;

import com.mewcode.mcp.McpConfig.ServerConfig;
import com.mewcode.security.SecretRedactor;
import com.mewcode.tool.Tool;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Production {@link McpManager.Connector}: the official SDK carries the whole protocol layer. */
final class SdkConnector implements McpManager.Connector {
    private static final int MAX_TOOL_PAGES = 64;

    @Override
    public McpManager.SessionHandle connect(String serverName, ServerConfig config, String version)
            throws Exception {
        McpClientTransport transport = buildTransport(serverName, config);
        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofMillis(McpManager.connectTimeoutMillis))
                .initializationTimeout(Duration.ofMillis(McpManager.connectTimeoutMillis))
                .clientInfo(McpSchema.Implementation.builder("mewcode", version).build())
                .build();
        try {
            client.initialize();
            List<McpSchema.Tool> remoteTools = listAllTools(serverName, client);
            CallerSession direct = (name, arguments) ->
                    client.callTool(McpSchema.CallToolRequest.builder(name).arguments(arguments).build());
            // The SDK's stdio outbound sink rejects concurrent sends (FAIL_NON_SERIALIZED →
            // "Failed to enqueue message"), so same-session calls must queue; HTTP has no such limit.
            CallerSession session = ServerConfig.TYPE_STDIO.equals(config.type())
                    ? serialized(direct) : direct;
            List<Tool> adapted = new ArrayList<>();
            for (McpSchema.Tool remote : remoteTools) {
                boolean locallyTrustedReadOnly = config.readOnlyTools().contains(remote.name());
                McpTool.adaptTool(serverName, remote, session, locallyTrustedReadOnly)
                        .ifPresent(adapted::add);
            }
            return new Handle(serverName, client, List.copyOf(adapted));
        } catch (Exception e) {
            // A session that connected but failed to list tools must not leak.
            try {
                client.closeGracefully();
            } catch (Exception ignored) {
                // Best-effort cleanup on the failure path.
            }
            throw e;
        }
    }

    /** Drives pagination cursor by cursor: a server repeating cursors or paging forever is cut off. */
    private static List<McpSchema.Tool> listAllTools(String serverName, McpSyncClient client) {
        List<McpSchema.Tool> tools = new ArrayList<>();
        Set<String> seenCursors = new HashSet<>();
        String cursor = McpSchema.FIRST_PAGE;
        for (int page = 0; page < MAX_TOOL_PAGES; page++) {
            McpSchema.ListToolsResult result = client.listTools(cursor);
            if (result.tools() != null) tools.addAll(result.tools());
            cursor = result.nextCursor();
            if (cursor == null || cursor.isBlank()) return tools;
            if (!seenCursors.add(cursor)) {
                System.err.println("[mcp] warn: server " + serverName
                        + " repeats a tools/list cursor, stopping pagination");
                return tools;
            }
        }
        System.err.println("[mcp] warn: server " + serverName + " returned more than "
                + MAX_TOOL_PAGES + " tools/list pages, ignoring the rest");
        return tools;
    }

    private static McpClientTransport buildTransport(String serverName, ServerConfig config) {
        if (ServerConfig.TYPE_STDIO.equals(config.type())) {
            ServerParameters parameters = ServerParameters.builder(config.command())
                    .args(config.args())
                    .env(allowlistedOsEnv(config.env()))
                    .build();
            StdioClientTransport transport = new StdioClientTransport(
                    parameters, McpJsonDefaults.getMapper()) {
                @Override
                protected ProcessBuilder getProcessBuilder() {
                    return isolatedProcessBuilder();
                }
            };
            transport.setStdErrorHandler(line -> {
                if (shouldReportServerStderr(line)) {
                    System.err.println("[mcp:" + serverName + "] "
                            + SecretRedactor.redact(line));
                }
            });
            return transport;
        }
        URI url = URI.create(config.url());
        String base = url.getScheme() + "://" + url.getRawAuthority();
        String endpoint = url.getRawPath() == null || url.getRawPath().isEmpty() ? "/" : url.getRawPath();
        if (url.getRawQuery() != null) endpoint += "?" + url.getRawQuery();
        HttpClientStreamableHttpTransport.Builder builder = HttpClientStreamableHttpTransport.builder(base)
                .endpoint(endpoint)
                .jsonMapper(McpJsonDefaults.getMapper())
                .connectTimeout(Duration.ofMillis(McpManager.connectTimeoutMillis))
                // Request-response tool calls only: no standalone SSE channel, no resumption (F5).
                .openConnectionOnStartup(false)
                .resumableStreams(false);
        if (!config.headers().isEmpty()) {
            builder.httpRequestCustomizer((request, method, uri, body, context) ->
                    config.headers().forEach(request::header));
        }
        return builder.build();
    }

    /**
     * MCP servers commonly announce a successful stdio startup on stderr. Keep the default TUI
     * clean while continuing to surface warnings and errors written by the child process.
     */
    static boolean shouldReportServerStderr(String line) {
        if (line == null || line.isBlank()) return false;
        String normalized = line.toLowerCase(Locale.ROOT);
        return !(normalized.contains("mcp server")
                && normalized.contains("running on stdio"));
    }

    /** One call at a time per session; ReentrantLock so waiting virtual threads park unpinned. */
    static CallerSession serialized(CallerSession delegate) {
        java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
        return (name, arguments) -> {
            lock.lock();
            try {
                return delegate.callTool(name, arguments);
            } finally {
                lock.unlock();
            }
        };
    }

    /** Minimal process environment plus explicit per-server entries; credentials are not inherited. */
    static Map<String, String> allowlistedOsEnv(Map<String, String> extra) {
        Set<String> allowed = Set.of(
                "PATH", "PATHEXT", "SYSTEMROOT", "COMSPEC", "WINDIR",
                "HOME", "USERPROFILE", "TMP", "TEMP", "LANG", "LC_ALL");
        Map<String, String> merged = new LinkedHashMap<>();
        boolean caseInsensitiveHost =
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        System.getenv().forEach((key, value) -> {
            boolean keep = caseInsensitiveHost
                    ? allowed.stream().anyMatch(item -> item.equalsIgnoreCase(key))
                    : allowed.contains(key);
            if (keep) merged.put(key, value);
        });
        extra.forEach((key, value) -> {
            if (caseInsensitiveHost) merged.keySet().removeIf(existing -> existing.equalsIgnoreCase(key));
            merged.put(key, value);
        });
        return merged;
    }

    /**
     * The MCP SDK adds configured values to ProcessBuilder's inherited environment, so the
     * builder must be cleared before the SDK applies the allowlisted map.
     */
    static ProcessBuilder isolatedProcessBuilder() {
        ProcessBuilder builder = new ProcessBuilder();
        builder.environment().clear();
        return builder;
    }

    /** Kept for source compatibility; semantics are intentionally allowlisted now. */
    static Map<String, String> mergeOsEnv(Map<String, String> extra) {
        return allowlistedOsEnv(extra);
    }

    private record Handle(String serverName, McpSyncClient client, List<Tool> tools)
            implements McpManager.SessionHandle {
        @Override
        public void close() {
            client.closeGracefully();
        }
    }
}
