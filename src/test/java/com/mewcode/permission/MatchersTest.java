package com.mewcode.permission;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchersTest {
    @Test void supportsExactRegexAndNestedNot() throws Exception {
        assertTrue(Matchers.compile("=git status", true).match("git status"));
        assertFalse(Matchers.compile("=git status", true).match("git status -s"));
        assertTrue(Matchers.compile("~^npm (install|test)$", true).match("npm install"));
        assertFalse(Matchers.compile("!~^rm", true).match("rm -rf ."));
        assertTrue(Matchers.compile("!~^rm", true).match("ls -lh"));
        assertThrows(MatcherCompileException.class, () -> Matchers.compile("~[invalid", false));
    }
}
