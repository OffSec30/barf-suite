package barfsuite.discovery;

import java.util.ArrayList;
import java.util.List;

/**
 * Learns what a target's "not found" page looks like from the plain 404s of a
 * discovery run, so a custom error page served with a 200 is not mistaken for
 * a hit.
 *
 * <p>A baseline is the body's shape: every run of digits collapsed to one
 * marker, every long enough mix of letters and digits that contains a digit
 * collapsed too (a nonce such as {@code a3f9c2e1} is part of the page's
 * furniture, not its text), and whitespace squeezed - so two sightings of the
 * same error template that differ only in the requested URL, an id or a token
 * compare equal. A candidate body counts as a soft 404 when its shape equals
 * a learned one and its raw size is close to that baseline's - the size guard
 * keeps a huge page that happens to normalise to a short error line from
 * matching.
 *
 * <p>Baselines come from the run's own 404 responses; until the first one
 * arrives nothing can match, which is the safe default. The most recent
 * shapes are kept in learning order, the oldest evicted when the cap is
 * reached, so a target that varies its error pages stays tracked. Probes run
 * on several threads, so the small state here is synchronised.
 */
public final class Soft404 {

    /** How many distinct not-found shapes a run keeps at most. */
    public static final int MAX_BASELINES = 32;

    /**
     * A mixed letter-and-digit run shorter than this is ordinary text ("v2",
     * "ipv4"); one this long or longer that also contains a digit reads as a
     * token, id or nonce and collapses in the shape.
     */
    static final int TOKEN_RUN = 6;

    /** One learned not-found page: its shape and the raw length it was seen at. */
    public record Baseline(String shape, int rawLength) {}

    private final List<Baseline> baselines = new ArrayList<>();

    /** Learn a not-found shape from a 404 response body; keeps the most recent shapes, oldest out first. */
    public synchronized void learn(String body) {
        if (body == null || body.isBlank()) return;
        String shape = normalize(body);
        if (shape.isEmpty()) return;
        for (Baseline b : baselines) if (b.shape().equals(shape)) return;   // seen once is enough
        if (baselines.size() >= MAX_BASELINES) baselines.remove(0);         // make room: forget the oldest shape
        baselines.add(new Baseline(shape, body.length()));
    }

    /** Whether a response body looks like the target's learned not-found page. */
    public synchronized boolean matches(String body) {
        if (baselines.isEmpty() || body == null || body.isEmpty()) return false;
        String shape = normalize(body);
        if (shape.isEmpty()) return false;
        for (Baseline b : baselines) {
            if (!b.shape().equals(shape)) continue;
            // Close in raw size too: within 15%, whichever side is longer.
            int seen = b.rawLength();
            if (body.length() * 20 <= seen * 23 && seen * 20 <= body.length() * 23) return true;
        }
        return false;
    }

    /** Whether any not-found shape has been learned yet. */
    public synchronized boolean learned() { return !baselines.isEmpty(); }

    /** The shapes learned so far, for tests and the tracer. */
    public synchronized List<Baseline> baselines() { return new ArrayList<>(baselines); }

    /**
     * A body's shape: whitespace runs collapse to a single space; a run of
     * ASCII digits becomes one {@code #}; and a run of ASCII letters and
     * digits that mixes the two and runs {@value #TOKEN_RUN} characters or
     * longer becomes one {@code #} as well - a nonce, session token or
     * generated id must not stop two sightings of one error template from
     * matching. Runs without a digit stay as they are, so ordinary words are
     * never erased, and short mixes ("v2", "md5") survive because they are
     * usually content, not furniture.
     */
    public static String normalize(String body) {
        if (body == null) return "";
        StringBuilder out = new StringBuilder(body.length());
        boolean space = false;
        int i = 0, n = body.length();
        while (i < n) {
            char c = body.charAt(i);
            if (isAlnum(c)) {
                int j = i;
                boolean digit = false;
                while (j < n && isAlnum(body.charAt(j))) {
                    if (body.charAt(j) >= '0' && body.charAt(j) <= '9') digit = true;
                    j++;
                }
                boolean pureDigits = digit && (j - i) == digitCount(body, i, j);
                if (pureDigits || (digit && j - i >= TOKEN_RUN)) out.append('#');
                else out.append(body, i, j);
                i = j;
                space = false;                       // the run ends the whitespace before it
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                if (!space && out.length() > 0) { out.append(' '); space = true; }
                i++;
                continue;
            }
            space = false;
            out.append(c);
            i++;
        }
        // a trailing squeeze may have left one space at the end
        int end = out.length();
        while (end > 0 && out.charAt(end - 1) == ' ') end--;
        return out.substring(0, end);
    }

    private static boolean isAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static int digitCount(String s, int from, int to) {
        int d = 0;
        for (int k = from; k < to; k++) if (s.charAt(k) >= '0' && s.charAt(k) <= '9') d++;
        return d;
    }
}
