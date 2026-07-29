package com.mewcode.team.backend;

import com.mewcode.team.BackendType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Predicate;

/** Immutable startup-time backend detection. */
public final class BackendDetector {
    private BackendDetector() { }
    public static BackendType detect() {
        return detect(System.getenv(), BackendDetector::onPath);
    }
    static BackendType detect(Map<String, String> environment, Predicate<String> commandAvailable) {
        String tmux = environment.get("TMUX");
        if (tmux != null && !tmux.isBlank()) return BackendType.TMUX;
        if ("iTerm.app".equals(environment.get("TERM_PROGRAM")) && commandAvailable.test("it2")) {
            return BackendType.ITERM2;
        }
        return commandAvailable.test("tmux") ? BackendType.TMUX : BackendType.IN_PROCESS;
    }
    static boolean onPath(String command) { String path=System.getenv("PATH"); if(path==null) return false; for(String dir:path.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) { if(Files.isExecutable(Path.of(dir,command))||Files.isExecutable(Path.of(dir,command+".exe"))) return true; } return false; }
}
