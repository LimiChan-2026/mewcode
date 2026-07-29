package com.mewcode.hook;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Executes hook actions. Errors are returned to the dispatcher and never stop the agent. */
public final class HookExecutor {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public ExecutionResult run(HookRule rule, Payload payload, boolean blocking) {
        try {
            return switch (rule.action()) {
                case Action.Shell shell -> shell(shell, payload, blocking, rule.timeout());
                case Action.Prompt prompt -> new ExecutionResult(false, "", prompt.text(), null);
                case Action.Http request -> http(request, payload, blocking, rule.timeout());
                case Action.Subagent subagent -> subagent(rule.name());
            };
        } catch (Throwable error) { return new ExecutionResult(false, "", "", error); }
    }

    private ExecutionResult shell(Action.Shell action, Payload payload, boolean blocking, Duration timeout) throws Exception {
        Process process = new ProcessBuilder(shellProgram(), shellFlag(), action.command()).start();
        try (var input = process.getOutputStream()) { input.write(payload.toSortedJson().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        String stdout;
        String stderr;
        try (var readers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var out = readers.submit(() -> new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            var err = readers.submit(() -> new String(process.getErrorStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new ExecutionResult(false, "", "", new TimeoutException("command timed out after " + timeout));
            }
            stdout = out.get(); stderr = err.get();
        }
        if (blocking && process.exitValue() == 2) {
            String reason = (stderr.isBlank() ? stdout : stderr).strip();
            return new ExecutionResult(true, reason, "", null);
        }
        if (process.exitValue() == 0) return ExecutionResult.empty();
        return new ExecutionResult(false, "", "", new IOException("exit " + process.exitValue() + ": " + stderr.strip()));
    }

    private ExecutionResult http(Action.Http action, Payload payload, boolean blocking, Duration timeout) throws Exception {
        String body = action.bodyTemplate() == null ? payload.toSortedJson() : render(action.bodyTemplate(), payload);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(action.url())).timeout(timeout)
                .method(action.method(), HttpRequest.BodyPublishers.ofString(body));
        action.headers().forEach(builder::header);
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (blocking && response.statusCode() >= 200 && response.statusCode() < 300) {
            JsonNode node = JSON.readTree(response.body());
            if (node != null && "block".equals(node.path("decision").asText()))
                return new ExecutionResult(true, node.path("reason").asText("blocked by HTTP hook"), "", null);
        }
        if (response.statusCode() >= 400) return new ExecutionResult(false, "", "", new IOException("HTTP " + response.statusCode()));
        return ExecutionResult.empty();
    }

    private static ExecutionResult subagent(String hookName) {
        System.err.printf("[hook subagent] not yet implemented, skipped: %s%n", hookName);
        return ExecutionResult.empty();
    }

    private static String render(String template, Payload payload) {
        Matcher matcher = PLACEHOLDER.matcher(template); StringBuffer rendered = new StringBuffer();
        while (matcher.find()) matcher.appendReplacement(rendered, Matcher.quoteReplacement(payload.getByPath(matcher.group(1))));
        matcher.appendTail(rendered); return rendered.toString();
    }
    private static String shellProgram() { return System.getProperty("os.name", "").toLowerCase().contains("win") ? "cmd.exe" : "sh"; }
    private static String shellFlag() { return System.getProperty("os.name", "").toLowerCase().contains("win") ? "/c" : "-c"; }
}
