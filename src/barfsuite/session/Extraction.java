package barfsuite.session;

import barfsuite.core.HttpMessage;

import java.io.Serializable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A rule that pulls one named value out of a macro's response. */
public final class Extraction implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum From { COOKIE, REGEX, HEADER }

    public String name = "";        // the name this value is remembered under
    public From from = From.REGEX;
    public String pattern = "";     // COOKIE: cookie name; HEADER: header name; REGEX: group 1 (or whole match)

    public Extraction() {}

    public Extraction(String name, From from, String pattern) {
        this.name = name; this.from = from; this.pattern = pattern;
    }

    public String extract(HttpMessage resp, CookieJar jar) {
        if (resp == null || pattern == null || pattern.isEmpty()) return null;
        try {
            switch (from) {
                case HEADER:
                    return resp.header(pattern);
                case COOKIE:
                    for (Cookie c : jar.all()) if (c.name.equals(pattern)) return c.value;
                    return null;
                case REGEX:
                default:
                    barfsuite.core.GuardedPattern g = barfsuite.core.GuardedPattern.sharedSteady(pattern, 0, barfsuite.core.GuardedPattern.LIMIT_MS);
                    java.util.regex.MatchResult r = g.first(resp.bodyText());
                    if (r == null) return null;
                    if (r.groupCount() >= 1) {
            // An optional group (…)? that did not participate returns null even
            // though the regex matched: fall back to the whole match instead of
            // handing back a silent empty.
            return r.group(1) != null ? r.group(1) : r.group(0);
        }
        return r.group(0);
            }
        } catch (Exception e) {
            return null;
        }
    }

    @Override public String toString() { return name + " (" + from + ": " + pattern + ")"; }
}
