package com.mewcode.agent;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pure helpers for cloning a parent conversation into a constrained Fork context. */
public final class Fork {
    public static final String FORK_BOILERPLATE_TAG = "<fork_boilerplate>";
    public static final String FORK_BOILERPLATE = """
            <fork_boilerplate>
            你是一个 Fork 出来的工作进程。你不是主 Agent。
            规则（不可协商）：
            1. 不能再 Fork；调用 Agent 工具会被拦截。
            2. 不要对话、提问或请求确认。
            3. 直接使用工具完成分配的任务。
            4. 严格限制在被分配的任务范围内。
            5. 最终报告以 "Scope:" 开头，控制在 500 字以内。
            </fork_boilerplate>

            """;

    private Fork() { }

    public static List<Message> buildForkedMessages(List<Message> parentMessages, String task) {
        List<Message> cloned = deepCopy(parentMessages);
        if (!cloned.isEmpty()) {
            int assistantIndex = lastAssistantIndex(cloned);
            if (assistantIndex >= 0) {
                Message assistant = cloned.get(assistantIndex);
                Set<String> consumed = consumedToolCallIds(cloned, assistantIndex + 1);
                List<ToolResponse> placeholders = assistant.toolCalls().stream()
                        .filter(call -> !consumed.contains(call.id()))
                        .map(call -> new ToolResponse(call.id(), "[forked, skipped]", true))
                        .toList();
                if (!placeholders.isEmpty()) {
                    cloned.add(new Message(Message.Role.TOOL, "", List.of(), placeholders));
                }
            }
        }
        cloned.add(Message.user(FORK_BOILERPLATE + (task == null ? "" : task)));
        return List.copyOf(cloned);
    }

    public static boolean isForkContext(List<Message> messages) {
        if (messages == null) return false;
        return messages.stream().anyMatch(message -> message.content().contains(FORK_BOILERPLATE_TAG)
                || message.toolResults().stream()
                .map(ToolResponse::content)
                .anyMatch(content -> content.contains(FORK_BOILERPLATE_TAG)));
    }

    private static List<Message> deepCopy(List<Message> messages) {
        if (messages == null) return new ArrayList<>();
        List<Message> copy = new ArrayList<>(messages.size() + 2);
        for (Message message : messages) {
            List<ToolCall> calls = message.toolCalls().isEmpty()
                    ? List.of() : new ArrayList<>(message.toolCalls());
            List<ToolResponse> results = message.toolResults().isEmpty()
                    ? List.of() : new ArrayList<>(message.toolResults());
            copy.add(new Message(message.role(), message.content(), calls, results));
        }
        return copy;
    }

    private static int lastAssistantIndex(List<Message> messages) {
        for (int index = messages.size() - 1; index >= 0; index--) {
            if (messages.get(index).role() == Message.Role.ASSISTANT) return index;
        }
        return -1;
    }

    private static Set<String> consumedToolCallIds(List<Message> messages, int start) {
        Set<String> ids = new HashSet<>();
        for (int index = start; index < messages.size(); index++) {
            for (ToolResponse response : messages.get(index).toolResults()) ids.add(response.toolCallId());
        }
        return ids;
    }
}
