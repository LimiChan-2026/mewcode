package com.mewcode.team.filelock;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cross-process mailbox lock backed by an operating-system file lock.
 * The OS releases the lock on process death, so correctness no longer depends on a fixed stale
 * timeout. A token and heartbeat remain on disk for ownership diagnostics.
 */
public final class FileLock {
    private static final int MAX_RETRIES = 10;
    private static final Duration HEARTBEAT = Duration.ofSeconds(3);

    private FileLock() { }

    public static AutoCloseable acquire(Path requested) throws IOException {
        Path path = requested.toAbsolutePath().normalize();
        Files.createDirectories(path.getParent());
        if (Files.isSymbolicLink(path)) {
            throw new IOException("锁文件不能是符号链接: " + path);
        }
        String token = UUID.randomUUID().toString();
        IOException last = null;
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            FileChannel channel = null;
            try {
                Set<OpenOption> options = Set.of(
                        StandardOpenOption.CREATE,
                        StandardOpenOption.READ,
                        StandardOpenOption.WRITE,
                        LinkOption.NOFOLLOW_LINKS);
                channel = FileChannel.open(path, options);
                java.nio.channels.FileLock operatingSystemLock;
                try {
                    operatingSystemLock = channel.tryLock();
                } catch (OverlappingFileLockException busyInThisJvm) {
                    operatingSystemLock = null;
                }
                if (operatingSystemLock != null) {
                    writeToken(channel, token);
                    return new Lease(path, token, channel, operatingSystemLock);
                }
            } catch (IOException error) {
                last = error;
                if (Files.isSymbolicLink(path)) {
                    throw new IOException("锁文件不能是符号链接: " + path, error);
                }
            }
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException ignored) {
                    // Best effort while retrying.
                }
            }
            backoff();
        }
        throw new IOException("无法获取文件锁: " + path, last);
    }

    private static void writeToken(FileChannel channel, String token) throws IOException {
        channel.truncate(0);
        channel.position(0);
        ByteBuffer buffer = StandardCharsets.UTF_8.encode(token);
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
        channel.force(true);
    }

    private static String readToken(FileChannel channel) throws IOException {
        channel.position(0);
        ByteBuffer buffer = ByteBuffer.allocate(256);
        int read = channel.read(buffer);
        if (read <= 0) {
            return "";
        }
        buffer.flip();
        return StandardCharsets.UTF_8.decode(buffer).toString();
    }

    private static void backoff() throws IOException {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(5, 101));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("等待文件锁时被中断", error);
        }
    }

    private static final class Lease implements AutoCloseable {
        private final Path path;
        private final String token;
        private final FileChannel channel;
        private final java.nio.channels.FileLock operatingSystemLock;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Thread heartbeat;

        private Lease(Path path, String token, FileChannel channel,
                      java.nio.channels.FileLock operatingSystemLock) {
            this.path = path;
            this.token = token;
            this.channel = channel;
            this.operatingSystemLock = operatingSystemLock;
            heartbeat = Thread.ofVirtual().name("mewcode-file-lock-heartbeat").start(() -> {
                while (!closed.get()) {
                    try {
                        Thread.sleep(HEARTBEAT);
                        if (!closed.get() && ownsLock()) {
                            Files.setLastModifiedTime(path, FileTime.from(Instant.now()));
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (IOException lost) {
                        return;
                    }
                }
            });
        }

        private boolean ownsLock() throws IOException {
            return operatingSystemLock.isValid()
                    && channel.isOpen()
                    && token.equals(readToken(channel));
        }

        @Override
        public void close() throws IOException {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            heartbeat.interrupt();
            IOException failure = null;
            try {
                if (operatingSystemLock.isValid()) {
                    operatingSystemLock.release();
                }
            } catch (IOException error) {
                failure = error;
            }
            try {
                channel.close();
            } catch (IOException error) {
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }
}
