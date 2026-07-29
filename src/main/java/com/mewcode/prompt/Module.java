package com.mewcode.prompt;

/** A named, ordered unit of the stable system prompt. */
public record Module(String name, int priority, String content) { }
