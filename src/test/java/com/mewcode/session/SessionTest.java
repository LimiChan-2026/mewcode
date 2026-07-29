package com.mewcode.session;

import com.mewcode.conversation.Message;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTest {
    @TempDir Path root;

    @Test void appendsCompactsAndSkipsBadLines() throws Exception {
        Path session = root.resolve("20260727-120000-a1b2");
        try (Writer writer = Writer.create(session)) {
            writer.setModel("test-model");
            writer.append(Message.user("old"));
            writer.writeCompactMarker();
            writer.append(Message.user("new"));
        }
        Files.writeString(session.resolve("conversation.jsonl"), "{bad json}\n", java.nio.file.StandardOpenOption.APPEND);
        List<Message> loaded = SessionLoader.load(session);
        assertEquals(1, loaded.size());
        assertEquals("new", loaded.getFirst().content());
        assertTrue(Files.readString(session.resolve("conversation.jsonl")).contains("\"model\":\"test-model\""));
    }
}
