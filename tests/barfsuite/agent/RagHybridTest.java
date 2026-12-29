package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Hybrid retrieval: lexical BM25 combined with the vector cosine, the score
 * floor that keeps weak matches out of the context, and the offline fallback -
 * no embedder at all (or a query embed that fails) degrades to pure BM25, the
 * RAG keeps answering.
 */
public final class RagHybridTest {

    /** Every chunk gets the same vector - the vector side is constant, BM25 alone decides the order. */
    private static final RagStore.EmbedFn FLAT = text -> new double[] {1.0};

    /** Query-like texts map to {1,0}; anything with "cvec" maps to a 0.6-angle vector. */
    private static final RagStore.EmbedFn ANGLED = text -> text.contains("cvec")
            ? new double[] {0.6, 0.8}
            : new double[] {1.0, 0.0};

    private static Path home() {
        try { return Files.createTempDirectory("barfsuite-rag-hybrid-"); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static void wipe(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private static List<Object> sources(RagStore rag, String query) {
        return rag.search(query, 1000).stream().map(m -> m.get("source")).toList();
    }

    public void run() {
        Harness.suite("rag hybrid retrieval");

        Harness.test("BM25 ranks the doc holding the term above the doc without it", () -> {
            Path home = home();
            RagStore rag = new RagStore(home, FLAT);   // constant vectors: ranking is lexical
            rag.ingest("without", "spring boot configuration file with defaults");
            rag.ingest("with", "the spring boot actuator endpoint exposes heapdump and env");
            List<Map<String, Object>> found = rag.search("actuator", 5);
            Expect.isTrue(!found.isEmpty(), "the term doc comes back");
            Expect.equal(found.get(0).get("source"), "with", "the doc with the term first");
            Expect.isTrue((Double) found.get(0).get("score") > (Double) found.get(found.size() - 1).get("score"),
                    "lexical match outranks the plain doc");
        });

        Harness.test("hybrid combines a strong vector match with a weak lexical one", () -> {
            Path home = home();
            RagStore rag = new RagStore(home, ANGLED);
            // V: perfect vector match (cosine 1), no query terms at all → combined 0.5
            rag.ingest("vec", "vvec filler");
            // C: 0.6-angle vector plus every query term → normalized BM25 1 → combined 0.5·1 + 0.5·0.6 = 0.8
            rag.ingest("both", "cvec query text here");
            List<Map<String, Object>> found = rag.search("query text here", 5);
            Expect.isTrue(found.size() == 2, "both chunks clear the floor");
            Expect.equal(found.get(0).get("source"), "both", "the combined chunk first");
            double score = (Double) found.get(0).get("score");
            Expect.isTrue(Math.abs(score - 0.8) < 1e-9, "score is exactly 0.5·BM25 + 0.5·cosine: " + score);
            Expect.isTrue((Double) found.get(1).get("score") > 0.4, "vector-only chunk still lands at ~0.5");
        });

        Harness.test("results under the score floor never come back", () -> {
            Path home = home();
            RagStore.minScore = 0.75;   // tighten the floor for the test
            try {
                RagStore rag = new RagStore(home, ANGLED);
                rag.ingest("vec", "vvec filler");   // combined 0.5 - under the tightened floor
                Expect.equal(rag.search("query text here", 5), List.of(), "the 0.5 chunk is dropped");
            } finally { RagStore.minScore = 0.15; }
        });

        Harness.test("the default floor drops orthogonal chunks", () -> {
            Path home = home();
            RagStore rag = new RagStore(home, text -> text.contains("query text here") ? new double[] {1.0, 0.0} : new double[] {0.0, 1.0});
            rag.ingest("far", "unrelated filler words only");   // cosine 0, no query terms → score 0
            Expect.equal(rag.search("query text here", 5), List.of(), "score 0 never comes back");
        });

        Harness.test("no embedder at all → BM25-only offline store", () -> {
            Path home = home();
            RagStore rag = new RagStore(home, null);
            Expect.equal(rag.retrievalMode(), RagStore.RetrievalMode.BM25, "mode is BM25");
            Expect.isTrue(rag.ingest("kb", "sql injection: use into outfile and information_schema") > 0,
                    "chunks ingest without vectors");
            Expect.isTrue(rag.search("into outfile", 5).size() == 1, "lexical-only search still answers");
            Expect.equal(rag.search("completely unrelated terms xyz", 5), List.of(), "no lexical match → nothing");
            List<Map<String, Object>> found = rag.search("into outfile", 5);
            double score = (Double) found.get(0).get("score");
            Expect.isTrue(score >= 0.15, "BM25-only score normalized, above the floor: " + score);
        });

        Harness.test("a query embed failure falls back to BM25 for that query", () -> {
            Path home = home();
            RagStore rag = new RagStore(home, text -> text.equals("actuator") ? null : new double[] {1.0, 0.0});
            rag.ingest("kb", "the actuator endpoint leaks env");
            Expect.equal(rag.retrievalMode(), RagStore.RetrievalMode.HYBRID, "mode still hybrid");
            List<Map<String, Object>> found = rag.search("actuator", 5);   // embed returns null → lexical-only
            Expect.isTrue(found.size() == 1, "the BM25 fallback answered");
            Expect.equal(found.get(0).get("source"), "kb", "right chunk");
        });

        Harness.test("hybridEnabled=false → vector-only scoring", () -> {
            Path home = home();
            RagStore.hybridEnabled = false;
            try {
                RagStore rag = new RagStore(home, text -> text.equals("query text here") || text.startsWith("near ")
                        ? new double[] {1.0, 0.0} : new double[] {0.0, 1.0});
                rag.ingest("near", "near query text here");          // cosine 1 with the query
                rag.ingest("lexical", "lexical query text here too"); // cosine 0 but strong lexical match
                Expect.equal(rag.retrievalMode(), RagStore.RetrievalMode.VECTOR, "mode is vector");
                List<Object> found = sources(rag, "query text here");
                Expect.equal(found, List.of("near"), "only the vector match survives");
            } finally { RagStore.hybridEnabled = true; }
        });

        Harness.test("accent-folded BM25: 'injeção' matches 'injecao'", () -> {
            Path home = home();
            RagStore rag = new RagStore(home, FLAT);
            rag.ingest("kb", "injecao de comando no parametro do sistema operacional");
            List<Map<String, Object>> found = rag.search("injeção de comando", 5);
            Expect.isTrue(found.size() == 1, "folded tokens matched");
            Expect.equal(found.get(0).get("source"), "kb", "right chunk");
        });
    }
}
