package com.mewcode.security;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretRedactorTest {
    @Test
    void redactsCommonCredentialShapesWithoutChangingOrdinaryText() {
        String key = "sk-" + "exampleSecret123456789";
        String input = "key=" + key
                + "\nAuthorization: Bearer " + "bearerToken123456789"
                + "\napi_key: namedSecret123456789"
                + "\nnormal: hello";

        String redacted = SecretRedactor.redact(input);

        assertFalse(redacted.contains(key));
        assertFalse(redacted.contains("bearerToken123456789"));
        assertFalse(redacted.contains("namedSecret123456789"));
        assertTrue(redacted.contains("normal: hello"));
        assertTrue(redacted.contains(SecretRedactor.REDACTED));
    }

    @Test
    void redactsConversationTextToolArgumentsAndResults() {
        String key = "sk-" + "conversationSecret123456";
        Message source = new Message(
                Message.Role.ASSISTANT, "use " + key,
                List.of(new ToolCall("call", "Bash",
                        "{\"token\":\"" + key + "\"}")),
                List.of(new ToolResponse("call", "Bearer " + key, false)));

        Message redacted = SecretRedactor.redact(source);

        assertFalse(redacted.content().contains(key));
        assertFalse(redacted.toolCalls().getFirst().arguments().contains(key));
        assertFalse(redacted.toolResults().getFirst().content().contains(key));
    }
}
