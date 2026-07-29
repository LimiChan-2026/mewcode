package com.mewcode.llm;

import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.Message;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiSystemTest {
    @Test void stablePromptLeadsSystemMessageAndReminderIsTailUserMessage() {
        OpenAiClient client = new OpenAiClient(provider());
        Request request = new Request(List.of(Message.user("hello")), List.of(),
                new System("stable instructions", "Environment:\nDate: 2026-07-26"), "<system-reminder>\nplan\n</system-reminder>");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) client.requestPayload(request).get("messages");
        assertTrue(String.valueOf(messages.getFirst().get("content")).startsWith("stable instructions"));
        assertEquals("user", messages.getLast().get("role"));
        assertTrue(String.valueOf(messages.getLast().get("content")).contains("system-reminder"));
    }

    private static ProviderConfig provider() {
        ProviderConfig config = new ProviderConfig();
        config.setModel("test-model");
        config.setApiKey("test-key");
        config.setBaseUrl("https://example.test/v1");
        return config;
    }
}
