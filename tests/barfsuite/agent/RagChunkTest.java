package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Paragraph chunking: blank-line separated paragraphs, each ≤ ~800 chars; a
 * longer paragraph breaks into sentence sub-chunks; the source stays attached
 * and a markdown title is carried into the chunks and the search results.
 */
public final class RagChunkTest {

    private static Path home() {
        try { return Files.createTempDirectory("barfsuite-rag-chunk-"); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static void wipe(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    /** N sentences, each well over a dozen chars - enough to blow past 800 chars. */
    private static String longParagraph(int sentences) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sentences; i++) {
            if (i > 0) sb.append(' ');
            sb.append("Sentence number ").append(i).append(" explains a step of the methodology in detail.");
        }
        return sb.toString();
    }

    public void run() {
        Harness.suite("rag paragraph chunking");

        Harness.test("a short paragraph stays whole", () -> {
            List<String> parts = RagStore.chunkText("hello world");
            Expect.equal(parts, List.of("hello world"), "one chunk, unmodified");
        });

        Harness.test("blank-line paragraphs become separate chunks, in order", () -> {
            List<String> parts = RagStore.chunkText("first paragraph here\n\nsecond one follows\n\nthird");
            Expect.equal(parts, List.of("first paragraph here", "second one follows", "third"), "3 paragraphs → 3 chunks");
        });

        Harness.test("a paragraph longer than the cap breaks into sentence sub-chunks", () -> {
            String para = longParagraph(40);   // ~3000 chars
            List<String> parts = RagStore.chunkText(para);
            Expect.isTrue(parts.size() >= 3, "several sub-chunks: " + parts.size());
            for (String p : parts) {
                Expect.isTrue(p.length() <= RagStore.CHUNK_SIZE, "each ≤ 800 chars");
            }
            // every sentence survives: joining the sub-chunks rebuilds the paragraph
            Expect.equal(String.join(" ", parts), para, "no sentence lost at the seams");
        });

        Harness.test("one oversized sentence is hard-cut at the cap", () -> {
            String para = "x".repeat(1000);
            List<String> parts = RagStore.chunkText(para);
            Expect.equal(parts.size(), 2, "800 + 200");
            Expect.equal(parts.get(0).length(), RagStore.CHUNK_SIZE, "first piece at the cap");
            Expect.equal(parts.get(1).length(), 200, "the tail");
        });

        Harness.test("empty text yields no chunks (nothing is ingested)", () -> {
            Expect.equal(RagStore.chunkText(null), List.of(), "null → none");
            Expect.equal(RagStore.chunkText("   \n \n  "), List.of(), "blank → none");
        });

        Harness.test("the doc title rides on the chunks and the search results", () -> {
            Path home = home();
            try {
                RagStore rag = new RagStore(home, text -> new double[] {1.0, 0.0});
                rag.ingest("metodologia.md", "# Metodologia OWASP\n\nactuator endpoint exposure details");
                Expect.isTrue(rag.count() >= 2, "heading and body chunked");
                List<Map<String, Object>> found = rag.search("actuator", 5);
                Expect.isTrue(!found.isEmpty(), "body chunk found");
                Expect.equal(found.get(0).get("title"), "Metodologia OWASP", "title on the result");
            } finally { wipe(home); }
        });

        Harness.test("a heading after prose is a section, not the doc title", () -> {
            Expect.isNull(RagStore.titleOf("prose first line\n# Section Heading"), "no title after prose");
            Expect.isNull(RagStore.titleOf("no headings at all"), "no heading → no title");
            Expect.isNull(RagStore.titleOf(null), "null → no title");
        });

        Harness.test("paragraph whitespace collapses inside a chunk", () -> {
            List<String> parts = RagStore.chunkText("one   spaced\t paragraph\n\nnext");
            Expect.equal(parts.get(0), "one spaced paragraph", "normalized");
        });
    }
}
