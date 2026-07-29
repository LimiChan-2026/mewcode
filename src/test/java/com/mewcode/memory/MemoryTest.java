package com.mewcode.memory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryTest {
    @TempDir Path root;

    @Test void createsUpdatesAndDeletesNotesWithIndex() throws Exception {
        Store store = new Store(root.resolve("memory"));
        store.apply(List.of(new UpdateAction("create", "project", "project_knowledge", "API 规范",
                "api_conventions", "接口使用 JSON。", null)));
        Path note = root.resolve("memory/project_knowledge_api_conventions.md");
        assertTrue(Files.readString(note).contains("type: project_knowledge"));
        assertTrue(store.loadIndex().contains("API 规范"));

        store.apply(List.of(new UpdateAction("update", "project", null, "新版 API 规范", null,
                "接口使用 JSON 和 UTF-8。", note.getFileName().toString())));
        assertTrue(Files.readString(note).contains("新版 API 规范"));
        store.apply(List.of(new UpdateAction("delete", "project", null, null, null, null,
                note.getFileName().toString())));
        assertFalse(Files.exists(note));
        assertFalse(store.loadIndex().contains("新版 API 规范"));
    }

    @Test void explicitMemoryIsPersistedWithoutWaitingForProvider() throws Exception {
        Path project = root.resolve("project-memory");
        Path user = root.resolve("user-memory");
        Manager manager = new Manager(project, user, null, "");
        manager.rememberExplicitly("记住：我是 Java 工程师，具备深入 Java 语言专业知识。");
        assertTrue(Files.exists(user.resolve("MEMORY.md")));
        assertTrue(Files.readString(user.resolve("MEMORY.md")).contains("Java 工程师"));
        assertTrue(Files.list(user).anyMatch(path -> path.getFileName().toString().startsWith("user_preference_explicit_")));
    }
}
