package com.mewcode.compact;

import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.PromptTooLongException;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolDefinition;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** 第 2 层 LLM 摘要、PTL 重试、熔断、近期原文边界推算。 */
final class Layer2 {

    private Layer2() {}

    record CompactResult(List<Message> newMsgs, long beforeTok, long afterTok) {}

    /**
     * 自动摘要：在熔断器未触发时执行。整轮失败累加失败计数，成功清零。
     */
    static CompactResult autoCompact(
            ConversationManager conv,
            LlmClient client,
            List<ToolDefinition> toolDefs,
            int contextWindow,
            Recovery.RecoveryState recovery,
            AutoCompactTrackingState autoTracking,
            long estimatedToken) throws CompactException {

        try {
            CompactResult result = runSummary(conv, client, toolDefs, contextWindow, recovery,
                    List.copyOf(conv.getMessages()), estimatedToken);
            autoTracking.recordSuccess();
            return result;
        } catch (CompactException e) {
            autoTracking.recordFailure();
            throw e;
        }
    }

    /**
     * 手动 / 紧急压缩：跳过熔断器，失败不计入熔断。
     */
    static CompactResult forceCompact(
            ConversationManager conv,
            LlmClient client,
            List<ToolDefinition> toolDefs,
            int contextWindow,
            Recovery.RecoveryState recovery,
            long estimatedToken) throws CompactException {

        return runSummary(conv, client, toolDefs, contextWindow, recovery,
                List.copyOf(conv.getMessages()), estimatedToken);
    }

    /**
     * 核心摘要流程：构造 prompt → 发请求 → 解析 summary → 拼接恢复段 → 追加近期原文。
     */
    private static CompactResult runSummary(
            ConversationManager conv,
            LlmClient client,
            List<ToolDefinition> toolDefs,
            int contextWindow,
            Recovery.RecoveryState recovery,
            List<Message> oldMsgs,
            long estimatedToken) throws CompactException {

        // 入口拍快照
        List<Recovery.FileReadRecord> recoverySnapshot = recovery.snapshot();

        String summaryText;
        try {
            summaryText = summarizeOnce(client, oldMsgs, contextWindow);
        } catch (PromptTooLongException e) {
            try {
                summaryText = ptlRetry(client, oldMsgs, contextWindow, e);
            } catch (IOException e2) {
                throw new CompactException("PTL 重试摘要请求失败: " + e2.getMessage(), e2);
            }
        } catch (IOException e) {
            throw new CompactException("摘要请求失败: " + e.getMessage(), e);
        }

        String recoveryText = Recovery.buildRecoveryAttachment(recoverySnapshot, toolDefs);

        String combined = "## 历史会话摘要\n" + summaryText + "\n\n" + recoveryText;
        Message summaryAndRecovery = new Message(Message.Role.USER, combined, List.of(), List.of());

        List<Message> recentTail = pickRecentTail(oldMsgs);
        List<Message> newMsgs = joinAfterSummary(summaryAndRecovery, recentTail);

        long afterTok = Token.estimateTokens(0, newMsgs, 0);
        return new CompactResult(newMsgs, estimatedToken, afterTok);
    }

    /**
     * 发起一次摘要请求。不传工具定义，不更新 usageAnchor。
     * 发送前先预检：摘要 prompt 自身估算 token 超过
     * contextWindow - SUMMARY_RESERVE - MANUAL_SAFETY_MARGIN 时不白白撞墙，
     * 直接按 PTL 处理（调用方进入丢消息组重试）。
     */
    static String summarizeOnce(LlmClient client, List<Message> msgs, int contextWindow)
            throws PromptTooLongException, IOException {

        List<Message> prompt = SummaryPrompt.buildSummaryPrompt(msgs);
        if (contextWindow > CompactConstants.SUMMARY_RESERVE + CompactConstants.MANUAL_SAFETY_MARGIN) {
            long promptEst = Token.estimateTokens(0, prompt, 0);
            long precheck = contextWindow - CompactConstants.SUMMARY_RESERVE
                    - CompactConstants.MANUAL_SAFETY_MARGIN;
            if (promptEst > precheck) {
                throw new PromptTooLongException(
                        "摘要请求自身估算 " + promptEst + " token，超过预检阈值 " + precheck);
            }
        }
        Request req = new Request(prompt, List.of(), null, "");

        CompletableFuture<String> future = new CompletableFuture<>();
        BlockingQueue<StreamEvent> stream = client.stream(req);

        StringBuilder text = new StringBuilder();

        Thread.ofVirtual().name("mewcode-summarize").start(() -> {
            try {
                while (true) {
                    StreamEvent event = stream.poll(500, TimeUnit.MILLISECONDS);
                    if (event == null) {
                        if (future.isDone()) break;
                        continue;
                    }
                    if (event instanceof StreamEvent.TextDelta delta) {
                        text.append(delta.text());
                    } else if (event instanceof StreamEvent.StreamEnd) {
                        future.complete(text.toString());
                        break;
                    } else if (event instanceof StreamEvent.Error error) {
                        if (error.cause() instanceof PromptTooLongException ptl) {
                            future.completeExceptionally(ptl);
                        } else {
                            future.completeExceptionally(new IOException(error.message()));
                        }
                        break;
                    }
                }
            } catch (InterruptedException e) {
                future.completeExceptionally(e);
                Thread.currentThread().interrupt();
            }
        });

        try {
            String raw = future.get();
            return SummaryPrompt.extractSummary(raw);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof PromptTooLongException p) throw p;
            if (cause instanceof IOException io) throw io;
            throw new IOException(cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("摘要请求被中断", e);
        }
    }

    /**
     * 摘要请求自身 PTL 时按消息组丢弃重试。
     */
    static String ptlRetry(LlmClient client, List<Message> msgs, int contextWindow, Throwable firstErr)
            throws CompactException, IOException {

        List<List<Message>> groups = groupByUserTurn(msgs);
        if (groups.isEmpty()) {
            throw new CompactException("ptl retry exhausted: no messages to drop", firstErr);
        }

        List<List<Message>> remaining = new ArrayList<>(groups);
        Throwable lastErr = firstErr;
        int totalAttempts = 1; // 初始请求已算一次

        while (!remaining.isEmpty()) {
            // 前 PTL_RETRY_LIMIT 次重试：每次丢最旧的 1 组
            if (totalAttempts <= CompactConstants.PTL_RETRY_LIMIT) {
                remaining.remove(0);
            } else {
                // 之后按比例丢
                int drop = Math.max(1, (int) Math.ceil(
                        remaining.size() * CompactConstants.PTL_DROP_PERCENTAGE));
                if (drop >= remaining.size()) {
                    remaining.clear();
                } else {
                    remaining.subList(0, drop).clear();
                }
            }
            totalAttempts++;

            if (remaining.isEmpty()) break;

            List<Message> flattened = remaining.stream()
                    .flatMap(List::stream).toList();

            try {
                return summarizeOnce(client, flattened, contextWindow);
            } catch (PromptTooLongException e) {
                lastErr = e;
                // 继续循环丢 message group
            } catch (IOException e) {
                throw e; // 非 PTL 错误直接上抛
            }
        }

        throw new CompactException("ptl retry exhausted: all message groups dropped", lastErr);
    }

    /**
     * 从尾部累加消息，满足 token 下界和条数下界（择宽：两个都满足才停手）。
     * 再做 tool_use/tool_result 配对修正。
     */
    static List<Message> pickRecentTail(List<Message> msgs) {
        if (msgs.isEmpty()) return List.of();

        long accumulatedChars = 0;
        int accumulatedCount = 0;
        int startIdx = msgs.size();
        // token 下界换算成字符下界（估算比 3.5 字符/token），避免把字节数直接当 token 比较
        long charsFloor = (long) Math.ceil(
                CompactConstants.RECENT_KEEP_TOKENS * CompactConstants.ESTIMATE_CHARS_PER_TOKEN);

        for (int i = msgs.size() - 1; i >= 0; i--) {
            accumulatedChars += Token.messageChars(List.of(msgs.get(i)));
            accumulatedCount++;
            startIdx = i;

            if (accumulatedChars >= charsFloor
                    && accumulatedCount >= CompactConstants.RECENT_KEEP_MESSAGES) {
                break;
            }
        }

        // 配对修正：若截断点落在 TOOL 消息（落单的 tool_result），向前推到 assistant tool_use
        while (startIdx < msgs.size() && msgs.get(startIdx).role() == Message.Role.TOOL) {
            // 找到前面带 toolCalls 的 assistant
            boolean found = false;
            for (int j = startIdx - 1; j >= 0; j--) {
                if (msgs.get(j).role() == Message.Role.ASSISTANT
                        && !msgs.get(j).toolCalls().isEmpty()) {
                    startIdx = j;
                    found = true;
                    break;
                }
            }
            if (!found) break;
        }

        return List.copyOf(msgs.subList(startIdx, msgs.size()));
    }

    /**
     * 拼接摘要消息与近期原文，防止 user/user 连续违反协议。
     */
    static List<Message> joinAfterSummary(Message summaryAndRecovery, List<Message> recent) {
        List<Message> result = new ArrayList<>();
        result.add(summaryAndRecovery);

        // 先防御性跳过打头的 TOOL（配对修正未完全处理的落单 tool_result），
        // 再基于跳过后的真实首条判断 user/user 邻接。
        int startFrom = 0;
        while (startFrom < recent.size() && recent.get(startFrom).role() == Message.Role.TOOL) {
            startFrom++;
        }
        if (startFrom >= recent.size()) return result;

        // 摘要+恢复消息固定为 USER role；若近期原文首条也是 USER，插入 assistant 衔接占位
        if (recent.get(startFrom).role() == Message.Role.USER) {
            result.add(new Message(Message.Role.ASSISTANT,
                    "(已加载上下文摘要与恢复信息。请继续。)", List.of(), List.of()));
        }

        for (int i = startFrom; i < recent.size(); i++) {
            result.add(recent.get(i));
        }

        return result;
    }

    /**
     * 按"用户提交 → 一组 assistant/tool 往返"分组，供 ptlRetry 使用。
     */
    static List<List<Message>> groupByUserTurn(List<Message> msgs) {
        List<List<Message>> groups = new ArrayList<>();
        List<Message> current = null;

        for (Message msg : msgs) {
            if (msg.role() == Message.Role.USER) {
                current = new ArrayList<>();
                groups.add(current);
            }
            if (current == null) {
                current = new ArrayList<>();
                groups.add(current);
            }
            current.add(msg);
        }

        return groups;
    }
}
