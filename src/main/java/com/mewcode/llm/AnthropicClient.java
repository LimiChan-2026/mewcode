package com.mewcode.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.Message;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

/** Anthropic Messages streaming adapter with tool-use support and prompt-cache blocks. */
public final class AnthropicClient implements LlmClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ProviderConfig config;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final ConcurrentHashMap<BlockingQueue<StreamEvent>, Thread> requests =
            new ConcurrentHashMap<>();

    public AnthropicClient(ProviderConfig config) {
        this.config = config;
    }

    /** Retained for callers that constructed the pre-ch05 client directly. */
    public AnthropicClient(ProviderConfig config, String ignoredSystemPrompt) {
        this(config);
    }

    @Override
    public String model() {
        return config.getModel();
    }

    @Override
    public BlockingQueue<StreamEvent> stream(Request request) {
        BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
        Thread thread = Thread.ofVirtual().name("anthropic-stream").unstarted(
                () -> request(request, events));
        requests.put(events, thread);
        thread.start();
        return events;
    }

    private void request(Request request, BlockingQueue<StreamEvent> events) {
        Map<Integer, PendingToolCall> pending = new TreeMap<>();
        UsageAccumulator usage = new UsageAccumulator();
        try {
            Map<String, Object> payload = requestPayload(request);
            HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint())
                    .timeout(Duration.ofMinutes(10))
                    .header("x-api-key", config.getApiKey())
                    .header("anthropic-version", "2023-06-01")
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream");
            if (!request.system().stable().isBlank()) builder.header("anthropic-beta", "prompt-caching-2024-07-31");
            HttpRequest httpRequest = builder
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<java.io.InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String body = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
                offer(events, errorEvent(response.statusCode(), body));
                return;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while (!Thread.currentThread().isInterrupted() && (line = reader.readLine()) != null) {
                    if (line.startsWith("data:")) emitChunk(line.substring(5).trim(), pending, usage, events);
                }
            }
            if (!Thread.currentThread().isInterrupted()) {
                emitToolCalls(pending, events);
                if (usage.inputTokens > 0 || usage.outputTokens > 0 || usage.cacheWrite > 0 || usage.cacheRead > 0) {
                    offer(events, new StreamEvent.UsageEvent(new Usage(
                            usage.inputTokens, usage.outputTokens, usage.cacheWrite, usage.cacheRead)));
                }
                offer(events, new StreamEvent.StreamEnd(pending.isEmpty() ? "stop" : "tool_use", 0, 0));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            offer(events, new StreamEvent.Error("Anthropic 请求失败：" + safeMessage(e)));
        } finally {
            requests.remove(events, Thread.currentThread());
        }
    }

    /** Package-visible for request-shape tests without sending API traffic. */
    Map<String, Object> requestPayload(Request request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", config.getModel());
        payload.put("max_tokens", 4096);
        payload.put("stream", true);
        if (!request.tools().isEmpty()) payload.put("tools", requestTools(request.tools()));
        List<Map<String, Object>> system = systemBlocks(request.system());
        if (!system.isEmpty()) payload.put("system", system);
        payload.put("messages", requestMessages(request));
        boolean hasToolHistory = request.messages().stream().anyMatch(message -> message.role() == Message.Role.TOOL);
        if (config.isThinking() && !hasToolHistory) payload.put("thinking", Map.of("type", "enabled", "budget_tokens", 1024));
        return payload;
    }

    private static List<Map<String, Object>> systemBlocks(System system) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (!system.stable().isBlank()) {
            Map<String, Object> stable = new LinkedHashMap<>();
            stable.put("type", "text");
            stable.put("text", system.stable());
            stable.put("cache_control", Map.of("type", "ephemeral"));
            blocks.add(stable);
        }
        if (!system.environment().isBlank()) {
            blocks.add(Map.of("type", "text", "text", system.environment()));
        }
        return blocks;
    }

    private void emitChunk(String data, Map<Integer, PendingToolCall> pending, UsageAccumulator usage,
                           BlockingQueue<StreamEvent> events) {
        try {
            JsonNode root = JSON.readTree(data);
            String type = root.path("type").asText();
            int index = root.path("index").asInt(0);
            if ("message_start".equals(type)) {
                updateUsage(root.path("message").path("usage"), usage);
            } else if ("message_delta".equals(type)) {
                updateUsage(root.path("usage"), usage);
            } else if ("content_block_start".equals(type)) {
                JsonNode block = root.path("content_block");
                if ("tool_use".equals(block.path("type").asText())) {
                    PendingToolCall call = pending.computeIfAbsent(index, ignored -> new PendingToolCall());
                    call.id.append(block.path("id").asText(""));
                    call.name.append(block.path("name").asText(""));
                    JsonNode input = block.path("input");
                    if (input.isObject() && !input.isEmpty()) call.arguments.append(JSON.writeValueAsString(input));
                }
            } else if ("content_block_delta".equals(type)) {
                JsonNode delta = root.path("delta");
                String deltaType = delta.path("type").asText();
                if ("text_delta".equals(deltaType)) {
                    String text = delta.path("text").asText("");
                    if (!text.isEmpty()) offer(events, new StreamEvent.TextDelta(text));
                } else if ("input_json_delta".equals(deltaType)) {
                    pending.computeIfAbsent(index, ignored -> new PendingToolCall()).arguments
                            .append(delta.path("partial_json").asText(""));
                }
            }
        } catch (Exception ignored) {
            // Ignore malformed keep-alive chunks without terminating the stream.
        }
    }

    private static void updateUsage(JsonNode node, UsageAccumulator usage) {
        if (node == null || node.isMissingNode()) return;
        usage.inputTokens = node.path("input_tokens").asLong(usage.inputTokens);
        usage.outputTokens = node.path("output_tokens").asLong(usage.outputTokens);
        usage.cacheWrite = node.path("cache_creation_input_tokens").asLong(usage.cacheWrite);
        usage.cacheRead = node.path("cache_read_input_tokens").asLong(usage.cacheRead);
    }

    private static void emitToolCalls(Map<Integer, PendingToolCall> pending, BlockingQueue<StreamEvent> events) {
        for (PendingToolCall call : pending.values()) {
            if (!call.name.isEmpty()) {
                offer(events, new StreamEvent.ToolCallComplete(new ToolCall(
                        call.id.toString(), call.name.toString(), call.arguments.toString())));
            }
        }
    }

    private List<Map<String, Object>> requestTools(List<ToolDefinition> definitions) {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (ToolDefinition definition : definitions) {
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", definition.name());
            tool.put("description", definition.description());
            tool.put("input_schema", definition.inputSchema());
            tools.add(tool);
        }
        return tools;
    }

    private List<Map<String, Object>> requestMessages(Request request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        for (Message message : request.messages()) {
            if (message.role() == Message.Role.USER) {
                messages.add(Map.of("role", "user", "content", message.content()));
            } else if (message.role() == Message.Role.ASSISTANT) {
                List<Map<String, Object>> content = new ArrayList<>();
                if (!message.content().isBlank()) content.add(Map.of("type", "text", "text", message.content()));
                for (ToolCall call : message.toolCalls()) {
                    Object input;
                    try {
                        input = JSON.readValue(call.arguments(), Object.class);
                    } catch (Exception ignored) {
                        input = Map.of();
                    }
                    Map<String, Object> block = new LinkedHashMap<>();
                    block.put("type", "tool_use");
                    block.put("id", call.id());
                    block.put("name", call.name());
                    block.put("input", input);
                    content.add(block);
                }
                messages.add(Map.of("role", "assistant", "content", content));
            } else {
                List<Map<String, Object>> content = new ArrayList<>();
                for (ToolResponse result : message.toolResults()) {
                    Map<String, Object> block = new LinkedHashMap<>();
                    block.put("type", "tool_result");
                    block.put("tool_use_id", result.toolCallId());
                    block.put("content", result.content());
                    block.put("is_error", result.isError());
                    content.add(block);
                }
                messages.add(Map.of("role", "user", "content", content));
            }
        }
        appendReminder(messages, request.reminder());
        return messages;
    }

    private static void appendReminder(List<Map<String, Object>> messages, String reminder) {
        if (reminder == null || reminder.isBlank()) return;
        Map<String, Object> reminderBlock = Map.of("type", "text", "text", reminder);
        if (!messages.isEmpty() && "user".equals(messages.getLast().get("role"))) {
            Map<String, Object> last = messages.removeLast();
            List<Object> content = new ArrayList<>();
            Object existing = last.get("content");
            if (existing instanceof List<?> blocks) content.addAll(blocks);
            else if (existing instanceof String text && !text.isBlank()) content.add(Map.of("type", "text", "text", text));
            content.add(reminderBlock);
            messages.add(Map.of("role", "user", "content", content));
        } else {
            messages.add(Map.of("role", "user", "content", List.of(reminderBlock)));
        }
    }

    private URI endpoint() {
        String base = config.getBaseUrl();
        if (base == null || base.isBlank()) base = "https://api.anthropic.com/v1";
        return URI.create(base.replaceAll("/+$", "") + "/messages");
    }

    @Override
    public void cancel() {
        requests.values().forEach(Thread::interrupt);
    }

    @Override
    public void cancel(BlockingQueue<StreamEvent> stream) {
        Thread request = requests.get(stream);
        if (request != null) request.interrupt();
    }

    private static void offer(BlockingQueue<StreamEvent> queue, StreamEvent event) {
        try {
            queue.put(event);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    private static String abbreviate(String text) {
        String compact = text.replaceAll("\\s+", " ").trim();
        return compact.length() <= 500 ? compact : compact.substring(0, 497) + "...";
    }

    private static String safeMessage(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : abbreviate(error.getMessage());
    }

    /** Package-visible so PTL wrapping can be unit-tested without real HTTP traffic. */
    static StreamEvent errorEvent(int statusCode, String body) {
        if (isPromptTooLong(body)) {
            String abbreviated = abbreviate(body);
            return new StreamEvent.Error(abbreviated, new PromptTooLongException(abbreviated));
        }
        return new StreamEvent.Error("Anthropic 请求失败（HTTP " + statusCode + "）：" + abbreviate(body));
    }

    private static boolean isPromptTooLong(String body) {
        if (body == null) return false;
        String lower = body.toLowerCase();
        return (lower.contains("prompt") && lower.contains("too long"))
                || (lower.contains("invalid_request_error") && lower.contains("context_length"))
                || lower.contains("prompt is too long");
    }

    private static final class PendingToolCall {
        private final StringBuilder id = new StringBuilder();
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();
    }

    private static final class UsageAccumulator {
        private long inputTokens;
        private long outputTokens;
        private long cacheWrite;
        private long cacheRead;
    }
}
