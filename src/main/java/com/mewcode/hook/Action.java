package com.mewcode.hook;

import java.util.Map;

public sealed interface Action permits Action.Shell, Action.Prompt, Action.Http, Action.Subagent {
    record Shell(String command) implements Action { }
    record Prompt(String text) implements Action { }
    record Http(String url, String method, Map<String, String> headers, String bodyTemplate) implements Action {
        public Http { method = method == null || method.isBlank() ? "POST" : method; headers = headers == null ? Map.of() : Map.copyOf(headers); }
    }
    record Subagent(String agentName, String prompt) implements Action { }
}
