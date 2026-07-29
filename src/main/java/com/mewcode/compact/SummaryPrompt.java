package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;

import java.util.List;

/** 摘要 Prompt 模板与解析。 */
final class SummaryPrompt {

    private SummaryPrompt() {}

    private static final String SUMMARY_INSTRUCTION = """
            You are summarizing a coding agent conversation. Output in two phases.

            <analysis>
            在这里写分析草稿，分析当前对话的关键事实：哪些文件被读/写/编辑过、
            错误和修复过程、用户意图、中断处。这一部分会被丢弃，不会保留。
            </analysis>

            <summary>
            ## 1 主要请求和意图
            ## 2 关键技术概念
            ## 3 文件和代码段
            ## 4 错误和修复
            ## 5 问题解决过程
            ## 6 所有用户消息原文
            ## 7 待办任务
            ## 8 当前工作
            ## 9 可能的下一步
            </summary>

            第 8 段"当前工作"要写得最详细：当前正在做什么、卡在哪一步、上次模型输出/工具调用
            是什么、期待的下一个动作。第 6 段"所有用户消息原文"请按时间顺序逐条完整保留。

            不要调用任何工具，输出纯文本。""";

    /**
     * 构造摘要请求消息列表。返回长度为 1 的列表：一条 user 消息。
     */
    static List<Message> buildSummaryPrompt(List<Message> msgs) {
        String body = SUMMARY_INSTRUCTION + "\n\n[conversation]\n" + serializeConversation(msgs);
        return List.of(new Message(Message.Role.USER, body, List.of(), List.of()));
    }

    /**
     * 把对话扁平化成可读文本。
     */
    static String serializeConversation(List<Message> msgs) {
        StringBuilder sb = new StringBuilder();
        for (Message msg : msgs) {
            switch (msg.role()) {
                case USER -> sb.append("user: ").append(msg.content()).append('\n');
                case ASSISTANT -> {
                    if (!msg.content().isEmpty()) {
                        sb.append("assistant: ").append(msg.content()).append('\n');
                    }
                    for (ToolCall call : msg.toolCalls()) {
                        sb.append("[call ").append(call.name())
                                .append(" id=").append(call.id())
                                .append(" args=").append(call.arguments())
                                .append("]\n");
                    }
                }
                case TOOL -> {
                    for (var result : msg.toolResults()) {
                        sb.append("[result id=").append(result.toolCallId())
                                .append(" isError=").append(result.isError())
                                .append("] ");
                        String content = result.content();
                        if (content != null && content.length() > 2000) {
                            content = content.substring(0, 2000) + "...(truncated)";
                        }
                        sb.append(content).append('\n');
                    }
                }
            }
        }
        return sb.toString();
    }

    /**
     * 从模型返回的整段文本中提取 <summary>...</summary> 之间的正文。
     * 找不到时返回原文。
     */
    static String extractSummary(String raw) {
        if (raw == null || raw.isBlank()) return "";
        int start = raw.lastIndexOf("<summary>");
        int end = raw.lastIndexOf("</summary>");
        if (start == -1 || end == -1 || end <= start) return raw;
        return raw.substring(start + "<summary>".length(), end).strip();
    }
}
