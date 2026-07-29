package com.mewcode.worktree;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

class WorktreeSlugTest {
    @Test void acceptsSafeNestedNamesAndFlattensThem() {
        assertDoesNotThrow(() -> WorktreeSlug.validate("team/alice-v1.0"));
        assertEquals("team+alice", WorktreeSlug.flatten("team/alice"));
    }

    @Test void rejectsTraversalWhitespaceAndEmptySegments() {
        for (String value : new String[] { "", "..", "../etc", "a//b", "/a", "a/", "a b", "a;b" }) {
            assertThrows(IllegalArgumentException.class, () -> WorktreeSlug.validate(value), value);
        }
    }
}
