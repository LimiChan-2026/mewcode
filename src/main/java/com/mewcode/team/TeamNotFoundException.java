package com.mewcode.team;
public final class TeamNotFoundException extends TeamException { public TeamNotFoundException(String name) { super("Team 不存在: " + name); } }
