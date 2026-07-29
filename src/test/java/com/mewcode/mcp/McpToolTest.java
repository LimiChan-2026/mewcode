package com.mewcode.mcp;

import com.mewcode.tool.ToolResult;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpToolTest {
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private PrintStream originalErr;
    private long originalTimeout;

    @BeforeEach void setUp() {
        originalErr = System.err;
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
        originalTimeout = McpTool.callTimeoutMillis;
    }

    @AfterEach void tearDown() {
        System.setErr(originalErr);
        McpTool.callTimeoutMillis = originalTimeout;
    }

    private static McpSchema.Tool remote(String name, String description, Map<String, Object> schema,
                                         ToolAnnotations annotations) {
        // SDK 2.0 rejects a null inputSchema at construction, so "no schema" arrives as a minimal map.
        Map<String, Object> effective = schema == null ? Map.of("type", "object") : schema;
        return new McpSchema.Tool(name, null, description, effective, null, annotations, null, null);
    }

    private static TextContent text(String value) {
        return TextContent.builder(value).build();
    }

    private static CallerSession neverCalled() {
        return (name, arguments) -> {
            throw new AssertionError("callTool 不应被调用");
        };
    }

    @Test void fullNameFollowsTheMcpNamespacePattern() {
        McpTool tool = McpTool.adaptTool("github", remote("create_issue", "desc", null, null), neverCalled())
                .orElseThrow();
        assertEquals("mcp__github__create_issue", tool.name());
        assertFalse(tool.readOnly());
    }

    @Test void illegalCharactersInServerOrToolNameSkipTheTool() {
        assertEquals(Optional.empty(),
                McpTool.adaptTool("bad.server", remote("echo", "d", null, null), neverCalled()));
        assertEquals(Optional.empty(),
                McpTool.adaptTool("ok", remote("we@ird", "d", null, null), neverCalled()));
        String warned = stderr.toString(StandardCharsets.UTF_8);
        assertTrue(warned.contains("skip tool mcp__bad.server__echo"));
        assertTrue(warned.contains("skip tool mcp__ok__we@ird"));
    }

    @Test void blankDescriptionGetsAFallbackMentioningTheServer() {
        McpTool tool = McpTool.adaptTool("demo", remote("echo", "  ", null, null), neverCalled()).orElseThrow();
        assertTrue(tool.description().contains("demo"));
        assertTrue(tool.description().contains("echo"));
    }

    @Test void schemaPassesThroughAndEmptySchemaGetsAnObjectFallback() {
        Map<String, Object> schema = Map.of("type", "object",
                "properties", Map.of("msg", Map.of("type", "string")), "required", List.of("msg"));
        assertEquals(schema,
                McpTool.adaptTool("s", remote("t", "d", schema, null), neverCalled()).orElseThrow().schema());
        assertEquals(Map.of("type", "object"),
                McpTool.adaptTool("s", remote("t", "d", Map.of(), null), neverCalled()).orElseThrow().schema());
    }

    @Test void remoteReadOnlyHintNeverWaivesLocalApproval() {
        assertFalse(McpTool.adaptTool("s", remote("t", "d", null, null), neverCalled()).orElseThrow().readOnly());
        ToolAnnotations noHint = new ToolAnnotations("t", null, null, null, null, null);
        assertFalse(McpTool.adaptTool("s", remote("t", "d", null, noHint), neverCalled()).orElseThrow().readOnly());
        ToolAnnotations falseHint = new ToolAnnotations("t", false, null, null, null, null);
        assertFalse(McpTool.adaptTool("s", remote("t", "d", null, falseHint), neverCalled()).orElseThrow().readOnly());
        ToolAnnotations trueHint = new ToolAnnotations("t", true, null, null, null, null);
        assertFalse(McpTool.adaptTool("s", remote("t", "d", null, trueHint), neverCalled()).orElseThrow().readOnly());
        assertTrue(McpTool.adaptTool("s", remote("t", "d", null, trueHint), neverCalled(), true)
                .orElseThrow().readOnly());
    }

    @Test void executeJoinsTextBlocksInOrderAndPassesArgumentsThrough() {
        AtomicReference<String> calledName = new AtomicReference<>();
        AtomicReference<Map<String, Object>> calledArgs = new AtomicReference<>();
        CallerSession session = (name, arguments) -> {
            calledName.set(name);
            calledArgs.set(arguments);
            return new CallToolResult(List.of(text("one"), text("two")), false, null, null);
        };
        McpTool tool = McpTool.adaptTool("demo", remote("echo", "d", null, null), session).orElseThrow();
        ToolResult result = tool.execute(Map.of("msg", "hi"));
        assertFalse(result.isError());
        assertEquals("one\ntwo", result.content());
        assertEquals("echo", calledName.get(), "远端调用应使用原始工具名，而非带前缀的全名");
        assertEquals(Map.of("msg", "hi"), calledArgs.get());
    }

    @Test void remoteIsErrorMapsToToolResultErrorKeepingTheText() {
        CallerSession session = (name, arguments) ->
                new CallToolResult(List.of(text("boom detail")), true, null, null);
        McpTool tool = McpTool.adaptTool("demo", remote("echo", "d", null, null), session).orElseThrow();
        ToolResult result = tool.execute(Map.of());
        assertTrue(result.isError());
        assertEquals("boom detail", result.content());
    }

    @Test void protocolExceptionsBecomeStructuredErrorsNotThrows() {
        CallerSession session = (name, arguments) -> {
            throw new IllegalStateException("connection reset");
        };
        McpTool tool = McpTool.adaptTool("demo", remote("echo", "d", null, null), session).orElseThrow();
        ToolResult result = tool.execute(null);
        assertTrue(result.isError());
        assertTrue(result.content().contains("MCP 工具调用失败"));
        assertTrue(result.content().contains("connection reset"));
    }

    @Test void hangingCallsTimeOutIntoAStructuredError() {
        McpTool.callTimeoutMillis = 200;
        CallerSession session = (name, arguments) -> {
            Thread.sleep(60_000);
            return new CallToolResult(List.of(), false, null, null);
        };
        McpTool tool = McpTool.adaptTool("demo", remote("echo", "d", null, null), session).orElseThrow();
        long begin = System.nanoTime();
        ToolResult result = tool.execute(Map.of());
        long elapsedMillis = (System.nanoTime() - begin) / 1_000_000;
        assertTrue(result.isError());
        assertTrue(result.content().contains("超时"), "应提示超时: " + result.content());
        assertTrue(elapsedMillis < 5_000, "超时应在窗口附近返回，实际 " + elapsedMillis + "ms");
    }

    @Test void nonTextBlocksAreDroppedWithASingleWarningPerTool() {
        CallerSession session = (name, arguments) -> new CallToolResult(List.of(
                text("kept"),
                McpSchema.ImageContent.builder("aGk=", "image/png").build(),
                text("also kept")), false, null, null);
        McpTool tool = McpTool.adaptTool("demo", remote("mixed_" + System.nanoTime(), "d", null, null), session)
                .orElseThrow();
        assertEquals("kept\nalso kept", tool.execute(Map.of()).content());
        assertEquals("kept\nalso kept", tool.execute(Map.of()).content());
        Matcher warned = Pattern.compile("returned non-text content blocks")
                .matcher(stderr.toString(StandardCharsets.UTF_8));
        int count = 0;
        while (warned.find()) count++;
        assertEquals(1, count, "同一工具的非 text 块告警应只出现一次");
    }

    @Test void oversizedTextIsCappedAtTheContextBoundary() {
        CallerSession session = (name, arguments) ->
                new CallToolResult(List.of(text("x".repeat(McpTool.MAX_OUTPUT_BYTES + 10_000))),
                        false, null, null);
        McpTool tool = McpTool.adaptTool(
                "demo", remote("large", "d", null, null), session).orElseThrow();
        ToolResult result = tool.execute(Map.of());

        assertFalse(result.isError());
        assertTrue(result.content().contains("[truncated: MCP output exceeded"));
        assertTrue(result.content().length() < McpTool.MAX_OUTPUT_BYTES + 100);
    }
}
