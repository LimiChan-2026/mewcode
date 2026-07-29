package com.mewcode.tui.tea;

import java.time.Duration;

/** Small command vocabulary for model side-effects. */
public sealed interface Command permits Command.None, Command.PrintLine, Command.Tick, Command.Quit {
    record None() implements Command { }
    record PrintLine(String text) implements Command { }
    record Tick(Duration after) implements Command { }
    record Quit() implements Command { }

    static Command none() { return new None(); }
    static Command println(String text) { return new PrintLine(text); }
    static Command tick(Duration after) { return new Tick(after); }
    static Command quit() { return new Quit(); }
}

