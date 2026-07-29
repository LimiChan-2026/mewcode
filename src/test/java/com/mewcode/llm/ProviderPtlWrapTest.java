package com.mewcode.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** C16：provider 把"上下文过长"错误包装成 PromptTooLongException，其他错误不误包装。 */
class ProviderPtlWrapTest {

    private static boolean wrapped(StreamEvent event) {
        return event instanceof StreamEvent.Error error
                && error.cause() instanceof PromptTooLongException;
    }

    @Test void anthropicWrapsPromptTooLongBodies() {
        String body = "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                + "\"message\":\"prompt is too long: 214315 tokens > 200000 maximum\"}}";
        assertTrue(wrapped(AnthropicClient.errorEvent(400, body)));
    }

    @Test void anthropicLeavesOtherErrorsUnwrapped() {
        assertFalse(wrapped(AnthropicClient.errorEvent(500,
                "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}")));
        assertFalse(wrapped(AnthropicClient.errorEvent(401,
                "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}")));
    }

    @Test void openAiWrapsContextLengthExceededBodies() {
        String body = "{\"error\":{\"message\":\"This model's maximum context length is 128000 tokens.\","
                + "\"type\":\"invalid_request_error\",\"code\":\"context_length_exceeded\"}}";
        assertTrue(wrapped(OpenAiClient.errorEvent(400, body)));
    }

    @Test void openAiLeavesOtherErrorsUnwrapped() {
        assertFalse(wrapped(OpenAiClient.errorEvent(429,
                "{\"error\":{\"message\":\"Rate limit reached\",\"code\":\"rate_limit_exceeded\"}}")));
        assertFalse(wrapped(OpenAiClient.errorEvent(500,
                "{\"error\":{\"message\":\"The server had an error\",\"code\":null}}")));
    }

    @Test void errorEventKeepsHumanReadableMessage() {
        StreamEvent.Error error = (StreamEvent.Error) OpenAiClient.errorEvent(503,
                "{\"error\":{\"message\":\"upstream unavailable\"}}");
        assertTrue(error.message().contains("OpenAI 请求失败"));
        assertTrue(error.message().contains("503"));
    }
}
