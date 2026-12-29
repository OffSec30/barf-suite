package barfsuite.agent;

import barfsuite.core.Os;
import barfsuite.core.SuiteContext;
import barfsuite.proxy.BrowserFlags;
import barfsuite.proxy.EmbeddedBrowser;
import barfsuite.proxy.ProxyListener;
import barfsuite.proxy.ProxyServer;
import barfsuite.proxy.ProxyTool;
import barfsuite.spider.Cdp;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import barfsuite.core.Debug;

/**
 * Drives a dedicated Chromium for the agent over the Chrome DevTools Protocol -
 * the suite's browser host (normalizeUrl, navigate retry, snapshot/click/fill/
 * evaluate snippets).
 *
 * Strategy: EmbeddedBrowser.java is NOT modified. This controller reuses
 * EmbeddedBrowser.findBinary()/available() and EmbeddedBrowser's launch flags
 * (BrowserFlags.forTesting + fromSettings), launches its own Chromium process
 * routed through the FIRST running proxy listener, adds
 * {@code --remote-debugging-port=<free port>} and a dedicated user-data dir
 * ({@code {home}/agent/browser}), then talks CDP (barfsuite.spider.Cdp).
 *
 * All traffic flows through the proxy, so every browser action appears in the
 * MessageStore exactly like the embedded view.
 *
 * <p><b>Scope guard.</b> Chromium follows redirects and runs page JS that can
 * request any host on its own, so validating only the URL handed to navigate()
 * is contournable (a 302 to 127.0.0.1 or a script calling 169.254.169.254 would
 * still hit the network). While a navigation session is active, every request
 * the browser makes is intercepted with the CDP Fetch domain
 * (Fetch.enable → Fetch.requestPaused) and its host is checked against the same
 * scope criterion as the navigation guard; out-of-scope requests are failed
 * with {@code blockedByClient} (the proxy stays in the path for everything
 * else). The manual browser is operator-driven and untouched.
 */
public final class AgentBrowserController {

    private final SuiteContext ctx;
    private final java.nio.file.Path home;
    /** The debugging port of the shared suite browser (EmbeddedBrowser opened it). */
    private volatile int debugPort = -1;
    /**
     * The browser's open page tabs, by CDP target id. The agent connects to
     * EVERY tab, so it acts wherever the operator is working; when a tool call
     * names no tab, it acts on the one it (or the operator) last acted in.
     */
    private final java.util.LinkedHashMap<String, Tab> tabs = new java.util.LinkedHashMap<>();
    /** The tab the tools act on when none is named; null until the browser is first attached. */
    private String activeId;
    /** One HttpClient for the CDP discovery wait (reused across relaunches). */
    private final HttpClient cdpHttp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();


    /** One connected page tab of the suite browser. */
    private static final class Tab {
        final String id;
        final String wsUrl;
        volatile Cdp cdp;
        volatile boolean pageEnabled;
        volatile boolean fetchArmed;
        volatile String url = "";
        volatile String title = "";
        /** Navigation lifecycle events for THIS tab (Page.enable installed at connect). */
        final LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
        Tab(String id, String wsUrl) { this.id = id; this.wsUrl = wsUrl; }
    }

    // ---- scope guard state (Fetch-domain interception) -----------------------

    /**
     * Host check for the CURRENT navigation session, set by BuiltinTools.hNavigate
     * from the mission scope (same criterion as guardScope). Null = no guard yet
     * (nothing navigated) - every request is then just continued.
     */
    private volatile Predicate<String> scopeCheck;
    /**
     * Paused requests and opening dialogs waiting for the guard thread to
     * answer. Each job carries the tab it came from and answers through that
     * tab's own CDP connection, so a tab that closes or reconnects cannot make
     * one job answer another tab.
     */
    private volatile LinkedBlockingQueue<Object> guardJobs = new LinkedBlockingQueue<>();
    /** Fetch interception is armed (per tab; each tab opened later is armed too). */
    private volatile boolean fetchGuardEnabled;
    /** Daemon thread that answers Fetch.requestPaused / javascriptDialogOpening. */
    private volatile Thread guardThread;
    /** Requests the guard blocked during the current navigation (dedup by note), for the observation. */
    private final CopyOnWriteArrayList<String> blockedNotes = new CopyOnWriteArrayList<>();
    /** The last JS dialog auto-accepted (cleared when read), for the next observation. */
    private final AtomicReference<String> dialogNotice = new AtomicReference<>("");

    public AgentBrowserController(SuiteContext ctx, java.nio.file.Path home) {
        this.ctx = ctx;
        this.home = home;
    }

    /** The agent browser's dedicated user-data dir, under the suite home. */
    private java.nio.file.Path profileDir() {
        return home.resolve("agent").resolve("browser");
    }

    /** Operator action (settings): stop the shared browser. A throwaway profile goes with it; a stored one is managed under Settings > Tools > Browser. The agent's own profile folder of older versions is wiped. */
    public synchronized void clearData() {
        EmbeddedBrowser.shutdown();
        java.nio.file.Path legacy = profileDir();
        if (!java.nio.file.Files.exists(legacy)) return;
        List<String> failures = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(legacy)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    java.nio.file.Files.deleteIfExists(p);
                } catch (java.io.IOException e) {
                    failures.add(p + ": " + e.getMessage());
                }
            });
        } catch (Exception e) {
            throw new IllegalStateException("Failed to clear the browser data: " + e.getMessage(), e);
        }
        if (!failures.isEmpty()) {
            throw new IllegalStateException(
                    "Failed to clear the browser data - items not removed: "
                            + String.join("; ", failures));
        }
    }

    /** A usable Chromium/Chrome binary exists on this machine. */
    public boolean available() {
        return EmbeddedBrowser.available();
    }

    // ------------------------------------------------------------------ public API

    /**
     * browser_navigate: normalize + two attempts (8s then 15s) waiting for
     * load commit, in the tab named by {@code tabIdx} (null: the active one).
     * While a scope check is set, every request any tab makes during (and
     * after) this navigation is validated by the CDP Fetch guard.
     */
    public synchronized void navigate(String url, Integer tabIdx) throws Exception {
        ensureLaunched();
        String target = normalizeUrl(url);
        if (target == null) {
            String t = url == null ? "" : url.trim();
            throw new IllegalArgumentException("URL scheme not allowed "
                    + "(use http, https, ws or wss): "
                    + t.substring(0, Math.min(80, t.length())));
        }
        Tab t = tab(tabIdx);
        ensurePageEnabled(t);
        if (scopeCheck != null) ensureFetchGuard();
        // notes are per navigation: a redirect out of scope is reported by THIS action
        blockedNotes.clear();
        dialogNotice.set("");
        for (int attempt = 0; attempt < 2; attempt++) {
            t.events.clear();
            Cdp.JsonValue r = t.cdp.send("Page.navigate",
                    "{\"url\":\"" + Cdp.jsonEscape(target) + "\"}");
            Cdp.JsonValue err = r.get("errorText");
            if (err != null && err.isString()) {
                // ERR_ABORTED (-3) is not a failure - keep waiting for the commit.
                if (err.asString().contains("ERR_ABORTED")) {
                    if (awaitLoad(t, attempt == 0 ? 8000 : 15000)) return;
                    continue;
                }
                continue; // hard navigation failure → retry like a did-fail-load path
            }
            if (awaitLoad(t, attempt == 0 ? 8000 : 15000)) return;
        }
        String blocked = String.join("; ", blockedNotes);
        throw new IllegalStateException("navigation did not confirm commit of " + target
                + " (target unreachable?)"
                + (blocked.isEmpty() ? "" : " - " + blocked));
    }

    /** browser_snapshot: page outline JSON (budgeted to ≤8KB by the pipeline). */
    public synchronized String snapshot(Integer tabIdx) throws Exception {
        ensureLaunched();
        return evalJs(tab(tabIdx), SNAPSHOT_JS);
    }

    /**
     * Compact page state that rides along navigate/click/type observations -
     * iteration fuel so the model decides the NEXT interaction from fresh page
     * reality instead of re-navigating blind (the loop killer).
     */
    public synchronized String stateCompact(Integer tabIdx) throws Exception {
        ensureLaunched();
        return evalJs(tab(tabIdx), STATE_JS);
    }

    /** The open tabs as JSON: index, url, title, and which one the tools act on by default. */
    public synchronized String tabs() throws Exception {
        ensureLaunched();
        StringBuilder b = new StringBuilder("[");
        int i = 0;
        for (Tab t : tabs.values()) {
            if (i++ > 0) b.append(',');
            b.append("{\"index\":").append(i - 1)
             .append(",\"url\":\"").append(Cdp.jsonEscape(t.url))
             .append("\",\"title\":\"").append(Cdp.jsonEscape(t.title))
             .append("\",\"active\":").append(t.id.equals(activeId)).append('}');
        }
        return b.append(']').toString();
    }

    /**
     * The message editor's Render view: a captured response shown in the shared
     * browser, at the response's own origin. The dedicated tab first navigates
     * to the flow's URL - so the origin, cookies and proxy route are the real
     * ones and subresource requests actually leave - then CDP
     * setDocumentContent swaps the document for the captured bytes. The page
     * the operator sees is the one the suite captured, with its images,
     * styles and scripts loaded the way a browser loads them, which the inline
     * preview cannot do (no proxy route, no CA, no scripts). Returns at once;
     * the work happens on its own thread because the caller sits on the event
     * thread. {@code onFailure} runs on the event thread when the render did
     * not complete, so the editor can fall back to its static preview.
     */
    public void renderCaptured(String url, String html, Runnable onFailure) {
        Thread w = new Thread(() -> {
            try {
                renderCapturedSync(url, html);
            } catch (Exception e) {
                Debug.log("browser render of " + url + " did not complete: " + e.getMessage());
                if (onFailure != null) javax.swing.SwingUtilities.invokeLater(onFailure);
            }
        }, "browser-render");
        w.setDaemon(true);
        w.start();
    }

    /** The most setDocumentContent accepts without dragging the whole render down. */
    private static final int RENDER_HTML_MAX = 6_000_000;

    /**
     * The checks the render makes before the browser is touched: null or blank
     * captured bytes are a caller bug, and more than the cap drags the whole
     * render down. Returns the html unchanged, so the caller reads
     * {@code requireRenderable(html)}; refuses with an
     * {@link IllegalArgumentException} otherwise.
     */
    static String requireRenderable(String html) {
        if (html == null || html.isBlank()) throw new IllegalArgumentException("no captured HTML to render");
        if (html.length() > RENDER_HTML_MAX) throw new IllegalArgumentException("response too large to render in the browser");
        return html;
    }

    private synchronized void renderCapturedSync(String url, String html) throws Exception {
        requireRenderable(html);
        ensureLaunched();
        Tab t = renderTab();
        ensurePageEnabled(t);
        t.events.clear();
        try {
            t.cdp.send("Page.navigate", "{\"url\":\"" + Cdp.jsonEscape(url) + "\"}");
            // Failure is tolerated on purpose: if the origin will not load, the
            // captured bytes still render - only relative resources miss out.
            awaitLoad(t, 12000);
        } catch (RuntimeException ignore) { }
        String frameId = null;
        Cdp.JsonValue tree = t.cdp.send("Page.getResourceTree", "{}");
        Cdp.JsonValue frame = tree.get("frameTree") != null ? tree.get("frameTree").get("frame") : null;
        if (frame != null && frame.get("id") != null && frame.get("id").isString()) frameId = frame.get("id").asString();
        if (frameId == null || frameId.isBlank()) throw new IllegalStateException("the render tab reported no main frame");
        t.cdp.send("Page.setDocumentContent",
                "{\"frameId\":\"" + Cdp.jsonEscape(frameId) + "\",\"html\":\"" + Cdp.jsonEscape(html) + "\"}");
        // No Page.bringToFront here on purpose: the operator is reading and
        // writing the chat while the agent browses, and raising the browser
        // window over the suite on every captured page stole the keyboard
        // from under their hands. The render tab stays where it is; switch to
        // it when you want to look.
    }

    /** The dedicated render tab: kept by target id, re-created over /json/new when the operator closed it. */
    private String renderTabId;

    private Tab renderTab() throws Exception {
        Tab t = renderTabId == null ? null : tabs.get(renderTabId);
        if (t == null) {
            HttpRequest req = HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + debugPort + "/json/new?about:blank"))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(5))
                    .PUT(HttpRequest.BodyPublishers.noBody()).build();
            HttpResponse<String> resp;
            try {
                resp = cdpHttp.send(req, HttpResponse.BodyHandlers.ofString());
            } catch (java.io.IOException first) {
                // Chromium before 111 answered GET for /json/new.
                req = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + debugPort + "/json/new?about:blank"))
                        .timeout(Duration.ofSeconds(5)).GET().build();
                resp = cdpHttp.send(req, HttpResponse.BodyHandlers.ofString());
            }
            Cdp.JsonValue v = Cdp.JsonValue.parse(resp.body());
            Cdp.JsonValue id = v.get("id");
            if (id == null || !id.isString()) throw new IllegalStateException(
                    "the browser did not open a render tab: " + resp.body());
            renderTabId = id.asString();
            refreshTabs();   // connects the new target (and re-syncs the rest)
            t = tabs.get(renderTabId);
        }
        if (t == null) throw new IllegalStateException("the render tab did not connect over the debugging port");
        return t;
    }

    /** browser_click: CSS selector or visible-text fallback, real click. */
    public synchronized String click(String target, Integer tabIdx) throws Exception {
        ensureLaunched();
        return evalJs(tab(tabIdx), CLICK_JS + "(\"" + Cdp.jsonEscape(target == null ? "" : target) + "\")");
    }

    /** browser_type: fill with native value setter + input/change events, optional submit. */
    public synchronized String type(String target, String text, boolean submit, Integer tabIdx) throws Exception {
        ensureLaunched();
        String argsJson = "\"" + Cdp.jsonEscape(target == null ? "" : target) + "\", "
                + "\"" + Cdp.jsonEscape(text == null ? "" : text) + "\", " + submit;
        return evalJs(tab(tabIdx), FILL_JS + "(" + argsJson + ")");
    }

    /** browser_evaluate: async JS in the page; result JSON capped at 6000 chars by the snippet. */
    public synchronized String evaluate(String js, Integer tabIdx) throws Exception {
        ensureLaunched();
        String expression = js == null ? "undefined" : js;
        return evalJs(tab(tabIdx), EVAL_JS_HEAD + expression + EVAL_JS_TAIL);
    }

    /**
     * browser_wait: poll Runtime.evaluate until the CSS selector exists (or is
     * visible with {@code visible}), up to timeoutMs - resolves the SPA case
     * where an immediate snapshot/evaluate would read stale state. Invalid
     * selectors fail immediately instead of burning the timeout.
     */
    public synchronized String waitFor(String css, long timeoutMs, boolean visible, Integer tabIdx) throws Exception {
        ensureLaunched();
        Tab t = tab(tabIdx);
        ensurePageEnabled(t);
        long deadline = System.currentTimeMillis() + Math.max(100, timeoutMs);
        boolean exists = false;
        String last = "";
        while (true) {
            last = evalJs(t, WAIT_JS + "(\"" + Cdp.jsonEscape(css == null ? "" : css) + "\")");
            if (last.contains("\"ok\":true")) {
                exists = true;
                if (!visible || last.contains("\"visible\":true")) return last;
            } else if (last.contains("invalid selector")) {
                return last; // syntax error: polling will never fix it
            }
            if (System.currentTimeMillis() >= deadline) {
                String what = visible && exists ? "element found but never became visible"
                        : "selector not found";
                return "{\"ok\":false,\"error\":\"" + what + " within " + Math.max(100, timeoutMs)
                        + " ms\",\"selector\":\"" + Cdp.jsonEscape(css == null ? "" : css) + "\"}";
            }
            Thread.sleep(250);
        }
    }

    /**
     * browser_screenshot: Page.captureScreenshot → PNG under
     * {home}/agent/screenshots/shot-<ts>.png. Returns the path + dimensions -
     * the operator sees the image, the agent gets the path.
     */
    public synchronized String screenshot(Integer tabIdx) throws Exception {
        ensureLaunched();
        Tab t = tab(tabIdx);
        ensurePageEnabled(t);
        Cdp.JsonValue r = t.cdp.send("Page.captureScreenshot", "{\"format\":\"png\"}");
        Cdp.JsonValue data = r.get("data");
        if (data == null || !data.isString()) {
            return "{\"ok\":false,\"error\":\"no screenshot data returned\"}";
        }
        byte[] png;
        try {
            png = Base64.getDecoder().decode(data.asString());
        } catch (IllegalArgumentException e) {
            return "{\"ok\":false,\"error\":\"screenshot data is not valid base64\"}";
        }
        Path dir = home.resolve("agent").resolve("screenshots");
        Files.createDirectories(dir);
        try {
            if (Files.getFileAttributeView(dir, java.nio.file.attribute.PosixFileAttributeView.class) != null)
                Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        } catch (Exception hardenFailed) { /* best effort */ }
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS").format(new java.util.Date());
        Path file = dir.resolve("shot-" + stamp + ".png");
        Files.write(file, png);
        try {
            if (Files.getFileAttributeView(file, java.nio.file.attribute.PosixFileAttributeView.class) != null)
                Files.setPosixFilePermissions(file, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (Exception hardenFailed) { /* best effort */ }
        int[] dims = pngDimensions(png);
        return "{\"ok\":true,\"path\":\"" + Cdp.jsonEscape(file.toString())
                + "\",\"width\":" + dims[0] + ",\"height\":" + dims[1]
                + ",\"bytes\":" + png.length + "}";
    }

    /** browser_select: pick an option of a &lt;select&gt; by value and/or visible label, with real events. */
    public synchronized String select(String css, String value, String label, Integer tabIdx) throws Exception {
        ensureLaunched();
        String args = "\"" + Cdp.jsonEscape(css == null ? "" : css) + "\", "
                + "\"" + Cdp.jsonEscape(value == null ? "" : value) + "\", "
                + "\"" + Cdp.jsonEscape(label == null ? "" : label) + "\"";
        return evalJs(tab(tabIdx), SELECT_JS + "(" + args + ")");
    }

    /**
     * browser_upload: stage local files on an &lt;input type=file&gt; via
     * DOM.setFileInputFiles (the only way files reach a file input - JS cannot
     * set them). Paths are resolved to absolute and must exist. The form still
     * has to be submitted for the upload to hit the wire.
     */
    public synchronized String upload(String css, List<String> files, Integer tabIdx) throws Exception {
        ensureLaunched();
        Tab t = tab(tabIdx);
        ensurePageEnabled(t);
        List<String> abs = new ArrayList<>();
        for (String f : files) {
            if (f == null || f.isBlank()) continue;
            Path p = Path.of(f.trim());
            if (!p.isAbsolute()) p = p.toAbsolutePath().normalize();
            if (!Files.exists(p)) {
                return "{\"ok\":false,\"error\":\"file not found: "
                        + Cdp.jsonEscape(p.toString()) + "\"}";
            }
            abs.add(p.toString());
        }
        if (abs.isEmpty()) return "{\"ok\":false,\"error\":\"no existing file paths provided\"}";
        String probe = evalJs(t, FILE_INPUT_JS + "(\"" + Cdp.jsonEscape(css == null ? "" : css) + "\")");
        if (!probe.contains("\"ok\":true")) return probe;
        Cdp.JsonValue doc = t.cdp.send("DOM.getDocument", "{\"depth\":1}");
        Cdp.JsonValue root = doc.get("root");
        int rootNodeId = root != null && root.get("nodeId") != null ? root.get("nodeId").asInt() : 0;
        if (rootNodeId == 0) return "{\"ok\":false,\"error\":\"DOM backend returned no document\"}";
        Cdp.JsonValue q = t.cdp.send("DOM.querySelector",
                "{\"nodeId\":" + rootNodeId + ",\"selector\":\"" + Cdp.jsonEscape(css == null ? "" : css) + "\"}");
        int nodeId = q.get("nodeId") != null ? q.get("nodeId").asInt() : 0;
        if (nodeId == 0) {
            return "{\"ok\":false,\"error\":\"element not found in the DOM backend: "
                    + Cdp.jsonEscape(css == null ? "" : css) + "\"}";
        }
        StringBuilder filesJson = new StringBuilder();
        for (String a : abs) {
            if (filesJson.length() > 0) filesJson.append(',');
            filesJson.append('"').append(Cdp.jsonEscape(a)).append('"');
        }
        t.cdp.send("DOM.setFileInputFiles", "{\"files\":[" + filesJson + "],\"nodeId\":" + nodeId + "}");
        String warn = abs.size() > 1 && probe.contains("\"multiple\":false")
                ? ",\"warning\":\"the input does not accept multiple files - only the first may be sent\""
                : "";
        return "{\"ok\":true,\"input\":\"" + Cdp.jsonEscape(css) + "\",\"files\":[" + filesJson + "]"
                + warn + ",\"note\":\"files staged - submit the form (browser_click on the submit button) to send them\"}";
    }

    // ------------------------------------------------------------------ scope guard API

    /**
     * Sets the host check applied to every request the agent browser makes while
     * the current navigation session is active (same criterion as the mission's
     * guardScope). Null disables the check. Called by BuiltinTools.hNavigate
     * right before each navigation.
     */
    public void setNavigationScopeGuard(Predicate<String> scopeCheck) {
        this.scopeCheck = scopeCheck;
    }

    /** Notes for requests the guard blocked since the last read (cleared on read). */
    public List<String> takeBlockedScopeNotes() {
        List<String> out = new ArrayList<>(blockedNotes);
        blockedNotes.clear();
        return out;
    }

    /** Description of the last auto-accepted JS dialog, or "" (cleared on read). */
    public String takeDialogNotice() {
        return dialogNotice.getAndSet("");
    }

    // ------------------------------------------------------------------ process/CDP

    /**
     * Attach to the suite browser: the same Chromium the operator opens with
     * "Open browser", routed through the proxy, with its profile and sessions.
     * When it is not running, start it through EmbeddedBrowser.launch - the
     * exact path the Open browser button uses - so the agent and the operator
     * share one browser, one profile, one route, and the agent then acts in
     * every tab the operator works in.
     */
    private void ensureLaunched() throws Exception {
        int dbg = EmbeddedBrowser.debugPort();
        if (dbg < 0) {
            ProxyServer server = proxyServer();
            if (server == null) {
                throw new IllegalStateException(
                        "Suite proxy server not started - there is nowhere to route the browser. "
                                + "DO NOT retry this action: tell the operator to open the Proxy tab (which starts the server) "
                                + "and wait for their confirmation before trying to navigate again.");
            }
            int proxyPort = -1;
            for (ProxyListener l : server.listeners()) {
                if (l.running) { proxyPort = l.port; break; }
            }
            if (proxyPort < 0) {
                throw new IllegalStateException(
                        "No proxy listener is running - the browser needs one to capture traffic. "
                                + "DO NOT retry this action: tell the operator to start a listener in the Proxy tab "
                                + "(intercept/listener start button) and wait for their confirmation.");
            }
            // Same preference as the manual browser (Settings > Tools > Browser),
            // one source of truth - but the agent defaults OFF: this browser may
            // render attacker-influenced content unattended.
            String err = EmbeddedBrowser.launch(server, null,
                    server.settings().getBool(BrowserFlags.RELAX_KEY, false));
            if (err != null) throw new IllegalStateException(err);
            dbg = EmbeddedBrowser.debugPort();
            if (dbg < 0) throw new IllegalStateException("the suite browser opened without a debugging port");
            // The browser needs a moment before its debugging port answers;
            // poll it here so the first tool call does not race the start-up.
            waitDebugPort(dbg, 15000);
        }
        if (debugPort != dbg) {
            debugPort = dbg;
            closeAllTabs();
        }
        refreshTabs();
    }

    /** Poll the debugging port until it answers, so the first tool call does
     *  not race the browser's start-up. */
    private void waitDebugPort(int port, long timeoutMs) throws InterruptedException {
        long until = System.currentTimeMillis() + timeoutMs;
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json/version"))
                .timeout(Duration.ofSeconds(2)).GET().build();
        while (System.currentTimeMillis() < until) {

            if (!EmbeddedBrowser.browserAlive())
                throw new IllegalStateException("the suite browser exited before its debugging port answered - see the launch log");
            try {
                cdpHttp.send(req, HttpResponse.BodyHandlers.ofString()).body();
                return;
            } catch (InterruptedException ie) {
                throw ie;
            } catch (Exception race) {
                Thread.sleep(200);
            }
        }
        throw new IllegalStateException("the suite browser's debugging port did not answer within " + (timeoutMs / 1000) + " s");
    }

    /**
     * Sync the tab set with the browser: connect every open page target, drop
     * the closed ones, and keep an active tab for calls that name none.
     */
    private void refreshTabs() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + debugPort + "/json/list"))
                .timeout(Duration.ofSeconds(3)).GET().build();
        String body;
        try {
            body = cdpHttp.send(req, HttpResponse.BodyHandlers.ofString()).body();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw ie;
        } catch (Exception e) {
            throw new IllegalStateException("the suite browser's debugging port stopped answering: " + e.getMessage());
        }
        java.util.LinkedHashMap<String, String[]> pages = parseTargets(body);
        for (Tab t : new ArrayList<>(tabs.values())) {
            if (!pages.containsKey(t.id)) {
                closeTab(t);
                tabs.remove(t.id);
            } else {
                String[] v = pages.get(t.id);
                t.url = v[1];
                t.title = v[2];
            }
        }
        for (Map.Entry<String, String[]> e : pages.entrySet()) {
            Tab t = tabs.get(e.getKey());
            if (t == null) {
                t = new Tab(e.getKey(), e.getValue()[0]);
                tabs.put(e.getKey(), t);
            }
            try {
                connectTab(t);
            } catch (RuntimeException ex) {
                Debug.log("agent browser: tab " + e.getValue()[2] + " did not connect: " + ex.getMessage());
            }
        }
        if (activeId == null || !tabs.containsKey(activeId)) {
            activeId = tabs.isEmpty() ? null : tabs.keySet().iterator().next();
        }
    }

    /**
     * The page targets of a /json/list body: target id → {wsUrl, url, title},
     * in the order the browser listed them and one entry per id. Extensions,
     * service workers and the browser target itself are not pages and are
     * passed over; so is a target without a debugging socket, which could not
     * be attached to. A body that does not parse yields no targets, which the
     * caller reads as every tab having closed.
     */
    static java.util.LinkedHashMap<String, String[]> parseTargets(String body) {
        java.util.LinkedHashMap<String, String[]> pages = new java.util.LinkedHashMap<>();   // id → {wsUrl, url, title}
        List<Object> targets = AgentJson.parseArray(body);
        if (targets != null) {
            for (Object o : targets) {
                if (o instanceof Map<?, ?> t && "page".equals(t.get("type"))
                        && t.get("id") instanceof String id
                        && t.get("webSocketDebuggerUrl") instanceof String u) {
                    pages.put(id, new String[]{u, str(t.get("url")), str(t.get("title"))});
                }
            }
        }
        return pages;
    }

    /** Open (or re-open) a tab's CDP connection: page events on, the guard armed when a session has it on. */
    private void connectTab(Tab t) throws Exception {
        if (t.cdp != null) {
            ensurePageEnabled(t);
            if (fetchGuardEnabled) armFetch(t);
            return;
        }
        t.cdp = Cdp.connect(t.wsUrl);
        t.cdp.onEvent((method, paramsJson) -> {
            t.events.offer(method);
            // The listener runs on the WebSocket reader thread and MUST NOT call
            // cdp.send (the response could only be read by this same thread →
            // deadlock). Parsing + enqueueing only; the guard thread answers.
            if ("Fetch.requestPaused".equals(method)) enqueuePausedRequest(t, paramsJson);
            else if ("Page.javascriptDialogOpening".equals(method)) {
                enqueueDialog(t, paramsJson);
                // A dialog is ALWAYS answered by the guard thread, never left
                // frozen on the page waiting for a scope navigation.
                startGuardThread();
            }
        });
        t.pageEnabled = false;
        t.fetchArmed = false;
        ensurePageEnabled(t);
        if (fetchGuardEnabled) armFetch(t);
    }

    /** The tab to act on: the one named by {@code index}, else the active one, else the first open. */
    private Tab tab(Integer index) throws Exception {
        if (tabs.isEmpty()) throw new IllegalStateException("the suite browser has no open tab");
        Tab t;
        if (index == null) {
            t = tabs.get(activeId);
            if (t == null) t = tabs.values().iterator().next();
        } else {
            int i = index;
            if (i < 0 || i >= tabs.size()) {
                throw new IllegalArgumentException("tab index " + i + " out of range: "
                        + tabs.size() + " tab(s) open (list them with browser_tabs)");
            }
            t = null;
            for (Tab c : tabs.values()) {
                if (i == 0) { t = c; break; }
                i--;
            }
        }
        if (t.cdp == null) connectTab(t);
        if (t.cdp == null) throw new IllegalStateException("the tab did not connect over the debugging port");
        activeId = t.id;
        return t;
    }

    private void closeTab(Tab t) {
        if (t.cdp != null) {
            try { t.cdp.close(); } catch (RuntimeException ignore) { }
            t.cdp = null;
        }
    }

    private void closeAllTabs() {
        for (Tab t : tabs.values()) closeTab(t);
        tabs.clear();
        activeId = null;
    }

    private static String str(Object o) { return o instanceof String s ? s : ""; }

    // ------------------------------------------------------------------ scope guard

    /** One Fetch.requestPaused event reduced to what the guard needs. */
    private record PausedRequest(Tab tab, String requestId, String url) { }

    /** One Page.javascriptDialogOpening event reduced to what the guard needs. */
    private record OpeningDialog(Tab tab, String type, String message) { }

    /** Extract (requestId, url) from a Fetch.requestPaused params JSON and queue it. */
    private void enqueuePausedRequest(Tab tab, String paramsJson) {
        String requestId = null;
        String url = null;
        try {
            Cdp.JsonValue p = Cdp.JsonValue.parse(paramsJson);
            if (p.get("requestId") != null && p.get("requestId").isString()) {
                requestId = p.get("requestId").asString();
            }
            Cdp.JsonValue req = p.get("request");
            if (req != null && req.get("url") != null && req.get("url").isString()) {
                url = req.get("url").asString();
            }
        } catch (RuntimeException ignore) {
            // unparsable params: requestId stays null and the job is dropped
        }
        if (requestId == null) return; // nothing identifiable to answer - cannot unblock
        guardJobs.add(new PausedRequest(tab, requestId, url));
    }

    /** Extract (type, message) from a Page.javascriptDialogOpening params JSON and queue it. */
    private void enqueueDialog(Tab tab, String paramsJson) {
        String type = "";
        String message = "";
        try {
            Cdp.JsonValue p = Cdp.JsonValue.parse(paramsJson);
            if (p.get("type") != null && p.get("type").isString()) type = p.get("type").asString();
            if (p.get("message") != null && p.get("message").isString()) message = p.get("message").asString();
        } catch (RuntimeException ignore) {
            // defaults answer the dialog regardless
        }
        guardJobs.add(new OpeningDialog(tab, type, message));
    }

    /**
     * Arms Fetch interception on EVERY open tab for the scope guard (and on
     * each tab opened later, through connectTab). The guard thread continues
     * everything while no scope check is set.
     */
    private void ensureFetchGuard() {
        startGuardThread();
        if (fetchGuardEnabled) return;
        fetchGuardEnabled = true;
        for (Tab t : tabs.values()) armFetch(t);
    }

    /** Arm Fetch interception on ONE tab (each new tab while the guard is on). */
    private void armFetch(Tab t) {
        if (t.fetchArmed || t.cdp == null) return;
        try {
            t.cdp.send("Fetch.enable",
                    "{\"patterns\":[{\"urlPattern\":\"*\",\"requestStage\":\"Request\"}]}");
            t.fetchArmed = true;
        } catch (RuntimeException e) {
            Debug.log("agent browser: could not arm the scope guard (Fetch.enable): " + e.getMessage());
        }
    }

    /** The answering thread runs for the life of the JVM; each job answers through its own tab. */
    private void startGuardThread() {
        Thread t = guardThread;
        if (t != null && t.isAlive()) return;
        t = new Thread(this::guardLoop, "agent-browser-guard");
        t.setDaemon(true);
        guardThread = t;
        t.start();
    }

    /** Drains paused requests and opening dialogs, answering each over its tab's CDP. */
    private void guardLoop() {
        LinkedBlockingQueue<Object> myJobs = guardJobs;
        while (true) {
            Object job;
            try {
                job = myJobs.poll(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (job == null) continue;
            try {
                if (job instanceof PausedRequest r) decidePausedRequest(r);
                else if (job instanceof OpeningDialog d) acceptDialog(d);
            } catch (RuntimeException e) {
                Debug.log("agent browser scope guard: " + e.getMessage());
            }
        }
    }

    /**
     * The scope decision for one request the agent browser makes: with no
     * navigation session going ({@code inScope} null) everything passes; a
     * browser-internal scheme (about/chrome/devtools/blob/data) never carries
     * target data and failing it could wedge the browser itself (error pages),
     * so it passes; anything else passes only when the navigation scope check
     * takes it - which is how a redirect out of scope is stopped too, since
     * the guard sees the request after Chromium followed the redirect.
     */
    static boolean guardAllows(String url, Predicate<String> inScope) {
        if (inScope == null) {
            return true;
        }
        String scheme = schemeOf(url);
        if (scheme != null && (scheme.equals("about") || scheme.equals("chrome")
                || scheme.equals("devtools") || scheme.equals("blob") || scheme.equals("data"))) {
            return true;
        }
        return url != null && inScope.test(url);
    }

    /**
     * In-scope (or unguarded) request → Fetch.continueRequest; anything whose
     * host fails the navigation scope check → Fetch.failRequest with
     * "blockedByClient", logged to Debug and noted for the next observation.
     */
    private void decidePausedRequest(PausedRequest r) {
        Tab t = r.tab();
        Cdp c = t.cdp;
        if (c == null) return;   // the tab closed while the job waited
        boolean allowed = guardAllows(r.url(), scopeCheck);
        if (allowed) {
            c.send("Fetch.continueRequest",
                    "{\"requestId\":\"" + Cdp.jsonEscape(r.requestId()) + "\"}");
            return;
        }
        c.send("Fetch.failRequest",
                "{\"requestId\":\"" + Cdp.jsonEscape(r.requestId()) + "\",\"errorReason\":\"blockedByClient\"}");
        String url = r.url();
        String host = hostOf(url);
        String note = "navigation to " + (host != null ? host : clipUrl(url))
                + " blocked: out of scope (redirect)";
        if (blockedNotes.addIfAbsent(note)) {
            Debug.log("agent browser scope guard: " + note);
        }
    }

    /**
     * A JS dialog (confirm/prompt/alert/beforeunload) otherwise freezes the page
     * and every later tool call: accept it by default and surface the text in
     * the next observation.
     */
    private void acceptDialog(OpeningDialog d) {
        Cdp c = d.tab().cdp;
        if (c == null) return;
        try {
            c.send("Page.handleJavaScriptDialog", "{\"accept\":true}");
        } catch (RuntimeException e) {
            Debug.log("agent browser: could not answer the JS dialog: " + e.getMessage());
            return;
        }
        String text = d.message() == null ? "" : d.message();
        if (text.length() > 200) text = text.substring(0, 200) + "…";
        dialogNotice.set("JS dialog (" + (d.type().isEmpty() ? "unknown" : d.type())
                + ") auto-accepted: \"" + text + "\"");
    }

    /** Host of an absolute URL, or null when it has none / does not parse. */
    private static String hostOf(String url) {
        if (url == null) return null;
        try {
            return URI.create(url.trim()).getHost();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Scheme of an absolute URL (lowercase), or null. */
    private static String schemeOf(String url) {
        if (url == null) return null;
        try {
            String s = URI.create(url.trim()).getScheme();
            return s == null ? null : s.toLowerCase(Locale.ROOT);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A URL reduced for a note line (no newlines, ≤80 chars). */
    private static String clipUrl(String url) {
        String s = url == null ? "?" : url.replaceAll("[\\r\\n\\t]", " ").trim();
        return "<" + (s.length() > 80 ? s.substring(0, 80) + "…" : s) + ">";
    }

    private void ensurePageEnabled(Tab t) {
        if (t.pageEnabled || t.cdp == null) return;
        try {
            t.cdp.send("Page.enable", "{}");
            t.pageEnabled = true;
        } catch (RuntimeException ignore) {
            // retried on the next call
        }
    }

    /** Wait for Page.loadEventFired OR Page.frameStoppedLoading (either commits a navigation). */
    private boolean awaitLoad(Tab t, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long left = deadline - System.currentTimeMillis();
            String m = t.events.poll(Math.min(left, 200), TimeUnit.MILLISECONDS);
            if (m != null && (m.equals("Page.loadEventFired") || m.equals("Page.frameStoppedLoading"))) {
                return true;
            }
        }
        return false;
    }

    /** Runtime.evaluate(returnByValue, awaitPromise) → the string the snippet returned. */
    private String evalJs(Tab t, String js) {
        Cdp.JsonValue r = t.cdp.send("Runtime.evaluate",
                "{\"expression\":\"" + Cdp.jsonEscape(js) + "\",\"returnByValue\":true,\"awaitPromise\":true}");
        if (r.get("exceptionDetails") != null) {
            return "{\"ok\":false,\"error\":\"JS exception in the page (check the expression)\"}";
        }
        Cdp.JsonValue result = r.get("result");
        Cdp.JsonValue value = result != null ? result.get("value") : null;
        if (value != null && value.isString()) return value.asString();
        return "{\"ok\":false,\"error\":\"the page returned no value (evaluate returned undefined?)\"}";
    }

    /** Width/height from the PNG IHDR chunk (bytes 16-23), or 0s when unreadable. */
    private static int[] pngDimensions(byte[] png) {
        try {
            if (png.length >= 24
                    && png[0] == (byte) 0x89 && png[1] == 0x50 && png[2] == 0x4E && png[3] == 0x47) {
                int w = ((png[16] & 0xFF) << 24) | ((png[17] & 0xFF) << 16)
                        | ((png[18] & 0xFF) << 8) | (png[19] & 0xFF);
                int h = ((png[20] & 0xFF) << 24) | ((png[21] & 0xFF) << 16)
                        | ((png[22] & 0xFF) << 8) | (png[23] & 0xFF);
                return new int[]{w, h};
            }
        } catch (RuntimeException ignore) {
            // fall through to the 0s
        }
        return new int[]{0, 0};
    }

    /** First ProxyTool's server, else null (never launches the embedded UI browser). */
    private ProxyServer proxyServer() {
        for (barfsuite.core.ToolModule t : ctx.tools()) {
            if (t instanceof ProxyTool pt) return pt.server();
        }
        return null;
    }

    // ------------------------------------------------------------------ helpers

    /** RFC 3986 scheme shape: [a-zA-Z][a-zA-Z0-9+.\-]* - detects an explicit scheme. */
    private static final Pattern SCHEME = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.\\-]*):(.*)$");
    /**
     * Schemes a navigation target may use; everything else is rejected. file and
     * ftp are deliberately NOT allowed: a prompt-injected page/model could point
     * the browser at local files (file:///etc/passwd, C:\Users\…) or exfiltrate
     * through ftp:// - reading local disk is not part of any web mission.
     */
    private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https", "ws", "wss");

    /**
     * URL normalization with a scheme allowlist: a bare
     * host defaults to http:// (pentest targets are usually http-only - lab
     * hosts, IPs with a port), an allowlisted explicit scheme is kept as
     * spelled, "host:port" (rest starts with a digit) is not a scheme and falls
     * through to the http-first prefix, and anything else (including file: and
     * ftp:, see ALLOWED_SCHEMES) returns null so the caller shows its
     * "DO NOT retry this action"-style error. Package-visible for
     * the URL-normalization test.
     */
    static String normalizeUrl(String input) {
        if (input == null) return null;
        String trimmed = input.trim();
        Matcher m = SCHEME.matcher(trimmed);
        if (m.matches()) {
            String rest = m.group(2);
            // "localhost:8080" parses as scheme+rest - a rest that starts with a
            // digit means the "scheme" is really a host:port → http-first prefix
            if (!rest.isEmpty() && Character.isDigit(rest.charAt(0))) return "http://" + trimmed;
            if (ALLOWED_SCHEMES.contains(m.group(1).toLowerCase(Locale.ROOT))) return trimmed;
            return null;
        }
        return "http://" + trimmed;
    }

    // ------------------------------------------------------------------ page snippets
    // Java text blocks still process escapes: "\\s+" yields the literal \s+ the JS needs.

    /** Compact outline appended to navigate/click/type observations (~small, cheap). */
    private static final String STATE_JS = """
            (() => {
              const vis = (el) => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el); return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' }
              const txt = (el) => (el.innerText || el.value || el.getAttribute('aria-label') || el.getAttribute('placeholder') || '').trim().replace(/\\s+/g, ' ').slice(0, 60)
              const uniq = (a) => [...new Set(a.filter(Boolean))]
              return JSON.stringify({
                url: location.href,
                title: document.title,
                buttons: uniq([...document.querySelectorAll('button, [role=button], input[type=button], input[type=submit]')].filter(vis).map(txt)).slice(0, 12),
                fields: [...document.querySelectorAll('input, textarea, select')].filter(vis).map((el) => ({ tag: el.tagName.toLowerCase(), name: el.name || el.id || el.getAttribute('placeholder') || '', type: el.type || '' })).slice(0, 10),
                links: uniq([...document.querySelectorAll('a[href]')].filter(vis).map((a) => txt(a) + ' → ' + a.href)).slice(0, 12),
                text: (document.body?.innerText || '').replace(/\\s+/g, ' ').slice(0, 500)
              })
            })()""".strip();

    private static final String SNAPSHOT_JS = """
            (() => {
              const vis = (el) => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el); return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' }
              const txt = (el) => (el.innerText || el.value || el.getAttribute('aria-label') || el.getAttribute('placeholder') || '').trim().replace(/\\s+/g, ' ').slice(0, 80)
              const uniq = (a) => [...new Set(a.filter(Boolean))]
              const inputs = [...document.querySelectorAll('input, textarea, select')].filter(vis).map((el) => ({ tag: el.tagName.toLowerCase(), type: el.type || '', name: el.name || el.id || el.getAttribute('placeholder') || '', value: String(el.value ?? '').slice(0, 40) })).slice(0, 25)
              const forms = [...document.querySelectorAll('form')].map((f) => ({ action: f.action, method: f.method, fields: [...f.querySelectorAll('input,select,textarea')].map((el) => el.name || el.type).filter(Boolean).join(',') })).slice(0, 10)
              return JSON.stringify({
                url: location.href,
                title: document.title,
                headings: uniq([...document.querySelectorAll('h1,h2,h3')].filter(vis).map(txt)).slice(0, 15),
                buttons: uniq([...document.querySelectorAll('button, [role=button], input[type=button], input[type=submit]')].filter(vis).map(txt)).slice(0, 30),
                links: uniq([...document.querySelectorAll('a[href]')].filter(vis).map((a) => txt(a) + ' → ' + a.href)).slice(0, 30),
                inputs,
                forms,
                text: (document.body?.innerText || '').replace(/\\s+/g, ' ').slice(0, 1500)
              })
            })()""".strip();

    private static final String CLICK_JS = """
            ((sel) => {
              let el = null
              try { el = document.querySelector(sel) } catch {}
              if (!el) {
                const want = sel.toLowerCase()
                el = [...document.querySelectorAll('button, a, [role=button], input[type=button], input[type=submit], summary, [onclick]')].find((c) => ((c.innerText || c.value || c.getAttribute('aria-label') || '') + '').trim().toLowerCase().includes(want)) ?? null
              }
              if (!el) return JSON.stringify({ ok: false, error: 'element not found: ' + sel })
              el.scrollIntoView({ block: 'center' })
              el.click()
              return JSON.stringify({ ok: true, tag: el.tagName.toLowerCase(), text: ((el.innerText || el.value || '') + '').trim().slice(0, 80), url: location.href })
            })""".strip();

    private static final String FILL_JS = """
            ((sel, val, sub) => {
              let el = null
              try { el = document.querySelector(sel) } catch {}
              if (!el) {
                const want = sel.toLowerCase()
                el = [...document.querySelectorAll('input, textarea')].find((i) => ((i.name || i.id || i.placeholder || i.getAttribute('aria-label') || '') + '').toLowerCase().includes(want)) ?? null
              }
              if (!el) return JSON.stringify({ ok: false, error: 'field not found: ' + sel })
              el.focus()
              const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype
              Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, val)
              el.dispatchEvent(new Event('input', { bubbles: true }))
              el.dispatchEvent(new Event('change', { bubbles: true }))
              let submitted = false
              if (sub) {
                const form = el.closest('form')
                if (form && typeof form.requestSubmit === 'function') { form.requestSubmit(); submitted = true }
                else { el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', bubbles: true })); submitted = true }
              }
              return JSON.stringify({ ok: true, field: el.name || el.id || sel, value: String(el.value ?? '').slice(0, 40), submitted })
            })""".strip();

    /** browser_wait probe: ok once the selector matches (visible reported for visible:true waits). */
    private static final String WAIT_JS = """
            ((sel) => {
              let el = null
              try { el = document.querySelector(sel) } catch (e) { return JSON.stringify({ ok: false, error: 'invalid selector: ' + String(e).slice(0, 120) }) }
              if (!el) return JSON.stringify({ ok: false, error: 'not yet' })
              const r = el.getBoundingClientRect()
              const s = getComputedStyle(el)
              const visible = r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none'
              return JSON.stringify({ ok: true, visible, tag: el.tagName.toLowerCase(), text: ((el.innerText || el.value || '') + '').trim().slice(0, 80) })
            })""".strip();

    /** browser_select: match an option by value and/or label, set it natively, dispatch input/change. */
    private static final String SELECT_JS = """
            ((sel, val, lab) => {
              let el = null
              try { el = document.querySelector(sel) } catch (e) { return JSON.stringify({ ok: false, error: 'invalid selector: ' + String(e).slice(0, 120) }) }
              if (!el || el.tagName !== 'SELECT') return JSON.stringify({ ok: false, error: 'select element not found: ' + sel })
              const wantLab = (lab || '').trim().toLowerCase()
              let opt = null
              for (const o of el.options) {
                if ((val && o.value === val) || (wantLab && ((o.label || o.text || '') + '').trim().toLowerCase() === wantLab)) { opt = o; break }
              }
              if (!opt) {
                const avail = [...el.options].slice(0, 20).map((o) => o.value + (o.value !== ((o.label || o.text || '') + '').trim() ? ' (' + ((o.label || o.text || '') + '').trim() + ')' : '')).join(', ')
                return JSON.stringify({ ok: false, error: 'option not found (value: ' + val + ', label: ' + lab + '). Available: ' + avail })
              }
              el.focus()
              Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set.call(el, opt.value)
              el.dispatchEvent(new Event('input', { bubbles: true }))
              el.dispatchEvent(new Event('change', { bubbles: true }))
              return JSON.stringify({ ok: true, selected: opt.value, label: ((opt.label || opt.text || '') + '').trim().slice(0, 80) })
            })""".strip();

    /** browser_upload pre-check: the selector must point at a real <input type=file>. */
    private static final String FILE_INPUT_JS = """
            ((sel) => {
              let el = null
              try { el = document.querySelector(sel) } catch (e) { return JSON.stringify({ ok: false, error: 'invalid selector: ' + String(e).slice(0, 120) }) }
              if (!el) return JSON.stringify({ ok: false, error: 'element not found: ' + sel })
              if (el.tagName !== 'INPUT' || el.type !== 'file') return JSON.stringify({ ok: false, error: 'not a file input (tag ' + el.tagName.toLowerCase() + ', type ' + (el.type || 'none') + ')' })
              return JSON.stringify({ ok: true, multiple: !!el.multiple })
            })""".strip();

    /** evaluate wraps the raw expression: EVAL_JS_HEAD + expression + EVAL_JS_TAIL. */
    private static final String EVAL_JS_HEAD = """
            (async () => {
              try {
                const r = await (""".strip();

    private static final String EVAL_JS_TAIL = """
            )
                const s = typeof r === 'string' ? r : (() => { try { return JSON.stringify(r) } catch { return String(r) } })()
                return JSON.stringify({ ok: true, result: s === undefined ? 'undefined' : String(s).slice(0, 6000) })
              } catch (err) {
                return JSON.stringify({ ok: false, error: String(err).slice(0, 300) })
              }
            })()""".strip();
}
