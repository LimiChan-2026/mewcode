package com.mewcode.conversation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationTest {
    @Test void reportsLastRole() {
        ConversationManager conversation = new ConversationManager();
        assertTrue(conversation.lastRole().isEmpty());
        conversation.addUserMessage("hello");
        assertEquals(Message.Role.USER, conversation.lastRole().orElseThrow());
        conversation.addAssistantMessage("hi");
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test void preservesOrderedConversationHistory() {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("remember blue");
        conversation.addAssistantMessage("I will remember blue.");
        assertEquals(2, conversation.getMessages().size());
        assertEquals(Message.Role.USER, conversation.getMessages().getFirst().role());
        assertEquals("I will remember blue.", conversation.getMessages().get(1).content());
    }

    @Test void replaceMessagesDeepCopiesInput() {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("old history");
        java.util.List<Message> replacement = new java.util.ArrayList<>();
        replacement.add(Message.user("summary"));
        replacement.add(Message.assistant("bridge"));
        conversation.replaceMessages(replacement);

        replacement.clear();
        assertEquals(2, conversation.getMessages().size(), "外部修改入参列表不应影响内部状态");
        assertEquals("summary", conversation.getMessages().getFirst().content());
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test void replaceMessagesWithNullClearsHistoryWithoutThrowing() {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("something");
        conversation.replaceMessages(null);
        assertEquals(0, conversation.getMessages().size());
        assertTrue(conversation.lastRole().isEmpty());
    }

    @Test void callbacksReceiveAppendsAndReplacements() {
        java.util.List<Message> appended = new java.util.ArrayList<>();
        java.util.List<java.util.List<Message>> replaced = new java.util.ArrayList<>();
        ConversationManager conversation = new ConversationManager(appended::add, replaced::add);
        conversation.addUserMessage("hello");
        conversation.replaceMessages(java.util.List.of(Message.assistant("summary")));
        assertEquals("hello", appended.getFirst().content());
        assertEquals("summary", replaced.getFirst().getFirst().content());
    }
}
