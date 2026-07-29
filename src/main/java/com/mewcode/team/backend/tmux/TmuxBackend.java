package com.mewcode.team.backend.tmux;

import com.mewcode.team.BackendType;
import com.mewcode.team.backend.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class TmuxBackend implements Backend {
    @Override public BackendType type() { return BackendType.TMUX; }
    @Override
    public SpawnResult spawn(SpawnRequest request) throws IOException {
        List<String> command = spawnCommand(request, System.getenv());
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readNBytes(64 * 1024);
        try {
            int exit = process.waitFor();
            String text = new String(output, StandardCharsets.UTF_8).trim();
            if (exit != 0) throw new IOException("tmux spawn failed (" + exit + "): " + text);
            if (text.isBlank()) throw new IOException("tmux spawn did not return a pane id");
            return new SpawnResult(text.lines().findFirst().orElse(text).trim(), request.agentId());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("tmux spawn interrupted", error);
        }
    }

    static List<String> spawnCommand(SpawnRequest request, Map<String, String> environment) {
        boolean attached = environment != null
                && environment.get("TMUX") != null && !environment.get("TMUX").isBlank();
        List<String> command = new ArrayList<>(attached
                ? List.of("tmux", "split-window", "-h", "-P", "-F", "#{pane_id}", "--")
                : List.of("tmux", "new-session", "-d", "-P", "-F", "#{pane_id}", "--"));
        command.addAll(memberCommand(request));
        return List.copyOf(command);
    }

    public static List<String> memberCommand(SpawnRequest r) { List<String> command=new ArrayList<>(List.of("mewcode","--team-member","--team",r.teamName(),"--member",r.memberName(),"--agent-id",r.agentId(),"--session-dir",r.sessionDir(),"--worktree",r.worktreePath())); if(!r.agentType().isBlank()){command.add("--agent-type");command.add(r.agentType());} if(!r.model().isBlank()){command.add("--model");command.add(r.model());} if(r.planModeRequired())command.add("--plan-mode"); return command; }
    @Override public void wake(String pane, String id) throws IOException {
        if (pane == null || pane.isBlank()) throw new IOException("tmux pane id is missing");
        runControl(List.of("tmux", "send-keys", "-t", pane, "", "Enter"), "wake");
    }
    @Override public void kill(String pane, String id) throws IOException {
        if (pane != null && !pane.isBlank()) {
            runControl(List.of("tmux", "kill-pane", "-t", pane), "kill");
        }
    }

    private static void runControl(List<String> command, String operation) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readNBytes(16 * 1024);
        try {
            int exit = process.waitFor();
            if (exit != 0 && !"kill".equals(operation)) {
                throw new IOException("tmux " + operation + " failed (" + exit + "): "
                        + new String(output, StandardCharsets.UTF_8).trim());
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("tmux " + operation + " interrupted", error);
        }
    }
}
