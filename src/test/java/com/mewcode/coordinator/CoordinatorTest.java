package com.mewcode.coordinator;

import com.mewcode.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoordinatorTest {
    @Test
    void envTruthyAcceptsOnlyExplicitValues() {
        assertTrue(Coordinator.envTruthy("1"));
        assertTrue(Coordinator.envTruthy(" TRUE "));
        assertTrue(Coordinator.envTruthy("yes"));
        assertFalse(Coordinator.envTruthy(null));
        assertFalse(Coordinator.envTruthy("on"));
        assertFalse(Coordinator.envTruthy("false"));
    }

    @Test
    void coordinatorToolSetCannotDirectlyEditFiles() {
        List<String> tools = Coordinator.allowedTools();
        assertTrue(tools.containsAll(List.of("Agent", "TeamCreate", "TeamDelete",
                "TeamTaskCreate", "TeamSendMessage", "ReadFile", "Bash")));
        assertFalse(tools.contains("WriteFile"));
        assertFalse(tools.contains("EditFile"));
        assertFalse(tools.contains("write_file"));
        assertFalse(tools.contains("edit_file"));
    }

    @Test
    void featureFlagAloneIsInsufficient() {
        AppConfig config = new AppConfig(List.of(), true,
                new AppConfig.FeaturesConfig(true, false));
        if (!Coordinator.envTruthy(System.getenv("MEWCODE_COORDINATOR_MODE"))) {
            assertFalse(Coordinator.isEnabled(config));
        }
    }
}
