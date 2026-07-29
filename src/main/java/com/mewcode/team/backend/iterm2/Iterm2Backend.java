package com.mewcode.team.backend.iterm2;

import com.mewcode.team.BackendType;
import com.mewcode.team.backend.*;
import com.mewcode.team.backend.tmux.TmuxBackend;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class Iterm2Backend implements Backend {
    @Override public BackendType type(){return BackendType.ITERM2;}
    @Override
    public SpawnResult spawn(SpawnRequest request) throws IOException {
        String member = shellCommand(TmuxBackend.memberCommand(request));
        Process process = new ProcessBuilder(
                "it2", "split", "--new-pane", "--command", member)
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readNBytes(64 * 1024),
                StandardCharsets.UTF_8).trim();
        try {
            int exit = process.waitFor();
            if (exit != 0) throw new IOException("iTerm2 spawn failed (" + exit + "): " + output);
            if (output.isBlank()) throw new IOException("iTerm2 spawn did not return a pane id");
            return new SpawnResult(output.lines().findFirst().orElse(output).trim(),
                    request.agentId());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("iTerm2 spawn interrupted", error);
        }
    }
    @Override public void wake(String pane,String id)throws IOException{
        runControl(List.of("it2","send-text","--pane",requiredPane(pane),""),"wake",false);
    }
    @Override public void kill(String pane,String id)throws IOException{
        if(pane!=null&&!pane.isBlank())runControl(
                List.of("it2","close-pane","--pane",pane),"kill",true);
    }

    static String shellCommand(List<String> arguments) {
        return arguments.stream().map(Iterm2Backend::shellQuote)
                .collect(java.util.stream.Collectors.joining(" "));
    }

    private static String shellQuote(String value) {
        return "'" + (value == null ? "" : value).replace("'", "'\"'\"'") + "'";
    }

    private static String requiredPane(String pane) throws IOException {
        if (pane == null || pane.isBlank()) throw new IOException("iTerm2 pane id is missing");
        return pane;
    }

    private static void runControl(List<String> command, String operation, boolean ignoreMissing)
            throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readNBytes(16 * 1024),
                StandardCharsets.UTF_8).trim();
        try {
            int exit = process.waitFor();
            if (exit != 0 && !ignoreMissing) {
                throw new IOException("iTerm2 " + operation + " failed (" + exit + "): " + output);
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("iTerm2 " + operation + " interrupted", error);
        }
    }
}
