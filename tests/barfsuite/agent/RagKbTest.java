package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The embedded red team KB ships as classpath resources, extracts to
 * {home}/rag-kb/ and ingests once (marker). The marker is the retry contract:
 * a doc only counts as done when its chunks actually landed - a dead embeddings
 * provider must leave the doc out so the next boot retries.
 */
public final class RagKbTest {

    public void run() {
        Harness.suite("agent rag knowledge base");

        Harness.test("extract writes every shipped doc from the classpath", () -> {
            Path home = tempDir();
            Path dir = RagKbTest.extract(home);
            Expect.equal(dir.getFileName().toString(), "rag-kb", "fixed extraction dir");
            Expect.equal(RagKb.FILES.size(), 11, "eleven shipped docs");
            for (String name : RagKb.FILES) {
                Path file = dir.resolve(name);
                Expect.isTrue(Files.exists(file), "extracted: " + name);
                Expect.isTrue(longEnough(file), "doc non-trivial: " + name);
            }
        });

        Harness.test("ingest indexes the docs and writes the marker", () -> {
            Path home = tempDir();
            Path dir = RagKbTest.extract(home);
            RagStore rag = new RagStore(home, text -> new double[]{text.length(), 1.0});
            int chunks = RagKbTest.ingest(rag, dir);
            Expect.isTrue(chunks >= RagKb.FILES.size(), "every doc yields at least one chunk");
            Expect.equal(rag.count(), chunks, "all chunks landed in the store");
            Expect.isTrue(Files.exists(dir.resolve(RagKb.MARKER)), "marker written");

            List<String> lines = readMarker(dir);
            Expect.equal(lines.size(), RagKb.FILES.size(), "every doc listed in the marker");
        });

        Harness.test("second ingest is a no-op (marker-driven)", () -> {
            Path home = tempDir();
            Path dir = RagKbTest.extract(home);
            RagStore rag = new RagStore(home, text -> new double[]{text.length(), 1.0});
            RagKbTest.ingest(rag, dir);
            int again = RagKbTest.ingest(rag, dir);
            Expect.equal(again, 0, "nothing re-ingested");
        });

        Harness.test("failed embeddings are retried on the next boot", () -> {
            Path home = tempDir();
            Path dir = RagKbTest.extract(home);
            // Provider down: every chunk embeds to an unstoreable vector.
            RagStore dead = new RagStore(home, text -> null);
            Expect.equal(RagKbTest.ingest(dead, dir), 0, "nothing stored");
            Expect.isTrue(!Files.exists(dir.resolve(RagKb.MARKER)), "no marker without chunks");
            // Provider back up: the same docs must now be ingested in full.
            RagStore live = new RagStore(home, text -> new double[]{text.length(), 1.0});
            int chunks = RagKbTest.ingest(live, dir);
            Expect.isTrue(chunks >= RagKb.FILES.size(), "retried and stored");
        });
    }

    private static boolean longEnough(Path file) {
        try {
            return Files.size(file) > 1000;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static List<String> readMarker(Path dir) {
        try {
            return Files.readAllLines(dir.resolve(RagKb.MARKER)).stream()
                    .map(String::strip).filter(s -> !s.isEmpty()).toList();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Path extract(Path home) {
        try {
            return RagKb.extract(home);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static int ingest(RagStore rag, Path dir) {
        try {
            return RagKb.ingestMissing(rag, dir);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Path tempDir() {
        try {
            Path p = Files.createTempDirectory("barf-ragkb-test");
            p.toFile().deleteOnExit();
            return p;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
