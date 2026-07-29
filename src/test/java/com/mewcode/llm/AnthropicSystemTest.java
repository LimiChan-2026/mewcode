package com.mewcode.llm;

import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.Message;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnthropicSystemTest {
    @Test void stableBlockHasCacheControlWhileEnvironmentBlockDoesNot() {
        AnthropicClient client = new AnthropicClient(provider());
        Request request = new Request(List.of(Message.user("hello")), List.of(),
                new System("stable instructions", "Environment:\nPlatform: Windows"), "");
        Map<String, Object> payload = client.requestPayload(request);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) payload.get("system");
        assertEquals(2, blocks.size());
        assertEquals("stable instructions", blocks.get(0).get("text"));
        assertTrue(blocks.get(0).containsKey("cache_control"));
        assertFalse(blocks.get(1).containsKey("cache_control"));
    }

    @Test void reminderIsMergedIntoLastUserMessageRatherThanPersistedAsAnotherTurn() {
        AnthropicClient client = new AnthropicClient(provider());
        Request request = new Request(List.of(Message.user("hello")), List.of(),
                new System("stable", "environment"), "<system-reminder>\nplan\n</system-reminder>");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) client.requestPayload(request).get("messages");
        assertEquals(1, messages.size());
        assertEquals("user", messages.getFirst().get("role"));
        assertTrue(messages.getFirst().get("content") instanceof List<?>);
    }

    private static ProviderConfig provider() {
        ProviderConfig config = new ProviderConfig();
        config.setModel("test-model");
        config.setApiKey("test-key");
        config.setBaseUrl("https://example.test/v1");
        return config;
    }
}
