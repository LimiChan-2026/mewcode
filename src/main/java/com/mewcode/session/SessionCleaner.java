package com.mewcode.session;

import com.mewcode.compact.state.SessionContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.logging.Logger;

public final class SessionCleaner {
    private static final Logger LOG = Logger.getLogger(SessionCleaner.class.getName());
    private SessionCleaner() { }

    public static void cleanExpired(Path sessionsDir, Duration maxAge) {
        if (!Files.isDirectory(sessionsDir)) return;
        try (var dirs = Files.list(sessionsDir)) {
            for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                try {
                    Instant started = SessionContext.parseSessionTime(dir.getFileName().toString())
                            .atZone(ZoneId.systemDefault()).toInstant();
                    if (Duration.between(started, Instant.now()).compareTo(maxAge) > 0) deleteTree(dir);
                } catch (RuntimeException ignored) { /* preserve legacy IDs */
                } catch (IOException e) { LOG.warning("无法清理会话 " + dir + ": " + e.getMessage()); }
            }
        } catch (IOException e) { LOG.warning("无法扫描会话目录: " + e.getMessage()); }
    }

    private static void deleteTree(Path dir) throws IOException {
        try (var files = Files.walk(dir)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
