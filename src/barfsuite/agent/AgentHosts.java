package barfsuite.agent;

import java.util.List;
import java.util.Map;

/**
 * The "hosts" wiring, implemented by BarfSuiteHosts against the SuiteContext
 * (the hosts parameter);
 * every map returned is JSON-safe (String/Number/Boolean/Map/List only).
 */
public interface AgentHosts {

    // ---- flows (MessageStore) -------------------------------------------------
    /** Recent captured traffic, newest first. Fields: id, url, method, status, mimeType, time, source, flagged. */
    List<Map<String, Object>> flows(int limit);

    /** Full detail of one flow: url/method/headers/requestBody/responseBody/responseHeaders/status... */
    Map<String, Object> flow(String id);

    /**
     * Attach a finding to a flow (flag_flow). Raises a real Issue via ctx.addIssue
     * and highlights the log entry. Returns the PoC map: rawRequest, rawResponse, curl, issueId.
     */
    Map<String, Object> flagFlow(String flowId, String severity, String title, String payload, String note,
                                 String sessionId);

    // ---- replay (HttpClient) ---------------------------------------------------
    /** Send a raw HTTP request (CRLF-tolerant). Records a LogEntry(source "agente"). Returns flow-like map. */
    Map<String, Object> replay(String rawRequest, int timeoutSeconds);

    // ---- intercept (InterceptQueue) ---------------------------------------------
    /** Arm/disarm the proxy intercept per stage. */
    void interceptArm(boolean requestStage, boolean responseStage);

    boolean interceptArmed();

    /** Pending (currently presented) intercept items: id, stage, method, url, headers, body, responseHeaders... */
    List<Map<String, Object>> interceptPending();

    /** Forward or drop one pending item with optional edited bytes. Returns "applied" or "notFound". */
    String interceptDecide(String id, boolean forward, byte[] editedBody);

    // ---- browser (EmbeddedBrowser + CDP) ----------------------------------------
    boolean browserAvailable();

    /** The suite browser's open tabs as JSON: index, url, title, active. */
    String browserTabs() throws Exception;

    /** Navigate the tab named by {@code tabIdx} (null: the active one). */
    void browserNavigate(String url, Integer tabIdx) throws Exception;

    /** Page outline ≤8KB: title, headings, buttons, links, inputs, forms, text. */
    String browserSnapshot(Integer tabIdx) throws Exception;

    /**
     * Compact page state that rides along navigate/click/type observations so
     * the model iterates on fresh reality; "" when unavailable (no browser yet).
     */
    String browserPageState();

    /** Click by CSS selector or visible text, in the given tab (null: active). */
    String browserClick(String target, Integer tabIdx) throws Exception;

    /** Fill a field (selector/placeholder/name) with real input events; optional submit. */
    String browserType(String target, String text, boolean submit, Integer tabIdx) throws Exception;

    /** Run JS in the page, result capped at 6000 chars. */
    String browserEvaluate(String js, Integer tabIdx) throws Exception;

    // ---- findings/report ---------------------------------------------------------
    /** Generate the pentest report; opens it. Returns the file path. findings:
     *  null/"flagged" = only the agent-confirmed findings (flag_flow), "all" = every
     *  issue the suite holds. includeTraffic: attach the raw PoC per finding. */
    String generateReport(String sessionId, String findings, boolean includeTraffic);

    // ---- the whole suite ----------------------------------------------------------
    /**
     * The live SuiteContext, for the tools that read and drive the suite's own
     * tabs: Repeater, Intruder, Decoder, Organizer, site map, scope, issues,
     * scans, WebSocket, Collaborator (the suite-connected agent).
     */
    barfsuite.core.SuiteContext suite();

    // ---- comparer (Diff) ----------------------------------------------------------
    /**
     * Word- or byte-level diff of two texts through the Comparer's own engine
     * (barfsuite.comparer.Diff - the exact logic the compare window shows).
     * Returns differences (count of non-same blocks), blocks (the first
     * differing blocks, kind + clipped left/right sides) and blocksTruncated.
     */
    Map<String, Object> compareTexts(String a, String b, boolean words);

    // ---- sequencer (pure analysis) --------------------------------------------------
    /**
     * Token randomness analysis as a pure function: the Sequencer's FIPS
     * tests (monobit/poker/runs/long-run), spectral, chi-square, serial
     * correlation and compression, plus the effective-entropy grade and
     * sample reliability. JSON-safe map shaped by TokenAnalysis.
     */
    Map<String, Object> analyzeTokens(List<String> tokens);

    // ---- websocket -----------------------------------------------------------------
    /** The live WebSocket relay connections: id, host, url. */
    List<Map<String, Object>> wsConnections();

    /**
     * Inject a text frame into one live connection towards the server (the
     * WebSockets panel's replay). Records the frame in the suite's WebSocket
     * store and waits briefly for a server-to-client reply on the same
     * connection as the echo confirmation. Returns ok, id, host, sentLength,
     * live, echo (null when none arrived in time) - or ok:false with error and
     * the current live connections.
     */
    Map<String, Object> wsSendFrame(int connectionId, String text);

    // ---- session (cookie jar, macros) ------------------------------------------------
    /**
     * The session cookie jar, optionally filtered by host (case-insensitive
     * substring on the cookie's domain). Values are returned as stored - the
     * caller caps its own output size.
     */
    List<Map<String, Object>> cookies(String hostFilter);

    /**
     * Run a registered session macro synchronously with a bounded wait (~30 s):
     * every request is logged in the store exactly as SessionManager.runMacro
     * does and summarized (method, URL, status), with the extraction values.
     * Returns ok:false + the registered macro names when the name is unknown.
     */
    Map<String, Object> runSessionMacro(String name);

    // ---- scan launcher (refined) ------------------------------------------------------
    /**
     * Start a crawl (+ active audit) through the suite's scan launcher, as the
     * operator would. speed/accuracy (LOW/MEDIUM/HIGH, canonicalized by the
     * tool) are part of the request for the record: the engine owner (the
     * dashboard) registers a launcher that takes only url+audit, so the scan
     * starts with the owner's own configuration and the note field says so.
     */
    Map<String, Object> launchScan(String url, boolean audit, String speed, String accuracy);
}
