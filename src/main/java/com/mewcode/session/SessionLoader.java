package com.mewcode.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.Message;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Recreates the valid suffix of an append-only JSONL archive. */
public final class SessionLoader {
    private static final ObjectMapper JSON = new ObjectMapper();
    private SessionLoader() { }

    public static List<Message> load(Path sessionDir) throws IOException {
        List<Entry> entries = new ArrayList<>();
        Path file = sessionDir.resolve("conversation.jsonl");
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                try {
                    Entry entry = JSON.readValue(line, Entry.class);
                    if ("compact".equals(entry.type())) entries.clear();
                    else if (entry.role() != null) entries.add(entry);
                } catch (IOException ignored) { /* crash-truncated or manually-corrupt line */ }
            }
        }
        List<Message> messages = new ArrayList<>();
        for (Entry entry : entries) {
            try {
                Message.Role role = Message.Role.valueOf(entry.role().toUpperCase(java.util.Locale.ROOT));
                messages.add(new Message(role, entry.content(), entry.toolCalls(), entry.toolResults()));
            } catch (IllegalArgumentException ignored) { }
        }
        return truncateOrphanedToolCalls(messages);
    }

    public static List<Message> truncateOrphanedToolCalls(List<Message> messages) {
        List<Message> result = new ArrayList<>(messages == null ? List.of() : messages);
        if (!result.isEmpty()) {
            Message last = result.getLast();
            if (last.role() == Message.Role.ASSISTANT && !last.toolCalls().isEmpty()) result.removeLast();
        }
        return List.copyOf(result);
    }
}
