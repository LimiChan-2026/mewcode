package com.mewcode.security;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Removes credential-shaped values before they cross a persistence or logging boundary. */
public final class SecretRedactor {
    public static final String REDACTED = "[REDACTED]";

    private static final Pattern OPENAI_STYLE =
            Pattern.compile("(?<![A-Za-z0-9])sk-[A-Za-z0-9_-]{12,}");
    private static final Pattern BEARER =
            Pattern.compile("(?i)(\\bBearer\\s+)[A-Za-z0-9._~+/-]{12,}");
    private static final Pattern NAMED_SECRET = Pattern.compile(
            "(?i)(\\b(?:api[_-]?key|access[_-]?token|auth[_-]?token|secret)\\b"
                    + "\\s*[:=]\\s*[\"']?)([A-Za-z0-9._~+/-]{12,})");

    private SecretRedactor() { }

    public static String redact(String value) {
        if (value == null || value.isEmpty()) return value == null ? "" : value;
        String redacted = OPENAI_STYLE.matcher(value).replaceAll(REDACTED);
        redacted = replaceSecretGroup(BEARER, redacted);
        return replaceSecretGroup(NAMED_SECRET, redacted);
    }

    public static Message redact(Message message) {
        if (message == null) return null;
        List<ToolCall> calls = message.toolCalls().stream()
                .map(call -> new ToolCall(call.id(), call.name(), redact(call.arguments())))
                .toList();
        List<ToolResponse> results = message.toolResults().stream()
                .map(result -> new ToolResponse(
                        result.toolCallId(), redact(result.content()), result.isError()))
                .toList();
        return new Message(message.role(), redact(message.content()), calls, results);
    }

    private static String replaceSecretGroup(Pattern pattern, String value) {
        Matcher matcher = pattern.matcher(value);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(result,
                    Matcher.quoteReplacement(matcher.group(1) + REDACTED));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
