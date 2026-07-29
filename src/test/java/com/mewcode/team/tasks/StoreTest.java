package com.mewcode.team.tasks;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreTest {
    @TempDir Path temp;

    @Test
    void generatedIdsAndDependencyLinksAreConsistent() throws Exception {
        Store store = new Store(temp.resolve("tasks.json"));
        String prerequisite = store.create(task("prerequisite"));
        String dependent = store.create(task("dependent"));

        assertTrue(prerequisite.matches("task_[0-9a-f]{6}"));
        store.update(dependent, new Patch(
                null, null, null, null,
                List.of(), List.of(prerequisite), List.of(), List.of()));

        assertTrue(store.get(dependent).orElseThrow().blockedBy().contains(prerequisite));
        assertTrue(store.get(prerequisite).orElseThrow().blocks().contains(dependent));
        TaskView pending = store.list(new Filter(Optional.of(Status.PENDING))).stream()
                .filter(view -> view.task().id().equals(dependent)).findFirst().orElseThrow();
        assertFalse(pending.isReady());

        store.update(prerequisite, new Patch(
                null, null, Optional.of(Status.COMPLETED), null,
                List.of(), List.of(), List.of(), List.of()));
        TaskView ready = store.list(new Filter(Optional.of(Status.PENDING))).stream()
                .filter(view -> view.task().id().equals(dependent)).findFirst().orElseThrow();
        assertTrue(ready.isReady());
        assertEquals(Status.PENDING, ready.task().status());
    }

    private static Task task(String title) {
        return new Task(null, title, "", Status.PENDING, "",
                List.of(), List.of(), 0, 0);
    }
}
