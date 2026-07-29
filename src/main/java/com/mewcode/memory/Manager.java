package com.mewcode.memory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.Message;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;

/** Coordinates asynchronous, provider-backed long-term memory updates. */
public final class Manager {
    private static final Logger LOG = Logger.getLogger(Manager.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_INDEX_BYTES = 25 * 1024;
    private final Store projectStore;
    private final Store userStore;
    private final ReentrantLock updateLock = new ReentrantLock();
    private volatile LlmClient provider;
    private volatile String model;

    public Manager(Path projectDir, Path userDir, LlmClient provider, String model) {
        this.projectStore = new Store(projectDir);
        this.userStore = new Store(userDir);
        this.provider = provider;
        this.model = model == null ? "" : model;
    }

    public String loadIndex() {
        try {
            String project = projectStore.loadIndex();
            String user = userStore.loadIndex();
            String combined = project.isBlank() ? user : user.isBlank() ? project : project + "\n\n" + user;
            byte[] bytes = combined.getBytes(StandardCharsets.UTF_8);
            if (bytes.length <= MAX_INDEX_BYTES) return combined;
            return new String(bytes, 0, MAX_INDEX_BYTES, StandardCharsets.UTF_8) + "\n(index truncated)";
        } catch (IOException e) {
            LOG.warning("无法加载记忆索引: " + e.getMessage());
            return "";
        }
    }

    public void setProvider(LlmClient provider, String model) {
        this.provider = provider;
        this.model = model == null ? "" : model;
    }

    /** Returns loaded project and user memory filenames without exposing their contents. */
    public FilesList listFiles() {
        return new FilesList(listMarkdownFiles(projectStore.directory()), listMarkdownFiles(userStore.directory()));
    }

    public record FilesList(List<String> project, List<String> user) {
        public FilesList {
            project = List.copyOf(project);
            user = List.copyOf(user);
        }
    }

    private static List<String> listMarkdownFiles(Path directory) {
        if (!Files.isDirectory(directory)) return List.of();
        try (var paths = Files.list(directory)) {
            return paths.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".md"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            LOG.warning("无法列出记忆文件: " + e.getMessage());
            return List.of();
        }
    }

    /**
     * Persists an explicit user request immediately.  The follow-up LLM pass may later merge or
     * refine it, but a provider formatting failure must never turn "remember this" into a lie.
     */
    public void rememberExplicitly(String userText) {
        if (!hasMemorySignal(userText)) return;
        String normalized = userText == null ? "" : userText.trim();
        if (normalized.isBlank()) return;
        boolean projectScoped = normalized.contains("这个项目") || normalized.contains("本项目")
                || normalized.toLowerCase(Locale.ROOT).contains("this project");
        String level = projectScoped ? "project" : "user";
        String type = projectScoped ? "project_knowledge" : "user_preference";
        String title = projectScoped ? "项目记忆：" : "用户偏好：";
        title += abbreviate(stripSignal(normalized), 48);
        String slug = "explicit_" + Integer.toUnsignedString(normalized.hashCode(), 16);
        UpdateAction action = new UpdateAction("create", level, type, title, slug,
                "用户明确要求记住：" + normalized, null);
        updateLock.lock();
        try {
            (projectScoped ? projectStore : userStore).apply(List.of(action));
        } catch (IOException e) {
            LOG.warning("无法保存显式记忆: " + e.getMessage());
        } finally {
            updateLock.unlock();
        }
    }

    public void updateAsync(List<Message> recentMessages) {
        if (provider == null || recentMessages == null || recentMessages.isEmpty()) return;
        List<Message> snapshot = List.copyOf(recentMessages);
        Thread.ofVirtual().name("mewcode-memory-update").start(() -> update(snapshot));
    }

    private void update(List<Message> recentMessages) {
        updateLock.lock();
        try {
            LlmClient client = provider;
            if (client == null) return;
            String prompt = "现有记忆索引：\n" + loadIndex() + "\n\n请根据以下本轮对话更新记忆。";
            List<Message> messages = new ArrayList<>(recentMessages);
            messages.add(Message.user(prompt));
            Request request = new Request(messages, List.of(),
                    new com.mewcode.llm.System(PromptTemplates.UPDATE_SYSTEM, ""), "");
            BlockingQueue<StreamEvent> stream = client.stream(request);
            StringBuilder reply = new StringBuilder();
            while (true) {
                StreamEvent event = stream.take();
                if (event instanceof StreamEvent.TextDelta text) reply.append(text.text());
                else if (event instanceof StreamEvent.Error error) throw new IOException(error.message(), error.cause());
                else if (event instanceof StreamEvent.StreamEnd) break;
            }
            List<UpdateAction> actions = JSON.readValue(extractJsonArray(reply.toString()), new TypeReference<>() { });
            List<UpdateAction> project = actions.stream().filter(a -> "project".equals(a.level())).toList();
            List<UpdateAction> user = actions.stream().filter(a -> "user".equals(a.level())).toList();
            if (!project.isEmpty()) projectStore.apply(project);
            if (!user.isEmpty()) userStore.apply(user);
        } catch (Exception e) {
            LOG.warning("记忆更新失败: " + e.getMessage());
        } finally { updateLock.unlock(); }
    }

    private static boolean hasMemorySignal(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("记住") || lower.contains("记忆") || lower.contains("别忘")
                || lower.contains("remember") || lower.contains("memo");
    }

    private static String stripSignal(String text) {
        return text.replaceFirst("(?i)^(记住|记忆|别忘|remember|memo)[:：,，\\s]*", "").trim();
    }

    /** Accepts models which wrap an otherwise valid array in a Markdown code fence. */
    private static String extractJsonArray(String reply) {
        int start = reply.indexOf('[');
        int end = reply.lastIndexOf(']');
        return start >= 0 && end >= start ? reply.substring(start, end + 1) : reply;
    }

    private static String abbreviate(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit - 1) + "…";
    }
}
