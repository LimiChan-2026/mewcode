package com.mewcode.task;

public final class TaskBusyException extends Exception {
    public TaskBusyException(String name) {
        super("后台 Agent 尚未完成或不可续派: " + name);
    }
}
