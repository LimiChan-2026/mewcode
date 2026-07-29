package com.mewcode.mcp;

import com.mewcode.mcp.McpConfig.ServerConfig;
import com.mewcode.tool.Tool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Connects every configured MCP server before the TUI starts, adapts their tools, and closes all
 * sessions on exit. Any single server failing or hanging only removes itself from the tool set.
 */
public final class McpManager implements AutoCloseable {
    /** Package-private and mutable so tests can shrink the windows; production keeps 30s / 5s. */
    static volatile long connectTimeoutMillis = 30_000L;
    static volatile long closeTimeoutMillis = 5_000L;

    // Deliberately never closed: closing would wait for hung connects the timeout abandoned.
    private static final ExecutorService CONNECTOR_POOL = Executors.newVirtualThreadPerTaskExecutor();

    /** One successfully established server session and its adapted tools. */
    interface SessionHandle {
        String serverName();
        List<Tool> tools();
        void close() throws Exception;
    }

    /** Test seam: production uses {@link SdkConnector}, tests inject stubs. */
    interface Connector {
        SessionHandle connect(String serverName, ServerConfig config, String version) throws Exception;
    }

    private final Object lock = new Object();
    private final List<SessionHandle> sessions = new ArrayList<>();
    private final List<Tool> tools = new ArrayList<>();

    private McpManager() { }

    public static McpManager start(McpConfig config, String version) {
        return start(config, version, new SdkConnector());
    }

    static McpManager start(McpConfig config, String version, Connector connector) {
        McpManager manager = new McpManager();
        CountDownLatch pending = new CountDownLatch(config.servers().size());
        for (Map.Entry<String, ServerConfig> entry : config.servers().entrySet()) {
            String name = entry.getKey();
            ServerConfig server = entry.getValue();
            Thread.startVirtualThread(() -> {
                try {
                    connectOne(manager, connector, name, server, version);
                } finally {
                    pending.countDown();
                }
            });
        }
        try {
            pending.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        manager.normalizeTools();
        return manager;
    }

    private static void connectOne(McpManager manager, Connector connector, String name,
                                   ServerConfig server, String version) {
        CompletableFuture<SessionHandle> raw = CompletableFuture.supplyAsync(() -> {
            try {
                return connector.connect(name, server, version);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, CONNECTOR_POOL);
        try {
            SessionHandle handle = raw.copy().orTimeout(connectTimeoutMillis, TimeUnit.MILLISECONDS).get();
            synchronized (manager.lock) {
                manager.sessions.add(handle);
                manager.tools.addAll(handle.tools());
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String reason = cause instanceof TimeoutException
                    ? "timeout after " + connectTimeoutMillis + "ms"
                    : (cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage());
            System.err.println("[mcp] warn: connect server " + name + " failed: " + reason);
            // A connect that outlives the timeout must not leak its session. Async: if raw has
            // already completed, a synchronous close here could stall this server's start thread.
            raw.thenAcceptAsync(handle -> {
                try {
                    handle.close();
                } catch (Exception ignored) {
                    // Best-effort cleanup of an already-abandoned session.
                }
            }, CONNECTOR_POOL);
        }
    }

    /** Later registration wins on duplicate full names (F8), then sort for a stable tool order. */
    private void normalizeTools() {
        synchronized (lock) {
            Map<String, Tool> unique = new LinkedHashMap<>();
            for (Tool tool : tools) {
                if (unique.put(tool.name(), tool) != null) {
                    System.err.println("[mcp] warn: duplicate tool name " + tool.name()
                            + ", keeping the later registration");
                }
            }
            tools.clear();
            tools.addAll(unique.values());
            tools.sort(Comparator.comparing(Tool::name));
        }
    }

    public List<Tool> tools() {
        synchronized (lock) {
            return List.copyOf(tools);
        }
    }

    @Override
    public void close() {
        List<SessionHandle> snapshot;
        synchronized (lock) {
            snapshot = List.copyOf(sessions);
            sessions.clear();
        }
        if (snapshot.isEmpty()) return;
        CountDownLatch done = new CountDownLatch(snapshot.size());
        for (SessionHandle session : snapshot) {
            Thread.startVirtualThread(() -> {
                try {
                    session.close();
                } catch (Exception ignored) {
                    // Exit path: a failing close must never block shutdown.
                } finally {
                    done.countDown();
                }
            });
        }
        try {
            done.await(closeTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
