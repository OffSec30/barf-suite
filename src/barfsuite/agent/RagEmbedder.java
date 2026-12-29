package barfsuite.agent;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * Local deterministic text embedder for the RAG - hashed character n-grams
 * (3..5) plus word tokens over 512 buckets, L2-normalized.
 *
 * Why local: provider embeddings need an embeddings model on the operator's
 * account (Together's serverless tier refused ours) and a network hop per
 * chunk. Pentest KB queries are keyword-heavy ("into outfile", "alg none",
 * "actuator", "xxe"), so lexical n-gram vectors match them well in any language
 * offline, and with a single vector space - chunks and queries are
 * always comparable, no provider state can split the index.
 */
public final class RagEmbedder {

    private RagEmbedder() {}

    /** Vector size (buckets). */
    public static final int DIM = 512;

    /** Hashed n-gram + token vector, L2-normalized; empty string → zero vector. */
    public static double[] local(String text) {
        double[] v = new double[DIM];
        if (text == null) return v;
        String s = fold(text);
        if (s.isEmpty()) return v;
        // char n-grams (3..5) capture prefixes/suffixes/morphology across words
        for (int n = 3; n <= 5; n++) {
            for (int i = 0; i + n <= s.length(); i++) {
                add(v, s.substring(i, i + n), 1.0);
            }
        }
        // whole words weigh more - they are the operator's query terms
        for (String w : s.split("[^a-z0-9]+")) {
            if (w.length() >= 2) add(v, w, 2.0);
        }
        return l2(v);
    }

    /** Cosine similarity helper for tests and diagnostics. */
    public static double cosine(double[] a, double[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return (na == 0 || nb == 0) ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    /** lower-case, accent-folded, punctuation kept inside words. */
    static String fold(String text) {
        String decomposed = Normalizer.normalize(text.toLowerCase(), Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++) {
            char c = decomposed.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue; // accent
            out.append(c);
        }
        // collapse whitespace runs - n-grams should not span them
        List<Character> chars = new ArrayList<>(out.length());
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            chars.add(c <= ' ' ? ' ' : c);
        }
        StringBuilder compact = new StringBuilder(chars.size());
        boolean prevSpace = false;
        for (char c : chars) {
            if (c == ' ') {
                if (prevSpace) continue;
                prevSpace = true;
            } else {
                prevSpace = false;
            }
            compact.append(c);
        }
        return compact.toString().strip();
    }

    /** Two independent multiplicative hashes to 512 buckets (deterministic). */
    private static void add(double[] v, String gram, double weight) {
        long h1 = 0;
        long h2 = 0x9e3779b97f4a7c15L;
        for (int i = 0; i < gram.length(); i++) {
            char c = gram.charAt(i);
            h1 = h1 * 131 + c;
            h2 = (h2 ^ c) * 0x100000001b3L;
        }
        // floorMod (not abs %): Math.abs(Long.MIN_VALUE) is still negative and
        // would index out of bounds
        v[(int) Math.floorMod(h1, DIM)] += weight;
        v[(int) Math.floorMod(h2, DIM)] += weight;
    }

    private static double[] l2(double[] v) {
        double sq = 0;
        for (double x : v) sq += x * x;
        if (sq == 0) return v;
        double norm = Math.sqrt(sq);
        for (int i = 0; i < v.length; i++) v[i] /= norm;
        return v;
    }
}
