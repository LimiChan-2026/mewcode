package com.mewcode.config;

import java.util.List;

public final class AppConfig {
    private final List<ProviderConfig> providers;
    private final boolean enableSubAgentBackground;
    private final FeaturesConfig features;

    public AppConfig(List<ProviderConfig> providers) {
        this(providers, true);
    }

    public AppConfig(List<ProviderConfig> providers, boolean enableSubAgentBackground) {
        this(providers, enableSubAgentBackground, new FeaturesConfig(false, false));
    }

    public AppConfig(List<ProviderConfig> providers, boolean enableSubAgentBackground, FeaturesConfig features) {
        this.providers = List.copyOf(providers);
        this.enableSubAgentBackground = enableSubAgentBackground;
        this.features = features == null ? new FeaturesConfig(false, false) : features;
    }

    public List<ProviderConfig> getProviders() {
        return providers;
    }

    public boolean enableSubAgentBackground() {
        return enableSubAgentBackground;
    }

    public FeaturesConfig features() { return features; }

    public record FeaturesConfig(boolean coordinatorMode, boolean forkTeammate) { }
}
