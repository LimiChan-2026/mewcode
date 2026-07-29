package com.mewcode.worktree;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

final class SessionStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private SessionStore() { }

    static Optional<WorktreeSession> load(Path file) throws IOException {
        if (!Files.exists(file)) return Optional.empty();
        String text = Files.readString(file).trim();
        if (text.isEmpty() || "null".equals(text)) return Optional.empty();
        try { return Optional.ofNullable(JSON.readValue(text, WorktreeSession.class)); }
        catch (Exception error) { throw new IOException("无法读取 worktree 会话文件", error); }
    }

    static void save(Path file, WorktreeSession session) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, session == null ? "null" : JSON.writeValueAsString(session));
        try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
