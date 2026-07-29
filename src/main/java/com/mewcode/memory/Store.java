package com.mewcode.memory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/** Serialized CRUD for one memory level.  Index entries remain intentionally human-editable. */
public final class Store {
    private final Path dir;
    private final ReentrantLock lock = new ReentrantLock();
    public Store(Path dir) { this.dir = dir; }
    Path directory() { return dir; }
    public void ensureDir() throws IOException { Files.createDirectories(dir); }
    public String loadIndex() throws IOException {
        try { return Files.readString(dir.resolve("MEMORY.md")); } catch (NoSuchFileException ignored) { return ""; }
    }

    public void apply(List<UpdateAction> actions) throws IOException {
        lock.lock();
        try {
            ensureDir();
            List<String> index = new ArrayList<>(Files.exists(dir.resolve("MEMORY.md"))
                    ? Files.readAllLines(dir.resolve("MEMORY.md")) : List.of());
            for (UpdateAction action : actions) {
                if (action == null || action.action() == null) continue;
                switch (action.action()) {
                    case "create" -> create(action, index);
                    case "update" -> update(action, index);
                    case "delete" -> delete(action, index);
                    default -> { }
                }
            }
            Files.write(dir.resolve("MEMORY.md"), index, StandardCharsets.UTF_8);
        } finally { lock.unlock(); }
    }

    private void create(UpdateAction action, List<String> index) throws IOException {
        NoteType type = NoteType.fromWire(action.type());
        String slug = safeSlug(action.slug());
        String filename = type.wire() + "_" + slug + ".md";
        writeNote(filename, type, action.title(), action.content(), null);
        removeIndex(index, filename);
        index.add(indexLine(type, action.title(), action.content(), filename));
    }

    private void update(UpdateAction action, List<String> index) throws IOException {
        String filename = safeFilename(action.filename());
        NoteType type = existingType(filename);
        writeNote(filename, type, action.title(), action.content(), readCreated(filename));
        removeIndex(index, filename);
        index.add(indexLine(type, action.title(), action.content(), filename));
    }

    private void delete(UpdateAction action, List<String> index) throws IOException {
        String filename = safeFilename(action.filename());
        Files.deleteIfExists(dir.resolve(filename));
        removeIndex(index, filename);
    }

    private void writeNote(String filename, NoteType type, String title, String content, String created) throws IOException {
        String now = OffsetDateTime.now(ZoneId.systemDefault()).toString();
        String body = "---\n" + "type: " + type.wire() + "\n" + "title: " + clean(title) + "\n"
                + "created: " + (created == null ? now : created) + "\n" + "updated: " + now + "\n---\n"
                + (content == null ? "" : content.strip()) + "\n";
        Files.writeString(dir.resolve(filename), body, StandardCharsets.UTF_8);
    }

    private String readCreated(String filename) {
        try {
            return Files.readAllLines(dir.resolve(filename)).stream().filter(line -> line.startsWith("created: "))
                    .map(line -> line.substring("created: ".length())).findFirst().orElse(null);
        } catch (IOException ignored) { return null; }
    }
    private static String indexLine(NoteType type, String title, String content, String filename) {
        String description = content == null ? "" : content.replaceAll("\\s+", " ").trim();
        if (description.length() > 90) description = description.substring(0, 89) + "…";
        return "- [" + type.wire() + "] " + clean(title) + " — " + description + " <!-- " + filename + " -->";
    }
    private static void removeIndex(List<String> index, String filename) { index.removeIf(line -> line.contains("<!-- " + filename + " -->")); }
    private static NoteType existingType(String filename) {
        for (NoteType type : NoteType.values()) {
            if (filename.startsWith(type.wire() + "_")) return type;
        }
        return NoteType.PROJECT_KNOWLEDGE;
    }
    private static String safeSlug(String value) {
        String slug = value == null ? "note" : value.toLowerCase().replaceAll("[^a-z0-9_]+", "_").replaceAll("_+", "_");
        return slug.replaceAll("^_+|_+$", "").isBlank() ? "note" : slug.replaceAll("^_+|_+$", "");
    }
    private static String safeFilename(String value) {
        if (value == null || !value.matches("[a-z0-9_]+\\.md")) throw new IllegalArgumentException("非法笔记文件名");
        return value;
    }
    private static String clean(String value) { return value == null ? "未命名笔记" : value.replaceAll("[\\r\\n]+", " ").trim(); }
}
