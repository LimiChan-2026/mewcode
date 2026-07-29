package com.mewcode.team.backend;

import com.mewcode.task.Manager;
import com.mewcode.team.BackendType;
import com.mewcode.team.backend.inprocess.InProcessBackend;
import com.mewcode.team.backend.iterm2.Iterm2Backend;
import com.mewcode.team.backend.tmux.TmuxBackend;

public final class BackendFactory { private BackendFactory() { } public static Backend create(BackendType type, Manager tasks) { return switch(type) { case TMUX -> new TmuxBackend(); case ITERM2 -> new Iterm2Backend(); case IN_PROCESS -> new InProcessBackend(tasks); }; } }
