package barfsuite.agent;

import barfsuite.core.Debug;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Minimal dependency-free RAG: persisted chunks and retrieval, without an
 * external database:
 * no SQLite, so chunks live in a single JSON file {home}/rag.json
 * ({version: 1, chunks: [{id, source, title, text, vec: [...]}]}) with atomic
 * writes (unique tmp + rename; corrupt file → .bak-<ts> + empty).
 *
 * <p>Chunking is per PARAGRAPH (blank-line separated); a paragraph longer than
 * ~800 chars breaks into sentence sub-chunks. Every chunk carries its source
 * and, when the document opens with a markdown heading, its title.
 *
 * <p>Retrieval is HYBRID: lexical BM25 (k1≈1.2, b≈0.75, lowercase word tokens)
 * combined linearly with the vector cosine - 0.5·min-max-normalized BM25 +
 * 0.5·cosine. Results under {@link #minScore} never come back as context.
 * When embeddings are unavailable (no embedder at all) the store falls back to
 * pure BM25, so the RAG keeps working offline; a query whose embed call fails
 * falls back to BM25 for that query only.
 *
 * <p>Ingest dedupes by content: the SHA-256 of the normalized text is the
 * chunk identity, so a re-ingest of the same KB skips what is already stored
 * (and reports how much was skipped) instead of duplicating it.
 *
 * <p>The store has a hard ceiling - 20,000 chunks or an estimated 50 MB,
 * whichever comes first - and when an ingest pushes it over, the oldest
 * chunks (in ingestion order) are evicted and the eviction is logged.
 *
 * <p>Embeddings come from the injected EmbedFn (the host wires it to the AI
 * provider) - this store never performs network calls itself; an embed
 * failure (AiError) propagates to the caller. A null EmbedFn is
 * legal and means "no embeddings provider": chunks are stored without vectors
 * and retrieval runs BM25-only.
 */
public final class RagStore {

    /** Embeds one text into a vector; provider calls (and their AiError) belong to the host. */
    public interface EmbedFn {
        double[] embed(String text);
    }

    /** How retrieval runs right now - surfaced in the settings page. */
    public enum RetrievalMode { VECTOR, HYBRID, BM25 }

    /** What one ingest did: chunks stored and duplicates skipped (content already in the store). */
    public static final class IngestStats {
        public final int stored;
        public final int skipped;

        IngestStats(int stored, int skipped) {
            this.stored = stored;
            this.skipped = skipped;
        }
    }

    /** Max chars of a chunk (a paragraph ≤ this stays whole). */
    static final int CHUNK_SIZE = 800;

    /** BM25 constants - the classic Okapi defaults. */
    private static final double BM25_K1 = 1.2;
    private static final double BM25_B = 0.75;

    /**
     * Retrieval tuning, package-visible so the tests can tighten them:
     * the lexical weight of the hybrid blend, the minimum combined score a
     * result must reach to come back, and the hybrid switch itself (false →
     * vector-only scoring when an embedder exists).
     */
    static double bm25Weight = 0.5;
    static double minScore = 0.15;
    static boolean hybridEnabled = true;

    /**
     * The store's hard ceiling: 20,000 chunks or an estimated 50 MB, whichever
     * comes first, so one chatty source cannot grow the JSON file without
     * an end. Not final so the tests can tighten them.
     */
    static int capChunks = 20_000;
    static long capBytes = 50L * 1024 * 1024;

    private static final class Chunk {
        final long id;
        final String source;
        final String title;   // doc title (first markdown heading), may be null
        final String text;
        final double[] vec;   // null when there is no embedder - BM25-only chunk
        final String hash;    // SHA-256 of the normalized text - the dedupe key

        // BM25 side, built lazily (chunks are immutable, the cache never invalidates)
        private Map<String, Integer> tf;
        private int tokenCount;

        Chunk(long id, String source, String title, String text, double[] vec, String hash) {
            this.id = id;
            this.source = source;
            this.title = title;
            this.text = text;
            this.vec = vec;
            this.hash = hash;
        }

        Map<String, Integer> tf() {
            if (tf == null) buildTerms();
            return tf;
        }

        int tokenCount() {
            if (tf == null) buildTerms();
            return tokenCount;
        }

        private void buildTerms() {
            List<String> tokens = tokenize(text);
            Map<String, Integer> counts = new HashMap<>();
            for (String t : tokens) counts.merge(t, 1, Integer::sum);
            this.tf = counts;
            this.tokenCount = tokens.size();
        }
    }

    private final Path file;
    private final EmbedFn embedFn;
    private final List<Chunk> chunks = new ArrayList<>();
    /** Hashes of the chunks CURRENTLY in the store - dedupe is against live content only. */
    private final Set<String> seenHashes = new HashSet<>();
    private long nextId = 1;

    public RagStore(Path home, EmbedFn embedFn) {
        this.file = home.resolve("rag.json");
        this.embedFn = embedFn; // null → BM25-only offline mode (no embeddings provider)
        registerUiStore(this);
        try {
            Files.createDirectories(home);
        } catch (IOException e) {
            // load tolerates a missing directory; save retries
        }
        load();
    }

    public synchronized int count() {
        return chunks.size();
    }

    /** {home} dir this store persists into (the settings re-ingest re-seeds the bundled KB there). */
    Path home() {
        return file.getParent();
    }

    /**
     * Splits into chunks, generates embeddings and persists. Returns how many
     * chunks were stored; when that pushes the store over its cap, the oldest
     * chunks are evicted first (and the eviction is logged).
     */
    public synchronized int ingest(String source, String text) {
        return ingestWithStats(source, text).stored;
    }

    /**
     * Same as {@link #ingest(String, String)} with the dedupe report: identical
     * chunks (same SHA-256 of normalized text) already in the store are skipped,
     * and the caller can say how many.
     */
    public synchronized IngestStats ingestWithStats(String source, String text) {
        List<String> parts = chunkText(text);
        String title = titleOf(text);
        int stored = 0;
        int skipped = 0;
        for (String part : parts) {
            String hash = sha256(part);
            if (seenHashes.contains(hash)) {
                skipped++;
                continue;
            }
            double[] vec = null;
            if (embedFn != null) {
                vec = embedFn.embed(part);
                // an empty/non-finite vector is neither storable nor useful - skip
                if (vec == null || vec.length == 0 || !finite(vec)) continue;
            }
            seenHashes.add(hash);
            chunks.add(new Chunk(nextId++, source, title, part, vec, hash));
            stored++;
        }
        if (stored > 0) {
            enforceCap();
            save();
        }
        return new IngestStats(stored, skipped);
    }

    /** Same as search(query, 5) - the default k. */
    public synchronized List<Map<String, Object>> search(String query) {
        return search(query, 5);
    }

    /**
     * Hybrid search: embed query, brute-force cosine over all chunks; lexical
     * BM25 over the same chunks, min-max normalized across the corpus; the
     * combined score is 0.5·BM25 + 0.5·cosine. Without a usable query vector
     * the search collapses to BM25-only (score = normalized BM25). Results
     * under {@link #minScore} are dropped before the top-k is cut.
     */
    public synchronized List<Map<String, Object>> search(String query, int k) {
        if (chunks.isEmpty()) return List.of();
        double[] qv = null;
        if (embedFn != null) {
            qv = embedFn.embed(query);
            if (qv == null || qv.length == 0 || !finite(qv)) qv = null; // provider hiccup → lexical-only query
        }
        double[] lex = bm25Scores(query);
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        for (double s : lex) {
            if (s < lo) lo = s;
            if (s > hi) hi = s;
        }
        List<Map<String, Object>> scored = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            double lexical = hi > lo ? (lex[i] - lo) / (hi - lo) : (hi > 0 ? 1.0 : 0.0);
            double semantic = qv == null || c.vec == null ? 0 : cosine(qv, c.vec);
            double score;
            if (qv == null) {
                score = lexical;                    // BM25-only: no embeddings anywhere
            } else if (!hybridEnabled) {
                score = semantic;                   // vector-only mode
            } else {
                score = bm25Weight * lexical + (1 - bm25Weight) * semantic;
            }
            if (score < minScore) continue;         // below the floor - never context
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", c.source);
            m.put("text", c.text);
            m.put("score", score);
            if (c.title != null) m.put("title", c.title);
            scored.add(m);
        }
        scored.sort((a, b) -> Double.compare((Double) b.get("score"), (Double) a.get("score")));
        int top = Math.max(1, k);
        return new ArrayList<>(scored.subList(0, Math.min(top, scored.size())));
    }

    /** The retrieval mode this store runs with its current configuration. */
    public synchronized RetrievalMode retrievalMode() {
        if (embedFn == null) return RetrievalMode.BM25;
        return hybridEnabled ? RetrievalMode.HYBRID : RetrievalMode.VECTOR;
    }

    // ---- management surface (settings page) ----------------------------------

    /** One line per ingested source: its name, chunk count and rough size (chars). */
    public synchronized List<Map<String, Object>> sourceStats() {
        Map<String, long[]> agg = new LinkedHashMap<>();
        for (Chunk c : chunks) {
            long[] a = agg.computeIfAbsent(c.source, k -> new long[2]);
            a[0]++;
            a[1] += c.text.length();
        }
        List<Map<String, Object>> out = new ArrayList<>(agg.size());
        for (Map.Entry<String, long[]> e : agg.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", e.getKey());
            m.put("chunks", e.getValue()[0]);
            m.put("chars", e.getValue()[1]);
            out.add(m);
        }
        return out;
    }

    /** Totals for the settings page: chunks, sources, estimated bytes, retrieval mode. */
    public synchronized Map<String, Object> stats() {
        long bytes = 0;
        Set<String> sources = new HashSet<>();
        for (Chunk c : chunks) {
            bytes += bytesOf(c);
            sources.add(c.source);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("chunks", (long) chunks.size());
        m.put("sources", (long) sources.size());
        m.put("bytes", bytes);
        m.put("mode", retrievalMode().name());
        return m;
    }

    /** Removes every chunk of one source. true when something was removed. */
    public synchronized boolean deleteSource(String source) {
        if (source == null || source.isEmpty()) return false;
        boolean changed = chunks.removeIf(c -> source.equals(c.source));
        if (!changed) return false;
        syncSeen();
        save();
        return true;
    }

    /** Removes everything - the settings page's explicit "clear all". */
    public synchronized int clearAll() {
        int n = chunks.size();
        if (n == 0) return 0;
        chunks.clear();
        seenHashes.clear();
        save();
        return n;
    }

    // ---- internals ---------------------------------------------------------------

    /**
     * Trims the store back under its caps, oldest chunks first - the list is
     * in ingestion order - and says what went when anything did.
     */
    private void enforceCap() {
        long bytes = 0;
        for (Chunk c : chunks) bytes += bytesOf(c);
        int drop = 0;
        while (chunks.size() - drop > capChunks
                || (chunks.size() - drop > 0 && bytes > capBytes)) {
            bytes -= bytesOf(chunks.get(drop));
            drop++;
        }
        if (drop > 0) {
            chunks.subList(0, drop).clear();
            syncSeen(); // evicted content may be ingested again
            Debug.log("rag store: evicted " + drop + " oldest chunks to stay under its cap ("
                    + capChunks + " chunks or " + capBytes + " bytes)");
        }
    }

    /** The dedupe set tracks exactly the live chunks (evictions/deletions free their hashes). */
    private void syncSeen() {
        seenHashes.clear();
        for (Chunk c : chunks) seenHashes.add(c.hash);
    }

    /** Roughly what a chunk costs on disk: its text, and each vector value as the ~18 characters of a JSON number. */
    private static long bytesOf(Chunk c) {
        return c.source.length() + (c.title == null ? 0 : c.title.length()) + c.text.length()
                + (c.vec == null ? 0 : 18L * c.vec.length) + 48;
    }

    /**
     * Paragraph chunking: text splits on blank lines; each paragraph ≤ 800 chars
     * stays whole; a longer paragraph breaks into sentence sub-chunks (a single
     * sentence beyond the cap is hard-cut). Whitespace collapses inside a chunk,
     * as before. Empty text → no chunks.
     */
    static List<String> chunkText(String text) {
        if (text == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String para : text.replace("\r\n", "\n").split("\n[ \t]*\n+")) {
            String clean = para.replaceAll("\\s+", " ").strip();
            if (clean.isEmpty()) continue;
            if (clean.length() <= CHUNK_SIZE) {
                out.add(clean);
            } else {
                out.addAll(splitLong(clean));
            }
        }
        return out;
    }

    /** Packs sentences of one long paragraph into sub-chunks of up to {@link #CHUNK_SIZE} chars. */
    private static List<String> splitLong(String para) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String sentence : splitSentences(para)) {
            if (sentence.length() > CHUNK_SIZE) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                for (int i = 0; i < sentence.length(); i += CHUNK_SIZE) {
                    out.add(sentence.substring(i, Math.min(i + CHUNK_SIZE, sentence.length())));
                }
                continue;
            }
            if (cur.length() > 0 && cur.length() + 1 + sentence.length() > CHUNK_SIZE) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(sentence);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    /** Naive sentence split: a . ! ? ; : … followed by whitespace ends one. */
    static List<String> splitSentences(String s) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            boolean ender = c == '.' || c == '!' || c == '?' || c == ';' || c == ':' || c == '…';
            if (ender && Character.isWhitespace(s.charAt(i + 1))) {
                String piece = s.substring(start, i + 1).strip();
                if (!piece.isEmpty()) out.add(piece);
                start = i + 1;
            }
        }
        String tail = s.substring(start).strip();
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    /** The doc's title: its first markdown heading (only when it opens the document); null when none. */
    static String titleOf(String text) {
        if (text == null) return null;
        for (String line : text.split("\n")) {
            String t = line.strip();
            if (t.isEmpty()) continue;
            if (t.startsWith("#")) {
                t = t.replaceFirst("^#+", "").strip();
                return t.isEmpty() ? null : t;
            }
            break; // a heading after prose is a section, not the doc title
        }
        return null;
    }

    /** BM25 tokens: lowercase words (accents folded, like the local embedder). */
    static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String w : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.isEmpty()) continue;
            String folded = foldToken(w);
            if (!folded.isEmpty()) out.add(folded);
        }
        return out;
    }

    /** Accent-fold one token (NFD, drop combining marks) - "injeção" matches "injecao". */
    private static String foldToken(String w) {
        String decomposed = Normalizer.normalize(w, Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++) {
            char c = decomposed.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            out.append(c);
        }
        return out.toString();
    }

    /** Raw Okapi BM25 of the query against every chunk, parallel to {@code chunks}. */
    private double[] bm25Scores(String query) {
        double[] out = new double[chunks.size()];
        Set<String> terms = new LinkedHashSet<>(tokenize(query));
        if (terms.isEmpty()) return out;
        int n = chunks.size();
        Map<String, Integer> df = new HashMap<>();
        long totalTokens = 0;
        for (Chunk c : chunks) {
            totalTokens += c.tokenCount();
            Map<String, Integer> tf = c.tf();
            for (String t : terms) if (tf.containsKey(t)) df.merge(t, 1, Integer::sum);
        }
        double avgLen = totalTokens > 0 ? (double) totalTokens / n : 1.0;
        for (int i = 0; i < n; i++) {
            Chunk c = chunks.get(i);
            Map<String, Integer> tf = c.tf();
            int len = c.tokenCount();
            double s = 0;
            for (String t : terms) {
                int f = tf.getOrDefault(t, 0);
                if (f == 0) continue;
                int dfn = df.getOrDefault(t, 0);
                double idf = Math.log(1 + (n - dfn + 0.5) / (dfn + 0.5));
                s += idf * (f * (BM25_K1 + 1)) / (f + BM25_K1 * (1 - BM25_B + BM25_B * len / avgLen));
            }
            out[i] = s;
        }
        return out;
    }

    static double cosine(double[] a, double[] b) {
        if (a == null || b == null) return 0;
        int n = Math.min(a.length, b.length);
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < n; i++) {
            double ai = a[i];
            double bi = b[i];
            dot += ai * bi;
            na += ai * ai;
            nb += bi * bi;
        }
        if (na == 0 || nb == 0) return 0;
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static boolean finite(double[] vec) {
        for (double v : vec) if (!Double.isFinite(v)) return false;
        return true;
    }

    /** Dedupe identity: SHA-256 of the whitespace-normalized text (hex). */
    static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(d.length * 2);
            for (byte b : d) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Same normalization the chunker applies - the hash sees exactly the stored text. */
    static String normalizeForHash(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }

    // ---- settings-page defaults (no delegate wiring needed) ----------------------

    /**
     * The first store constructed in this JVM serves the settings page's RAG
     * panel when the host wiring does not override the new Delegate defaults -
     * in the app that is the one store the wiring creates at boot. Package
     * visible so tests can reset it.
     */
    private static volatile RagStore uiStore;

    static void registerUiStore(RagStore r) {
        if (uiStore == null) uiStore = r;
    }

    static void resetUiStore() {
        uiStore = null;
    }

    public static Map<String, Object> uiStats() {
        RagStore r = uiStore;
        return r == null ? Map.of() : r.stats();
    }

    public static List<Map<String, Object>> uiSources() {
        RagStore r = uiStore;
        return r == null ? List.of() : r.sourceStats();
    }

    public static boolean uiDeleteSource(String source) {
        RagStore r = uiStore;
        return r != null && r.deleteSource(source);
    }

    public static int uiClearAll() {
        RagStore r = uiStore;
        return r == null ? 0 : r.clearAll();
    }

    /** Re-seeds the bundled KB into the live store (dedupe makes it idempotent). */
    public static int uiReingest() {
        RagStore r = uiStore;
        if (r == null) return 0;
        try {
            return RagKb.reingest(r, RagKb.extract(r.home()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- persistence -------------------------------------------------------------

    private void load() {
        if (!Files.isRegularFile(file)) return;
        Map<String, Object> raw = null;
        try {
            raw = AgentJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            raw = null;
        }
        if (raw == null) {
            // Corrupt: keeps the original for audit and starts empty.
            try {
                Files.move(file, file.resolveSibling(file.getFileName() + ".bak-" + System.currentTimeMillis()),
                    StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                // backup is best-effort
            }
            return;
        }
        if (!(raw.get("chunks") instanceof List<?> arr)) return;
        long maxId = 0;
        for (Object o : arr) {
            if (!(o instanceof Map<?, ?> e)) continue;
            // id FIRST (it decides the counter); every later check only skips the
            // line - a malformed entry must never abort the whole load
            long id;
            if (e.get("id") instanceof Number n) {
                id = n.longValue();
            } else {
                id = nextId; // id missing from the file - assigned on load
                nextId++;
            }
            try {
                if (!(e.get("source") instanceof String source) || !(e.get("text") instanceof String text)) continue;
                String title = e.get("title") instanceof String t ? t : null;
                // a BM25-only store has no "vec" key; a PRESENT but corrupt vector skips the chunk
                double[] vec = e.containsKey("vec") ? readVec(e.get("vec")) : null;
                if (e.containsKey("vec") && vec == null) continue;
                chunks.add(new Chunk(id, source, title, text, vec, sha256(normalizeForHash(text))));
                if (id > maxId) maxId = id;
            } catch (RuntimeException bad) {
                continue; // malformed line - skip, the load goes on
            }
        }
        nextId = Math.max(nextId, maxId + 1);
        syncSeen();
        enforceCap();   // a file saved by a build without the cap is trimmed here too
    }

    private static double[] readVec(Object value) {
        if (!(value instanceof List<?> arr) || arr.isEmpty()) return null;
        double[] out = new double[arr.size()];
        for (int i = 0; i < arr.size(); i++) {
            if (!(arr.get(i) instanceof Number n) || !Double.isFinite(n.doubleValue())) return null;
            out[i] = n.doubleValue();
        }
        return out;
    }

    /** Atomic write: unique tmp + rename. Disk errors propagate. */
    private void save() {
        List<Object> arr = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id);
            m.put("source", c.source);
            if (c.title != null) m.put("title", c.title);
            m.put("text", c.text);
            if (c.vec != null) {
                List<Object> vec = new ArrayList<>(c.vec.length);
                for (double v : c.vec) vec.add(v);
                m.put("vec", vec);
            }
            arr.add(m);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", 1);
        payload.put("chunks", arr);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp-" + System.nanoTime());
        try {
            Files.writeString(tmp, AgentJson.value(payload), StandardCharsets.UTF_8);
            move(tmp, file);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignore) {
                // nothing else to do
            }
            throw new UncheckedIOException(e);
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
