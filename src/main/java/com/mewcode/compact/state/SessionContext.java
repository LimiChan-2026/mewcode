package com.mewcode.compact.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.SplittableRandom;
import java.util.logging.Logger;

/** 会话生命周期信息。 */
public record SessionContext(String sessionId, Path sessionDir, Path spillDir) {

    private static final Logger LOG = Logger.getLogger(SessionContext.class.getName());

    private static final DateTimeFormatter SESSION_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** Compatibility constructor retained for ch08 integrations that only knew the spill directory. */
    public SessionContext(String sessionId, Path spillDir) {
        this(sessionId, spillDir == null ? null : spillDir.getParent(), spillDir);
    }

    static String newSessionId() {
        byte[] bytes;
        try {
            bytes = new byte[4];
            SecureRandom.getInstanceStrong().nextBytes(bytes);
        } catch (Exception e) {
            LOG.warning("SecureRandom 不可用，降级为 SplittableRandom: " + e.getMessage());
            SplittableRandom rng = new SplittableRandom(System.nanoTime());
            bytes = new byte[4];
            rng.nextBytes(bytes);
        }
        String hex = HexFormat.of().formatHex(bytes);
        return SESSION_TIME.format(LocalDateTime.now()) + "-" + hex.substring(0, 4);
    }

    public static SessionContext create(Path workspace) throws IOException {
        String sessionId = newSessionId();
        Path sessionDir = workspace.resolve(".mewcode/sessions").resolve(sessionId);
        Path spillDir = sessionDir.resolve("tool-results");
        Files.createDirectories(spillDir);
        return new SessionContext(sessionId, sessionDir, spillDir);
    }

    /** Opens an existing persisted session without creating it. */
    public static SessionContext open(Path workspace, String sessionId) throws IOException {
        Path sessionDir = workspace.resolve(".mewcode/sessions").resolve(sessionId);
        if (!Files.isDirectory(sessionDir)) throw new IOException("会话目录不存在: " + sessionDir);
        return new SessionContext(sessionId, sessionDir, sessionDir.resolve("tool-results"));
    }

    /** Parses the human-readable timestamp portion of a ch09 session ID. */
    public static LocalDateTime parseSessionTime(String sessionId) throws DateTimeParseException {
        if (sessionId == null || !sessionId.matches("\\d{8}-\\d{6}-[0-9a-fA-F]{4}")) {
            throw new DateTimeParseException("不是 ch09 session ID", String.valueOf(sessionId), 0);
        }
        return LocalDateTime.parse(sessionId.substring(0, 15), SESSION_TIME);
    }
}
