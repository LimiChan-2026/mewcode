package com.mewcode.task;

public final class TaskNotFoundException extends Exception {
    public TaskNotFoundException(String name) {
        super("未找到后台 Agent: " + name);
    }
}
