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

/** OpenAI Chat Completions streaming client, including compatible base URLs. */
public final class OpenAiClient implements LlmClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ProviderConfig config;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final ConcurrentHashMap<BlockingQueue<StreamEvent>, Thread> requests =
            new ConcurrentHashMap<>();

    public OpenAiClient(ProviderConfig config) {
        this.config = config;
    }

    /** Retained for callers that constructed the pre-ch05 client directly. */
    public OpenAiClient(ProviderConfig config, String ignoredSystemPrompt) {
        this(config);
    }

    @Override
    public String model() {
        return config.getModel();
    }

    @Override
    public BlockingQueue<StreamEvent> stream(Request request) {
        BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
        Thread thread = Thread.ofVirtual().name("openai-stream").unstarted(
                () -> request(request, events));
        requests.put(events, thread);
        thread.start();
        return events;
    }

    private void request(Request request, BlockingQueue<StreamEvent> events) {
        Map<Integer, PendingToolCall> pending = new TreeMap<>();
        try {
            Map<String, Object> payload = requestPayload(request);
            HttpRequest httpRequest = HttpRequest.newBuilder(endpoint())
                    .timeout(Duration.ofMinutes(10))
                    .header("Authorization", "Bearer " + config.getApiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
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
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.equals("[DONE]")) break;
                    emitChunk(data, pending, events);
                }
            }
            if (!Thread.currentThread().isInterrupted()) {
                emitToolCalls(pending, events);
                offer(events, new StreamEvent.StreamEnd(pending.isEmpty() ? "stop" : "tool_calls", 0, 0));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            offer(events, new StreamEvent.Error("OpenAI 请求失败：" + safeMessage(e)));
        } finally {
            requests.remove(events, Thread.currentThread());
        }
    }

    /** Package-visible for request-shape tests without sending API traffic. */
    Map<String, Object> requestPayload(Request request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", config.getModel());
        payload.put("stream", true);
        payload.put("stream_options", Map.of("include_usage", true));
        payload.put("messages", requestMessages(request));
        if (!request.tools().isEmpty()) payload.put("tools", requestTools(request.tools()));
        return payload;
    }

    private void emitChunk(String data, Map<Integer, PendingToolCall> pending, BlockingQueue<StreamEvent> events) {
        try {
            JsonNode root = JSON.readTree(data);
            JsonNode usage = root.path("usage");
            if (usage.isObject() && !usage.isEmpty()) {
                JsonNode details = usage.path("prompt_tokens_details");
                long cacheRead = details.path("cached_tokens").asLong(0);
                offer(events, new StreamEvent.UsageEvent(new Usage(
                        usage.path("prompt_tokens").asLong(0), usage.path("completion_tokens").asLong(0), 0, cacheRead)));
            }
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) return;
            JsonNode delta = choices.get(0).path("delta");
            String text = delta.path("content").asText("");
            if (!text.isEmpty()) offer(events, new StreamEvent.TextDelta(text));
            JsonNode calls = delta.path("tool_calls");
            if (calls.isArray()) {
                for (JsonNode call : calls) {
                    int index = call.path("index").asInt(0);
                    PendingToolCall item = pending.computeIfAbsent(index, ignored -> new PendingToolCall());
                    appendIfPresent(item.id, call, "id");
                    JsonNode function = call.path("function");
                    appendIfPresent(item.name, function, "name");
                    appendIfPresent(item.arguments, function, "arguments");
                }
            }
        } catch (Exception ignored) {
            // Ignore malformed keep-alive chunks without terminating the stream.
        }
    }

    private static void appendIfPresent(StringBuilder target, JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value != null && !value.isNull()) target.append(value.asText());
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
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", definition.name());
            function.put("description", definition.description());
            function.put("parameters", definition.inputSchema());
            tools.add(Map.of("type", "function", "function", function));
        }
        return tools;
    }

    private List<Map<String, Object>> requestMessages(Request request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        String stable = request.system().stable();
        String environment = request.system().environment();
        String system = stable.isBlank() ? environment : environment.isBlank() ? stable : stable + "\n\n" + environment;
        if (!system.isBlank()) messages.add(Map.of("role", "system", "content", system));
        for (Message message : request.messages()) {
            if (message.role() == Message.Role.USER) {
                messages.add(Map.of("role", "user", "content", message.content()));
            } else if (message.role() == Message.Role.ASSISTANT) {
                Map<String, Object> assistant = new LinkedHashMap<>();
                assistant.put("role", "assistant");
                assistant.put("content", message.content().isBlank() ? null : message.content());
                if (!message.toolCalls().isEmpty()) {
                    List<Map<String, Object>> calls = new ArrayList<>();
                    for (ToolCall call : message.toolCalls()) {
                        calls.add(Map.of("id", call.id(), "type", "function", "function",
                                Map.of("name", call.name(), "arguments", call.arguments())));
                    }
                    assistant.put("tool_calls", calls);
                }
                messages.add(assistant);
            } else {
                for (ToolResponse result : message.toolResults()) {
                    messages.add(Map.of("role", "tool", "tool_call_id", result.toolCallId(), "content", result.content()));
                }
            }
        }
        if (!request.reminder().isBlank()) messages.add(Map.of("role", "user", "content", request.reminder()));
        return messages;
    }

    private URI endpoint() {
        String baseUrl = config.getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) baseUrl = "https://api.openai.com/v1";
        return URI.create(baseUrl.replaceAll("/+$", "") + "/chat/completions");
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

    private static void offer(BlockingQueue<StreamEvent> events, StreamEvent event) {
        try {
            events.put(event);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String abbreviate(String text) {
        String compact = text.replaceAll("\\s+", " ").trim();
        return compact.length() <= 500 ? compact : compact.substring(0, 497) + "...";
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : abbreviate(e.getMessage());
    }

    /** Package-visible so PTL wrapping can be unit-tested without real HTTP traffic. */
    static StreamEvent errorEvent(int statusCode, String body) {
        if (isPromptTooLong(body)) {
            String abbreviated = abbreviate(body);
            return new StreamEvent.Error(abbreviated, new PromptTooLongException(abbreviated));
        }
        return new StreamEvent.Error("OpenAI 请求失败（HTTP " + statusCode + "）：" + abbreviate(body));
    }

    private static boolean isPromptTooLong(String body) {
        if (body == null) return false;
        String lower = body.toLowerCase();
        return lower.contains("context_length_exceeded")
                || (lower.contains("prompt") && lower.contains("too long"))
                || lower.contains("maximum context length");
    }

    private static final class PendingToolCall {
        private final StringBuilder id = new StringBuilder();
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();
    }
}
