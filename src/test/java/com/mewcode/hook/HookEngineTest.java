package com.mewcode.hook;

import com.mewcode.permission.ExactMatcher;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookEngineTest {
    @Test void promptRulesAreCollectedInDeclarationOrderAndOnlyOnceResets() {
        HookRule first = new HookRule("first", Event.SESSION_START, null, new Action.Prompt("one"), true, false, null, "test");
        HookRule second = new HookRule("second", Event.SESSION_START, null, new Action.Prompt("two"), false, false, null, "test");
        HookEngine engine = new HookEngine(List.of(first, second), List.of("test"));
        assertEquals(List.of("one", "two"), engine.dispatch(Event.SESSION_START, new Payload(Map.of())).injectedPrompts());
        assertEquals(List.of("two"), engine.dispatch(Event.SESSION_START, new Payload(Map.of())).injectedPrompts());
        engine.resetForNewSession();
        assertEquals(List.of("one", "two"), engine.dispatch(Event.SESSION_START, new Payload(Map.of())).injectedPrompts());
    }

    @Test void shellExitTwoBlocksOnlyBlockingEvents() {
        HookRule rule = new HookRule("block", Event.PRE_TOOL_USE,
                new Condition(CombineMode.ALL_OF, List.of(new AtomCondition("tool_name", new ExactMatcher("WriteFile")))),
                new Action.Shell("exit 2"), false, false, null, "test");
        HookEngine engine = new HookEngine(List.of(rule), List.of("test"));
        DispatchResult result = engine.dispatch(Event.PRE_TOOL_USE, new Payload(Map.of("tool_name", "WriteFile")));
        assertTrue(result.blocked());
        assertEquals("block", result.blockingHookName());
    }
}
