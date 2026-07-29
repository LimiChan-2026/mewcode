package com.mewcode.team;

import com.mewcode.task.Manager;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.registry.AgentNameRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeadMailboxTest {
    @TempDir Path temp;

    @Test
    void pollConsumesUnreadLeadMessagesExactlyOnce() throws Exception {
        Path project = temp.resolve("project");
        Files.createDirectories(project);
        try (Manager tasks = new Manager()) {
            TeamManager manager = new TeamManager(
                    temp.resolve("home"), project, null, tasks, new AgentNameRegistry());
            Team team = manager.create("demo", "test");
            Mailbox mailbox = new Mailbox(team.mailboxDir());
            mailbox.write("lead", new Message(
                    "alice", "lead", MessageType.TEXT,
                    "alice idle", "finished", Map.of(), 0, false));

            var first = manager.pollLeadMail();
            assertEquals(1, first.size());
            assertEquals("demo", first.getFirst().teamName());
            assertEquals("alice", first.getFirst().message().from());
            assertTrue(manager.pollLeadMail().isEmpty());
            assertTrue(mailbox.read("lead").getFirst().read());
        }
    }
}
