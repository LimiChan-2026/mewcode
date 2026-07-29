package com.mewcode.team.backend;

import com.mewcode.team.BackendType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BackendDetectorTest {
    @Test
    void tmuxEnvironmentTakesPriority() {
        assertEquals(BackendType.TMUX,
                BackendDetector.detect(Map.of("TMUX", "/tmp/tmux-1"), ignored -> false));
    }

    @Test
    void itermRequiresItsHelper() {
        assertEquals(BackendType.ITERM2,
                BackendDetector.detect(Map.of("TERM_PROGRAM", "iTerm.app"), "it2"::equals));
        assertEquals(BackendType.IN_PROCESS,
                BackendDetector.detect(Map.of("TERM_PROGRAM", "iTerm.app"), ignored -> false));
    }

    @Test
    void availableTmuxAndFallbackAreSelectedDeterministically() {
        assertEquals(BackendType.TMUX,
                BackendDetector.detect(Map.of(), "tmux"::equals));
        assertEquals(BackendType.IN_PROCESS,
                BackendDetector.detect(Map.of(), ignored -> false));
    }
}
