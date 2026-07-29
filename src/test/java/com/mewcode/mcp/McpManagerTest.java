package com.mewcode.mcp;

import com.mewcode.mcp.McpConfig.ServerConfig;
import com.mewcode.mcp.McpManager.Connector;
import com.mewcode.mcp.McpManager.SessionHandle;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpManagerTest {
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private PrintStream originalErr;
    private long originalConnectTimeout;
    private long originalCloseTimeout;

    @BeforeEach void setUp() {
        originalErr = System.err;
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
        originalConnectTimeout = McpManager.connectTimeoutMillis;
        originalCloseTimeout = McpManager.closeTimeoutMillis;
    }

    @AfterEach void tearDown() {
        System.setErr(originalErr);
        McpManager.connectTimeoutMillis = originalConnectTimeout;
        McpManager.closeTimeoutMillis = originalCloseTimeout;
    }

    private static ServerConfig stdio(String command) {
        return new ServerConfig("stdio", command, List.of(), Map.of(), null, Map.of());
    }

    private static McpConfig config(String... names) {
        Map<String, ServerConfig> servers = new LinkedHashMap<>();
        for (String name : names) servers.put(name, stdio("cmd-" + name));
        return new McpConfig(servers);
    }

    private record FakeTool(String name) implements Tool {
        @Override public String description() { return "fake"; }
        @Override public Map<String, Object> schema() { return Map.of("type", "object"); }
        @Override public boolean readOnly() { return true; }
        @Override public ToolResult execute(Map<String, Object> arguments) { return ToolResult.ok("ok"); }
    }

    private record FakeHandle(String serverName, List<Tool> tools, Runnable onClose) implements SessionHandle {
        @Override public void close() { onClose.run(); }
    }

    private static SessionHandle handle(String server, String... toolNames) {
        List<Tool> tools = new ArrayList<>();
        for (String toolName : toolNames) tools.add(new FakeTool("mcp__" + server + "__" + toolName));
        return new FakeHandle(server, tools, () -> { });
    }

    @Test void emptyConfigStartsWithNoToolsAndClosesInstantly() {
        McpManager manager = McpManager.start(McpConfig.empty(), "test");
        assertTrue(manager.tools().isEmpty());
        long begin = System.nanoTime();
        manager.close();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin) < 1_000);
    }

    @Test void successfulServerConnectionDoesNotPrintStatus() {
        McpManager manager = McpManager.start(
                config("healthy"), "test",
                (name, cfg, version) -> handle(name, "echo", "add"));
        try {
            assertEquals(List.of("mcp__healthy__add", "mcp__healthy__echo"),
                    manager.tools().stream().map(Tool::name).toList());
            assertEquals("", stderr.toString(StandardCharsets.UTF_8));
        } finally {
            manager.close();
        }
    }

    @Test void failingServerIsSkippedWhileOthersRegister() {
        Connector connector = (name, cfg, version) -> {
            if (name.equals("broken")) throw new IllegalStateException("boom");
            return handle(name, "echo", "add");
        };
        McpManager manager = McpManager.start(config("broken", "healthy"), "test", connector);
        List<String> names = manager.tools().stream().map(Tool::name).toList();
        assertEquals(List.of("mcp__healthy__add", "mcp__healthy__echo"), names);
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("connect server broken failed: boom"));
    }

    @Test void hangingConnectIsAbandonedAtTheTimeoutAndLateSessionIsClosed() throws Exception {
        McpManager.connectTimeoutMillis = 200;
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch lateClosed = new CountDownLatch(1);
        Connector connector = (name, cfg, version) -> {
            if (name.equals("slow")) {
                release.await(5, TimeUnit.SECONDS);
                return new FakeHandle("slow", List.of(new FakeTool("mcp__slow__late")), lateClosed::countDown);
            }
            return handle(name, "fast_tool");
        };
        long begin = System.nanoTime();
        McpManager manager = McpManager.start(config("slow", "quick"), "test", connector);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        assertTrue(elapsedMillis < 5_000, "启动应在超时窗口附近返回，实际 " + elapsedMillis + "ms");
        assertEquals(List.of("mcp__quick__fast_tool"), manager.tools().stream().map(Tool::name).toList());
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("connect server slow failed: timeout"));
        // The late-arriving session must be closed rather than leaked.
        release.countDown();
        assertTrue(lateClosed.await(5, TimeUnit.SECONDS), "超时后迟到的会话应被关闭");
    }

    @Test void closeReturnsWithinTheFallbackWindowWhenOneSessionHangs() {
        McpManager.closeTimeoutMillis = 300;
        Connector connector = (name, cfg, version) -> {
            if (name.equals("stuck")) {
                return new FakeHandle("stuck", List.of(), () -> {
                    try {
                        Thread.sleep(60_000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            return handle(name, "tool_a");
        };
        McpManager manager = McpManager.start(config("stuck", "fine"), "test", connector);
        long begin = System.nanoTime();
        manager.close();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        assertTrue(elapsedMillis < 5_000, "close 应在兜底时间内返回，实际 " + elapsedMillis + "ms");
    }

    @Test void duplicateToolNamesKeepTheLaterRegistrationWithAWarning() {
        Connector connector = (name, cfg, version) -> new FakeHandle(name,
                List.of(new FakeTool("mcp__dup__same"), new FakeTool("mcp__dup__same")), () -> { });
        McpManager manager = McpManager.start(config("dup"), "test", connector);
        assertEquals(1, manager.tools().size());
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("duplicate tool name mcp__dup__same"));
    }

    @RepeatedTest(25)
    void concurrentConnectsLoseNoToolsAndNeverCorruptSharedState() {
        String[] names = new String[12];
        for (int i = 0; i < names.length; i++) names[i] = "s" + i;
        Connector connector = (name, cfg, version) -> handle(name, "alpha", "beta");
        McpManager manager = McpManager.start(config(names), "test", connector);
        assertEquals(names.length * 2, manager.tools().size());
        List<String> sorted = manager.tools().stream().map(Tool::name).toList();
        assertEquals(sorted.stream().sorted().toList(), sorted, "工具应按名字稳定排序");
        manager.close();
    }
}
