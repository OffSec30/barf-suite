package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Dedupe by content hash: the same chunk text never lands twice - a re-ingest
 * of the same KB skips the duplicates and reports them, eviction frees the
 * hashes again, and re-ingesting a cleared store restores its content.
 */
public final class RagDedupeTest {

    private static final RagStore.EmbedFn ONE = text -> new double[] {1.0};

    private static Path home() {
        try { return Files.createTempDirectory("barfsuite-rag-dedupe-"); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static Path extract(Path home) {
        try { return RagKb.extract(home); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static int ingest(RagStore rag, Path dir) {
        try { return RagKb.ingestMissing(rag, dir); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static int reingest(RagStore rag, Path dir) {
        try { return RagKb.reingest(rag, dir); }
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
        Harness.suite("rag dedupe by content hash");

        Harness.test("the same text ingested twice lands once and is reported", () -> {
            Path home = home();
            try {
                RagStore rag = new RagStore(home, ONE);
                RagStore.IngestStats first = rag.ingestWithStats("a", "the spring boot actuator exposes env");
                Expect.equal(first.stored, 1, "first lands");
                Expect.equal(first.skipped, 0, "nothing skipped");
                RagStore.IngestStats again = rag.ingestWithStats("b", "the spring boot actuator exposes env");
                Expect.equal(again.stored, 0, "the duplicate does not land");
                Expect.equal(again.skipped, 1, "and is reported");
                Expect.equal(rag.count(), 1, "one chunk total");
            } finally { wipe(home); }
        });

        Harness.test("duplicates inside one document are collapsed", () -> {
            Path home = home();
            try {
                RagStore rag = new RagStore(home, ONE);
                RagStore.IngestStats stats = rag.ingestWithStats("doc", "same paragraph text\n\nsame paragraph text");
                Expect.equal(stats.stored, 1, "one copy stored");
                Expect.equal(stats.skipped, 1, "the second copy skipped");
            } finally { wipe(home); }
        });

        Harness.test("whitespace normalization decides identity", () -> {
            Path home = home();
            try {
                RagStore rag = new RagStore(home, ONE);
                rag.ingest("a", "word one   two");
                rag.ingest("b", "word one two");   // same normalized text, different spacing
                Expect.equal(rag.count(), 1, "collapsed to one chunk");
            } finally { wipe(home); }
        });

        Harness.test("different text still ingests after a dedupe hit", () -> {
            Path home = home();
            try {
                RagStore rag = new RagStore(home, ONE);
                rag.ingest("a", "first chunk text");
                RagStore.IngestStats stats = rag.ingestWithStats("a", "second chunk text");
                Expect.equal(stats.stored, 1, "novel content lands");
                Expect.equal(stats.skipped, 0, "nothing skipped");
            } finally { wipe(home); }
        });

        Harness.test("cap eviction frees the hash - evicted content may re-enter", () -> {
            Path home = home();
            RagStore.capChunks = 1;
            try {
                RagStore rag = new RagStore(home, ONE);
                rag.ingest("a", "first chunk text");
                rag.ingest("b", "second chunk text");   // evicts "first"
                Expect.equal(rag.count(), 1, "under the cap");
                RagStore.IngestStats back = rag.ingestWithStats("a", "first chunk text");
                Expect.equal(back.stored, 1, "the evicted content lands again");
            } finally { RagStore.capChunks = 20_000; wipe(home); }
        });

        Harness.test("RagKb.reingest is idempotent - only missing chunks land", () -> {
            Path home = home();
            try {
                Path dir = extract(home);
                RagStore rag = new RagStore(home, ONE);
                int first = ingest(rag, dir);
                Expect.isTrue(first > 0, "seed stored chunks");
                int again = RagDedupeTest.ingest(rag, dir);   // marker intact → no-op
                Expect.equal(again, 0, "marker-driven re-ingest is a no-op");
                int reseed = reingest(rag, dir);              // marker dropped → dedupe skips everything
                Expect.equal(reseed, 0, "re-ingest stores nothing new");
                Expect.equal(rag.count(), first, "the store did not grow");
                // after a clear, the same re-ingest restores the KB in full
                rag.clearAll();
                int restored = reingest(rag, dir);
                Expect.equal(restored, first, "the KB is back");
            } finally { wipe(home); }
        });

        Harness.test("the settings-page statics serve the registered store", () -> {
            RagStore.resetUiStore();
            Path home = home();
            try {
                RagStore rag = new RagStore(home, ONE);
                rag.ingest("kb", "first chunk text about actuator");
                rag.ingest("kb", "second chunk text about websocket");
                rag.ingest("other.md", "third chunk text");
                Map<String, Object> stats = RagStore.uiStats();
                Expect.equal(stats.get("chunks"), 3L, "total chunks");
                Expect.equal(stats.get("sources"), 2L, "distinct sources");
                Expect.equal(stats.get("mode"), "HYBRID", "mode surfaced");
                List<Map<String, Object>> sources = RagStore.uiSources();
                Expect.equal(sources.size(), 2, "one line per source");
                Expect.isTrue(RagStore.uiDeleteSource("kb"), "the source goes");
                Expect.equal(rag.count(), 1, "only the other source remains");
                Expect.equal(RagStore.uiClearAll(), 1, "clear reports what went");
                Expect.equal(rag.count(), 0, "store empty");
            } finally { RagStore.resetUiStore(); wipe(home); }
        });
    }
}
