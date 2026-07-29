package com.mewcode.conversation;

import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Holds history only for the life of the current process. */
public final class ConversationManager {
    private final List<Message> messages = new ArrayList<>();
    private final Consumer<Message> onAppend;
    private final Consumer<List<Message>> onReplace;

    public ConversationManager() { this(null, null); }

    public ConversationManager(Consumer<Message> onAppend, Consumer<List<Message>> onReplace) {
        this.onAppend = onAppend;
        this.onReplace = onReplace;
    }

    public static ConversationManager fromMessages(List<Message> messages,
                                                   Consumer<Message> onAppend,
                                                   Consumer<List<Message>> onReplace) {
        ConversationManager conversation = new ConversationManager(onAppend, onReplace);
        synchronized (conversation) { conversation.messages.addAll(copy(messages)); }
        return conversation;
    }

    public void addUserMessage(String text) {
        Message message = Message.user(text);
        synchronized (this) { messages.add(message); }
        append(message);
    }

    public void addAssistantMessage(String text) {
        Message message = Message.assistant(text);
        synchronized (this) { messages.add(message); }
        append(message);
    }

    public void addAssistantWithToolCalls(String text, List<ToolCall> calls) {
        Message message = new Message(Message.Role.ASSISTANT, text, calls, List.of());
        synchronized (this) { messages.add(message); }
        append(message);
    }

    public void addToolResults(List<ToolResponse> results) {
        Message message = new Message(Message.Role.TOOL, "", List.of(), results);
        synchronized (this) { messages.add(message); }
        append(message);
    }

    public synchronized List<Message> getMessages() {
        return List.copyOf(messages);
    }

    public synchronized int size() {
        return messages.size();
    }

    public synchronized Optional<Message.Role> lastRole() {
        return messages.isEmpty() ? Optional.empty() : Optional.of(messages.getLast().role());
    }

    /**
     * 整体替换内存中的消息数组。compact 摘要后用这个方法一次性丢弃旧历史。
     * 做深拷贝，不暴露内部引用。
     */
    public void replaceMessages(List<Message> msgs) {
        List<Message> copy = copy(msgs);
        synchronized (this) {
            messages.clear();
            messages.addAll(copy);
        }
        if (onReplace != null) onReplace.accept(List.copyOf(copy));
    }

    private static List<Message> copy(List<Message> msgs) {
        if (msgs == null) return List.of();
        List<Message> copy = new ArrayList<>(msgs.size());
        for (Message msg : msgs) {
            List<ToolCall> callsCopy = msg.toolCalls().isEmpty()
                    ? List.of()
                    : new ArrayList<>(msg.toolCalls());
            List<ToolResponse> resultsCopy = msg.toolResults().isEmpty()
                    ? List.of()
                    : new ArrayList<>(msg.toolResults());
            copy.add(new Message(msg.role(), msg.content(), callsCopy, resultsCopy));
        }
        return copy;
    }

    private void append(Message message) { if (onAppend != null) onAppend.accept(message); }
}
