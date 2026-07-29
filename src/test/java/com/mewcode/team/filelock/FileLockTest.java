package com.mewcode.team.filelock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileLockTest {
    @TempDir Path temp;

    @Test
    void staleLeaseCanBeReacquired() throws Exception {
        Path path = temp.resolve("mailbox.lock");
        Files.writeString(path, "dead-owner");
        Files.setLastModifiedTime(path, FileTime.from(Instant.now().minusSeconds(30)));

        try (AutoCloseable ignored = FileLock.acquire(path)) {
            assertTrue(Files.exists(path));
        }
        assertNotEquals("dead-owner", Files.readString(path));
        assertTrue(Files.exists(path));
    }

    @Test
    void delayedOldOwnerCannotDeleteReplacementLease() throws Exception {
        Path path = temp.resolve("mailbox.lock");
        AutoCloseable oldOwner = FileLock.acquire(path);
        oldOwner.close();
        AutoCloseable replacement = FileLock.acquire(path);
        oldOwner.close();
        assertTrue(Files.exists(path));
        replacement.close();
        String replacementToken = Files.readString(path);
        assertFalse(replacementToken.isBlank());
        assertTrue(Files.exists(path));
    }

    @Test
    void liveLeaseCannotBeStolen() throws Exception {
        Path path = temp.resolve("mailbox.lock");
        try (AutoCloseable ignored = FileLock.acquire(path)) {
            assertThrows(IOException.class, () -> FileLock.acquire(path));
            assertTrue(Files.exists(path));
        }
    }

    @Test
    void heartbeatRenewsLongCriticalSection() throws Exception {
        Path path = temp.resolve("mailbox.lock");
        try (AutoCloseable ignored = FileLock.acquire(path)) {
            FileTime initial = Files.getLastModifiedTime(path);
            Thread.sleep(3_500);
            assertTrue(Files.getLastModifiedTime(path).compareTo(initial) > 0);
        }
    }

    @Test
    void lockPathSymlinkIsRejectedWhenSupported() throws Exception {
        Path target = temp.resolve("target");
        Files.writeString(target, "x");
        Path link = temp.resolve("mailbox.lock");
        try {
            Files.createSymbolicLink(link, target.getFileName());
        } catch (UnsupportedOperationException | IOException denied) {
            return;
        }
        assertThrows(IOException.class, () -> FileLock.acquire(link));
        assertDoesNotThrow(() -> Files.readString(target));
    }
}
