package barfsuite.proxy;

import barfsuite.core.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The TLS pass-through list: destinations whose TLS connections the proxy
 * relays untouched instead of intercepting. Use it for hosts that reject the
 * proxy's certificate (pinned mobile apps, update services) or that are simply
 * not of interest; nothing sent over a passed-through connection is visible in
 * the history.
 *
 * <p>An entry is a host with an optional port, {@code host} or
 * {@code host:port}. The host may use {@code *} as a wildcard, and a leading
 * {@code *.} also covers the bare domain. With no port the entry covers every
 * port.
 *
 * <p>Entries a user made by hand are stored and stay across runs. The ones
 * the proxy adds by itself - when automatic add-on is switched on (a
 * preference, off by default) and a client refuses the proxy's certificate -
 * are marked automatic, live for this session only and are never written to
 * the settings: a guess made to keep one connection alive must not outlive
 * the run that made it.
 */
public final class TlsPassThrough {
    private TlsPassThrough() {}

    /** The entries, one per line. */
    public static final String LIST_KEY = "proxy.tls.passthrough";
    /** Add a host to the list by itself when its client refuses the proxy's certificate. */
    public static final String AUTO_ADD_KEY = "proxy.tls.passthrough.autoadd";

    /**
     * The hosts the proxy added by itself, this session only. Automatic
     * entries never reach the settings - only the ones a user made by hand
     * do - and they die with the session: the next run starts with the list
     * the user actually made.
     */
    private static final Set<String> AUTO_ENTRIES = ConcurrentHashMap.newKeySet();

    public static List<String> entries(Settings s) {
        List<String> out = new ArrayList<>();
        for (String line : s.get(LIST_KEY, "").split("\n")) {
            String t = line.trim();
            if (!t.isEmpty()) out.add(t);
        }
        // An automatic entry is active for the session as well, so it shows in
        // the panel and matches like any other.
        for (String a : AUTO_ENTRIES) {
            if (!contains(out, a)) out.add(a);
        }
        return out;
    }

    /**
     * Sets the whole list. Entries made by hand are stored as before; an
     * automatic entry that the list still has stays session-only, and one the
     * list no longer has is retired at once.
     */
    public static void setEntries(Settings s, List<String> entries) {
        List<String> persist = new ArrayList<>();
        List<String> keepAuto = new ArrayList<>();
        for (String e : entries == null ? List.<String>of() : entries) {
            String n = normalise(e);
            if (n.isEmpty()) continue;
            if (contains(AUTO_ENTRIES, n)) {
                if (!contains(keepAuto, n)) keepAuto.add(n);
            } else if (!contains(persist, n)) {
                persist.add(n);
            }
        }
        AUTO_ENTRIES.removeIf(a -> !contains(keepAuto, a));
        s.set(LIST_KEY, String.join("\n", persist));
    }

    public static boolean autoAdd(Settings s) { return s.getBool(AUTO_ADD_KEY, false); }

    /**
     * Add an entry by hand, from the settings panel, unless an existing one
     * already covers it. The entry is stored, as a hand-made one always was.
     * Returns true when added.
     *
     * <p>The proxy's own automatic add is {@link #addAuto}: the two intents
     * are distinct methods rather than one method guessing at its caller from
     * the stack trace, so a caller the guess misreads can never store a
     * session-only guess or silence a deliberate entry.
     */
    public static boolean add(Settings s, String entry) {
        String e = normalise(entry);
        if (e.isEmpty()) return false;
        List<String> cur = entries(s);
        for (String c : cur) if (c.equalsIgnoreCase(e)) return false;
        cur.add(e);
        setEntries(s, cur);
        return true;
    }

    /**
     * The proxy's own add (a client refused the proxy's certificate and
     * automatic add-on is on): an automatic entry, this session only, never
     * stored. Returns true when newly added.
     */
    public static boolean addAuto(Settings s, String entry) {
        return addForSession(s, entry);
    }

    /** An automatic entry, this session only. Returns true when newly added. */
    static boolean addForSession(Settings s, String entry) {
        String e = normalise(entry);
        if (e.isEmpty()) return false;
        if (contains(entries(s), e)) return false;   // already active: nothing to add, no second notice
        AUTO_ENTRIES.add(e);
        return true;
    }

    /** True when the entry is already active, stored or automatic. */
    private static boolean contains(Iterable<String> list, String entry) {
        for (String c : list) if (c.equalsIgnoreCase(entry)) return true;
        return false;
    }

    /** Empties the automatic entries of this session, so each test starts from none. */
    static void clearSessionEntries() {
        AUTO_ENTRIES.clear();
    }

    /**
     * Tidy what the user typed: a pasted URL is reduced to its host and
     * explicit port, and surrounding space is dropped.
     */
    public static String normalise(String entry) {
        if (entry == null) return "";
        String e = entry.trim();
        int scheme = e.indexOf("://");
        if (scheme >= 0) e = e.substring(scheme + 3);
        int slash = e.indexOf('/');
        if (slash >= 0) e = e.substring(0, slash);
        return e.trim();
    }

    /** True when any entry covers the destination. */
    public static boolean matches(List<String> entries, String host, int port) {
        if (host == null) return false;
        for (String e : entries) if (matches(e, host, port)) return true;
        return false;
    }

    static boolean matches(String entry, String host, int port) {
        String e = normalise(entry);
        if (e.isEmpty()) return false;
        String pattern = e;
        // A trailing :digits is a port. A bracketed IPv6 literal keeps its colons.
        int colon = e.lastIndexOf(':');
        if (colon > 0 && colon > e.lastIndexOf(']') && colon < e.length() - 1
                && e.substring(colon + 1).chars().allMatch(Character::isDigit)) {
            try {
                if (Integer.parseInt(e.substring(colon + 1)) != port) return false;
            } catch (NumberFormatException ex) {
                return false;
            }
            pattern = e.substring(0, colon);
        }
        String h = host.toLowerCase();
        String p = pattern.toLowerCase();
        if (p.startsWith("*.") && h.equals(p.substring(2))) return true;
        return wildcard(p, h);
    }

    /** Glob match where {@code *} stands for any run of characters. */
    private static boolean wildcard(String pattern, String text) {
        int p = 0, t = 0, star = -1, mark = 0;
        while (t < text.length()) {
            if (p < pattern.length() && pattern.charAt(p) == '*') { star = p++; mark = t; }
            else if (p < pattern.length() && pattern.charAt(p) == text.charAt(t)) { p++; t++; }
            else if (star >= 0) { p = star + 1; t = ++mark; }
            else return false;
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }
}
