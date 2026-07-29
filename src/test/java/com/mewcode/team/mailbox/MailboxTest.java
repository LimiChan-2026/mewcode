package com.mewcode.team.mailbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailboxTest {
    @TempDir Path temp;

    @Test
    void writeReadAndMarkReadPreserveMessageFields() throws Exception {
        Mailbox mailbox = new Mailbox(temp.resolve("mailbox"));
        Message expected = new Message(
                "lead", "agent-123", MessageType.TEXT,
                "task", "do work", Map.of("priority", "high"), 0, false);
        mailbox.write("agent-123", expected);

        List<Message> actual = mailbox.read("agent-123");
        assertEquals(1, actual.size());
        Message stored = actual.getFirst();
        assertEquals(expected.from(), stored.from());
        assertEquals(expected.to(), stored.to());
        assertEquals(expected.type(), stored.type());
        assertEquals(expected.summary(), stored.summary());
        assertEquals(expected.content(), stored.content());
        assertEquals(expected.payload(), stored.payload());
        assertTrue(stored.timestamp() > 0);
        assertFalse(stored.read());

        ReadUnreadResult unread = mailbox.readUnread("agent-123");
        mailbox.markRead("agent-123", unread.indices());
        assertTrue(mailbox.read("agent-123").getFirst().read());
    }
}
