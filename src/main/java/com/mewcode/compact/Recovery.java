package com.mewcode.compact;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/** 恢复段与文件追踪状态。 */
public final class Recovery {

    private Recovery() {}

    /** 记录一次成功的文件读取。 */
    public record FileReadRecord(
            String path,
            String content,
            Instant timestamp
    ) {}

    /**
     * Agent 主循环写、compact 摘要时读的文件追踪状态。
     * files 的键是文件绝对路径，避免相对路径在不同 cwd 下错乱。
     */
    public static final class RecoveryState {
        private final ReentrantLock lock = new ReentrantLock();
        private final Map<String, FileReadRecord> files = new HashMap<>();

        public void recordFile(String path, String content) {
            lock.lock();
            try {
                String absPath = Path.of(path).toAbsolutePath().normalize().toString();
                files.put(absPath, new FileReadRecord(absPath, content, Instant.now()));
            } finally {
                lock.unlock();
            }
        }

        public List<FileReadRecord> snapshot() {
            lock.lock();
            try {
                return files.values().stream()
                        .sorted((a, b) -> b.timestamp().compareTo(a.timestamp()))
                        .toList();
            } finally {
                lock.unlock();
            }
        }

        public void clear() {
            lock.lock();
            try { files.clear(); } finally { lock.unlock(); }
        }
    }

    /** 边界提示消息固定文案。 */
    public static final String BOUNDARY_NOTICE = """
            需要文件原文、错误原文、用户原话时，请使用文件读取工具重新读取对应路径，\
            不要依据摘要内容做猜测。摘要可能遗漏关键细节，所有代码修改必须以实际文件内容为准。""";

    /**
     * 构造摘要后的"恢复三段"内容。
     * 调用方必须先在 runSummary 入口拍一次快照，避免恢复段渲染期间状态漂移。
     */
    public static String buildRecoveryAttachment(
            List<FileReadRecord> snapshot,
            List<com.mewcode.llm.ToolDefinition> toolDefs) {

        StringBuilder sb = new StringBuilder();

        sb.append("## 最近读过的文件\n");
        List<FileReadRecord> limited = snapshot.size() <= CompactConstants.RECOVERY_FILE_LIMIT
                ? snapshot
                : snapshot.subList(0, CompactConstants.RECOVERY_FILE_LIMIT);
        if (limited.isEmpty()) {
            sb.append("(无)\n");
        } else {
            for (FileReadRecord rec : limited) {
                sb.append(renderFileBlock(rec));
            }
        }

        sb.append("\n## 当前可用工具\n");
        sb.append(renderToolsBlock(toolDefs));

        sb.append("\n## 边界提示\n");
        sb.append(BOUNDARY_NOTICE);
        sb.append('\n');

        return sb.toString();
    }

    static String renderFileBlock(FileReadRecord rec) {
        int charLimit = (int) (CompactConstants.RECOVERY_TOKENS_PER_FILE
                * CompactConstants.ESTIMATE_CHARS_PER_TOKEN);
        StringBuilder sb = new StringBuilder();
        sb.append("### ").append(rec.path()).append('\n');
        sb.append("[read at] ").append(rec.timestamp()).append('\n');
        String content = rec.content();
        if (content.length() > charLimit) {
            content = content.substring(0, charLimit) + "\n(content truncated)";
        }
        sb.append(content).append('\n');
        return sb.toString();
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    static String renderToolsBlock(List<com.mewcode.llm.ToolDefinition> defs) {
        StringBuilder sb = new StringBuilder();
        for (com.mewcode.llm.ToolDefinition def : defs) {
            sb.append("- **").append(def.name()).append("**: ").append(def.description()).append('\n');
            try {
                String schemaJson = JSON.writeValueAsString(def.inputSchema());
                sb.append("  输入 schema: ").append(schemaJson).append('\n');
            } catch (Exception ignored) {
                sb.append("  输入 schema: (无法序列化)\n");
            }
        }
        return sb.toString();
    }
}
