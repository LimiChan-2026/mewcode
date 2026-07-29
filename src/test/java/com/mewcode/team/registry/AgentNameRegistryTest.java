package com.mewcode.team.registry;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AgentNameRegistryTest {
    @Test
    void resolvesBothDirectionsAndReplacesOldMappings() {
        AgentNameRegistry registry = new AgentNameRegistry();
        registry.register("alice", "agent-123");
        assertEquals(Optional.of("agent-123"), registry.resolve("alice"));
        assertEquals(Optional.of("alice"), registry.nameOf("agent-123"));

        registry.register("alice", "agent-456");
        assertEquals(Optional.empty(), registry.nameOf("agent-123"));
        assertEquals(Optional.of("alice"), registry.nameOf("agent-456"));
    }
}
