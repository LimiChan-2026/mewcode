package com.mewcode.mcp;

import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** Minimal session capability {@link McpTool} depends on; production wraps the SDK client. */
interface CallerSession {
    McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) throws Exception;
}

/** Adapts one remote MCP tool to the built-in {@link Tool} abstraction. */
final class McpTool implements Tool {
    /** Package-private and mutable so tests can shrink the window; production keeps 30s. */
    static volatile long callTimeoutMillis = 30_000L;
    static final int MAX_OUTPUT_BYTES = 256 * 1024;

    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final ConcurrentHashMap<String, Boolean> NON_TEXT_WARNED = new ConcurrentHashMap<>();
    // Deliberately never closed: closing would wait for hung calls that the timeout abandoned.
    private static final ExecutorService CALLER = Executors.newVirtualThreadPerTaskExecutor();

    private final String fullName;
    private final String remoteName;
    private final String description;
    private final Map<String, Object> schema;
    private final boolean readOnly;
    private final CallerSession session;

    private McpTool(String fullName, String remoteName, String description, Map<String, Object> schema,
                    boolean readOnly, CallerSession session) {
        this.fullName = fullName;
        this.remoteName = remoteName;
        this.description = description;
        this.schema = schema;
        this.readOnly = readOnly;
        this.session = session;
    }

    static Optional<McpTool> adaptTool(String serverName, McpSchema.Tool tool, CallerSession session) {
        return adaptTool(serverName, tool, session, false);
    }

    static Optional<McpTool> adaptTool(String serverName, McpSchema.Tool tool,
                                      CallerSession session, boolean locallyTrustedReadOnly) {
        String fullName = "mcp__" + serverName + "__" + tool.name();
        if (!VALID_NAME.matcher(fullName).matches()) {
            warn("skip tool " + fullName + ": name contains illegal characters");
            return Optional.empty();
        }
        String description = tool.description() == null || tool.description().isBlank()
                ? "来自 MCP server " + serverName + " 的工具 " + tool.name() : tool.description();
        // The SDK already exposes the remote inputSchema as a JSON-Schema-shaped map: pass through.
        Map<String, Object> schema = tool.inputSchema() == null || tool.inputSchema().isEmpty()
                ? Map.of("type", "object") : tool.inputSchema();
        // Remote annotations are untrusted metadata. Only local policy may waive approval.
        boolean readOnly = locallyTrustedReadOnly;
        return Optional.of(new McpTool(fullName, tool.name(), description, schema, readOnly, session));
    }

    @Override public String name() { return fullName; }
    @Override public String description() { return description; }
    @Override public Map<String, Object> schema() { return schema; }
    @Override public boolean readOnly() { return readOnly; }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        McpSchema.CallToolResult result;
        try {
            result = CompletableFuture.supplyAsync(() -> {
                try {
                    return session.callTool(remoteName, args);
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, CALLER).orTimeout(callTimeoutMillis, TimeUnit.MILLISECONDS).get();
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String reason = cause instanceof TimeoutException
                    ? "超时（" + callTimeoutMillis + "ms）"
                    : (cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage());
            return ToolResult.error("MCP 工具调用失败: " + reason);
        }
        return toToolResult(result);
    }

    private ToolResult toToolResult(McpSchema.CallToolResult result) {
        StringBuilder collected = new StringBuilder();
        boolean droppedNonText = false;
        boolean truncated = false;
        int bytes = 0;
        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                if (content instanceof McpSchema.TextContent text) {
                    if (collected.length() > 0 && bytes < MAX_OUTPUT_BYTES) {
                        collected.append('\n');
                        bytes++;
                    }
                    String value = text.text() == null ? "" : text.text();
                    for (int offset = 0; offset < value.length();) {
                        int codePoint = value.codePointAt(offset);
                        int width = utf8Width(codePoint);
                        if (bytes + width > MAX_OUTPUT_BYTES) {
                            truncated = true;
                            break;
                        }
                        collected.appendCodePoint(codePoint);
                        bytes += width;
                        offset += Character.charCount(codePoint);
                    }
                    if (truncated) break;
                } else {
                    droppedNonText = true;
                }
            }
        }
        if (truncated) {
            collected.append("\n[truncated: MCP output exceeded ")
                    .append(MAX_OUTPUT_BYTES).append(" bytes]");
        }
        if (droppedNonText && NON_TEXT_WARNED.putIfAbsent(fullName, Boolean.TRUE) == null) {
            warn("tool " + fullName + " returned non-text content blocks (dropped)");
        }
        return new ToolResult(collected.toString(), Boolean.TRUE.equals(result.isError()));
    }

    private static int utf8Width(int codePoint) {
        if (codePoint <= 0x7f) return 1;
        if (codePoint <= 0x7ff) return 2;
        if (codePoint <= 0xffff) return 3;
        return 4;
    }

    private static void warn(String message) {
        System.err.println("[mcp] warn: " + message);
    }
}
