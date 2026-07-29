package com.mewcode.mcp;

import com.mewcode.mcp.McpConfig.ServerConfig;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AC5 against a real local Streamable HTTP endpoint: initialize handshake, tools/list, tools/call
 * and per-request header injection, all through the production {@link SdkConnector} path.
 */
class SdkConnectorHttpTest {
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\"[^\"]*\"|\\d+)");
    private static final Pattern METHOD = Pattern.compile("\"method\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern PROTO = Pattern.compile("\"protocolVersion\"\\s*:\\s*\"([^\"]+)\"");

    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            authHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if ("DELETE".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
                return;
            }
            String response = respond(group(METHOD, body, ""), body);
            if (response == null) {
                exchange.sendResponseHeaders(202, -1);
            } else {
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach void stopServer() {
        server.stop(0);
    }

    private static String respond(String method, String body) {
        return switch (method) {
            case "initialize" -> "{\"jsonrpc\":\"2.0\",\"id\":" + group(ID, body, "0") + ",\"result\":{"
                    + "\"protocolVersion\":\"" + group(PROTO, body, "2025-06-18") + "\","
                    + "\"capabilities\":{\"tools\":{}},"
                    + "\"serverInfo\":{\"name\":\"probe-http\",\"version\":\"1.0\"}}}";
            case "tools/list" -> "{\"jsonrpc\":\"2.0\",\"id\":" + group(ID, body, "0") + ",\"result\":{\"tools\":["
                    + "{\"name\":\"ping\",\"description\":\"reply pong\","
                    + "\"inputSchema\":{\"type\":\"object\"},"
                    + "\"annotations\":{\"readOnlyHint\":true}}]}}";
            case "tools/call" -> "{\"jsonrpc\":\"2.0\",\"id\":" + group(ID, body, "0") + ",\"result\":{"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"pong\"}],\"isError\":false}}";
            default -> null;
        };
    }

    private static String group(Pattern pattern, String text, String fallback) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    @Test void handshakeListsCallsAndInjectsHeadersOnEveryRequest() {
        int port = server.getAddress().getPort();
        McpConfig config = new McpConfig(Map.of("hs", new ServerConfig(
                "http", null, List.of(), Map.of(),
                "http://127.0.0.1:" + port + "/mcp",
                Map.of("Authorization", "Bearer test-token-123"), List.of("ping"))));
        McpManager manager = McpManager.start(config, "http-test");
        try {
            Optional<Tool> ping = manager.tools().stream()
                    .filter(tool -> tool.name().equals("mcp__hs__ping")).findFirst();
            assertTrue(ping.isPresent(), "HTTP server 的工具应注册为 mcp__hs__ping");
            assertEquals("reply pong", ping.get().description());
            assertTrue(ping.get().readOnly(), "本地 read_only_tools 白名单应映射为只读");
            ToolResult result = ping.get().execute(Map.of());
            assertFalse(result.isError());
            assertEquals("pong", result.content());
        } finally {
            manager.close();
        }
        assertFalse(authHeaders.isEmpty(), "server 端应至少收到一个请求");
        assertTrue(authHeaders.stream().allMatch("Bearer test-token-123"::equals),
                "每个 HTTP 请求都应带配置的 Authorization 头，实际: " + authHeaders);
    }
}
