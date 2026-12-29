package barfsuite.agent;

import barfsuite.comparer.Diff;
import barfsuite.core.Bytes;
import barfsuite.core.HttpClient;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.Issue;
import barfsuite.core.LogEntry;
import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.core.WebSocketMessage;
import barfsuite.proxy.ProxyServer;
import barfsuite.proxy.ProxyTool;
import barfsuite.proxy.WebSocketConnection;
import barfsuite.report.Report;
import barfsuite.sequencer.TokenAnalysis;
import barfsuite.session.Cookie;
import barfsuite.session.Macro;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The agent-facing hosts wiring against the SuiteContext (the hosts
 * parameter):
 *
 * - flows      → MessageStore/LogEntry (ids "log-<number()>", newest first);
 * - flag_flow  → real Issue via ctx.addIssue + LogEntry highlight (red row) +
 *                notes; PoC reconstruction from the flagged evidence
 *                (buildRawRequestText/buildRawResponseText/buildCurl);
 * - replay     → raw request parse → HttpService/HttpMessage →
 *                HttpClient().send → LogEntry("agente") recorded (Repeater
 *                pattern) → ReplayOutput-shaped map;
 * - intercept  → AgentInterceptBridge (composite presenter over InterceptQueue);
 * - browser    → AgentBrowserController (own Chromium + CDP through the proxy);
 * - report     → Report.html with Messages.FULL (pentest) → {home}/relatorios/
 *                pentest-<stamp>.html → Desktop.open.
 */
public final class BarfSuiteHosts implements AgentHosts {

    private static final int MAX_RAW = 256 * 1024;
    private static final int MAX_POC_BODY = 2600;
    private static final int MAX_REPLAY_BODY = 512 * 1024;
    private static final long REPLAY_FLOOR = 1_000_000L; // epoch-ms floor for the id stamp

    private final SuiteContext ctx;
    private final AgentBrowserController browser;
    private volatile AgentInterceptBridge intercept;
    private volatile int lastReportFindings;
    private static final AtomicLong REPLAY_SEQ = new AtomicLong();

    public BarfSuiteHosts(SuiteContext ctx, java.nio.file.Path home) {
        this.ctx = ctx;
        this.browser = new AgentBrowserController(ctx, home);
    }

    /** Fallback without an explicit home (registry build): the suite's default. */
    public BarfSuiteHosts(SuiteContext ctx) {
        this(ctx, java.nio.file.Path.of(System.getProperty("user.home"), ".barfsuite"));
    }

    /** Install the intercept presenter (idempotent; called once per registry build). */
    public void installBridges() {
        if (intercept == null) {
            ProxyServer server = proxyServer(ctx);
            if (server != null) intercept = AgentInterceptBridge.install(server);
        }
    }

    /** The browser controller (registry build checks availability lazily via hosts). */
    public AgentBrowserController browserController() {
        return browser;
    }

    /** How many flagged flows went into the last generated report. */
    public int lastReportFindings() {
        return lastReportFindings;
    }

    @Override
    public SuiteContext suite() {
        return ctx;
    }

    // ------------------------------------------------------------------ flows

    @Override
    public List<Map<String, Object>> flows(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<LogEntry> all = ctx.store().all();
        for (int i = all.size() - 1; i >= 0 && out.size() < limit; i--) {
            out.add(summarize(all.get(i)));
        }
        return out;
    }

    @Override
    public Map<String, Object> flow(String id) {
        LogEntry e = findEntry(id);
        if (e == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", "log-" + e.number());
        m.put("number", e.number());
        m.put("url", e.url());
        m.put("method", e.method());
        HttpMessage req = e.request();
        HttpMessage resp = e.response();
        m.put("status", resp != null && resp.statusCode() > 0 ? resp.statusCode() : null);
        m.put("statusText", resp != null ? resp.statusText() : null);
        m.put("mimeType", e.mimeType());
        m.put("time", e.time() == null ? null : e.time().getTime());
        m.put("source", e.tool());
        String notes = e.notes();
        m.put("flagged", notes != null && !notes.isEmpty() && e.highlight() != null && !e.highlight().isEmpty());
        m.put("flag", flagOf(notes));
        m.put("flagSeverity", flagSeverityOf(notes));
        m.put("state", e.error() != null && !e.error().isEmpty() ? "failed" : "complete");
        m.put("requestHeaders", headersOf(req));
        m.put("requestBody", bodyOf(req, "request"));
        m.put("responseHeaders", headersOf(resp));
        m.put("responseBody", bodyOf(resp, "response"));
        return m;
    }

    @Override
    public Map<String, Object> flagFlow(String flowId, String severity, String title, String payload,
                                        String note, String sessionId) {
        LogEntry e = findEntry(flowId);
        if (e == null) return null;
        HttpMessage req = e.request();
        String path = req != null && req.requestTarget() != null && !req.requestTarget().isEmpty()
                ? req.requestTarget() : "/";

        Issue issue = Issue.builder(title)
                .severity(severityOf(severity))
                .confidence(Issue.Confidence.FIRM)
                .service(e.service())
                .path(path)
                .detail(note != null && !note.isEmpty() ? note : title)
                .evidence(evidenceText(payload, note))
                .request(req)
                .response(e.response())
                .build();
        if (payload != null && !payload.isEmpty()) issue.setAttack(payload);
        issue.setSource("agente");
        ctx.addIssue(issue);
        Issue existing = ctx.existingIssue(issue);
        String issueId = existing != null ? existing.dedupeKey() : issue.dedupeKey();

        // Highlight the traffic row (red) and carry the finding in notes.
        e.setNotes(notes(severity, title, note));
        e.setHighlight("red");
        ctx.store().updated(e);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("issueId", issueId);
        out.put("rawRequest", buildRawRequestText(e));
        out.put("rawResponse", buildRawResponseText(e, MAX_POC_BODY));
        out.put("curl", buildCurl(e));
        return out;
    }

    // ------------------------------------------------------------------ replay

    @Override
    public Map<String, Object> replay(String rawRequest, int timeoutSeconds) {
        RawParse pr = parseRawRequest(rawRequest);
        if (!pr.ok) throw new IllegalArgumentException(pr.error);
        HttpService svc = HttpService.parse(pr.url);
        if (svc == null) throw new IllegalArgumentException("Invalid resulting URL: " + pr.url);

        HttpMessage req = buildRequestMessage(pr);
        HttpClient.Options opt = new HttpClient.Options();
        opt.readTimeoutMs = Math.max(1, timeoutSeconds) * 1000;
        opt.followRedirects = false;
        opt.unpackGzip = true;

        long t0 = System.currentTimeMillis();
        HttpClient.Result r = new HttpClient().send(svc, req, opt);
        long millis = System.currentTimeMillis() - t0;

        if (!r.ok()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", replayId());
            out.put("millis", millis);
            out.put("error", r.error == null || r.error.isEmpty() ? "network failure" : r.error);
            return out;
        }

        // Repeater pattern: the replay is real traffic, recorded in the store.
        LogEntry entry = new LogEntry("agente", svc, req);
        entry.setResponse(r.response);
        entry.setRemoteIp(r.remoteIp);
        entry.setDurationMillis(millis);
        ctx.store().add(entry);
        ctx.siteMapChanged(entry);

        HttpMessage resp = r.response;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", replayId());
        out.put("status", resp.statusCode());
        out.put("statusText", resp.statusText());
        out.put("headers", headersOf(resp));
        boolean textual = resp.contentType().matches("(?i).*json|.*xml|.*text|.*html|.*form-urlencoded|.*graphql|.*javascript");
        byte[] body = resp.body();
        byte[] capped = body.length > MAX_REPLAY_BODY ? Bytes.slice(body, 0, MAX_REPLAY_BODY) : body;
        out.put("body", textual
                ? new String(capped, StandardCharsets.UTF_8)
                : Base64.getEncoder().encodeToString(capped));
        out.put("base64", !textual);
        out.put("millis", millis);
        out.put("error", "");
        return out;
    }

    // ------------------------------------------------------------------ intercept

    @Override
    public void interceptArm(boolean requestStage, boolean responseStage) {
        if (intercept == null) installBridges();
        if (intercept == null) {
            throw new IllegalStateException("Proxy server not started - intercept unavailable.");
        }
        intercept.arm(requestStage, responseStage);
    }

    @Override
    public boolean interceptArmed() {
        AgentInterceptBridge b = intercept;
        return b != null && b.armed();
    }

    @Override
    public List<Map<String, Object>> interceptPending() {
        AgentInterceptBridge b = intercept;
        return b == null ? List.of() : b.pending();
    }

    @Override
    public String interceptDecide(String id, boolean forward, byte[] editedBody) {
        AgentInterceptBridge b = intercept;
        return b == null ? "notFound" : b.decide(id, forward, editedBody);
    }

    // ------------------------------------------------------------------ browser

    @Override
    public boolean browserAvailable() {
        return browser.available();
    }

    @Override
    public String browserTabs() throws Exception {
        return browser.tabs();
    }

    @Override
    public void browserNavigate(String url, Integer tabIdx) throws Exception {
        browser.navigate(url, tabIdx);
    }

    @Override
    public String browserSnapshot(Integer tabIdx) throws Exception {
        return browser.snapshot(tabIdx);
    }

    @Override
    public String browserPageState() {
        try {
            return browser.stateCompact(null);
        } catch (Exception e) {
            return ""; // no browser / no page yet - observations just skip the state block
        }
    }

    @Override
    public String browserClick(String target, Integer tabIdx) throws Exception {
        return browser.click(target, tabIdx);
    }

    @Override
    public String browserType(String target, String text, boolean submit, Integer tabIdx) throws Exception {
        return browser.type(target, text, submit, tabIdx);
    }

    @Override
    public String browserEvaluate(String js, Integer tabIdx) throws Exception {
        return browser.evaluate(js, tabIdx);
    }

    // ------------------------------------------------------------------ report

    @Override
    public String generateReport(String sessionId, String findings, boolean includeTraffic) {
        // The report is the operator's, and precision is theirs to define: the
        // default carries ONLY the findings the agent confirmed with flag_flow
        // (each recorded with its PoC) - automatic scanner noise stays out
        // unless the operator explicitly asks for everything.
        List<Issue> chosenIssues;
        if ("all".equals(findings)) {
            chosenIssues = ctx.issues();
        } else {
            chosenIssues = new ArrayList<>();
            for (Issue i : ctx.issues()) {
                if ("agente".equals(i.source())) chosenIssues.add(i);
            }
        }
        lastReportFindings = chosenIssues.size();

        Report.Options o = new Report.Options();
        o.title = "Pentest Report - Barf Suite";
        o.requests = includeTraffic ? Report.Messages.FULL : Report.Messages.NONE;
        o.responses = includeTraffic ? Report.Messages.FULL : Report.Messages.NONE;
        o.organize = Report.Organize.BY_SEVERITY;
        o.base64 = false;
        String html = Report.html(chosenIssues, o);

        Path dir = Path.of(System.getProperty("user.home"), "relatorios");
        try {
            Files.createDirectories(dir);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not create the reports dir: " + e.getMessage());
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        Path file = dir.resolve("pentest-" + stamp + ".html");
        try {
            Files.writeString(file, html, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not write the report: " + e.getMessage());
        }
        try {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(file.toFile());
        } catch (Throwable ignore) {
            // the path is still returned - the operator can open it manually
        }
        return file.toString();
    }

    // ------------------------------------------------------------------ comparer / sequencer / ws / session / scan

    /** Blocks listed for compareTexts, and how long one clipped side may be. */
    private static final int DIFF_BLOCK_CAP = 40, DIFF_SIDE_MAX = 400;

    @Override
    public Map<String, Object> compareTexts(String a, String b, boolean words) {
        byte[] left = a == null ? new byte[0] : a.getBytes(StandardCharsets.UTF_8);
        byte[] right = b == null ? new byte[0] : b.getBytes(StandardCharsets.UTF_8);
        List<Diff.Block> blocks = Diff.compare(left, right, words);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("differences", Diff.differences(blocks));
        List<Map<String, Object>> differing = new ArrayList<>();
        boolean truncated = false;
        for (Diff.Block bl : blocks) {
            if (bl.kind() == Diff.Kind.SAME) continue;
            if (differing.size() >= DIFF_BLOCK_CAP) { truncated = true; break; }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("kind", bl.kind().name());
            d.put("left", clip(bl.left(), DIFF_SIDE_MAX));
            d.put("right", clip(bl.right(), DIFF_SIDE_MAX));
            differing.add(d);
        }
        out.put("blocks", differing);
        out.put("blocksTruncated", truncated);
        return out;
    }

    @Override
    public Map<String, Object> analyzeTokens(List<String> tokens) {
        return TokenAnalysis.analyze(tokens);
    }

    @Override
    public List<Map<String, Object>> wsConnections() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (WebSocketConnection c : WebSocketConnection.live()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id);
            m.put("host", c.service == null ? "" : c.service.host());
            m.put("url", c.service == null ? "" : c.service.url());
            out.add(m);
        }
        return out;
    }

    /** How long wsSendFrame waits for a server-to-client reply as the send's echo. */
    private static final long WS_ECHO_WAIT_MS = 3_000;

    @Override
    public Map<String, Object> wsSendFrame(int connectionId, String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        WebSocketConnection conn = null;
        for (WebSocketConnection c : WebSocketConnection.live()) {
            if (c.id == connectionId) { conn = c; break; }
        }
        if (conn == null) {
            out.put("ok", false);
            out.put("error", "no live WebSocket connection #" + connectionId);
            out.put("connections", wsConnections());
            return out;
        }
        String payload = text == null ? "" : text;
        try {
            conn.sendTextToServer(payload);
        } catch (IOException e) {
            out.put("ok", false);
            out.put("error", "send failed: " + e.getMessage());
            out.put("connections", wsConnections());
            return out;
        }
        out.put("ok", true);
        out.put("id", conn.id);
        out.put("host", conn.service == null ? "" : conn.service.host());
        out.put("sentLength", payload.getBytes(StandardCharsets.UTF_8).length);
        out.put("live", WebSocketConnection.live().contains(conn));

        // Echo confirmation: the first server-to-client frame on this connection
        // from the moment of the send, polled for a few seconds.
        long startedAt = System.currentTimeMillis();
        WebSocketMessage echo = null;
        while (echo == null && System.currentTimeMillis() - startedAt < WS_ECHO_WAIT_MS) {
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            for (WebSocketMessage m : ctx.wsStore().recent(50)) {
                if (m.connectionId == conn.id && m.direction == WebSocketMessage.Direction.S2C
                        && m.time >= startedAt) { echo = m; break; }
            }
        }
        out.put("echo", echo == null ? null : clip(echo.text(), 300));
        if (echo == null) {
            out.put("note", "no server-to-client frame captured within " + (WS_ECHO_WAIT_MS / 1000)
                    + "s - the reply may take longer (list_ws_frames shows the history)");
        }
        return out;
    }

    /** Longest cookie value shown in full; longer ones are cut with their true length named. */
    private static final int COOKIE_VALUE_MAX = 48;

    @Override
    public List<Map<String, Object>> cookies(String hostFilter) {
        List<Map<String, Object>> out = new ArrayList<>();
        String f = hostFilter == null ? "" : hostFilter.trim().toLowerCase(Locale.ROOT);
        for (Cookie c : ctx.sessions().jar().all()) {
            if (!f.isEmpty() && !c.domain.toLowerCase(Locale.ROOT).contains(f)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.name);
            // A session token can run long; the value is cut honestly - how
            // much is kept, and how much there was - while the name, domain
            // and expiry stay whole, which is what a mission needs to use it.
            String v = c.value == null ? "" : c.value;
            m.put("value", v.length() <= COOKIE_VALUE_MAX ? v
                    : v.substring(0, COOKIE_VALUE_MAX) + "... (" + v.length() + " chars total)");
            m.put("domain", c.domain);
            m.put("path", c.path);
            m.put("secure", c.secure);
            m.put("expires", c.expires > 0 ? Instant.ofEpochMilli(c.expires).toString() : "session");
            out.add(m);
        }
        return out;
    }

    /** The wait bound of runSessionMacro (~30 s); SessionManager itself caps the summarized steps. */
    private static final long MACRO_TIMEOUT_MS = 30_000;

    @Override
    public Map<String, Object> runSessionMacro(String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        Macro m = ctx.sessions().macro(name);
        if (m == null) {
            out.put("ok", false);
            out.put("error", "macro '" + name + "' not found");
            List<String> names = new ArrayList<>();
            for (Macro known : ctx.sessions().macros()) names.add(known.name);
            out.put("names", names);
            return out;
        }
        Map<String, Object> run = ctx.sessions().runMacroTraced(m, MACRO_TIMEOUT_MS);
        out.put("ok", true);
        out.put("name", run.get("name"));
        out.put("stepsTotal", run.get("stepsTotal"));
        out.put("stepsOk", run.get("stepsOk"));
        out.put("stepsFailed", run.get("stepsFailed"));
        out.put("timedOut", run.get("timedOut"));
        out.put("steps", run.get("steps"));
        out.put("extractions", run.get("extractions"));
        out.put("note", run.get("note"));
        return out;
    }

    @Override
    public Map<String, Object> launchScan(String url, boolean audit, String speed, String accuracy) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("started", false);
        if (!ctx.canScan()) {
            out.put("error", "scan launcher unavailable");
            return out;
        }
        ctx.launchScan(url, audit);
        out.put("started", true);
        out.put("audit", audit);
        boolean tuned = (speed != null && !speed.isBlank()) || (accuracy != null && !accuracy.isBlank());
        out.put("tuned", tuned);
        if (tuned) {
            out.put("requestedSpeed", speed == null || speed.isBlank() ? null : speed);
            out.put("requestedAccuracy", accuracy == null || accuracy.isBlank() ? null : accuracy);
            out.put("note", "The suite's scan launcher takes only url+audit: the crawl/audit starts with the "
                    + "engine owner's (dashboard) own configuration, and the requested speed/accuracy are on "
                    + "record here for the operator.");
        }
        return out;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...(" + s.length() + " chars)";
    }

    // ------------------------------------------------------------------ raw request parse

    /** Raw request text → method, headers, body. */
    public static RawParse parseRawRequest(String text) {
        RawParse out = new RawParse();
        if (text == null) text = "";
        if (text.length() > MAX_RAW) {
            out.error = "Raw request exceeds " + (MAX_RAW / 1024) + " KB.";
            return out;
        }
        String normalized = text.replace("\r\n", "\n");
        int sep = normalized.indexOf("\n\n");
        String headPart = sep >= 0 ? normalized.substring(0, sep) : normalized;
        String bodyPart = sep >= 0 ? normalized.substring(sep + 2) : null;

        String[] lines = headPart.split("\n", -1);
        String first = lines.length > 0 ? lines[0].trim() : "";
        var m = java.util.regex.Pattern
                .compile("^([A-Za-z]+)\\s+(\\S+)\\s*(?:HTTP/[\\d.]+)?\\s*$")
                .matcher(first);
        if (!m.find()) {
            out.error = "Invalid first line - use `METHOD path HTTP/1.1`.";
            return out;
        }
        String method = m.group(1).toUpperCase(Locale.ROOT);
        if (!ALLOWED_METHODS.contains(method)) {
            out.error = "Method '" + method + "' not supported.";
            return out;
        }
        String target = m.group(2) == null ? "" : m.group(2);

        Map<String, String> headers = new LinkedHashMap<>();
        String host = null;
        String forwardedProto = null;
        for (int i = 1; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty()) continue;
            int idx = trimmed.indexOf(':');
            if (idx <= 0) continue;
            String key = trimmed.substring(0, idx).trim();
            String value = trimmed.substring(idx + 1).trim();
            String lower = key.toLowerCase(Locale.ROOT);
            if (lower.equals("host")) {
                // the FIRST Host header wins - a duplicate must not retarget the request
                if (host == null) host = value;
            }
            else if (lower.equals("x-forwarded-proto")) forwardedProto = value;
            else if (lower.equals("content-length")) { /* fetch recomputes - the body may have been edited */ }
            else {
                String prev = headers.get(key);
                headers.put(key, prev != null ? prev + ", " + value : value);
            }
        }

        String url;
        if (target.matches("(?i)^https?://.*")) {
            url = target;
        } else {
            if (host == null) {
                out.error = "Relative path requires a Host header (e.g. Host: target.example).";
                return out;
            }
            if (!target.startsWith("/")) target = "/" + target;
            String scheme = forwardedProto != null && forwardedProto.matches("(?i).*https.*") ? "https" : "http";
            url = scheme + "://" + host + target;
        }
        try {
            URI.create(url).toURL();
        } catch (Exception e2) {
            out.error = "Invalid resulting URL: " + url;
            return out;
        }

        out.ok = true;
        out.url = url;
        out.method = method;
        out.headers = headers;
        out.body = bodyPart != null && !bodyPart.isEmpty() ? bodyPart : null;
        return out;
    }

    /** Origin-form bytes for HttpClient: target path, Host, headers, CRLF, body. */
    private static HttpMessage buildRequestMessage(RawParse pr) {
        URI u = URI.create(pr.url);
        String host = u.getHost();
        int port = u.getPort();
        boolean secure = "https".equalsIgnoreCase(u.getScheme());
        boolean defaultPort = port == -1 || port == (secure ? 443 : 80);
        String hostHeader = defaultPort ? host : host + ":" + port;
        String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        if (u.getRawQuery() != null) path += "?" + u.getRawQuery();

        StringBuilder sb = new StringBuilder();
        sb.append(pr.method).append(' ').append(path).append(" HTTP/1.1\r\n");
        sb.append("Host: ").append(hostHeader).append("\r\n");
        for (Map.Entry<String, String> e : pr.headers.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        sb.append("\r\n");
        if (pr.body != null) sb.append(pr.body);
        return new HttpMessage(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static final List<String> ALLOWED_METHODS = List.of(
            "GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD", "TRACE", "CONNECT");

    /** The parsed raw request. */
    public static final class RawParse {
        public boolean ok;
        public String error;
        public String url;
        public String method;
        public Map<String, String> headers;
        public String body;
    }

    // ------------------------------------------------------------------ PoC builders

    /** Raw request text: request line, Host, remaining headers, blank line, body. */
    static String buildRawRequestText(LogEntry e) {
        HttpMessage req = e.request();
        if (req == null) return "";
        List<String> lines = new ArrayList<>();
        lines.add(req.method() + " " + req.requestTarget() + " HTTP/1.1");
        lines.add("Host: " + hostOf(e));
        for (String l : req.headerLines()) {
            if (l.toLowerCase(Locale.ROOT).startsWith("host:")) continue;
            lines.add(l);
        }
        byte[] body = req.body();
        if (body.length > 0) {
            lines.add("");
            lines.add(req.bodyText());
        }
        return String.join("\n", lines);
    }

    /** Raw response text: status line, headers, blank line, capped printable body. */
    static String buildRawResponseText(LogEntry e, int maxBody) {
        HttpMessage resp = e.response();
        if (resp == null || resp.statusCode() == 0) {
            String err = e.error();
            return "HTTP - capture failed" + (err != null && !err.isEmpty() ? ": " + err : "");
        }
        List<String> lines = new ArrayList<>();
        lines.add(("HTTP/1.1 " + resp.statusCode() + " " + resp.statusText()).trim());
        for (String l : resp.headerLines()) lines.add(l);
        byte[] b = resp.body();
        if (b.length > 0) {
            String body = Bytes.isPrintableText(b, 256)
                    ? resp.bodyText()
                    : "(binary/base64 body - see the Traffic tab for the viewer)";
            if (body.length() > maxBody) {
                body = body.substring(0, maxBody)
                        + "\n... [truncated in the report - full body in the Traffic tab, flow log-" + e.number() + "]";
            }
            lines.add("");
            lines.add(body);
        }
        return String.join("\n", lines);
    }

    /** A string as a POSIX single-quoted shell argument: only the quote can end
     *  one, so it alone is escaped (the standard '\'' trick). */
    private static String sq(String s) {
        return s.replace("'", "'\\''");
    }

    /** curl reproduction: curl -i -X, -H per header (host/content-length skipped), --data-raw. */
    static String buildCurl(LogEntry e) {
        HttpMessage req = e.request();
        if (req == null) return "";
        List<String> parts = new ArrayList<>();
        parts.add("curl -i -X " + sq(req.method()) + " '" + sq(e.url()) + "'");
        for (String l : req.headerLines()) {
            int c = l.indexOf(':');
            if (c <= 0) continue;
            String k = l.substring(0, c).trim();
            String v = l.substring(c + 1).trim();
            String kl = k.toLowerCase(Locale.ROOT);
            if (kl.equals("host") || kl.equals("content-length")) continue;
            parts.add("  -H '" + sq(k + ": " + v) + "'");
        }
        byte[] body = req.body();
        if (body.length > 0) {
            parts.add("  --data-raw '" + sq(req.bodyText()) + "'");
        }
        return String.join(" \\\n", parts);
    }

    private static String hostOf(LogEntry e) {
        HttpService s = e.service();
        return s.defaultPort() ? s.host() : s.host() + ":" + s.port();
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> summarize(LogEntry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", "log-" + e.number());
        m.put("number", e.number());
        m.put("url", e.url());
        m.put("method", e.method());
        HttpMessage resp = e.response();
        m.put("status", resp != null && resp.statusCode() > 0 ? resp.statusCode() : null);
        m.put("mimeType", e.mimeType());
        m.put("time", e.time() == null ? null : e.time().getTime());
        m.put("source", e.tool());
        String notes = e.notes();
        m.put("flagged", notes != null && !notes.isEmpty() && e.highlight() != null && !e.highlight().isEmpty());
        m.put("flagSeverity", flagSeverityOf(notes));
        m.put("state", e.error() != null && !e.error().isEmpty() ? "failed" : "complete");
        return m;
    }

    /** notes format: "<severity> - <title> (<note>)" - flag_flow writes it, flow() parses it. */
    private static String notes(String severity, String title, String note) {
        String base = severity + " - " + title;
        return note != null && !note.isEmpty() ? base + " (" + note + ")" : base;
    }

    private static String flagSeverityOf(String notes) {
        if (notes == null || notes.isEmpty()) return null;
        int dash = notes.indexOf(" - ");
        return dash > 0 ? notes.substring(0, dash) : null;
    }

    /** {severity, title, note?} parsed back from the notes line; null when unflagged. */
    private static Map<String, Object> flagOf(String notes) {
        String severity = flagSeverityOf(notes);
        if (severity == null) return null;
        String rest = notes.substring(severity.length() + 3);
        String title = rest;
        String note = null;
        if (rest.endsWith(")") && rest.contains(" (")) {
            int open = rest.lastIndexOf(" (");
            title = rest.substring(0, open);
            note = rest.substring(open + 2, rest.length() - 1);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("severity", severity);
        m.put("title", title);
        if (note != null) m.put("note", note);
        return m;
    }

    private static Issue.Severity severityOf(String s) {
        return switch (s == null ? "" : s) {
            case "critical", "high" -> Issue.Severity.HIGH;
            case "medium" -> Issue.Severity.MEDIUM;
            case "low" -> Issue.Severity.LOW;
            default -> Issue.Severity.INFORMATION;
        };
    }

    private static String evidenceText(String payload, String note) {
        if (payload != null && !payload.isEmpty() && note != null && !note.isEmpty()) return payload + "\n" + note;
        if (payload != null && !payload.isEmpty()) return payload;
        if (note != null && !note.isEmpty()) return note;
        return null;
    }

    private static Map<String, String> headersOf(HttpMessage m) {
        if (m == null) return null;
        Map<String, String> out = new LinkedHashMap<>();
        for (String l : m.headerLines()) {
            int c = l.indexOf(':');
            if (c <= 0) continue;
            out.put(l.substring(0, c).trim(), l.substring(c + 1).trim());
        }
        return out;
    }

    private static String bodyOf(HttpMessage m, String side) {
        if (m == null) return null;
        byte[] b = m.body();
        if (b.length == 0) return null;
        if (Bytes.isPrintableText(b, 256)) return m.bodyText();
        return "(binary body - " + b.length + " bytes; see the viewer in the Traffic tab, " + side + ")";
    }

    private LogEntry findEntry(String id) {
        String n = id == null ? "" : id.trim();
        if (n.startsWith("log-")) n = n.substring(4);
        long num;
        try {
            num = Long.parseLong(n);
        } catch (NumberFormatException e) {
            return null;
        }
        for (LogEntry e : ctx.store().all()) {
            if (e.number() == num) return e;
        }
        return null;
    }

    private static String replayId() {
        long ts = Math.max(System.currentTimeMillis(), REPLAY_FLOOR);
        return "replay-" + ts + "-" + REPLAY_SEQ.incrementAndGet();
    }

    /** First ProxyTool's server, else null. */
    static ProxyServer proxyServer(SuiteContext ctx) {
        for (ToolModule t : ctx.tools()) {
            if (t instanceof ProxyTool pt) return pt.server();
        }
        return null;
    }
}
