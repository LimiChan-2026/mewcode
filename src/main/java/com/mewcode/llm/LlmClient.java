package com.mewcode.llm;

import com.mewcode.config.ProviderConfig;

import java.util.concurrent.BlockingQueue;

public interface LlmClient {
    BlockingQueue<StreamEvent> stream(Request request);

    String model();

    default void cancel() { }

    /** Cancels only the request represented by {@code stream}; other concurrent requests survive. */
    default void cancel(BlockingQueue<StreamEvent> stream) {
        cancel();
    }

    static LlmClient create(ProviderConfig config) {
        if (config.getApiKey().isBlank()) {
            throw new IllegalArgumentException(
                    "环境变量 " + config.getApiKeyEnv() + " 未设置或为空");
        }
        return switch (config.getProtocol()) {
            case "anthropic" -> new AnthropicClient(config);
            case "openai", "openai-compat" -> new OpenAiClient(config);
            default -> throw new IllegalArgumentException("Unsupported protocol: " + config.getProtocol());
        };
    }

    /** Retained as a source-compatible factory overload for integrations built before ch05. */
    static LlmClient create(ProviderConfig config, String systemPrompt) {
        return create(config);
    }
}
