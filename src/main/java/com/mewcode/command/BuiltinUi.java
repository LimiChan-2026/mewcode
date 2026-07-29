package com.mewcode.command;

import com.mewcode.permission.Mode;

final class BuiltinUi {
    private BuiltinUi() { }
    static Command.Handler exit() { return ui -> ui.quit(); }
    static Command.Handler plan() {
        return ui -> { ui.setMode(Mode.PLAN); ui.println("已切换到 PLAN 模式"); };
    }
    static Command.Handler compact() { return Ui::forceCompact; }
    static Command.Handler resume() { return Ui::openResumeMenu; }
    static Command.Handler clear() { return ui -> { ui.clearActiveSkills(); ui.clearAndNewSession(); }; }
}
