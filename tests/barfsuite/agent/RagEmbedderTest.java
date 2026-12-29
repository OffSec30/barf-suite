package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The RAG's local embedder must be deterministic (one vector space for chunks
 * and queries, forever) and lexically sharp on pentest vocabulary - that is
 * what makes rag_search useful offline, without a provider.
 */
public final class RagEmbedderTest {

    public void run() {
        Harness.suite("agent rag local embedder");

        Harness.test("deterministic and unit-normalized", () -> {
            double[] a = RagEmbedder.local("sql injection into outfile mysql");
            double[] b = RagEmbedder.local("sql injection into outfile mysql");
            Expect.isTrue(Math.abs(RagEmbedder.cosine(a, b) - 1.0) < 1e-9, "same text → cosine 1");
            Expect.equal(a.length, RagEmbedder.DIM, "fixed dimensionality");
            double sq = 0;
            for (double x : a) sq += x * x;
            Expect.isTrue(Math.abs(Math.sqrt(sq) - 1.0) < 1e-9, "L2-normalized");
        });

        Harness.test("empty input is a zero vector, not an error", () -> {
            Expect.equal(RagEmbedder.local("").length, RagEmbedder.DIM, "empty → zero vector shape");
            Expect.equal(RagEmbedder.local(null).length, RagEmbedder.DIM, "null → zero vector shape");
        });

        Harness.test("retrieval ordering follows pentest vocabulary", () -> {
            double[] q = RagEmbedder.local("sql injection union select information_schema");
            double[] sqli = RagEmbedder.local(
                    "SQLi UNION: 1 union select null,version() from information_schema.tables -- "
                            + "enumerate tables and columns with information_schema.columns");
            double[] ws = RagEmbedder.local(
                    "WebSocket: handshake Upgrade, origin check, frames JSON, cross-site websocket "
                            + "hijacking, token de autenticação na query string");
            double near = RagEmbedder.cosine(q, sqli);
            double far = RagEmbedder.cosine(q, ws);
            Expect.isTrue(near > far, "query ranks the SQLi chunk above the WebSocket chunk");
        });

        Harness.test("accent folding makes pt-BR spelling equivalent", () -> {
            double[] accented = RagEmbedder.local("injeção de comando");
            double[] plain = RagEmbedder.local("injecao de comando");
            double sim = RagEmbedder.cosine(accented, plain);
            Expect.isTrue(sim > 0.99, "folded accents ≈ same vector");
        });
    }
}
