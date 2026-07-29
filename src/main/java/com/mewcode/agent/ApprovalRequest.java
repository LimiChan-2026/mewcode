package com.mewcode.agent;

import com.mewcode.permission.Outcome;

import java.util.concurrent.BlockingQueue;

/** A fifth-layer permission decision requested from the terminal UI. */
public record ApprovalRequest(String name, String arguments, String reason, BlockingQueue<Outcome> respond) { }
