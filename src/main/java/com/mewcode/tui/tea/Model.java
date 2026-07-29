package com.mewcode.tui.tea;

public interface Model {
    Command init();
    UpdateResult<? extends Model> update(Message message);
    String view();
    default String dumpHistory() { return ""; }
    default boolean shouldQuit() { return false; }
}

