package com.mewcode.hook;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Dispatches matching hook rules in declaration order. */
public final class HookEngine {
    private final List<HookRule> rules;
    private final List<String> sources;
    private final HookExecutor executor;
    private final Set<String> onceFired = new HashSet<>();

    public HookEngine(List<HookRule> rules, List<String> sources) { this(rules, sources, new HookExecutor()); }
    public HookEngine(List<HookRule> rules, List<String> sources, HookExecutor executor) {
        this.rules = rules == null ? List.of() : List.copyOf(rules);
        this.sources = sources == null ? List.of() : List.copyOf(sources);
        this.executor = executor == null ? new HookExecutor() : executor;
    }
    public DispatchResult dispatch(Event event, Payload payload) {
        List<String> prompts = new ArrayList<>();
        for (HookRule rule : rules) {
            if (rule.event() != event || (rule.onlyOnce() && alreadyFired(rule.name())) || !ConditionEvaluator.evaluate(rule.condition(), payload)) continue;
            if (rule.async()) { Thread.ofVirtual().start(() -> report(rule, executor.run(rule, payload, false))); markOnce(rule); continue; }
            ExecutionResult result = executor.run(rule, payload, event.isBlocking());
            if (result.error() != null) { report(rule, result); continue; }
            markOnce(rule);
            if (!result.prompt().isBlank()) prompts.add(result.prompt());
            if (event.isBlocking() && result.blocked()) return new DispatchResult(true, result.reason(), rule.name(), prompts);
        }
        return new DispatchResult(false, "", "", prompts);
    }
    public synchronized void resetForNewSession() { onceFired.clear(); }
    public List<HookRule> rules() { return rules; }
    public List<String> sources() { return sources; }
    private synchronized boolean alreadyFired(String name) { return onceFired.contains(name); }
    private synchronized void markOnce(HookRule rule) { if (rule.onlyOnce()) onceFired.add(rule.name()); }
    private static void report(HookRule rule, ExecutionResult result) {
        if (result.error() != null) System.err.printf("[hook %s] %s failed: %s%n", rule.name(), rule.event().wireName(), result.error().getMessage());
    }
}
