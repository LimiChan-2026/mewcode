package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.Usage;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Token 估算：锚定最近一次 provider usage + 后续消息的字符增量。 */
public final class Token {

    private Token() {}

    /**
     * 合并 usage 中各字段为单一锚点值。
     * 等价于 inputTokens + outputTokens + cacheRead + cacheWrite。
     */
    public static long usageAnchor(Usage u) {
        return u.inputTokens() + u.outputTokens() + u.cacheWrite() + u.cacheRead();
    }

    /**
     * 估算当前消息列表的 token 数。
     *
     * @param anchor 上一次主对话 Stream 真实 usage 之和（首轮或摘要后为 0）
     * @param allMsgs 当前 conversation 完整消息列表（必须已过 layer1）
     * @param anchorMsgLen anchor 被记录时 conversation 的消息条数
     * @return anchor + ceil(增量字符数 / ESTIMATE_CHARS_PER_TOKEN)
     */
    public static long estimateTokens(long anchor, List<Message> allMsgs, int anchorMsgLen) {
        int safeStart = Math.min(Math.max(anchorMsgLen, 0), allMsgs.size());
        List<Message> tail = allMsgs.subList(safeStart, allMsgs.size());
        int chars = messageChars(tail);
        return anchor + (long) Math.ceil(chars / CompactConstants.ESTIMATE_CHARS_PER_TOKEN);
    }

    /**
     * 计算消息列表的 UTF-8 字节总量。
     * 累加 content + toolCalls.input + toolResults.content。
     */
    static int messageChars(List<Message> msgs) {
        int total = 0;
        for (Message msg : msgs) {
            if (msg.content() != null) {
                total += msg.content().getBytes(StandardCharsets.UTF_8).length;
            }
            for (var call : msg.toolCalls()) {
                if (call.arguments() != null) {
                    total += call.arguments().getBytes(StandardCharsets.UTF_8).length;
                }
            }
            for (var result : msg.toolResults()) {
                if (result.content() != null) {
                    total += result.content().getBytes(StandardCharsets.UTF_8).length;
                }
            }
        }
        return total;
    }
}
