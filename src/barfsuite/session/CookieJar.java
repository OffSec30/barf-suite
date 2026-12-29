package barfsuite.session;

import barfsuite.core.Debug;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The suite-wide cookie jar. Every tool that sends through the session hook
 * feeds its responses here, so cookies observed in the proxy are available to
 * Repeater and Intruder without the tester copying them by hand.
 */
public final class CookieJar implements Serializable {
    private static final long serialVersionUID = 1L;

    private final Map<String, Cookie> cookies = new LinkedHashMap<>();

    public synchronized void set(Cookie c) {
        if (c == null || c.name == null || c.name.isEmpty()) return;
        cookies.put(c.key(), c);
        // A max-age/expiry past (or an unparsable obsolete Expires date that
        // landed as "never expires") must not squat in the jar forever: drop
        // every expired entry here, so set() cleans as it writes.
        long now = System.currentTimeMillis();
        cookies.values().removeIf(k -> k.expires > 0 && k.expires < now);
    }

    public synchronized void remove(Cookie c) { if (c != null) cookies.remove(c.key()); }
    public synchronized void clear() { cookies.clear(); }
    public synchronized List<Cookie> all() { return new ArrayList<>(cookies.values()); }
    public synchronized int size() { return cookies.size(); }

    /** Store every Set-Cookie from a response against the host that sent it. */
    public synchronized void updateFrom(HttpService svc, HttpMessage resp) {
        if (svc == null || resp == null) return;
        for (String line : resp.headerLines()) {
            if (line.toLowerCase(Locale.ROOT).startsWith("set-cookie:")) {
                Cookie c = parseSetCookie(line.substring("set-cookie:".length()).trim(), svc.host());
                if (c != null) set(c);
            }
        }
    }

    // The Public Suffix List, kept as a resource: a Domain attribute that names
    // a public suffix (com, co.uk, github.io) would otherwise let a host on one
    // registrable domain set a cookie every other host on it reads.
    private static final Psl PSL = loadPsl();

    private static final class Psl {
        final java.util.Set<String> exact, wildcard, exception;
        Psl(java.util.Set<String> e, java.util.Set<String> w, java.util.Set<String> x) { exact = e; wildcard = w; exception = x; }
    }

    private static Psl loadPsl() {
        java.util.Set<String> exact = new java.util.HashSet<>();
        java.util.Set<String> wildcard = new java.util.HashSet<>();
        java.util.Set<String> exception = new java.util.HashSet<>();
        try (java.io.InputStream in = CookieJar.class.getResourceAsStream("/barfsuite/core/psl.dat")) {
            if (in == null) { Debug.error("public suffix list missing from resources", null); return new Psl(exact, wildcard, exception); }
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                String s = line.strip();
                if (s.isEmpty() || s.startsWith("//")) continue;
                if (s.startsWith("!")) exception.add(s.substring(1).toLowerCase(Locale.ROOT));
                else if (s.startsWith("*.")) addPslEntry(wildcard, s.substring(2));
                else addPslEntry(exact, s);
            }
        } catch (Exception e) { Debug.error("could not read the public suffix list", e); }
        return new Psl(exact, wildcard, exception);
    }

    /** Hosts arrive punycode-encoded (java.net.URI never decodes IDN): each
     *  unicode entry also carries its ASCII (xn--) form. */
    private static void addPslEntry(java.util.Set<String> into, String s) {
        s = s.toLowerCase(Locale.ROOT);
        into.add(s);
        if (s.chars().anyMatch(c -> c > 127)) {
            try { into.add(java.net.IDN.toASCII(s)); } catch (Exception ignored) { }
        }
    }

    /** True when d is a public suffix: an exact entry, a wildcard over its parent
     *  (*.compute.amazonaws.com makes every one-label child public), or d itself
     *  standing under an exception rule. */
    private static boolean isPublicSuffix(String d) {
        if (d == null || d.isEmpty()) return false;
        if (PSL.exception.contains(d)) return false;
        if (PSL.exact.contains(d)) return true;
        int dot = d.indexOf('.');
        if (dot <= 0 || dot == d.length() - 1) return false;
        return PSL.wildcard.contains(d.substring(dot + 1));
    }

    private static Cookie parseSetCookie(String v, String host) {
        String[] parts = v.split(";");
        if (parts.length == 0) return null;
        if (host == null || host.isEmpty()) return null;   // no origin, no scope: nothing to attach
        int eq = parts[0].indexOf('=');
        if (eq < 0) return null;
        Cookie c = new Cookie();
        c.name = parts[0].substring(0, eq).trim();
        c.value = parts[0].substring(eq + 1).trim();
        String domainAttr = null;
        c.path = "/";
        for (int i = 1; i < parts.length; i++) {
            String a = parts[i].trim();
            String al = a.toLowerCase(Locale.ROOT);
            if (al.startsWith("domain=")) domainAttr = a.substring(7).trim();
            else if (al.startsWith("path=")) c.path = a.substring(5).trim();
            else if (al.equals("secure")) c.secure = true;
            else if (al.startsWith("max-age=")) {
                try {
                    long ma = Long.parseLong(a.substring(8).trim());
                    // max-age <= 0 deletes the cookie; a huge one saturates instead
                    // of wrapping the product negative and squatting forever.
                    c.expires = ma <= 0 ? 1L : (ma > 1_000_000_000L ? Long.MAX_VALUE
                            : System.currentTimeMillis() + ma * 1000L);
                } catch (Exception ignored) {}
            } else if (al.startsWith("expires=")) {
                String when = a.substring(8).trim();
                try {
                    c.expires = java.time.ZonedDateTime.parse(when,
                            java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                } catch (Exception rfc1123) {
                    // Sites send zone names the strict RFC parser refuses: try
                    // again with the zone normalized, else it lands as "never
                    // expires" and the cookie squats in the jar forever.
                    try {
                        // "\s" in a Java string is one literal space, not the regex class:
                        // the suffix is stripped and a proper " GMT" put back, so a
                        // trailing "Z" (no space) also parses instead of freezing the cookie.
                        c.expires = java.time.ZonedDateTime.parse(
                                when.replaceFirst("(?i)\\s*(UTC|GMT|Z)$", " GMT"),
                                java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                    } catch (Exception ignored) {}
                }
            }
        }
        String d = domainAttr == null ? null : (domainAttr.startsWith(".") ? domainAttr.substring(1) : domainAttr);
        if (d != null && (d.isEmpty() || isPublicSuffix(d))) {
            c.domain = host;
            c.hostOnly = true;   // RFC 6265: a public suffix is ignored; the cookie stays host-only
        } else if (d != null) {
            boolean hostIsIp = host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
            boolean same = hostIsIp ? host.equalsIgnoreCase(d)
                    : (host.equalsIgnoreCase(d)
                       || host.toLowerCase(Locale.ROOT).endsWith("." + d.toLowerCase(Locale.ROOT)));
            if (!same) return null;
            c.domain = d;
        } else {
            c.domain = host;
            c.hostOnly = true;
        }
        return c.name.isEmpty() ? null : c;
    }

    /**
     * The Cookie header value for a request: jar cookies that match the host and
     * path, merged over any cookies already on the request (jar wins on a clash).
     * Returns null when nothing from the jar applies and the request had none.
     */
    public synchronized String headerFor(HttpService svc, HttpMessage req, String existingCookie) {
        LinkedHashMap<String, String> merged = new LinkedHashMap<>();
        if (existingCookie != null) {
            for (String p : existingCookie.split(";")) {
                String t = p.trim();
                if (t.isEmpty()) continue;
                int eq = t.indexOf('=');
                if (eq < 0) merged.put(t, "");
                else merged.put(t.substring(0, eq).trim(), t.substring(eq + 1).trim());
            }
        }
        String path = req == null ? "/" : req.path();
        boolean anyFromJar = false;
        for (Cookie c : cookies.values()) {
            if (c.matches(svc, path)) { merged.put(c.name, c.value); anyFromJar = true; }
        }
        if (!anyFromJar && existingCookie == null) return null;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : merged.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }
}
