package com.mewcode.team.backend.tmux;

import com.mewcode.team.backend.SpawnRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TmuxBackendTest {
    private static SpawnRequest request() {
        return new SpawnRequest("demo", "alice", "agent-1",
                "/tmp/work tree", "/tmp/session one", "general-purpose",
                "sonnet", "prompt must stay in mailbox", true,
                null, null, null);
    }

    @Test
    void memberCommandCarriesIdentityButNeverPrompt() {
        List<String> command = TmuxBackend.memberCommand(request());
        assertEquals("mewcode", command.getFirst());
        assertTrue(command.containsAll(List.of(
                "--team-member", "--team", "demo", "--member", "alice",
                "--agent-id", "agent-1", "--session-dir", "/tmp/session one",
                "--worktree", "/tmp/work tree", "--agent-type", "general-purpose",
                "--model", "sonnet", "--plan-mode")));
        assertFalse(command.contains("prompt must stay in mailbox"));
    }

    @Test
    void usesSplitInsideTmuxAndDetachedSessionOutsideTmux() {
        List<String> attached = TmuxBackend.spawnCommand(request(), Map.of("TMUX", "/tmp/tmux"));
        assertEquals(List.of("tmux", "split-window", "-h", "-P", "-F",
                "#{pane_id}", "--"), attached.subList(0, 7));

        List<String> detached = TmuxBackend.spawnCommand(request(), Map.of());
        assertEquals(List.of("tmux", "new-session", "-d", "-P", "-F",
                "#{pane_id}", "--"), detached.subList(0, 7));
    }
}
