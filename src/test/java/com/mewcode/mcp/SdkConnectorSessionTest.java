package com.mewcode.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The SDK's stdio transport rejects concurrent sends on one session, so the serialized wrapper
 * must never let two calls overlap; readOnly-batch parallelism at the Agent level relies on this.
 */
class SdkConnectorSessionTest {
    @Test void routineStdioStartupBannerIsHiddenButErrorsRemainVisible() {
        assertFalse(SdkConnector.shouldReportServerStderr(
                "Context7 Documentation MCP Server v3.2.5 running on stdio"));
        assertFalse(SdkConnector.shouldReportServerStderr("  "));
        assertTrue(SdkConnector.shouldReportServerStderr(
                "ERROR: failed to initialize MCP server"));
    }

    @Test void stdioEnvironmentStartsEmptyThenUsesOnlyAllowlistAndExplicitValues() {
        assertTrue(SdkConnector.isolatedProcessBuilder().environment().isEmpty());
        Map<String, String> environment =
                SdkConnector.allowlistedOsEnv(Map.of("EXPLICIT_SERVER_VALUE", "ok"));
        assertEquals("ok", environment.get("EXPLICIT_SERVER_VALUE"));
        assertFalse(environment.containsKey("MEWCODE_API_KEY"));
        assertFalse(environment.containsKey("OPENAI_API_KEY"));
        assertTrue(environment.keySet().stream().allMatch(key ->
                SetHolder.ALLOWED.stream().anyMatch(
                        allowed -> allowed.equalsIgnoreCase(key))
                        || key.equals("EXPLICIT_SERVER_VALUE")));
    }

    @Test void serializedSessionNeverRunsTwoCallsConcurrently() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        CallerSession raw = (name, arguments) -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Thread.sleep(20);
            inFlight.decrementAndGet();
            completed.incrementAndGet();
            return new CallToolResult(List.of(), false, null, null);
        };
        CallerSession serialized = SdkConnector.serialized(raw);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(executor.submit(() -> serialized.callTool("t", Map.of())));
            }
            for (Future<?> future : futures) future.get();
        }
        assertEquals(8, completed.get(), "全部调用都应完成，不能丢弃");
        assertEquals(1, maxInFlight.get(), "同一会话任意时刻至多一个在途调用");
    }

    private static final class SetHolder {
        private static final java.util.Set<String> ALLOWED = java.util.Set.of(
                "PATH", "PATHEXT", "SYSTEMROOT", "COMSPEC", "WINDIR",
                "HOME", "USERPROFILE", "TMP", "TEMP", "LANG", "LC_ALL");
    }
}
