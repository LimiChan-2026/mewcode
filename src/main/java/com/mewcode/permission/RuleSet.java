package com.mewcode.permission;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Rules from one configuration layer. Deny always wins within this layer. */
final class RuleSet {
    private final List<Rule> allow;
    private final List<Rule> deny;

    RuleSet(List<Rule> allow, List<Rule> deny) {
        this.allow = new ArrayList<>(allow);
        this.deny = new ArrayList<>(deny);
    }

    static RuleSet empty() {
        return new RuleSet(List.of(), List.of());
    }

    Optional<Decision> match(String friendlyName, String target) {
        return match(friendlyName, List.of(target == null ? "" : target));
    }

    Optional<Decision> match(String friendlyName, List<String> targets) {
        Optional<Decision> denied = firstMatch(
                deny, friendlyName, targets, Decision.DENY);
        return denied.isPresent() ? denied
                : firstMatch(allow, friendlyName, targets, Decision.ALLOW);
    }

    void addAllow(Rule rule) {
        if (!allow.contains(rule)) allow.add(rule);
    }

    private static Optional<Decision> firstMatch(
            List<Rule> rules, String friendlyName, List<String> targets,
            Decision decision) {
        return rules.stream()
                .filter(rule -> Rule.matchesTool(rule.tool(), friendlyName))
                .filter(rule -> rule.matcher() == null || targets.stream()
                        .anyMatch(rule.matcher()::match))
                .findFirst().map(ignored -> decision);
    }
}
