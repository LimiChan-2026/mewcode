package com.mewcode.hook;

/** Applies compiled shared matchers to event payload fields. */
public final class ConditionEvaluator {
    private ConditionEvaluator() { }
    public static boolean evaluate(Condition condition, Payload payload) {
        if (condition == null) return true;
        return switch (condition.mode()) {
            case ALL_OF -> condition.atoms().stream().allMatch(atom -> atom.matcher().match(payload.getByPath(atom.field())));
            case ANY_OF -> condition.atoms().stream().anyMatch(atom -> atom.matcher().match(payload.getByPath(atom.field())));
        };
    }
}
