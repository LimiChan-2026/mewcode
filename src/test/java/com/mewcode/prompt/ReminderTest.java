package com.mewcode.prompt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReminderTest {
    @Test void systemReminderIsWrappedAndBlankInputIsSkipped() {
        assertEquals("", Reminder.systemReminder(" "));
        assertEquals("<system-reminder>\nextra\n</system-reminder>", Reminder.systemReminder("extra"));
    }

    @Test void planReminderHasFullAndConciseVariants() {
        String full = Reminder.plan(true);
        String concise = Reminder.plan(false);
        assertTrue(full.contains("<system-reminder>"));
        assertTrue(full.contains(Reminder.PLAN_REMINDER_FULL));
        assertTrue(concise.contains(Reminder.PLAN_REMINDER_CONCISE));
    }
}
