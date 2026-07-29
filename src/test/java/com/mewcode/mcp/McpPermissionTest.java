package com.mewcode.mcp;

import com.mewcode.llm.ToolCall;
import com.mewcode.permission.Decision;
import com.mewcode.permission.Mode;
import com.mewcode.permission.PermissionEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC11: MCP tools flow through the existing permission chain without dedicated handling. */
class McpPermissionTest {
    @TempDir Path root;
    private String originalHome;

    /** The engine merges ~/.mewcode/settings.yaml; isolate it so real user rules cannot leak in. */
    @BeforeEach void isolateUserHome() throws Exception {
        originalHome = System.getProperty("user.home");
        System.setProperty("user.home", Files.createDirectories(root.resolve("isolated-home")).toString());
    }

    @AfterEach void restoreUserHome() {
        System.setProperty("user.home", originalHome);
    }

    private static ToolCall mcp(String name) {
        return new ToolCall("t1", name, "{\"issue\":\"demo\"}");
    }

    @Test void readOnlyMcpToolsPassWhileOthersAskUnderDefaultMode() {
        PermissionEngine engine = PermissionEngine.create(root, true);
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, mcp("mcp__github__get_issue"), true).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, mcp("mcp__github__create_issue"), false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.ACCEPT_EDITS, mcp("mcp__github__create_issue"), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, mcp("mcp__github__create_issue"), false).decision());
    }

    @Test void blacklistAndSandboxDoNotFireForMcpTools() {
        PermissionEngine engine = PermissionEngine.create(root, true);
        // Arguments that would trip the bash blacklist or the sandbox stay inert for MCP tools.
        ToolCall scary = new ToolCall("t2", "mcp__shell__run",
                "{\"command\":\"rm -rf /\",\"path\":\"C:/outside/of/project.txt\"}");
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, scary, false).decision());
    }

    @Test void wildcardAllowAndDenyRulesMatchMcpNamespace() throws Exception {
        Files.createDirectories(root.resolve(".mewcode"));
        Files.writeString(root.resolve(".mewcode").resolve("settings.yaml"), """
                permissions:
                  allow:
                    - "mcp__github__*"
                  deny:
                    - "mcp__prod-db__*"
                """);
        PermissionEngine engine = PermissionEngine.create(root, true);
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, mcp("mcp__github__create_issue"), false).decision());
        assertEquals(Decision.DENY, engine.check(Mode.BYPASS, mcp("mcp__prod-db__drop_table"), false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, mcp("mcp__other__tool"), false).decision());
    }

    @Test void exactNameRulesMatchMcpTools() throws Exception {
        Files.createDirectories(root.resolve(".mewcode"));
        Files.writeString(root.resolve(".mewcode").resolve("settings.yaml"), """
                permissions:
                  allow:
                    - "mcp__github__create_issue"
                """);
        PermissionEngine engine = PermissionEngine.create(root, true);
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, mcp("mcp__github__create_issue"), false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, mcp("mcp__github__delete_repo"), false).decision());
    }

    @Test void allowForeverPersistsExactMcpToolRuleAcrossRestart() throws Exception {
        PermissionEngine engine = PermissionEngine.create(root, true);
        ToolCall call = mcp("mcp__demo__echo");
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, call, false).decision());
        engine.persistLocalAllow(call);
        String persisted = Files.readString(root.resolve(".mewcode").resolve("settings.local.yaml"));
        assertTrue(persisted.contains("mcp__demo__echo"), "settings.local.yaml 应包含 MCP 工具规则: " + persisted);
        // Same run: the in-memory rule set already allows the tool.
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, call, false).decision());
        // Simulated restart: a fresh engine reloads the persisted rule.
        PermissionEngine restarted = PermissionEngine.create(root, true);
        assertEquals(Decision.ALLOW, restarted.check(Mode.DEFAULT, call, false).decision());
    }
}
