package barfsuite.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The REST API of Settings &gt; Suite &gt; REST API: other tools start scans,
 * follow their progress and read issues and traffic over HTTP.
 *
 * Paths are {@code /v0.1/...}, or {@code /<api key>/v0.1/...} when keys are
 * required. The service only ever listens on the address in the service URL,
 * which is the loopback address unless changed, and it has no access beyond
 * what the endpoints below give.
 *
 * <pre>
 * GET  /v0.1/                                   this list of endpoints
 * GET  /v0.1/knowledge_base/issue_definitions   every kind of issue reported so far
 * POST /v0.1/scan                               {"urls": ["http://..."], "audit": true}; 201 with the task id in Location
 * GET  /v0.1/scan/{task id}                     the scan's status, counts and the issues found on its hosts
 * GET  /v0.1/issues                             every issue in the project
 * GET  /v0.1/history?limit=N                    the newest N requests of the history (100 unless given)
 * </pre>
 *
 * <p>Two things guard the service from a web page: every request must carry a
 * Host header naming this machine (127.0.0.1, localhost or [::1], which keeps
 * a rebound DNS name out), and every request that changes state must carry
 * the header {@code X-Barf-Suite: 1}, which a cross-origin page cannot add
 * without the service answering a CORS preflight - which it never does.
 * When keys are switched off ({@code rest.noKey}) the boot says so once,
 * loudly, because any local program can then use the API.
 */
public final class RestApi {

    public static final String RUNNING = "rest.running", URL = "rest.url", NO_KEY = "rest.noKey", KEYS = "rest.keys";
    /** When on, POST /v0.1/scan refuses URLs outside the project's target scope. Off by default. */
    public static final String SCOPE_ONLY = "rest.scan.scopeOnly";
    /**
     * Where scans started here are also kept, so a task id still answers after
     * the suite has been restarted: one row per scan, holding the id, the task
     * number the scan starts after, when it started, and the URLs.
     */
    public static final String SCANS = "rest.scans";
    /** The most recent scans the settings remember; past this the oldest rows go. */
    private static final int SCANS_KEPT = 200;
    /** The most URLs one POST /scan may set going; past this the rest are dropped. */
    private static final int MAX_URLS_PER_SCAN = 25;
    /** The longest URL taken, in characters (bytes for the ASCII URLs expected here); longer is cut. */
    private static final int MAX_URL_LENGTH = 2048;
    public static final String DEFAULT_URL = "http://127.0.0.1:1337";

    private final SuiteContext ctx;
    private volatile ServerSocket server;
    private volatile String boundTo = "";
    private volatile String problem = "";

    /** The scans started here: task id to the URLs asked for and the first task number that belongs to it. */
    private record Started(List<String> urls, int afterTask, long at) {}
    private final Map<Integer, Started> scans = new ConcurrentHashMap<>();
    private final AtomicInteger nextScan = new AtomicInteger(1);

    /** Header a request that changes state must carry; a cross-origin page cannot add it without a preflight. */
    public static final String MUTATION_HEADER = "X-Barf-Suite";

    /** Said once per boot, when the API answers without a key. */
    private volatile boolean noKeyWarned;

    public RestApi(SuiteContext ctx) {
        this.ctx = ctx;
        ctx.settings().addListener(key -> { if (key != null && (key.equals(RUNNING) || key.equals(URL))) sync(); });
    }

    /** Why the service is not running although asked to, or empty. */
    public String problem() { return problem; }
    public boolean running() { return server != null; }

    /** Start, stop or move the service so that it is as the settings say. */
    public synchronized void sync() {
        boolean want = ctx.settings().getBool(RUNNING, false);
        String url = ctx.settings().get(URL, DEFAULT_URL);
        if (server != null && (!want || !url.equals(boundTo))) {
            try { server.close(); } catch (IOException ignored) { }
            server = null;
        }
        problem = "";
        if (!want || server != null) return;
        try {
            URI u = URI.create(url.trim());
            int port = u.getPort() < 0 ? 1337 : u.getPort();
            ServerSocket s = new ServerSocket(port, 50, InetAddress.getByName(u.getHost() == null ? "127.0.0.1" : u.getHost()));
            server = s;
            boundTo = url;
            Thread t = new Thread(() -> accept(s), "rest-api");
            t.setDaemon(true);
            t.start();
            ctx.alert("rest api", "listening on " + url);
            warnNoKeyOnce();
        } catch (Exception e) {
            problem = String.valueOf(e.getMessage());
            ctx.alert("rest api", "could not listen on " + url + ": " + e.getMessage());
        }
    }

    /** The port the service is listening on, or -1; a service URL with port 0 gets one from the system. */
    public int port() { ServerSocket s = server; return s == null ? -1 : s.getLocalPort(); }

    private static final java.util.concurrent.atomic.AtomicInteger BUSY =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_CONCURRENT = 64;

    private void accept(ServerSocket s) {
        while (!s.isClosed()) {
            try {
                Socket c = s.accept();
                if (BUSY.get() >= MAX_CONCURRENT) {
                    try (c) {
                        c.getOutputStream().write(("HTTP/1.1 503 Service Unavailable\r\n"
                                + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes());
                    } catch (IOException refuse) { /* the client hung up */ }
                    continue;
                }
                BUSY.incrementAndGet();
                Thread t = new Thread(() -> {
                    try { serve(c); } finally { BUSY.decrementAndGet(); }
                }, "rest-api-request");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket c) {
        try (c) {
            c.setSoTimeout(15_000);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b, state = 0;
            while (state < 4 && (b = in.read()) >= 0) {
                head.write(b);
                state = (b == '\r' && (state == 0 || state == 2)) || (b == '\n' && (state == 1 || state == 3)) ? state + 1 : (b == '\r' ? 1 : 0);
                if (head.size() > 64 * 1024) break;
            }
            HttpMessage req = new HttpMessage(head.toByteArray());
            int length = 0;
            try { length = Integer.parseInt(String.valueOf(req.header("Content-Length")).trim()); } catch (NumberFormatException ignored) { }
            length = Math.max(0, Math.min(length, 1024 * 1024));
            byte[] body = in.readNBytes(length);
            String[] answer = handle(req.method(), req.requestTarget(), new String(body, StandardCharsets.UTF_8), req);
            byte[] out = answer[1].getBytes(StandardCharsets.UTF_8);
            StringBuilder h = new StringBuilder("HTTP/1.1 ").append(answer[0]).append("\r\n")
                    .append("Content-Type: application/json; charset=utf-8\r\n")
                    .append("Content-Length: ").append(out.length).append("\r\n")
                    .append("X-Content-Type-Options: nosniff\r\n")
                    .append("Connection: close\r\n");
            if (answer.length > 2) h.append("Location: ").append(answer[2]).append("\r\n");
            OutputStream os = c.getOutputStream();
            os.write(h.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
            os.write(out);
            os.flush();
        } catch (Exception e) {
            Debug.error("rest api request failed", e);
        }
    }

    /** One request, without its headers: the entry the tests use. The socket path always goes through the checked form. */
    String[] handle(String method, String target, String body) {
        return handle(method, target, body, null);
    }

    /**
     * One request with its headers: the status line's code and text, the JSON
     * body, and for a new scan its Location. A request that arrives over the
     * socket ({@code req} non-null) is first held to the two web-page guards:
     * its Host header must name this machine, and one that changes state must
     * carry {@code X-Barf-Suite: 1}.
     */
    String[] handle(String method, String target, String body, HttpMessage req) {
        String path = target == null ? "/" : target;
        String query = "";
        int q = path.indexOf('?');
        if (q >= 0) { query = path.substring(q + 1); path = path.substring(0, q); }
        List<String> parts = new ArrayList<>();
        for (String p : path.split("/")) if (!p.isEmpty()) parts.add(p);

        boolean open = ctx.settings().getBool(NO_KEY, false);
        if (req != null) {
            String host = hostOf(req.header("Host"));
            if (!isLoopbackName(host) && (host == null || !host.equalsIgnoreCase(boundHost()))) {
                return error("400 Bad Request", "The Host header must name this machine: "
                        + "127.0.0.1, localhost or [::1].");
            }
            if (mutating(method) && !"1".equals(trimmed(req.header(MUTATION_HEADER)))) {
                return error("403 Forbidden", "A request that changes state must carry the header \""
                        + MUTATION_HEADER + ": 1\".");
            }
            if (open) warnNoKeyOnce();
        }
        if (!parts.isEmpty() && !parts.get(0).equals("v0.1")) {
            if (!open && !validKey(parts.get(0))) return error("401 Unauthorized", "The API key is not valid.");
            parts.remove(0);
        } else if (!open) {
            return error("401 Unauthorized", "An API key is required: /<api key>/v0.1/...");
        }
        if (parts.isEmpty() || !parts.get(0).equals("v0.1")) return error("404 Not Found", "Unknown path. The API is under /v0.1/.");
        parts.remove(0);
        String what = String.join("/", parts);
        boolean get = "GET".equalsIgnoreCase(method), post = "POST".equalsIgnoreCase(method);

        if (what.isEmpty()) {
            if (!get) return error("405 Method Not Allowed", "Use GET.");
            return ok("{\"version\":\"0.1\",\"endpoints\":["
                    + "{\"method\":\"GET\",\"path\":\"/v0.1/knowledge_base/issue_definitions\"},"
                    + "{\"method\":\"POST\",\"path\":\"/v0.1/scan\"},"
                    + "{\"method\":\"GET\",\"path\":\"/v0.1/scan/{task_id}\"},"
                    + "{\"method\":\"GET\",\"path\":\"/v0.1/issues\"},"
                    + "{\"method\":\"GET\",\"path\":\"/v0.1/history\"}]}");
        }
        if (what.equals("knowledge_base/issue_definitions")) {
            if (!get) return error("405 Method Not Allowed", "Use GET.");
            Map<String, Issue> kinds = new LinkedHashMap<>();
            for (Issue i : ctx.issues()) kinds.putIfAbsent(i.title(), i);
            StringBuilder sb = new StringBuilder("[");
            for (Issue i : kinds.values()) {
                if (sb.length() > 1) sb.append(',');
                sb.append("{\"name\":").append(str(i.title())).append(",\"issue_type_id\":").append(i.moduleId())
                  .append(",\"description\":").append(str(i.background())).append(",\"remediation\":").append(str(i.remediation()))
                  .append(",\"references\":").append(str(i.references())).append('}');
            }
            return ok(sb.append(']').toString());
        }
        if (what.equals("issues")) {
            if (!get) return error("405 Method Not Allowed", "Use GET.");
            return ok(issues(ctx.issues()));
        }
        if (what.equals("history")) {
            if (!get) return error("405 Method Not Allowed", "Use GET.");
            int limit = 100;
            Matcher m = Pattern.compile("(?:^|&)limit=(\\d{1,6})").matcher(query);
            if (m.find()) limit = Integer.parseInt(m.group(1));
            List<LogEntry> all = ctx.store().all();
            StringBuilder sb = new StringBuilder("[");
            for (int i = Math.max(0, all.size() - limit); i < all.size(); i++) {
                LogEntry e = all.get(i);
                if (sb.length() > 1) sb.append(',');
                HttpMessage rq = e.request(), rp = e.response();
                sb.append("{\"tool\":").append(str(e.tool())).append(",\"url\":").append(str(e.service().url() + (rq == null ? "" : rq.requestTarget())))
                  .append(",\"method\":").append(str(rq == null ? "" : rq.method()))
                  .append(",\"status\":").append(rp == null ? 0 : rp.statusCode())
                  .append(",\"length\":").append(rp == null ? 0 : rp.length())
                  .append(",\"time\":").append(e.time() == null ? 0 : e.time().getTime()).append('}');
            }
            return ok(sb.append(']').toString());
        }
        if (what.equals("scan")) {
            if (!post) return error("405 Method Not Allowed", "Use POST.");
            if (!ctx.canScan()) return error("503 Service Unavailable", "The scanner is not ready yet.");
            List<String> urls = new ArrayList<>();
            Matcher list = Pattern.compile("\"urls\"\\s*:\\s*\\[(.*?)\\]", Pattern.DOTALL).matcher(body);
            if (list.find()) {
                Matcher one = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(list.group(1));
                while (one.find()) urls.add(one.group(1).replace("\\/", "/"));
            }
            if (urls.isEmpty()) return error("400 Bad Request", "Specify the URLs to scan: {\"urls\": [\"http://example.test/\"]}");
            // Hygiene on the one endpoint that reaches out. A control
            // character in a URL is never meant by a client that means well -
            // it can split log lines or smuggle a request through a target
            // that echoes the URL - so the POST is refused with a clear
            // message. The count and the length are clamped so one POST
            // cannot set the shape of the scan queue or hand the engine a
            // megabyte-long target.
            for (String u : urls) {
                for (int i = 0; i < u.length(); i++) {
                    if (u.charAt(i) < 0x20) return error("400 Bad Request",
                            "URLs must not contain control characters (below U+0020): " + str(u));
                }
            }
            if (urls.size() > MAX_URLS_PER_SCAN) urls = new ArrayList<>(urls.subList(0, MAX_URLS_PER_SCAN));
            for (int i = 0; i < urls.size(); i++) {
                String u = urls.get(i);
                if (u.length() > MAX_URL_LENGTH) urls.set(i, u.substring(0, MAX_URL_LENGTH));
            }
            for (String u : urls) {
                String l = u.toLowerCase(Locale.ROOT);
                if (!(l.startsWith("http://") || l.startsWith("https://"))) return error("400 Bad Request", "Not an http or https URL: " + u);
            }
            // An optional leash on the one endpoint that reaches out: with
            // rest.scan.scopeOnly on, a posted URL outside the project's
            // target scope is refused rather than scanned.
            if (ctx.settings().getBool(SCOPE_ONLY, false)) {
                List<String> outside = new ArrayList<>();
                for (String u : urls) {
                    try {
                        URI uri = URI.create(u.trim());
                        boolean secure = "https".equalsIgnoreCase(uri.getScheme());
                        if (uri.getHost() == null || uri.getHost().isEmpty()) { outside.add(u); continue; }
                        HttpService svc = HttpService.of(uri.getHost(),
                                uri.getPort() > 0 ? uri.getPort() : (secure ? 443 : 80), secure);
                        String scopeTarget = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
                        if (!ctx.scope().isInScope(svc, scopeTarget)) outside.add(u);
                    } catch (Exception e) {
                        outside.add(u);
                    }
                }
                if (!outside.isEmpty()) return error("400 Bad Request", "rest.scan.scopeOnly is on and "
                        + (outside.size() == 1 ? "this URL is outside" : "these URLs are outside")
                        + " the project's scope: " + String.join(", ", outside));
            }
            boolean audit = !Pattern.compile("\"audit\"\\s*:\\s*false").matcher(body).find();
            int after = 0;
            for (ScanTask t : ctx.tasks()) after = Math.max(after, t.number);
            int id = nextScan.getAndIncrement();
            long at = System.currentTimeMillis();
            scans.put(id, new Started(urls, after, at));
            for (String u : urls) ctx.launchScan(u, audit);
            // Remembered only once the scans actually launched, so the
            // settings never hold a scan the suite did not start.
            rememberScan(id, after, at, urls);
            return new String[] { "201 Created", "{\"task_id\":" + id + "}", String.valueOf(id) };
        }
        if (parts.size() == 2 && parts.get(0).equals("scan")) {
            if (!get) return error("405 Method Not Allowed", "Use GET.");
            Started live;
            try { live = scans.get(Integer.parseInt(parts.get(1))); } catch (NumberFormatException e) { live = null; }
            // The in-memory record wins while it is here; a scan from an
            // earlier run of the suite is answered from the settings.
            Started st = live != null ? live : remembered(parts.get(1));
            if (st == null) return error("404 Not Found", "No scan matches that task ID.");
            boolean fromEarlierRun = live == null;
            int requests = 0, total = 0, done = 0;
            boolean any = false, running = false, paused = false;
            for (ScanTask t : ctx.tasks()) {
                // A scan is one task: a crawl while it crawls, an audit once it goes on to audit.
                if (t.number <= st.afterTask() || t.type() == ScanTask.Type.LIVE_PASSIVE) continue;
                any = true;
                requests += t.requests(); total += t.itemsTotal(); done += t.itemsDone();
                running |= t.state() == ScanTask.State.RUNNING;
                paused |= t.state() == ScanTask.State.PAUSED;
            }
            // A remembered scan in a session that has no tasks past its start
            // is a scan of a run that is gone: the tasks it counted were not
            // restored, so counting the live session's tasks would report
            // someone else's work. Say so instead of a status that would be a
            // guess. With tasks past its start (a restored project, whose task
            // numbering continued), the counts are real and computed as ever.
            if (fromEarlierRun && !any) {
                // Empty counts and no issues alongside "unknown": consumers
                // written against a decided scan can read the same fields
                // without a special case for this one.
                return ok("{\"task_id\":" + parts.get(1) + ",\"scan_status\":\"unknown\",\"note\":\"from a previous run\""
                        + ",\"found\":[],\"requests\":0,\"total\":0}");
            }
            String status = !any ? "initializing" : running ? "running" : paused ? "paused" : "succeeded";
            List<Issue> found = new ArrayList<>();
            for (Issue i : ctx.issues()) {
                if (i.time() < st.at()) continue;
                for (String u : st.urls()) {
                    try { if (URI.create(u).getHost().equalsIgnoreCase(i.host())) { found.add(i); break; } } catch (Exception ignored) { }
                }
            }
            return ok("{\"task_id\":" + parts.get(1) + ",\"scan_status\":" + str(status)
                    + ",\"scan_metrics\":{\"audit_requests_made\":" + requests + ",\"audit_queue_items_completed\":" + done
                    + ",\"audit_queue_items_waiting\":" + Math.max(0, total - done) + ",\"issue_events\":" + found.size() + "}"
                    + ",\"issue_events\":" + issues(found) + "}");
        }
        return error("404 Not Found", "Unknown path. GET /v0.1/ lists the endpoints.");
    }

    /**
     * Keep a started scan in the settings, so GET /scan/{id} finds it after a
     * restart (the scan tasks themselves are gone, so the status is computed
     * from whatever tasks remain). The row is id, afterTask, started at and
     * then one field per URL - tab-separated, like the rest of the row, since
     * a URL can carry a space in its query; past the cap the oldest rows go,
     * and a row with the same id is replaced, since a restarted suite counts
     * ids from 1 again.
     */
    private void rememberScan(int id, int afterTask, long at, List<String> urls) {
        StringBuilder row = new StringBuilder().append(id).append('\t').append(afterTask).append('\t').append(at);
        // The settings value has an 8192-char limit: URLs past the budget stay
        // in the in-memory map of the live scan only (the row is a recap, not
        // the source of truth).
        for (String u : urls) {
            if (row.length() + u.length() > 7800) break;
            row.append('\t').append(u);
        }
        synchronized (scans) {
            // The in-memory map keeps no more scans than the settings do:
            // past the cap the oldest ids go, so a session that starts scans
            // all day does not grow the map without bound.
            while (scans.size() > SCANS_KEPT) {
                int oldest = -1;
                for (int k : scans.keySet()) if (oldest < 0 || k < oldest) oldest = k;
                scans.remove(oldest);
            }
            List<String> rows = new ArrayList<>();
            for (String r : ctx.settings().get(SCANS, "").split("\n")) {
                if (!r.isBlank() && !r.startsWith(id + "\t")) rows.add(r);
            }
            rows.add(row.toString());
            while (rows.size() > SCANS_KEPT) rows.remove(0);
            ctx.settings().set(SCANS, String.join("\n", rows));
        }
    }

    /** The scan {@code idText} names in the settings from an earlier run of the suite, or null when none matches. */
    private Started remembered(String idText) {
        int id;
        try { id = Integer.parseInt(idText); } catch (NumberFormatException e) { return null; }
        for (String row : ctx.settings().get(SCANS, "").split("\n")) {
            String[] f = row.split("\t", -1);
            if (f.length < 3) continue;
            try {
                if (Integer.parseInt(f[0].trim()) != id) continue;
                // Every field from the fourth on is one URL of the scan.
                List<String> urls = new ArrayList<>();
                for (int i = 3; i < f.length; i++) if (!f[i].isBlank()) urls.add(f[i]);
                return new Started(urls, Integer.parseInt(f[1].trim()), Long.parseLong(f[2].trim()));
            } catch (NumberFormatException e) {
                // a row that cannot be read is skipped, not fatal
                continue;
            }
        }
        return null;
    }

    private static String issues(List<Issue> list) {
        StringBuilder sb = new StringBuilder("[");
        for (Issue i : list) {
            if (sb.length() > 1) sb.append(',');
            sb.append("{\"name\":").append(str(i.title())).append(",\"severity\":").append(str(i.severity().label().toLowerCase(Locale.ROOT)))
              .append(",\"confidence\":").append(str(i.confidence().label().toLowerCase(Locale.ROOT)))
              .append(",\"origin\":").append(str(i.service() == null ? "" : i.service().url())).append(",\"path\":").append(str(i.path()))
              .append(",\"parameter\":").append(str(i.param())).append(",\"description\":").append(str(i.detail()))
              .append(",\"evidence\":").append(str(i.evidence())).append('}');
        }
        return sb.append(']').toString();
    }

    private static String[] ok(String json) { return new String[] { "200 OK", json }; }
    private static String[] error(String status, String message) { return new String[] { status, "{\"error\":" + str(message) + "}" }; }

    // ---- web-page guards ----

    /** True for the methods that change state, which must carry {@code X-Barf-Suite: 1}. */
    private static boolean mutating(String method) {
        return switch (method == null ? "" : method.toUpperCase(Locale.ROOT)) {
            case "POST", "PUT", "DELETE", "PATCH" -> true;
            default -> false;
        };
    }

    private static String trimmed(String s) { return s == null ? null : s.trim(); }

    /**
     * The host a Host header names, without its port and lowercased; an IPv6
     * literal keeps its brackets. Null when the header is missing or not in a
     * form the service answers to.
     */
    static String hostOf(String header) {
        if (header == null) return null;
        String h = header.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return null;
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            return end < 0 ? null : h.substring(0, end + 1);
        }
        int colon = h.indexOf(':');
        if (colon >= 0) {
            // one colon separates host and port; more than one is an unbracketed
            // IPv6 literal, which no client that means this service sends
            if (colon != h.lastIndexOf(':')) return null;
            h = h.substring(0, colon);
        }
        return h;
    }

    /** True for the loopback names the service answers to. */
    static boolean isLoopbackName(String host) {
        return host != null && (host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]"));
    }

    /** The host of the service URL, for a listener deliberately moved off the loopback; empty when unset. */
    private String boundHost() {
        try {
            String host = URI.create(boundTo.trim()).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    /** Once per boot: keys are switched off, so any local program can use the API - including the scan endpoint, which starts active scans. */
    private void warnNoKeyOnce() {
        if (noKeyWarned) return;
        noKeyWarned = true;
        if (ctx.settings().getBool(NO_KEY, false)) {
            ctx.alert("rest api", "the REST API answers without a key (rest.noKey is on): any local program can use it, "
                    + "and POST /v0.1/scan starts active scans of the URLs it is given");
            Debug.log("rest api runs without a key (rest.noKey=true): any local program can use it, "
                    + "including POST /v0.1/scan, which starts active scans");
        }
    }

    static String str(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch)); else sb.append(ch); }
            }
        }
        return sb.append('"').toString();
    }

    // ---- keys ----

    /** A new API key: 32 random characters. Only its hash is kept. */
    public static String newKey() {
        byte[] raw = new byte[24];
        new java.security.SecureRandom().nextBytes(raw);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    public static String hash(String key) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** Rows of the key table are: enabled, name, created, hash of the key. */
    private boolean validKey(String key) {
        byte[] want = hash(key).getBytes(StandardCharsets.UTF_8);
        boolean valid = false;
        for (String line : ctx.settings().get(KEYS, "").split("\n")) {
            String[] cells = line.split("\t", -1);
            if (cells.length < 4 || "false".equals(cells[0])) continue;
            // Compared in constant time, and every row is compared, so timing tells nothing about a key.
            valid |= MessageDigest.isEqual(want, cells[3].getBytes(StandardCharsets.UTF_8));
        }
        return valid;
    }
}
