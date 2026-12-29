package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Memory editing (Settings pane): rewrite the text of one memory by full id or
 * unique short prefix, refuse empty rewrites, and the clear-all used by the
 * pane's "Clear all" button.
 */
public final class MemoryEditTest {

    private static Path home() {
        try { return Files.createTempDirectory("barfsuite-memory-edit-"); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static void wipe(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    public void run() {
        Harness.suite("agent memory editing");

        Harness.test("update rewrites the content by full id", () -> {
            Path home = home();
            try {
                MemoryStore mem = new MemoryStore(home);
                Map<String, Object> saved = mem.add("target is 10.0.0.5", List.of("scope"), null, null);
                String fullId = (String) saved.get("id");
                Expect.isTrue(mem.update(fullId, "target moved to 10.0.0.9"), "update succeeds");
                List<Map<String, Object>> all = mem.list();
                Expect.equal(all.size(), 1, "still one memory");
                Expect.equal(all.get(0).get("content"), "target moved to 10.0.0.9", "text rewritten");
                Expect.equal(all.get(0).get("tags"), List.of("scope"), "tags untouched");
            } finally { wipe(home); }
        });

        Harness.test("update accepts the short prefix the UI shows", () -> {
            Path home = home();
            try {
                MemoryStore mem = new MemoryStore(home);
                mem.add("first fact", null, null, null);
                String shortId = (String) mem.list().get(0).get("id");
                Expect.isTrue(mem.update(shortId, "corrected fact"), "prefix update succeeds");
                Expect.equal(mem.list().get(0).get("content"), "corrected fact", "rewritten via prefix");
            } finally { wipe(home); }
        });

        Harness.test("update refuses unknown ids and empty text", () -> {
            Path home = home();
            try {
                MemoryStore mem = new MemoryStore(home);
                Map<String, Object> saved = mem.add("a fact", null, null, null);
                Expect.isFalse(mem.update("zzzzzzzz", "nope"), "unknown id → false");
                Expect.isFalse(mem.update((String) saved.get("id"), "   "), "blank text → false");
                Expect.isFalse(mem.update(null, "x"), "null id → false");
                Expect.equal(mem.list().get(0).get("content"), "a fact", "nothing changed");
            } finally { wipe(home); }
        });

        Harness.test("the edit survives a reload from disk", () -> {
            Path home = home();
            try {
                MemoryStore mem = new MemoryStore(home);
                Map<String, Object> saved = mem.add("before the edit", null, null, null);
                String shortId = (String) saved.get("id");
                Expect.isTrue(mem.update(shortId, "after the edit"), "updated");
                MemoryStore reloaded = new MemoryStore(home);
                Expect.equal(reloaded.count(), 1, "one entry persisted");
                Expect.equal(reloaded.list().get(0).get("content"), "after the edit", "edited text on disk");
            } finally { wipe(home); }
        });

        Harness.test("the settings-page statics serve the registered store", () -> {
            MemoryStore.resetUiStore();
            Path home = home();
            try {
                MemoryStore mem = new MemoryStore(home);
                String id = (String) mem.add("original fact", null, null, null).get("id");
                Expect.isTrue(MemoryStore.uiUpdate(id, "edited fact"), "uiUpdate edits");
                Expect.equal(mem.list().get(0).get("content"), "edited fact", "the registered store changed");
                Expect.isFalse(MemoryStore.uiUpdate(id, "   "), "blank refused");
                Expect.equal(MemoryStore.uiClearAll(), 1, "uiClearAll reports");
                Expect.equal(mem.count(), 0, "store empty");
            } finally { MemoryStore.resetUiStore(); wipe(home); }
        });
    }
}
