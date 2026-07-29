package com.mewcode.config;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Loads the deliberately small, project-local YAML configuration format. */
public final class ConfigLoader {
    private static final Pattern ENV_REFERENCE =
            Pattern.compile("^\\$\\{([A-Za-z_][A-Za-z0-9_]*)}$");

    private ConfigLoader() {}

    public static AppConfig load(String path) {
        Path configPath = Path.of(path);
        if (!Files.isRegularFile(configPath)) {
            throw new ConfigException("配置文件不存在：" + configPath + "。请从 .mewcode/config.yaml.example 创建它。");
        }
        final Object parsed;
        try (var input = Files.newInputStream(configPath)) {
            parsed = new Yaml().load(input);
        } catch (IOException | YAMLException e) {
            throw new ConfigException("无法读取配置文件 " + configPath + "：" + safeMessage(e), e);
        }
        if (!(parsed instanceof Map<?, ?> root)) {
            throw new ConfigException("配置文件根节点必须是包含 providers 的 YAML 映射。");
        }
        Object rawProviders = root.get("providers");
        if (!(rawProviders instanceof List<?> entries) || entries.isEmpty()) {
            throw new ConfigException("providers 必须是至少包含一个 provider 的列表。");
        }

        List<ProviderConfig> providers = new ArrayList<>();
        for (int index = 0; index < entries.size(); index++) {
            if (!(entries.get(index) instanceof Map<?, ?> values)) {
                throw new ConfigException("providers[" + index + "] 必须是映射。");
            }
            ProviderConfig config = new ProviderConfig();
            config.setName(stringValue(values, "name"));
            config.setProtocol(stringValue(values, "protocol").toLowerCase(Locale.ROOT));
            config.setBaseUrl(optionalStringValue(values, "base_url", "baseUrl"));
            configureCredential(values, config, index);
            config.setModel(stringValue(values, "model"));
            config.setThinking(booleanValue(values.get("thinking")));
            config.setContextWindow(intValue(values, "context_window", "contextWindow"));
            validate(config, index);
            providers.add(config);
        }
        Object backgroundValue = root.containsKey("enableSubAgentBackground")
                ? root.get("enableSubAgentBackground")
                : root.get("enable_sub_agent_background");
        boolean backgroundEnabled = backgroundValue == null || booleanValue(backgroundValue);
        Object rawFeatures = root.get("features");
        Map<?, ?> features = rawFeatures instanceof Map<?, ?> map ? map : Map.of();
        boolean coordinator = booleanValue(features.get("coordinator_mode")) || booleanValue(features.get("coordinatorMode"));
        boolean forkTeammate = booleanValue(features.get("fork_teammate")) || booleanValue(features.get("forkTeammate"));
        return new AppConfig(providers, backgroundEnabled, new AppConfig.FeaturesConfig(coordinator, forkTeammate));
    }

    private static void validate(ProviderConfig config, int index) {
        require(config.getName(), "name", index);
        require(config.getProtocol(), "protocol", index);
        if (!config.hasCredentialReference()) {
            throw new ConfigException("providers[" + index
                    + "] 必须配置 api_key 或 api_key_env。");
        }
        require(config.getModel(), "model", index);
        if (!List.of("anthropic", "openai", "openai-compat").contains(config.getProtocol())) {
            throw new ConfigException("providers[" + index + "].protocol 必须是 anthropic、openai 或 openai-compat。");
        }
    }

    private static void require(String value, String field, int index) {
        if (value == null || value.isBlank()) {
            throw new ConfigException("providers[" + index + "]." + field + " 不能为空。");
        }
    }

    private static String stringValue(Map<?, ?> values, String... names) {
        String value = optionalStringValue(values, names);
        return value == null ? "" : value;
    }

    private static String optionalStringValue(Map<?, ?> values, String... names) {
        for (String name : names) {
            Object value = values.get(name);
            if (value != null) return String.valueOf(value).trim();
        }
        return null;
    }

    private static void configureCredential(
            Map<?, ?> values, ProviderConfig config, int index) {
        String env = optionalStringValue(values, "api_key_env", "apiKeyEnv");
        String configured = optionalStringValue(values, "api_key", "apiKey");
        if (env != null && !env.isBlank()
                && configured != null && !configured.isBlank()) {
            throw new ConfigException("providers[" + index
                    + "] 不能同时配置 api_key 和 api_key_env。");
        }
        if (env != null && !env.isBlank()) {
            if (!env.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new ConfigException("providers[" + index
                        + "].api_key_env 不是合法环境变量名。");
            }
            config.setApiKeyEnv(env);
            return;
        }
        if (configured == null || configured.isBlank()) return;
        Matcher reference = ENV_REFERENCE.matcher(configured);
        if (reference.matches()) {
            config.setApiKeyEnv(reference.group(1));
        } else {
            config.setApiKey(configured);
        }
    }

    private static boolean booleanValue(Object value) {
        return value instanceof Boolean b ? b : value != null && Boolean.parseBoolean(String.valueOf(value));
    }

    private static int intValue(Map<?, ?> values, String... names) {
        for (String name : names) {
            Object value = values.get(name);
            if (value instanceof Number number) return number.intValue();
            if (value instanceof String text && !text.isBlank()) {
                try {
                    return Integer.parseInt(text.trim());
                } catch (NumberFormatException ignored) {
                    // 非法数字按未配置处理，走协议默认值
                }
            }
        }
        return 0;
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
