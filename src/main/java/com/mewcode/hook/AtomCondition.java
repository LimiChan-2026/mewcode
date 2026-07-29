package com.mewcode.hook;

import com.mewcode.permission.Matcher;

public record AtomCondition(String field, Matcher matcher) { }
