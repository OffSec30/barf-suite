package barfsuite.session;

import barfsuite.core.Bytes;
import barfsuite.core.HttpClient;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A recorded sequence of requests replayed to obtain or refresh a session. Each
 * step carries the cookies gathered so far, so a login flow spanning several
 * requests works, and named values can be extracted from the responses.
 *
 * <p>Extractions are injection points too: a placeholder written as
 * {@code {name}} or {@code {{name}}} anywhere in a later request - its target,
 * headers or body - is replaced by the value an earlier step extracted under
 * that name, so a token captured by the first request reaches the second.
 */
public final class Macro implements Serializable {
    private static final long serialVersionUID = 1L;

    public String name = "";
    public final List<Item> items = new ArrayList<>();
    public final List<Extraction> extractions = new ArrayList<>();

    public Macro() {}
    public Macro(String name) { this.name = name; }

    /** One replayed request, stored as bytes so it is byte-exact. */
    public static final class Item implements Serializable {
        private static final long serialVersionUID = 1L;
        public String host = "";
        public int port;
        public boolean secure;
        public byte[] request = new byte[0];

        public Item() {}
        public Item(HttpService svc, HttpMessage req) {
            host = svc.host(); port = svc.port(); secure = svc.secure();
            request = req.raw().clone();
        }
        public HttpService service() { return new HttpService(host, port, secure); }
        public HttpMessage request()  { return new HttpMessage(request.clone()); }
        @Override public String toString() {
            HttpMessage m = request();
            return m.method() + " " + (secure ? "https://" : "http://") + host + m.path();
        }
    }

    public interface Recorder { void record(HttpService svc, HttpMessage req, HttpMessage resp); }

    /**
     * Replace {@code {name}} and {@code {{name}}} placeholders with the matching
     * extracted values. Names with no value are left as they were, so a request
     * recorded before an extraction existed still replays unchanged.
     *
     * <p>Only the known names are looked for, and longer names first, so
     * braces that belong to the text itself - a JSON body, for instance - are
     * left alone and a name that is a prefix of another never steals it. One
     * pass over the text: a value is never rescanned, so a token that itself
     * contains braces cannot start a second substitution.
     */
    public static String substitute(String text, Map<String, String> values) {
        if (text == null || text.isEmpty() || values == null || values.isEmpty()) return text;
        // Longest names first, so {token} never matches the {token} inside {token2}.
        List<String> names = new ArrayList<>(values.keySet());
        names.sort((a, b) -> b.length() - a.length());
        StringBuilder out = new StringBuilder(text.length() + 32);
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) != '{') { out.append(text.charAt(i++)); continue; }
            String found = null;
            for (String name : names) {
                if (name.isEmpty()) continue;
                if (text.startsWith("{{" + name + "}}", i)) { found = "{{" + name + "}}"; break; }
                if (text.startsWith("{" + name + "}", i))  { found = "{" + name + "}";  break; }
            }
            if (found == null) { out.append(text.charAt(i++)); continue; }
            out.append(values.get(nameOf(found)));
            i += found.length();
        }
        return out.toString();
    }

    /** The name inside a {@code {name}} or {@code {{name}}} placeholder. */
    private static String nameOf(String placeholder) {
        return placeholder.substring(placeholder.startsWith("{{") ? 2 : 1, placeholder.length() - (placeholder.endsWith("}}") ? 2 : 1));
    }

    /**
     * Feed the values gathered so far into a request about to be sent: every
     * {@code {name}} placeholder becomes the value extracted under that name.
     * When the substitution changed the body, Content-Length follows it, so the
     * server still reads the whole body.
     */
    private static void inject(HttpMessage req, Map<String, String> values) {
        if (req == null || values.isEmpty()) return;
        String before = Bytes.str(req.raw());
        String after = substitute(before, values);
        if (after.equals(before)) return;
        req.setRaw(Bytes.bytes(after));
        if (req.hasHeader("Content-Length")) req.updateContentLength();
    }

    /**
     * Replay every item in order, feeding cookies into the jar between steps,
     * replacing extraction placeholders ({@code {name}}) in each request with
     * the values taken from earlier responses, and return the values named by
     * the extraction rules (last response wins on a name clash). A recorder, if
     * given, logs each exchange - with the request as it was sent, placeholders
     * already replaced.
     */
    public Map<String, String> run(CookieJar jar, Recorder recorder) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Item it : items) {
            HttpService svc = it.service();
            HttpMessage req = it.request();
            inject(req, out);
            String merged = jar.headerFor(svc, req, req.header("Cookie"));
            if (merged != null && !merged.isEmpty()) req.setHeader("Cookie", merged);

            HttpClient.Options opt = new HttpClient.Options();
            opt.unpackGzip = true;
            opt.followRedirects = true;
            opt.updateContentLength = false;
            HttpClient.Result r = new HttpClient().send(svc, req, opt);
            if (recorder != null) recorder.record(svc, req, r.response);
            if (!r.ok()) {
                // A failed step (login 500) leaves stale tokens for every
                // extraction below: running the rest of the chain would inject
                // garbage into real requests. Stop the chain, handing back the
                // extractions collected so far.
                return out;
            }

            jar.updateFrom(svc, r.response);
            for (Extraction ex : extractions) {
                String v = ex.extract(r.response, jar);
                if (v != null) out.put(ex.name, v);
            }
        }
        return out;
    }

    @Override public String toString() { return name == null || name.isEmpty() ? "(unnamed macro)" : name; }
}
