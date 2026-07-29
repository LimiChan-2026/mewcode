package com.mewcode.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.Message;
import com.mewcode.security.SecretRedactor;
import com.mewcode.security.SecureFiles;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/** Crash-tolerant append-only writer for conversation.jsonl. */
public final class Writer implements Closeable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final FileChannel channel;
    private final BufferedWriter out;
    private final Path path;
    private final ReentrantLock lock = new ReentrantLock();
    private boolean first;
    private volatile String model = "";

    private Writer(FileChannel channel, Path path, boolean first) {
        this.channel = channel;
        this.path = path.toAbsolutePath();
        this.out = new BufferedWriter(Channels.newWriter(channel, StandardCharsets.UTF_8));
        this.first = first;
    }

    public static Writer create(Path sessionDir) throws IOException {
        SecureFiles.createPrivateDirectories(sessionDir);
        return openInternal(sessionDir, true);
    }

    public static Writer open(Path sessionDir) throws IOException {
        if (!Files.isDirectory(sessionDir)) throw new IOException("会话目录不存在: " + sessionDir);
        return openInternal(sessionDir, false);
    }

    private static Writer openInternal(Path sessionDir, boolean create) throws IOException {
        Path file = sessionDir.resolve("conversation.jsonl");
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
        try {
            SecureFiles.hardenOwnerOnly(file);
        } catch (IOException error) {
            channel.close();
            throw error;
        }
        return new Writer(channel, file, Files.size(file) == 0);
    }

    public void setModel(String model) { this.model = model == null ? "" : model; }
    public Path path() { return path; }
    public void onAppend(Message message) { try { append(message); } catch (IOException ignored) { } }
    public void onReplace(List<Message> messages) {
        try { writeCompactMarker(); appendAll(messages); } catch (IOException ignored) { }
    }

    public void append(Message message) throws IOException {
        lock.lock();
        try {
            appendLocked(message, model, first);
            first = false;
        } finally { lock.unlock(); }
    }

    public void append(Message message, String model, boolean isFirst) throws IOException {
        lock.lock();
        try { appendLocked(message, model, isFirst); } finally { lock.unlock(); }
    }

    private void appendLocked(Message message, String model, boolean isFirst) throws IOException {
        message = SecretRedactor.redact(message);
        String role = message.role().name().toLowerCase(java.util.Locale.ROOT);
        Entry entry = new Entry(null, role, message.content(),
                message.toolCalls().isEmpty() ? null : message.toolCalls(),
                message.toolResults().isEmpty() ? null : message.toolResults(),
                Instant.now().getEpochSecond(), isFirst ? model : null);
        writeLocked(entry);
    }

    public void writeCompactMarker() throws IOException { write(new Entry("compact", null, null, null, null,
            Instant.now().getEpochSecond(), null)); }
    public void appendAll(List<Message> messages) throws IOException { for (Message message : messages) append(message, null, false); }

    private void write(Entry entry) throws IOException {
        lock.lock();
        try {
            writeLocked(entry);
        } finally { lock.unlock(); }
    }

    private void writeLocked(Entry entry) throws IOException {
        out.write(JSON.writeValueAsString(entry));
        out.newLine();
        out.flush();
        channel.force(true);
    }

    @Override public void close() throws IOException {
        lock.lock();
        try { out.close(); } finally { lock.unlock(); }
    }
}
