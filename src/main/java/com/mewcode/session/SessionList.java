package com.mewcode.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.compact.state.SessionContext;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Fast, fault-tolerant listing of resumable ch09 sessions. */
public final class SessionList {
    private static final ObjectMapper JSON = new ObjectMapper();
    private SessionList() { }

    public static List<SessionInfo> list(Path sessionsDir) throws IOException {
        if (!Files.isDirectory(sessionsDir)) return List.of();
        List<SessionInfo> sessions = new ArrayList<>();
        try (var dirs = Files.list(sessionsDir)) {
            for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                try {
                    SessionContext.parseSessionTime(dir.getFileName().toString());
                    Path file = dir.resolve("conversation.jsonl");
                    if (!Files.isRegularFile(file)) continue;
                    String title = "(无用户消息)", model = "";
                    try (BufferedReader reader = Files.newBufferedReader(file)) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            try {
                                Entry entry = JSON.readValue(line, Entry.class);
                                if (model.isBlank() && entry.model() != null) model = entry.model();
                                if ("user".equals(entry.role())) {
                                    title = truncate(entry.content());
                                    break;
                                }
                            } catch (IOException ignored) { }
                        }
                    }
                    sessions.add(new SessionInfo(dir.getFileName().toString(), title,
                            Files.getLastModifiedTime(file).toInstant(), model, Files.size(file), dir));
                } catch (RuntimeException ignored) { /* old/invalid IDs are deliberately hidden */ }
            }
        }
        sessions.sort(Comparator.comparing(SessionInfo::modifiedAt).reversed());
        return List.copyOf(sessions);
    }

    private static String truncate(String text) {
        String value = text == null || text.isBlank() ? "(空消息)" : text.replaceAll("\\s+", " ").trim();
        return value.length() <= 50 ? value : value.substring(0, 49) + "…";
    }
}
