package com.mewcode.team.backend.iterm2;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Iterm2BackendTest {
    @Test
    void shellCommandQuotesSpacesAndMetacharacters() {
        assertEquals("'mewcode' '--member' 'O'\"'\"'Brien' '/tmp/work tree' ';touch /tmp/x'",
                Iterm2Backend.shellCommand(List.of(
                        "mewcode", "--member", "O'Brien", "/tmp/work tree",
                        ";touch /tmp/x")));
    }
}
