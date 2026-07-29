package com.mewcode.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigLoaderTest {
    @TempDir Path temp;

    @Test void loadsOpenAiCompatibleProvider() throws Exception {
        Path file = temp.resolve("config.yaml");
        Files.writeString(file, "providers:\n  - name: Local\n    protocol: openai\n    base_url: https://example.test/v1\n    api_key_env: TEST_API_KEY\n    model: demo\n");
        var config = ConfigLoader.load(file.toString());
        assertEquals(1, config.getProviders().size());
        assertEquals("https://example.test/v1", config.getProviders().getFirst().getBaseUrl());
    }

    @Test void rejectsMissingApiKey() throws Exception {
        Path file = temp.resolve("config.yaml");
        Files.writeString(file, "providers:\n  - name: Local\n    protocol: openai\n    model: demo\n");
        assertThrows(ConfigException.class, () -> ConfigLoader.load(file.toString()));
    }

    @Test void acceptsLiteralApiKeyAndLegacyEnvironmentPlaceholder() throws Exception {
        Path literal = temp.resolve("literal.yaml");
        String key = "test-literal-config-key";
        Files.writeString(literal, "providers:\n  - name: Local\n    protocol: openai\n"
                + "    api_key: " + key + "\n    model: demo\n");
        assertEquals(key, ConfigLoader.load(literal.toString())
                .getProviders().getFirst().getApiKey());

        Path placeholder = temp.resolve("placeholder.yaml");
        Files.writeString(placeholder, "providers:\n  - name: Local\n    protocol: openai\n"
                + "    api_key: ${TEST_API_KEY}\n    model: demo\n");
        assertEquals("TEST_API_KEY", ConfigLoader.load(placeholder.toString())
                .getProviders().getFirst().getApiKeyEnv());
    }

    @Test void rejectsAmbiguousLiteralAndEnvironmentCredentials() throws Exception {
        Path file = temp.resolve("ambiguous.yaml");
        Files.writeString(file, """
                providers:
                  - name: Local
                    protocol: openai
                    api_key: test-local-key
                    api_key_env: TEST_API_KEY
                    model: demo
                """);
        assertThrows(ConfigException.class, () -> ConfigLoader.load(file.toString()));
    }

    @Test void rejectsInvalidProtocol() throws Exception {
        Path file = temp.resolve("config.yaml");
        Files.writeString(file, "providers:\n  - name: Local\n    protocol: invalid\n    api_key_env: TEST_API_KEY\n    model: demo\n");
        assertThrows(ConfigException.class, () -> ConfigLoader.load(file.toString()));
    }

    @Test void bindsContextWindowFromYaml() throws Exception {
        Path file = temp.resolve("config.yaml");
        Files.writeString(file, "providers:\n  - name: Local\n    protocol: openai\n    api_key_env: TEST_API_KEY\n    model: demo\n    context_window: 80000\n");
        var config = ConfigLoader.load(file.toString());
        assertEquals(80000, config.getProviders().getFirst().getContextWindow());
        assertEquals(80000, config.getProviders().getFirst().effectiveContextWindow());
    }

    @Test void effectiveContextWindowFallsBackToProtocolDefaults() {
        assertEquals(200000, provider("anthropic", 0).effectiveContextWindow());
        assertEquals(128000, provider("openai", 0).effectiveContextWindow());
        assertEquals(128000, provider("openai-compat", 0).effectiveContextWindow());
        assertEquals(80000, provider("anthropic", 80000).effectiveContextWindow());
        assertEquals(200000, provider("unknown-protocol", 0).effectiveContextWindow());
    }

    @Test void exampleConfigFileParsesWithContextWindow() throws Exception {
        Path example = Path.of(".mewcode", "config.yaml.example");
        var config = ConfigLoader.load(example.toString());
        assertEquals(1, config.getProviders().size());
        assertEquals(128000, config.getProviders().getFirst().getContextWindow());
    }

    @Test void subAgentBackgroundDefaultsOnAndCanBeDisabled() throws Exception {
        Path enabled = temp.resolve("enabled.yaml");
        Files.writeString(enabled, "providers:\n  - name: Local\n    protocol: openai\n    api_key_env: TEST_API_KEY\n    model: demo\n");
        assertTrue(ConfigLoader.load(enabled.toString()).enableSubAgentBackground());

        Path disabled = temp.resolve("disabled.yaml");
        Files.writeString(disabled, "enableSubAgentBackground: false\nproviders:\n  - name: Local\n    protocol: openai\n    api_key_env: TEST_API_KEY\n    model: demo\n");
        assertFalse(ConfigLoader.load(disabled.toString()).enableSubAgentBackground());
    }

    private static ProviderConfig provider(String protocol, int contextWindow) {
        ProviderConfig config = new ProviderConfig();
        config.setProtocol(protocol);
        config.setContextWindow(contextWindow);
        return config;
    }
}
