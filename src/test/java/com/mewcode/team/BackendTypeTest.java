package com.mewcode.team;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BackendTypeTest {
    @Test
    void exposesAllSupportedBackendKinds() {
        assertEquals(Set.of(BackendType.TMUX, BackendType.ITERM2, BackendType.IN_PROCESS),
                Set.of(BackendType.values()));
    }
}
