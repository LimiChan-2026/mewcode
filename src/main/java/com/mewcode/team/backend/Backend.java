package com.mewcode.team.backend;

import com.mewcode.team.BackendType;
import java.io.IOException;

public interface Backend {
    BackendType type();
    SpawnResult spawn(SpawnRequest request) throws IOException;
    void wake(String paneId, String agentId) throws IOException;
    void kill(String paneId, String agentId) throws IOException;
}
