package com.mewcode.team;
public final class MemberNotFoundException extends TeamException { public MemberNotFoundException(String name) { super("Team 成员不存在: " + name); } }
