package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The store has a hard ceiling, and what an ingest pushes over it goes to the
 * oldest chunks first, with the eviction said out loud in the log.
 */
public final class RagStoreCapTest {

    private static final RagStore.EmbedFn ONE = text -> new double[] {1.0};
    /** Ranks a text about the answer above any filler, so a search has an order to report. */
    private static final RagStore.EmbedFn RANKED = text -> text.contains("answer") ? new double[] {1.0, 0.0} : new double[] {0.0, 1.0};

    private static Path home() {
        try { return Files.createTempDirectory("barfsuite-rag-cap-"); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static void wipe(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    /** The sources of every chunk a search can reach. */
    private static List<Object> sources(RagStore rag) {
        return rag.search("anything", 1000).stream().map(m -> m.get("source")).toList();
    }

    public void run() {
        Harness.suite("rag store cap");

        Harness.test("the caps default to 20,000 chunks or an estimated 50 MB", () -> {
            Expect.equal(RagStore.capChunks, 20_000, "chunk cap");
            Expect.equal(RagStore.capBytes, 50L * 1024 * 1024, "byte cap");
        });

        Harness.test("an ingest over the chunk cap evicts the oldest chunks first", () -> {
            Path home = home();
            RagStore.capChunks = 2;
            try {
                RagStore rag = new RagStore(home, ONE);
                rag.ingest("one", "short one");
                rag.ingest("two", "short two");
                Expect.equal(rag.count(), 2, "within the cap nothing goes");
                rag.ingest("three", "short three");
                Expect.equal(rag.count(), 2, "back under the cap");
                List<Object> kept = sources(rag);
                Expect.isFalse(kept.contains("one"), "the oldest went first");
                Expect.isTrue(kept.contains("two") && kept.contains("three"), "the newer chunks stay");
            } finally { RagStore.capChunks = 20_000; wipe(home); }
        });

        Harness.test("an ingest over the byte cap evicts the oldest chunks first", () -> {
            Path home = home();
            RagStore.capBytes = 200;   // one chunk of about 150 bytes fits, two do not
            try {
                RagStore rag = new RagStore(home, ONE);
                rag.ingest("old", "a text long enough to weigh something");
                Expect.equal(rag.count(), 1, "the first chunk fits");
                rag.ingest("new", "another text long enough to weigh something");
                Expect.equal(rag.count(), 1, "a second chunk pushes the first out");
                Expect.equal(sources(rag), List.of("new"), "the oldest chunk went");
            } finally { RagStore.capBytes = 50L * 1024 * 1024; wipe(home); }
        });

        Harness.test("a store loaded from a file saved without a cap is trimmed too", () -> {
            Path home = home();
            try {
                RagStore fat = new RagStore(home, ONE);
                for (int i = 0; i < 5; i++) fat.ingest("s" + i, "chunk " + i);
                Expect.equal(fat.count(), 5, "no cap, nothing trimmed");
                RagStore.capChunks = 3;
                RagStore trim = new RagStore(home, ONE);   // loads the same file
                Expect.equal(trim.count(), 3, "trimmed on load");
                Expect.isFalse(sources(trim).contains("s0"), "the oldest went first");
                Expect.isTrue(sources(trim).contains("s4"), "the newest stays");
            } finally { RagStore.capChunks = 20_000; wipe(home); }
        });

        Harness.test("a search still answers over what is left", () -> {
            Path home = home();
            RagStore.capChunks = 2;
            try {
                RagStore rag = new RagStore(home, RANKED);
                rag.ingest("filler one", "filler");
                rag.ingest("filler two", "filler");
                rag.ingest("kept", "the answer about the target host");
                List<Map<String, Object>> found = rag.search("the answer about the target host", 5);
                Expect.equal(found.get(0).get("source"), "kept", "the relevant chunk is still reachable");
            } finally { RagStore.capChunks = 20_000; wipe(home); }
        });
    }
}
