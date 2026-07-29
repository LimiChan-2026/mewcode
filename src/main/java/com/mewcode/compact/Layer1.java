package com.mewcode.compact;

import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.ContentReplacementState.Decision;
import com.mewcode.compact.state.ContentReplacementState.DecisionResult;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.Message;
import com.mewcode.security.SecretRedactor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** 第 1 层预防性压缩：单条工具结果落盘 + 聚合落盘 + 决策冻结。 */
final class Layer1 {

    private Layer1() {}

    /**
     * 对消息列表执行第 1 层压缩，返回新的消息列表（纯函数风格，不修改入参）。
     * 仅处理 Role == TOOL 的消息（mewcode 把一轮工具结果挂在 TOOL 消息的 toolResults 列表里）。
     */
    static List<Message> offloadAndSnip(
            List<Message> msgs,
            ContentReplacementState state,
            SessionContext session) {

        List<Message> out = new ArrayList<>(msgs.size());
        for (Message msg : msgs) {
            if (msg.role() != Message.Role.TOOL || msg.toolResults().isEmpty()) {
                out.add(msg);
                continue;
            }
            out.add(processToolMessage(msg, state, session));
        }
        return out;
    }

    private static Message processToolMessage(
            Message msg, ContentReplacementState state, SessionContext session) {

        List<com.mewcode.llm.ToolResponse> originalResults = msg.toolResults();
        List<com.mewcode.llm.ToolResponse> outResults = new ArrayList<>(
                java.util.Collections.nCopies(originalResults.size(), (com.mewcode.llm.ToolResponse) null));

        // 第一步：对已决策过的项直接复用，未决策的进入候选列表
        record Candidate(int index, String id, String content, int bytes) {}
        List<Candidate> candidates = new ArrayList<>();

        for (int i = 0; i < originalResults.size(); i++) {
            var result = originalResults.get(i);
            String id = result.toolCallId();
            String content = result.content();
            // 用 SKIP 回调探测账本：SKIP 不写账本，已决策的项由账本直接返回存量结果，
            // 未决策的项返回原文且账本保持未写入（真正的决策在候选循环里做）。
            String decision = state.decideOnce(id, content,
                    () -> new DecisionResult(Decision.SKIP, null));
            if (!decision.equals(content)) {
                // 已 REPLACED 的项：复用 replacements 中存储的预览体
                outResults.set(i, resultWithContent(result, decision));
            } else if (content != null && !content.isEmpty()) {
                // 未决策或已 KEPT 的项都进入候选：候选循环里的 decideOnce 对已 KEPT
                // 的项直接返回冻结结果（回调不会被调用），对未决策的项做真实评估。
                candidates.add(new Candidate(i, id, content,
                        content.getBytes(StandardCharsets.UTF_8).length));
            } else {
                outResults.set(i, result);
            }
        }

        // 第二步：按字节倒序排序候选列表
        candidates.sort((a, b) -> Integer.compare(b.bytes(), a.bytes()));

        // 计算当前所有未替换 candidate 的聚合字节数（用数组承载，便于 lambda 内修改）
        long[] aggregateBytes = { candidates.stream().mapToLong(c -> c.bytes()).sum() };

        // 第三～四步：单遍扫描，先处理超单条阈值，再按聚合预算继续落盘
        for (Candidate c : candidates) {
            String finalContent = state.decideOnce(c.id(), c.content(), () -> {
                boolean shouldSpill = c.bytes() > CompactConstants.SINGLE_RESULT_LIMIT
                        || aggregateBytes[0] > CompactConstants.MESSAGE_AGGREGATE_LIMIT;

                if (shouldSpill) {
                    try {
                        spillSingle(session, c.id(), c.content());
                    } catch (IOException e) {
                        // 落盘失败降级，本轮不写账本，下轮重试
                        return new DecisionResult(Decision.SKIP, null);
                    }
                    Path spillPath = spillPath(session, c.id());
                    String preview = buildPreview(c.bytes(),
                            headPreview(SecretRedactor.redact(c.content())), spillPath);
                    // 成功落盘：从聚合预算中扣除
                    aggregateBytes[0] -= c.bytes();
                    return new DecisionResult(Decision.REPLACED, preview);
                } else {
                    return new DecisionResult(Decision.KEPT, null);
                }
            });

            // 更新输出列表（outResults 已按原始长度预填充）
            outResults.set(c.index(), resultWithContent(originalResults.get(c.index()), finalContent));
        }

        // 防御性补位：理论上不应存在遗漏，补位时按账本存量结果回填
        for (int i = 0; i < originalResults.size(); i++) {
            if (outResults.get(i) == null) {
                String id = originalResults.get(i).toolCallId();
                String content = originalResults.get(i).content();
                String finalContent = state.decideOnce(id, content,
                        () -> new DecisionResult(Decision.SKIP, null));
                outResults.set(i, resultWithContent(originalResults.get(i), finalContent));
            }
        }

        return new Message(Message.Role.TOOL, "", List.of(), List.copyOf(outResults));
    }

    private static com.mewcode.llm.ToolResponse resultWithContent(
            com.mewcode.llm.ToolResponse original, String newContent) {
        return new com.mewcode.llm.ToolResponse(
                original.toolCallId(), newContent, original.isError());
    }

    /**
     * 把单条工具结果写入 spillDir/SHA-256(toolUseId)。幂等：文件已存在则不重写。
     */
    static void spillSingle(SessionContext session, String toolUseId, String content)
            throws IOException {
        Path spillDir = session.spillDir().toAbsolutePath().normalize();
        Files.createDirectories(spillDir);
        if (Files.isSymbolicLink(spillDir)) {
            throw new IOException("spillDir 不能是符号链接: " + spillDir);
        }
        Path realSpillDir = spillDir.toRealPath(LinkOption.NOFOLLOW_LINKS);
        Path path = realSpillDir.resolve(safeFileName(toolUseId)).normalize();
        if (!path.startsWith(realSpillDir)) {
            throw new IOException("工具结果路径越过 spillDir");
        }
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(path)
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("工具结果目标不是安全的普通文件: " + path);
            }
            return;
        }
        byte[] bytes = SecretRedactor.redact(content).getBytes(StandardCharsets.UTF_8);
        Set<OpenOption> options = Set.of(
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = Files.newByteChannel(path, options)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
        }
    }

    static Path spillPath(SessionContext session, String toolUseId) {
        return session.spillDir().toAbsolutePath().normalize().resolve(safeFileName(toolUseId));
    }

    private static String safeFileName(String toolUseId) {
        String value = toolUseId == null ? "" : toolUseId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest) + ".txt";
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    /**
     * 取内容头部预览：先按行截到 PREVIEW_HEAD_LINES 行，再按字节截到 PREVIEW_HEAD_BYTES。
     */
    static String headPreview(String content) {
        String[] allLines = content.split("\n", CompactConstants.PREVIEW_HEAD_LINES + 1);
        String head;
        if (allLines.length > CompactConstants.PREVIEW_HEAD_LINES) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < CompactConstants.PREVIEW_HEAD_LINES; i++) {
                if (i > 0) sb.append('\n');
                sb.append(allLines[i]);
            }
            head = sb.toString();
        } else {
            head = content;
        }
        byte[] bytes = head.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > CompactConstants.PREVIEW_HEAD_BYTES) {
            head = new String(bytes, 0, CompactConstants.PREVIEW_HEAD_BYTES, StandardCharsets.UTF_8);
        }
        return head;
    }

    /**
     * 构造替换体字符串，包含四项信息：原始字节数、头部预览、落盘路径、重读提示。
     */
    static String buildPreview(int originalBytes, String head, Path spillPath) {
        return "[content offloaded] original size: " + originalBytes + " bytes\n"
                + "[saved to] " + spillPath + "\n"
                + "[head preview]\n"
                + head + "\n"
                + "完整内容已保存到上述路径，如需查看请用文件读取工具读取该路径，不要凭头部预览猜测全文";
    }
}
