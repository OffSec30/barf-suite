package barfsuite.core;

import java.io.Serializable;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Suite-wide target scope: include and exclude rules, consulted by every tool,
 * so it lives once here.
 *
 * <p>A rule is one of two kinds. A <b>prefix</b> rule holds a URL prefix such as
 * {@code https://example.com/app} and matches every URL under it, optionally
 * on subdomains too; it is what the site map's "add to scope" and the simple
 * scope table create. An <b>advanced</b> rule holds a regex for each of the
 * protocol, host, port and file, as the original did.
 *
 * <p>Read on proxy connection threads, scan threads and crawler threads while
 * being edited on the event dispatch thread, so the rule lists are copy-on-write.
 * They were plain lists, which meant editing scope while traffic flowed could
 * throw inside a connection and drop the request.
 *
 * <p>Each advanced rule caches its compiled patterns. The scope is consulted
 * several times per request by the proxy, the passive scanner and the crawler,
 * and recompiling three regexes every time was measurable.
 */
public class Scope implements Serializable {
    private static final long serialVersionUID = 1L;

    public static class Rule implements Serializable {
        private static final long serialVersionUID = 1L;
        public boolean enabled = true;
        public String protocol = "any";   // any | http | https
        public String host = "";
        public String port = "";
        public String file = "";

        // A prefix rule: the URL prefix, and whether subdomains of its host count.
        // Null for an advanced (regex) rule.
        public String prefix;
        public boolean subdomains;

        // Compiled forms of the three patterns, rebuilt when the text changes.
        private transient Pattern hostPattern;
        private transient Pattern portPattern;
        private transient Pattern filePattern;
        private transient String compiledHost;
        private transient String compiledPort;
        private transient String compiledFile;

        // The parsed prefix, rebuilt when the text changes.
        private transient String parsedFor;
        private transient String pScheme, pHost, pPath;
        private transient int pPort;

        public Rule() {}
        public Rule(String protocol, String host, String port, String file) {
            this.protocol = protocol; this.host = host; this.port = port; this.file = file;
        }

        /** A prefix rule over {@code prefix}, normalised. Returns null for text that is not a URL. */
        public static Rule prefix(String prefix, boolean subdomains) {
            String p = normalisePrefix(prefix);
            if (p == null) return null;
            Rule r = new Rule();
            r.prefix = p;
            r.subdomains = subdomains;
            return r;
        }

        public boolean isPrefix() { return prefix != null; }

        boolean matches(HttpService svc, String path) {
            if (!enabled) return false;
            if (prefix != null) return matchesPrefix(svc, path);
            if (!"any".equalsIgnoreCase(protocol)) {
                boolean wantSecure = "https".equalsIgnoreCase(protocol);
                if (svc.secure() != wantSecure) return false;
            }
            if (!matchHost(svc.host())) return false;
            if (!matchPort(String.valueOf(svc.port()))) return false;
            if (!matchFile(path == null ? "" : path)) return false;
            return true;
        }

        private synchronized boolean matchesPrefix(HttpService svc, String path) {
            if (!prefix.equals(parsedFor)) parsePrefix();
            if (pHost == null) return false;
            if (pScheme != null && svc.secure() != "https".equals(pScheme)) return false;
            String h = svc.host().toLowerCase(Locale.ROOT);
            if (!h.equals(pHost) && !(subdomains && h.endsWith("." + pHost))) return false;
            if (pPort > 0 && svc.port() != pPort) return false;
            if (pPath.isEmpty() || pPath.equals("/")) return true;
            // A plain prefix, as the reference matches it: /app covers /app,
            // /app/login and /application alike.
            return (path == null ? "/" : path).startsWith(pPath);
        }

        private void parsePrefix() {
            parsedFor = prefix;
            pScheme = null; pHost = null; pPath = ""; pPort = 0;
            try {
                String s = prefix;
                boolean hasScheme = s.contains("://");
                java.net.URI u = new java.net.URI(hasScheme ? s : "http://" + s);
                if (u.getHost() == null) return;
                if (hasScheme && u.getScheme() != null) pScheme = u.getScheme().toLowerCase(Locale.ROOT);
                pHost = u.getHost().toLowerCase(Locale.ROOT);
                pPort = u.getPort() > 0 ? u.getPort()
                        : (pScheme == null ? 0 : ("https".equals(pScheme) ? 443 : 80));
                pPath = u.getRawPath() == null ? "" : u.getRawPath();
            } catch (Exception e) {
                pHost = null;
            }
        }

        private synchronized boolean matchHost(String value) {
            if (host == null || host.isBlank()) return true;
            if (!host.equals(compiledHost)) { hostPattern = compile(host); compiledHost = host; }
            return apply(hostPattern, host, value);
        }

        private synchronized boolean matchPort(String value) {
            if (port == null || port.isBlank()) return true;
            if (!port.equals(compiledPort)) { portPattern = compile(port); compiledPort = port; }
            return apply(portPattern, port, value);
        }

        private synchronized boolean matchFile(String value) {
            if (file == null || file.isBlank()) return true;
            if (!file.equals(compiledFile)) { filePattern = compile(file); compiledFile = file; }
            return apply(filePattern, file, value);
        }

        /** Longest scope regex that is still compiled; longer ones fall back to the literal test. */
        static final int MAX_PATTERN_LENGTH = 500;
        /** Only this many characters of a host or path are ever put to the matcher. */
        static final int MAX_MATCH_INPUT = 512;
        /**
         * The subject cap that also applies to anchored patterns (one carrying
         * {@code $}), which cannot be truncated at {@link #MAX_MATCH_INPUT}
         * without hiding the match. 4096 characters hold any real path or
         * query, and with the widest pattern the guard lets through (two
         * adjacent unbounded repeats) the residual worst case is quadratic
         * over the cap: 4096<sup>2</sup> is about 16 million engine steps, in
         * the milliseconds, on a path long enough to be rare. Run-2 is still
         * not refused for anchored patterns - a hand-written {@code .*.*x$}
         * degrades to a literal test under a refusal, so capping is the
         * cheaper trade.
         */
        static final int MAX_ANCHORED_INPUT = 4096;
        /** The largest {@code {m,n}} repeat a compiled pattern may ask for; bigger ones go literal. */
        static final int MAX_REPEAT = 10_000;

        /**
         * Compile a scope rule's regex under a ReDoS guard. A rule can arrive
         * in an untrusted project file, and a pattern like {@code (a+)+$}
         * makes the regex engine backtrack exponentially over one long path -
         * every request the proxy sees pays for it. Rather than try to prove a
         * pattern safe, the guard refuses the shapes that backtrack badly:
         * a quantifier nested inside a quantified group, an alternation inside
         * a quantified group (the {@code (a|a)*} family), three or more
         * unbounded repeats standing adjacent ({@code .*.*.*}, super-linear
         * without a group), and a bounded repeat asking for more than
         * {@link #MAX_REPEAT} repetitions, whose counting costs memory and
         * compilation time out of proportion. Two adjacent repeats stay
         * allowed, which keeps the common hand-written shapes such as
         * {@code .*id=.*value} working. A refused pattern compiles to null and
         * falls back to the literal comparison below; the refusal is named
         * once per pattern through {@link #setRefusalNotifier}, so the event
         * log says why a rule went literal instead of the rule failing in
         * silence. A compile that fails any other way (an absurd count can
         * exhaust memory or the stack inside the engine) also yields null -
         * the thread and the proxy keep running.
         */
        private static Pattern compile(String pattern) {
            if (pattern == null || pattern.length() > MAX_PATTERN_LENGTH) return null;
            if (refusedShape(pattern)) { refused(pattern); return null; }
            try {
                return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                return null;   // fall back to a literal comparison below
            } catch (Throwable t) {
                // OutOfMemoryError or StackOverflowError from an unreasonably
                // large but legal pattern: the rule goes literal, as refused ones do.
                refused(pattern);
                return null;
            }
        }

        /** Told when the guard refuses a scope pattern, once per pattern by whoever sets it. */
        private static volatile java.util.function.Consumer<String> refusalNotifier;

        /** Register who hears of refused patterns; the suite context alerts them into the event log. */
        public static void setRefusalNotifier(java.util.function.Consumer<String> notifier) { refusalNotifier = notifier; }

        private static void refused(String pattern) {
            java.util.function.Consumer<String> n = refusalNotifier;
            if (n != null) n.accept(pattern);
        }

        /** The pattern shapes the guard refuses, as {@link #compile} documents. */
        static boolean refusedShape(String re) {
            return nestsQuantifiers(re) || quantifiedAlternation(re) || longestRepeatRun(re) >= WILDCARD_RUN_LIMIT
                    || overBoundedRepeat(re);
        }

        /**
         * True when a bounded repeat ({@code {m}}, {@code {m,n}}) asks for
         * more than {@link #MAX_REPEAT} repetitions. The count itself is only
         * linear to run, but the engine pays for it in compilation time and
         * bookkeeping, and a project file can ask for a number with nine
         * digits. A body that does not parse as counts ({@code {,}},
         * {@code {a}} - a literal brace in a loose regex) is not a bounded
         * repeat and passes; a missing close brace does too, since that is a
         * syntax error the compile below handles.
         */
        static boolean overBoundedRepeat(String re) {
            boolean escaped = false;
            for (int i = 0; i < re.length(); i++) {
                char c = re.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '[') {   // a brace in a character class is a literal
                    int close = re.indexOf(']', i);
                    if (close >= 0) { i = close; continue; }
                }
                if (c == '{') {
                    int close = re.indexOf('}', i);
                    if (close < 0) return false;
                    if (boundedTooBig(re.substring(i + 1, close))) return true;
                    i = close;
                }
            }
            return false;
        }

        /** True when the body of a {@code {m,n}} holds a count over {@link #MAX_REPEAT}. */
        private static boolean boundedTooBig(String body) {
            int comma = body.indexOf(',');
            String m = body.substring(0, comma < 0 ? body.length() : comma).trim();
            String n = comma < 0 ? "" : body.substring(comma + 1).trim();
            return countTooBig(m) || countTooBig(n);
        }

        /** True when {@code text} is a decimal count over {@link #MAX_REPEAT}; a non-count is not too big. */
        private static boolean countTooBig(String text) {
            if (text.isEmpty()) return false;
            for (int i = 0; i < text.length(); i++) if (!Character.isDigit(text.charAt(i))) return false;
            // All digits. A count too long for a long is over the cap by definition,
            // which also keeps {@code {99999999999999}} from overflowing the parse.
            try { return Long.parseLong(text) > MAX_REPEAT; } catch (NumberFormatException e) { return true; }
        }

        /** How many unbounded repeats standing adjacent it takes to be refused. */
        static final int WILDCARD_RUN_LIMIT = 3;

        /**
         * True when a quantified group's own body carries a quantifier - the
         * {@code (a+)+}, {@code (a*)*} and {@code (a{2,})+} family that
         * backtracks catastrophically. A simple inspection, not a parse:
         * escapes are honoured, the group head ({@code (?:}, {@code (?=},
         * {@code (?<name>}) is stepped over, and a bounded repeat in the body
         * counts too. The net is cast wider than the provably dangerous - a
         * doubtful pattern just loses its regex, which the literal fallback
         * turns into a plain substring test.
         */
        static boolean nestsQuantifiers(String re) {
            java.util.ArrayDeque<Integer> opens = new java.util.ArrayDeque<>();
            boolean escaped = false;
            for (int i = 0; i < re.length(); i++) {
                char c = re.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '(') { opens.push(i); continue; }
                if (c == ')' && !opens.isEmpty()) {
                    int open = opens.pop();
                    char after = i + 1 < re.length() ? re.charAt(i + 1) : 0;
                    if (after != '+' && after != '*' && after != '{') continue;
                    int bodyStart = open + 1;
                    if (bodyStart < i && re.charAt(bodyStart) == '?') {
                        bodyStart++;
                        while (bodyStart < i && "?<>=!:".indexOf(re.charAt(bodyStart)) >= 0) bodyStart++;
                    }
                    if (hasQuantifier(re, bodyStart, i)) return true;
                }
            }
            return false;
        }

        /** True when the region holds an unescaped quantifier, bounded repeats and optional ones ({@code ?}) included. */
        private static boolean hasQuantifier(String re, int from, int to) {
            boolean escaped = false;
            for (int i = from; i < to; i++) {
                char c = re.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '+' || c == '*' || c == '?') return true;
                if (c == '{') {
                    int close = re.indexOf('}', i);
                    if (close >= 0 && close < to) return true;
                }
            }
            return false;
        }

        /**
         * True when a quantified group's body carries an alternation. The
         * branches can overlap ({@code (a|a)*}, {@code (aa|a)+}), and an
         * engine cannot tell the overlapping from the harmless apart without
         * solving the ambiguity - so any alternation inside a quantified group
         * is refused rather than guessed about.
         */
        static boolean quantifiedAlternation(String re) {
            java.util.ArrayDeque<Integer> opens = new java.util.ArrayDeque<>();
            boolean escaped = false;
            for (int i = 0; i < re.length(); i++) {
                char c = re.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '(') { opens.push(i); continue; }
                if (c == ')' && !opens.isEmpty()) {
                    int open = opens.pop();
                    char after = i + 1 < re.length() ? re.charAt(i + 1) : 0;
                    if (after != '+' && after != '*' && after != '{') continue;
                    int bodyStart = open + 1;
                    if (bodyStart < i && re.charAt(bodyStart) == '?') {
                        bodyStart++;
                        while (bodyStart < i && "?<>=!:".indexOf(re.charAt(bodyStart)) >= 0) bodyStart++;
                    }
                    if (hasAlternation(re, bodyStart, i)) return true;
                }
            }
            return false;
        }

        /** True when the region holds an unescaped alternation bar; a bar inside a character class is literal. */
        private static boolean hasAlternation(String re, int from, int to) {
            boolean escaped = false;
            for (int i = from; i < to; i++) {
                char c = re.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '[') {
                    int close = re.indexOf(']', i);
                    if (close >= 0 && close < to) { i = close; continue; }
                }
                if (c == '|') return true;
            }
            return false;
        }

        /**
         * The longest run of unbounded repeats ({@code x*}, {@code x+},
         * {@code (y)*}, {@code \z+}) standing adjacent in the pattern. Three
         * or more backtrack super-linearly without any group being involved;
         * two stay allowed, since the run is what the guard acts on and
         * stopping at one would refuse ordinary patterns such as
         * {@code .*value=}. Bounded repeats ({@code {m,n}}, {@code ?}) break a
         * run, as does any literal between the repeats.
         */
        static int longestRepeatRun(String re) {
            int run = 0, best = 0;
            int i = 0, n = re.length();
            while (i < n) {
                char c = re.charAt(i);
                boolean quantified;
                if (c == '\\') {                       // an escaped atom: \x
                    i += 2;
                    quantified = unboundedAt(re, i);
                } else if (c == '(') {                 // a group: ( body ), then its quantifier if any
                    int close = matchingClose(re, i);
                    if (close < 0) break;              // unbalanced: stop counting
                    i = close + 1;
                    quantified = unboundedAt(re, i);
                } else if (c == '*' || c == '+' || c == '?' || c == '{') {
                    i += c == '{' ? boundedSpan(re, i) : 1;   // a quantifier of the atom before it, already counted
                    continue;
                } else {                               // a literal atom
                    i++;
                    quantified = unboundedAt(re, i);
                }
                run = quantified ? run + 1 : 0;
                if (run > best) best = run;
            }
            return best;
        }

        /** True when {@code i} sits on an unbounded quantifier ({@code *} or {@code +}). */
        private static boolean unboundedAt(String re, int i) {
            return i < re.length() && (re.charAt(i) == '*' || re.charAt(i) == '+');
        }

        /** The index of the {@code )} that closes the {@code (} at {@code open}, or -1. */
        private static int matchingClose(String re, int open) {
            int depth = 0;
            boolean escaped = false;
            for (int i = open; i < re.length(); i++) {
                char c = re.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '(') depth++;
                else if (c == ')') { depth--; if (depth == 0) return i; }
            }
            return -1;
        }

        /** How far the bounded repeat starting at {@code openBrace} reaches. */
        private static int boundedSpan(String re, int openBrace) {
            int close = re.indexOf('}', openBrace);
            return close < 0 ? re.length() - openBrace : close - openBrace + 1;
        }

        /**
         * Match a compiled rule. An unanchored pattern never sees more than
         * the first {@link #MAX_MATCH_INPUT} characters of the subject: a host
         * or a path has no legitimate tail that long, and capping it bounds
         * the work any surviving pattern can cause. A pattern that carries an
         * anchor ({@code $}) searches for an end, so truncating the subject
         * could hide a match - it runs against a wider {@link
         * #MAX_ANCHORED_INPUT} instead: long enough for any real path or
         * query, short enough that the worst the guard leaves in play (two
         * adjacent repeats, quadratic) stays in the milliseconds even on the
         * rare overlong path. The exponential families are refused outright by
         * the guard, and the literal fallback is a linear scan over the whole
         * value.
         */
        private static boolean apply(Pattern compiled, String source, String value) {
            if (compiled == null) {
                return value.toLowerCase(java.util.Locale.ROOT)
                        .contains(source.toLowerCase(java.util.Locale.ROOT));
            }
            String subject = value == null ? "" : value;
            int cap = anchored(source) ? MAX_ANCHORED_INPUT : MAX_MATCH_INPUT;
            if (subject.length() > cap) subject = subject.substring(0, cap);
            // The subject is traffic an attacker shapes: a pattern that stalls on
            // it must not freeze the proxy thread, so the match runs against
            // deadline text and a rule that cannot decide refuses this subject.
            try {
                return compiled.matcher(DeadlineText.within(subject,
                        barfsuite.core.GuardedPattern.LIMIT_MS)).find();
            } catch (DeadlineText.TimeUp up) {
                return false;
            }
        }

        /** True when the pattern carries an unescaped {@code $}: it means an end, so truncating the subject could hide the match. */
        private static boolean anchored(String source) {
            boolean escaped = false;
            for (int i = 0; i < source.length(); i++) {
                char c = source.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '$') return true;
            }
            return false;
        }

        /**
         * The rule in one readable line: the prefix itself, or for an advanced
         * rule the parts it constrains, such as {@code file matches logout}.
         */
        public String describe() {
            if (prefix != null) return prefix;
            StringBuilder b = new StringBuilder();
            if (!"any".equalsIgnoreCase(protocol)) b.append(protocol).append(" ");
            if (host != null && !host.isBlank()) b.append("host matches ").append(display(host)).append("; ");
            if (port != null && !port.isBlank()) b.append("port ").append(display(port)).append("; ");
            if (file != null && !file.isBlank()) b.append("file matches ").append(display(file)).append("; ");
            String s = b.toString().trim();
            if (s.endsWith(";")) s = s.substring(0, s.length() - 1);
            return s.isEmpty() ? "any URL" : s;
        }

        @Override public String toString() { return describe(); }

        /**
         * The rule as one regex over a whole URL ({@code scheme://host:port/path}),
         * which is how the scan engine takes a scope. A prefix rule converts
         * exactly. An advanced rule's three patterns are matched by search
         * against the host, port and path, so each is embedded between
         * wildcards; a leading {@code ^} or trailing {@code $} on the file
         * pattern keeps its anchoring. Null when the rule is disabled or has no
         * usable host.
         *
         * <p>The ReDoS guard runs on each fragment as it is embedded, but
         * composition can flatten what each fragment passed: bare groups are
         * invisible to the engine, so {@code .*} + {@code (?:.*x)} + {@code .*}
         * is one run of three adjacent unbounded repeats - super-linear - even
         * though the text never shows them standing together. So the finished
         * regex is checked as a whole; if it is refused, it is recomposed with
         * every user fragment a quoted literal, which is linear by
         * construction. The rule keeps working, only matched more narrowly,
         * so - like a refused fragment - this is not an alert-worthy refusal.
         */
        public synchronized String urlRegex() {
            if (!enabled) return null;
            if (prefix != null) {
                if (!prefix.equals(parsedFor)) parsePrefix();
                if (pHost == null) return null;
            }
            String re = composeUrlRegex(false);
            if (re != null && refusedShape(re)) re = composeUrlRegex(true);
            return re;
        }

        /** The whole-URL regex of {@link #urlRegex}; {@code literalFragments} quotes every user fragment into it. */
        private synchronized String composeUrlRegex(boolean literalFragments) {
            if (prefix != null) {
                String scheme = pScheme == null ? "https?" : Pattern.quote(pScheme);
                String hostPart = (subdomains ? "(?:[^/:]+\\.)?" : "") + Pattern.quote(pHost);
                String portPart = pPort > 0 ? "(?::" + pPort + ")?" : "(?::\\d+)?";
                String pathPart = (pPath.isEmpty() || pPath.equals("/"))
                        ? "(?:/.*)?" : Pattern.quote(pPath) + ".*";
                return "(?i)^" + scheme + "://" + hostPart + portPart + pathPart + "$";
            }
            String scheme = "any".equalsIgnoreCase(protocol) ? "https?"
                    : literalFragments ? Pattern.quote(protocol.toLowerCase(Locale.ROOT)) : protocol.toLowerCase(Locale.ROOT);
            String hostPart;
            if (host == null || host.isBlank()) {
                hostPart = "[^/:]+";
            } else {
                boolean head = host.startsWith("^");
                boolean tail = host.endsWith("$") && !host.endsWith("\\$");
                hostPart = (head ? "" : "[^/:]*") + "(?:" + embeddable(host, literalFragments) + ")" + (tail ? "" : "[^/:]*");
            }
            String portPart;
            if (port == null || port.isBlank()) {
                portPart = "(?::\\d+)?";
            } else {
                // A port pattern that admits a default port must also accept a
                // URL that leaves the port out, as the engine writes them.
                boolean dflt = matchPort("80") || matchPort("443");
                portPart = "(?::\\d*(?:" + embeddable(port, literalFragments) + ")\\d*)" + (dflt ? "?" : "");
            }
            String pathPart;
            if (file == null || file.isBlank()) {
                pathPart = "(?:/.*)?";
            } else {
                String f = file;
                boolean head = f.startsWith("^");
                boolean tail = f.endsWith("$") && !f.endsWith("\\$");
                if (head) f = f.substring(1);
                if (tail) f = f.substring(0, f.length() - 1);
                pathPart = "(?=/)" + (head ? "" : ".*") + "(?:" + embeddable(f, literalFragments) + ")" + (tail ? "" : ".*");
            }
            return "(?i)^" + scheme + "://" + hostPart + portPart + pathPart + "$";
        }

        /** A search pattern without its outer anchors, ready to sit inside a group. */
        private static String unanchored(String re) {
            String s = re;
            if (s.startsWith("^")) s = s.substring(1);
            if (s.endsWith("$") && !s.endsWith("\\$")) s = s.substring(0, s.length() - 1);
            return s;
        }

        /**
         * A user pattern ready to be embedded in the engine's whole-URL regex,
         * with the same ReDoS guard the rule compiler applies: a pattern that
         * the guard refuses, or an overlong one, goes in as a quoted literal -
         * the engine matches full URLs, so the shape it must never receive is
         * the one that backtracks exponentially. Unlike a refused rule this is
         * not an alert-worthy refusal: the rule keeps working, only its one
         * fragment is matched literally. With {@code literalFragments} - the
         * recomposition after a refusal of the finished regex - the quote is
         * unconditional.
         */
        private static String embeddable(String re, boolean literalFragments) {
            String s = unanchored(re);
            if (literalFragments) return Pattern.quote(s);
            return s.length() <= MAX_PATTERN_LENGTH && !refusedShape(s) ? s : Pattern.quote(s);
        }
    }

    /**
     * Tidy a typed prefix: trim, add {@code https://} when no scheme was given,
     * lower-case the host and drop a default port. Null when it is not a URL.
     */
    public static String normalisePrefix(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty()) return null;
        try {
            java.net.URI u = new java.net.URI(s.contains("://") ? s : "https://" + s);
            if (u.getHost() == null || u.getHost().isEmpty()) return null;
            String scheme = u.getScheme() == null ? "https" : u.getScheme().toLowerCase(Locale.ROOT);
            int port = u.getPort();
            boolean defaultPort = port <= 0 || (scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80);
            String path = u.getRawPath() == null ? "" : u.getRawPath();
            if (path.equals("/")) path = "";
            return scheme + "://" + u.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port) + path;
        } catch (Exception e) {
            return null;
        }
    }

    private final List<Rule> include = new CopyOnWriteArrayList<>();
    private final List<Rule> exclude = new CopyOnWriteArrayList<>();

    /** A scope starts with nothing included and nothing excluded, as the reference's does. */
    public Scope() {}

    public List<Rule> include() { return include; }
    public List<Rule> exclude() { return exclude; }

    /**
     * Convert a stored scope pattern back to readable text, for display or for
     * seeding a URL field. Rules created automatically from a target wrap the
     * host or path in regex anchors and a {@code \Q...\E} literal quote, so the
     * raw pattern reads {@code ^\Qexample.com\E$}; strip those so the user sees
     * {@code example.com}. A hand-written regex has no {@code \Q...\E} and comes
     * back with only its anchors removed. Hosts and paths never contain the
     * literal text {@code \E}, so the markers can be removed directly.
     */
    public static String display(String pattern) {
        if (pattern == null) return "";
        String s = pattern;
        if (s.startsWith("^")) s = s.substring(1);
        if (s.endsWith("$")) s = s.substring(0, s.length() - 1);
        return s.replace("\\Q", "").replace("\\E", "");
    }

    public boolean isInScope(HttpService svc, String path) {
        if (svc == null) return false;
        boolean in = false;
        for (Rule r : include) if (r.matches(svc, path)) { in = true; break; }
        if (!in) return false;
        for (Rule r : exclude) if (r.matches(svc, path)) return false;
        return true;
    }

    public boolean isInScope(LogEntry e) {
        return e != null && isInScope(e.service(), e.request() == null ? "/" : e.request().path());
    }

    /** The prefix that names a host, or a path below it, as a rule would hold it. */
    public static String prefixFor(HttpService svc, String path, boolean wholeHost) {
        return normalisePrefix(svc.url() + (wholeHost || path == null ? "" : path));
    }

    /** Add an include rule covering a host, or a path prefix below it. */
    public void includeUrl(HttpService svc, String path, boolean wholeHost) {
        String p = prefixFor(svc, path, wholeHost);
        if (p == null) return;
        for (Rule r : include) if (p.equals(r.prefix)) { r.enabled = true; return; }
        include.add(Rule.prefix(p, false));
    }

    /**
     * The prefixes that stand for the site a scan was started on, and for
     * nothing wider: that scheme, host and port. A scan of one port must not
     * put the host's other ports in scope, where another application may be
     * running that nobody asked to have tested.
     *
     * <p>A site on the usual port is covered over http and https alike (ports
     * 80 and 443 only), since the one commonly redirects to the other and
     * both are the same site. A site on a port of its own is that port only.
     */
    public static java.util.List<String> sitePrefixes(HttpService svc) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String own = prefixFor(svc, null, true);
        if (own != null) out.add(own);
        if (svc.port() == (svc.secure() ? 443 : 80)) {
            String other = prefixFor(HttpService.of(svc.host(), svc.secure() ? 80 : 443, !svc.secure()), null, true);
            if (other != null && !out.contains(other)) out.add(other);
        }
        return out;
    }

    /** Include the site a scan was started on: see {@link #sitePrefixes}. */
    public void includeSite(HttpService svc) {
        for (String p : sitePrefixes(svc)) {
            boolean have = false;
            for (Rule r : include) if (p.equals(r.prefix)) { r.enabled = true; have = true; }
            if (!have) include.add(Rule.prefix(p, false));
        }
    }

    public void excludeUrl(HttpService svc, String path, boolean wholeHost) {
        String p = prefixFor(svc, path, wholeHost);
        if (p == null) return;
        for (Rule r : exclude) if (p.equals(r.prefix)) { r.enabled = true; return; }
        exclude.add(Rule.prefix(p, false));
    }

    /**
     * Take a host or path out of scope the way the site map menu means it: an
     * include rule for exactly that prefix is removed; otherwise, when it is
     * in scope through a wider rule, an exclude rule for it is added.
     */
    public void removeUrl(HttpService svc, String path, boolean wholeHost) {
        String p = prefixFor(svc, path, wholeHost);
        if (p == null) return;
        boolean removed = include.removeIf(r -> p.equals(r.prefix));
        if (!removed && isInScope(svc, wholeHost ? "/" : path)) excludeUrl(svc, path, wholeHost);
    }

    public void removeIncludeFor(HttpService svc, String path) {
        include.removeIf(r -> r.matches(svc, path));
    }

    public boolean isEmpty() { return include.isEmpty(); }

    /**
     * Register who hears of scope patterns the ReDoS guard refuses; the
     * notifier is told the pattern text, once per refusal.
     */
    public static void setRefusalNotifier(java.util.function.Consumer<String> notifier) {
        Rule.setRefusalNotifier(notifier);
    }
}
