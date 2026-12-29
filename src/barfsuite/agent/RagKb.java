package barfsuite.agent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The embedded red team knowledge base for the agent RAG - curated markdown
 * docs shipped as jar resources ({@code barfsuite/agent/kb/*.md}).
 *
 * On boot the docs are extracted to {@code {home}/rag-kb/} and ingested once
 * (marker file {@code .indexed} lists what is already in the store), so
 * {@code rag_search} answers from real methodology before the operator indexes
 * anything of their own. Ingestion needs a working embeddings provider (a
 * network call per chunk), so the seed runs as a daemon and a failed run is
 * retried on the next boot - the marker only records a doc whose chunks
 * actually landed in the store.
 */
public final class RagKb {

    private RagKb() {}

    /** Classpath root of the shipped docs. */
    static final String RESOURCE_ROOT = "/barfsuite/agent/kb/";

    /** Shipped docs, in display order. */
    public static final List<String> FILES = List.of(
            "owasp-testing-methodology.md",
            "sqli-by-technology.md",
            "xss-and-injection.md",
            "auth-jwt-session.md",
            "api-rest-testing.md",
            "soap-xml.md",
            "websocket.md",
            "ip-port-services.md",
            "webshell-postex.md",
            "evidence-and-reporting.md",
            "tool-movement-playbook.md");

    /** Marker file name inside the extraction dir. */
    static final String MARKER = ".indexed";

    /**
     * Extracts every shipped doc to {home}/rag-kb/, ALWAYS overwriting what is
     * on disk: a file left by an older jar must not survive as trusted KB (and
     * a crafted file planted in the dir is not an injection vector). Returns the dir.
     */
    public static Path extract(Path home) throws IOException {
        Path dir = home.resolve("rag-kb");
        Files.createDirectories(dir);
        for (String name : FILES) {
            Files.writeString(dir.resolve(name), loadResource(name), StandardCharsets.UTF_8);
        }
        return dir;
    }

    /**
     * Ingests docs not yet in the marker; returns the number of chunks stored.
     * A doc only enters the marker when its chunks actually landed: new chunks
     * stored, or everything already present (the store dedupes by content hash,
     * so "all duplicates" also means the doc is fully indexed). Embed failures
     * store 0 and skip nothing - those docs will be retried on the next boot.
     */
    public static int ingestMissing(RagStore rag, Path dir) throws IOException {
        Path marker = dir.resolve(MARKER);
        Set<String> done = new HashSet<>();
        if (Files.exists(marker)) {
            for (String line : Files.readAllLines(marker, StandardCharsets.UTF_8)) {
                String t = line.strip();
                if (!t.isEmpty()) done.add(t);
            }
        }
        int total = 0;
        List<String> newlyDone = new ArrayList<>();
        for (String name : FILES) {
            if (done.contains(name)) continue;
            Path file = dir.resolve(name);
            if (!Files.exists(file)) continue;
            RagStore.IngestStats stats = rag.ingestWithStats(name, Files.readString(file, StandardCharsets.UTF_8));
            if (stats.stored > 0 || stats.skipped > 0) {
                total += stats.stored;
                newlyDone.add(name);
            }
        }
        if (!newlyDone.isEmpty()) {
            List<String> lines = new ArrayList<>(done);
            lines.addAll(newlyDone);
            Files.writeString(marker, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        }
        return total;
    }

    /**
     * Re-runs the whole seed: drops the marker, re-extracts the shipped docs
     * and ingests again. Idempotent by construction - the store's content-hash
     * dedupe skips every chunk already in the store, so only chunks that went
     * missing (cap eviction, a cleared store) land again. Returns the number of
     * chunks actually stored.
     */
    public static int reingest(RagStore rag, Path dir) throws IOException {
        Files.deleteIfExists(dir.resolve(MARKER));
        return ingestMissing(rag, dir);
    }

    /** Reads one shipped doc from the classpath (fails loudly - it must ship). */
    static String loadResource(String name) throws IOException {
        try (InputStream in = RagKb.class.getResourceAsStream(RESOURCE_ROOT + name)) {
            if (in == null) throw new IOException("resource KB ausente: " + RESOURCE_ROOT + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
