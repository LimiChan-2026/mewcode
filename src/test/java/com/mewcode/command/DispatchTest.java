package com.mewcode.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DispatchTest {
    @Test void parsesOnlyZeroArgumentSlashCommands() {
        assertEquals(new Dispatch.Parsed("", false), Dispatch.parse("   "));
        assertEquals(new Dispatch.Parsed("", false), Dispatch.parse("hello"));
        assertEquals(new Dispatch.Parsed("", true), Dispatch.parse("/"));
        assertEquals(new Dispatch.Parsed("help", true), Dispatch.parse("  /HELP  "));
        assertEquals(new Dispatch.Parsed("help", true), Dispatch.parse("/help  "));
        assertEquals(new Dispatch.Parsed("", true), Dispatch.parse("/help extra"));
        assertEquals(new Dispatch.Parsed("", true), Dispatch.parse("/ /help"));
    }
}
