package com.mewcode.command;

import com.mewcode.worktree.ExitReport;
import java.io.IOException;
import java.util.List;

/** UI-neutral facade used by the /worktree command. */
public interface WorktreeAccessor {
    WorktreeSummary create(String name) throws IOException;
    List<WorktreeSummary> list();
    String enter(String name) throws IOException;
    ExitReport exit(boolean remove, boolean discard) throws IOException;
    void remove(String name, boolean discard) throws IOException;
}
