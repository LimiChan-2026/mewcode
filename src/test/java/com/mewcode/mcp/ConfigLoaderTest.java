package com.mewcode.mcp;

import com.mewcode.mcp.McpConfig.ServerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {
    @TempDir Path dir;
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private PrintStream originalErr;

    @BeforeEach void captureStderr() {
        originalErr = System.err;
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
    }

    @AfterEach void restoreStderr() {
        System.setErr(originalErr);
    }

    @Test void missingFilesYieldEmptyConfigWithoutErrors() {
        McpConfig config = ConfigLoader.loadConfig(dir.resolve("nope-user.yaml"), dir.resolve("nope-project.yaml"));
        assertTrue(config.servers().isEmpty());
        assertEquals("", warnings());
    }

    @Test void projectLayerFullyOverridesUserLayerServerOfSameName() throws Exception {
        Path user = write("user.yaml", """
                mcp_servers:
                  shared:
                    type: stdio
                    command: user-cmd
                    args: ["--user"]
                  user-only:
                    type: stdio
                    command: only-user
                """);
        Path project = write("project.yaml", """
                mcp_servers:
                  shared:
                    type: http
                    url: https://project.example/mcp
                  project-only:
                    type: stdio
                    command: only-project
                """);
        McpConfig config = ConfigLoader.loadConfig(user, project);
        assertEquals(3, config.servers().size());
        ServerConfig shared = config.servers().get("shared");
        assertEquals("http", shared.type());
        assertEquals("https://project.example/mcp", shared.url());
        // Full replacement, not field-level merging: the user layer's command/args are gone.
        assertEquals(null, shared.command());
        assertEquals(List.of(), shared.args());
        assertEquals("only-user", config.servers().get("user-only").command());
        assertEquals("only-project", config.servers().get("project-only").command());
    }

    @Test void singleLayerAloneLoads() throws Exception {
        Path project = write("only-project.yaml", """
                mcp_servers:
                  solo:
                    type: stdio
                    command: run-me
                """);
        McpConfig config = ConfigLoader.loadConfig(dir.resolve("absent.yaml"), project);
        assertEquals(1, config.servers().size());
        assertEquals("run-me", config.servers().get("solo").command());
    }

    @Test void malformedFileIsSkippedWhileOtherLayerStillLoads() throws Exception {
        Path user = write("bad.yaml", "mcp_servers: [this is: not: valid yaml: {");
        Path project = write("good.yaml", """
                mcp_servers:
                  ok:
                    type: stdio
                    command: fine
                """);
        McpConfig config = ConfigLoader.loadConfig(user, project);
        assertEquals(1, config.servers().size());
        assertNotNull(config.servers().get("ok"));
        assertTrue(warnings().contains("[mcp] warn:"));
    }

    @Test void envAndHeaderValuesExpandWhileCommandAndArgsStayLiteral() throws Exception {
        Map.Entry<String, String> known = anyRealEnvVar();
        Path project = write("expand.yaml", """
                mcp_servers:
                  s:
                    type: stdio
                    command: "${%1$s}"
                    args: ["${%1$s}"]
                    env:
                      RESOLVED: "prefix-${%1$s}"
                      MISSING: "${MEWCODE_SURELY_UNDEFINED_VAR}"
                      MISSING_AGAIN: "${MEWCODE_SURELY_UNDEFINED_VAR}"
                  h:
                    type: http
                    url: https://example.com/mcp
                    headers:
                      Authorization: "Bearer ${%1$s}"
                """.formatted(known.getKey()));
        McpConfig config = ConfigLoader.loadConfig(null, project);
        ServerConfig stdio = config.servers().get("s");
        assertEquals("prefix-" + known.getValue(), stdio.env().get("RESOLVED"));
        assertEquals("", stdio.env().get("MISSING"));
        assertEquals("", stdio.env().get("MISSING_AGAIN"));
        assertEquals("${" + known.getKey() + "}", stdio.command());
        assertEquals(List.of("${" + known.getKey() + "}"), stdio.args());
        assertEquals("Bearer " + known.getValue(), config.servers().get("h").headers().get("Authorization"));
        // Referenced twice in the same server, warned exactly once (deduplicated).
        java.util.regex.Matcher warned = java.util.regex.Pattern
                .compile("undefined env var \\$\\{MEWCODE_SURELY_UNDEFINED_VAR\\}")
                .matcher(warnings());
        int count = 0;
        while (warned.find()) count++;
        assertEquals(1, count, "同一未定义变量应只告警一次");
    }

    @Test void invalidServersAreSkippedWithoutAffectingOthers() throws Exception {
        Path project = write("invalid.yaml", """
                mcp_servers:
                  no-type:
                    command: x
                  bad-type:
                    type: websocket
                    command: x
                  stdio-no-command:
                    type: stdio
                  http-no-url:
                    type: http
                  http-bad-url:
                    type: http
                    url: "localhost:8080/mcp"
                  not-a-map: 42
                  survivor:
                    type: stdio
                    command: ok
                """);
        McpConfig config = ConfigLoader.loadConfig(null, project);
        assertEquals(1, config.servers().size());
        assertNotNull(config.servers().get("survivor"));
        String warned = warnings();
        assertTrue(warned.contains("skip server no-type"));
        assertTrue(warned.contains("skip server bad-type"));
        assertTrue(warned.contains("skip server stdio-no-command"));
        assertTrue(warned.contains("skip server http-no-url"));
        assertTrue(warned.contains("skip server http-bad-url"));
        assertTrue(warned.contains("skip server not-a-map"));
    }

    @Test void topLevelNonMapFileIsSkippedWithAWarning() throws Exception {
        Path user = write("list-top.yaml", """
                - github
                - sqlite
                """);
        Path project = write("ok.yaml", """
                mcp_servers:
                  fine:
                    type: stdio
                    command: run
                """);
        McpConfig config = ConfigLoader.loadConfig(user, project);
        assertEquals(1, config.servers().size());
        assertTrue(warnings().contains("top level is not a map"));
    }

    @Test void topLevelWithoutMcpServersMeansZeroServers() throws Exception {
        Path project = write("no-section.yaml", """
                providers:
                  - name: whatever
                """);
        McpConfig config = ConfigLoader.loadConfig(null, project);
        assertTrue(config.servers().isEmpty());
    }

    @Test void exampleConfigFileParsesAllServers() {
        Path example = Path.of("docs", "mcp", "mcp-servers.example.yaml");
        assertTrue(Files.isRegularFile(example), "配置示例文件应存在: " + example.toAbsolutePath());
        McpConfig config = ConfigLoader.loadConfig(null, example);
        assertEquals(3, config.servers().size());
        assertEquals("stdio", config.servers().get("github").type());
        assertEquals("stdio", config.servers().get("local-sqlite").type());
        assertEquals("http", config.servers().get("example-http").type());
    }

    @Test void validateServerAcceptsWellFormedDefinitions() {
        Optional<ServerConfig> stdio = ConfigLoader.validateServer("s",
                new ConfigLoader.RawServer("stdio", "cmd", List.of("a"), Map.of("K", "v"), null, null));
        assertTrue(stdio.isPresent());
        assertEquals(List.of("a"), stdio.get().args());
        Optional<ServerConfig> http = ConfigLoader.validateServer("h",
                new ConfigLoader.RawServer("http", null, null, null, "https://x/mcp", Map.of("A", "b")));
        assertTrue(http.isPresent());
        assertEquals(Map.of("A", "b"), http.get().headers());
    }

    @Test void projectMcpIsDisabledByDefaultAndRequiresExplicitTrust() throws Exception {
        Files.writeString(dir.resolve(".mewcode.yaml"), """
                mcp_servers:
                  local:
                    type: stdio
                    command: fixed-command
                """);
        assertTrue(ConfigLoader.loadConfig(dir).servers().isEmpty());
        assertTrue(ConfigLoader.loadConfig(dir, false).servers().isEmpty());
        assertNotNull(ConfigLoader.loadConfig(dir, true).servers().get("local"));
    }

    private Path write(String name, String content) throws Exception {
        Path path = dir.resolve(name);
        Files.writeString(path, content);
        return path;
    }

    private String warnings() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    private static Map.Entry<String, String> anyRealEnvVar() {
        return System.getenv().entrySet().stream()
                .filter(entry -> entry.getKey().matches("[A-Za-z_][A-Za-z0-9_]*"))
                .filter(entry -> !entry.getValue().isEmpty() && !entry.getValue().contains("\n"))
                .findFirst().orElseThrow();
    }
}
