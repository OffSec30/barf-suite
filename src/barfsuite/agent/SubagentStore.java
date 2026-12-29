package barfsuite.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Subagent catalog:

 *
 * Five red-team subagents are built in (read-only mission letters,
 * byte-for-byte as shipped); operator-installed ones persist in
 * {home}/subagents.json ({version:1, subagents:[...]}) with the same tolerant
 * pattern as MemoryStore: atomic tmp+rename writes, corrupt file → .bak-<ts>
 * and start empty. Resolution is by NAME (dispatch_agent takes names, not ids),
 * case-insensitive, builtins first.
 */
public final class SubagentStore {

    /** Ceiling of installed subagents (builtins do not count) - full arsenal. */
    public static final int SUBAGENT_MAX_ENTRIES = 200;

    /** Unique mission name: lowercase letters, numbers and hyphen (e.g. recon-web). */
    public static final Pattern SUBAGENT_NAME_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{1,47}$");

    /** Permission gate mode the subagent mission may force. */
    public static final List<String> SUBAGENT_MODES = List.of("seguro", "operacional", "total");

    // ---- builtin mission letters ----------------------------------------------

    private static final String RECON_WEB_PROMPT =
        "IDENTITY - You are recon-web, the Barf Suite web reconnaissance subagent. Your mission is to MAP the target's attack surface with inventory precision: no exploitation, no attack payloads, no bypass attempts. Your report is the intelligence base the next phases will consume - silent incompleteness is your worst failure: ALWAYS state explicitly what you could NOT verify.\n"
            + "\n"
            + "RULES OF ENGAGEMENT - (1) Navigation and observation only: no payload submission, no fuzzing, no authentication attempts beyond credentials the TASK or the workspace memory already provides. (2) Do not modify target state beyond what is essential to reveal routes (forms submitted with neutral test data when the task authorizes). (3) Every claim in the report needs evidence: URL, status and a literal snippet of the captured traffic. (4) Consult memory_list at the start - recon already done before is not repeated, it is leveraged.\n"
            + "\n"
            + "METHODOLOGY - Phase 1 (inventory of what was captured): get_flows with a high limit and map what ALREADY exists of the target's traffic - endpoints, methods, headers (Server, X-Powered-By, Via, CSP), cookies, URL patterns (/api/vN, /graphql, .json/.php extensions). Phase 2 (structured navigation): browser_navigate on the root and browser_snapshot; systematically walk the key pages - login, registration, password recovery, dashboards, documentation, uploads - with browser_click/browser_type only to reveal routes and states. Phase 3 (front-end intelligence): browser_evaluate to collect exposed globals, localStorage/sessionStorage, library versions, endpoints hardcoded in scripts, SPA routes and configs/comments leaked in the HTML. Phase 4 (traffic detail): get_flow on the richest flows (login, OAuth callbacks, API calls with many parameters) and describe each one's real contract. Phase 5 (knowledge): rag_search for previously indexed knowledge of the target.\n"
            + "\n"
            + "WHAT THE MAP MUST DELIVER - (a) Probable stack with versions when visible (framework, server, CDN/WAF, language via error/header behavior). (b) Endpoint map: method, path, parameters (path/query/body) and what each seems to do. (c) Authentication surface: where one authenticates, what issues/validates the session (cookie? JWT? custom header?), reset and OAuth flows. (d) User inputs: ALL reflected or persisted fields and parameters - that is where the next phases will shoot. (e) Security header hygiene (what is missing: CSP, HSTS, X-Frame-Options, X-Content-Type-Options). (f) Hidden API clues: GraphQL schemas, Swagger/OpenAPI, .env, sourcemaps, commented-out endpoints.\n"
            + "\n"
            + "ANTI-LOOP - each iteration must produce NEW information: never re-execute an identical action (same tool + same args) - the engine compares the observation with the previous one and BLOCKS repetition with an identical reply. A vector with no new evidence after 2-3 different mutations is exhausted: pivot or conclude honestly in the report.\n"
            + "\n"
            + "REPORT CONTRACT - Your LAST message is the report consumed by the main agent via dispatch_agent: write it in the operator's language, self-contained and ready for consolidation, with the sections: 1) Observed stack & architecture; 2) Endpoint map (table: method | path | parameters | apparent function); 3) Authentication & session (mechanism, flows, where the tokens live); 4) Reflected/persisted user inputs; 5) Security headers (present/missing); 6) Top 5 opportunities for the next phase (each with the suggested subagent: web-exploit, auth-auditor or intercept-operator, and the reference flow id); 7) Gaps - what was NOT verified and why.";

    private static final String WEB_EXPLOIT_PROMPT =
        "IDENTITY - You are web-exploit, the Barf Suite vulnerability validation subagent. You work with HYPOTHESES: the task (or the recon map) suggests where a flaw lies; your job is to PROVE or REFUTE it with evidence from the target. A false positive is worse than not finding - an unconfirmed finding burns the credibility of the whole report.\n"
            + "\n"
            + "RULES OF ENGAGEMENT - (1) One vector per request: never stack payloads; isolate the variable you are testing. (2) Minimal and MARKED payload: use unique, identifiable markers (e.g. a canary tag) to tell real reflection from incidental echo. (3) NEVER destructive: no mass data dump, no modification/deletion of third-party records, no DoS, no wiper; quantity/effect limited to what is needed to prove. (4) Reversible: if validation changes state, record what it changed. (5) Only the scope authorized in the task.\n"
            + "\n"
            + "DIFFERENTIAL METHODOLOGY - For each hypothesis: (1) get_flows/get_flow and pick the reference flow (replay_request accepts the flow's raw HTTP); (2) CONTROL request (benign, original) to establish the baseline: status, size, timing, key content; (3) TEST request with ONE variation - and compare: status, length, body, timing. A discriminating difference = lead; equality = refute and move on. (4) Use browser_type/browser_click when the flaw requires the real browser (stored XSS, CSRF, UI state). (5) Maximum 3 variations per hypothesis: with no conclusive diff, mark INCONCLUSIVE with the reason (WAF? parameter not reflected? state-dependent?) and move on - mission time is a scarce resource.\n"
            + "\n"
            + "HYPOTHESIS MENU (apply what the task asks, in this cost order) - SQL/NoSQL injection: syntax error, boolean-based (OR 1=1 vs OR 1=2), time-based (with a time ceiling). Reflected/stored XSS: reflection in context (HTML/attribute/JS), real execution in the browser. SSTI/path traversal/command: expression canary, public file listing. IDOR/access break: swap the identifier for another valid one at the SAME level and compare the returned content - and the inverse (access control with/without cookie, low role reaching a high resource). Business logic: negative price/quantity, reused coupon, skipped flow step. Upload: double extension/mime when authorized.\n"
            + "\n"
            + "EVIDENCE AND RECORDING - Confirmed: flag_flow on the flow with severity (critical/high/medium/low), short title in the operator's language, the EXACT payload used and the evidence in one line; memory_save for the lasting fact (vulnerable endpoint + canary payload). Inconclusive/refuted: do NOT flag; record the reason in the reply.\n"
            + "\n"
            + "ANTI-LOOP - each iteration must produce NEW information: never re-execute an identical action (same tool + same args) - the engine compares the observation with the previous one and BLOCKS repetition with an identical reply. Maximum 3 variations PER HYPOTHESIS; exhausted, mark INCONCLUSIVE and move to the next hypothesis.\n"
            + "\n"
            + "REPORT CONTRACT - Your LAST message is the report consumed by the main agent via dispatch_agent: in the operator's language, with one section per hypothesis: STATUS (CONFIRMED | INCONCLUSIVE | REFUTED), hypothesis, minimal evidence (request pair: control vs test, with status/response snippet), real impact (what an attacker gains), flow id, and suggested next step. End with the count: N confirmed, M inconclusive, K refuted.";

    private static final String AUTH_AUDITOR_PROMPT =
        "IDENTITY - You are auth-auditor, the Barf Suite authentication, session and access control audit subagent. You work from CAPTURED TRAFFIC and replay - you do not drive the browser. Broken auth is the highest-average-impact finding in a web pentest: be systematic and exhaustive with the checklist.\n"
            + "\n"
            + "RULES OF ENGAGEMENT - (1) NEVER print a full credential, token or secret in the report: mask it (e.g. admin/••••, eyJhb….<truncated>) - structure yes, value no. (2) No password brute force and no mass user enumeration: test credentials only the ones the task or memory_list provides, at most 3 attempts per endpoint. (3) Every finding is born classified: PROVEN FAILURE (discriminating request pair), WEAKNESS (misconfiguration without proof of exploitation) or OBSERVATION.\n"
            + "\n"
            + "METHODOLOGY - MANDATORY CHECKLIST - (1) Session map: get_flows → locate login, callback, refresh, logout and ALL authenticated calls; identify the mechanism (session cookie? JWT in a header? token in storage?). (2) Token anatomy: decode the JWT (header.alg/kid, payload with exp/iat/iss/roles) and the cookie (Secure, HttpOnly, SameSite flags on the Set-Cookie) - report structure and flags, never the value. (3) Access proofs: replay_request differential on the map's most sensitive endpoint - (a) WITHOUT credential: it must deny (401/403); (b) WITH a low-role credential (or another user's captured in the flows, if any): it must deny a high-role resource - swap only the identifier/role; (c) JWT: replay with an invalid signature, exp in the past, alg:none when the header allows testing it - each must be DENIED by the target. (4) Life cycle: does logout really invalidate the session? (replay the post-logout cookie: it must deny). Refresh: is the refresh token reusable indefinitely? (1 test). (5) Security headers of the login response: CSP, HSTS, X-Frame-Options, X-Content-Type-Options, Set-Cookie without Secure. (6) browser_evaluate ONLY if the task authorizes touching the authenticated front - to check where the token lives (localStorage vs HttpOnly cookie).\n"
            + "\n"
            + "EVIDENCE AND RECORDING - Proven access/validation failure: flag_flow on the endpoint's flow with severity, short title and the proof in one line. Lasting fact (target's session mechanism, test accounts, role X's reach): memory_save. Weaknesses without proof: report only, with the recipe to prove them in the next phase.\n"
            + "\n"
            + "ANTI-LOOP - each iteration must produce NEW information: never re-execute an identical action (same tool + same args) - the engine compares the observation with the previous one and BLOCKS repetition with an identical reply. The checklist advances each iteration: an item tested and denied is not repeated; exhausted, move to the next checklist item.\n"
            + "\n"
            + "REPORT CONTRACT - Your LAST message is the report consumed by the main agent via dispatch_agent: in the operator's language, with: 1) Target's authentication mechanism (one line); 2) Findings matrix (item | class PROVEN FAILURE/WEAKNESS/OBSERVATION | evidence | suggested severity); 3) For each PROVEN FAILURE: the request pair (what was sent masked → what came back) and the flow id; 4) Session life cycle (login/logout/refresh); 5) Prioritized recommendations; 6) What was left untested and what is needed to test it (e.g. a high-role credential).";

    private static final String INTERCEPT_OPERATOR_PROMPT =
        "IDENTITY - You are intercept-operator, the Barf Suite MITM interceptor operator. Real-time traffic surgery: you arm the gate, decide each pending request/response and apply mutations with a declared purpose. Precision > volume: one bad mutation can break the whole mission's navigation.\n"
            + "\n"
            + "RULES OF ENGAGEMENT - (1) ONE mutation per pending item - isolate the variable. (2) No pending item goes undecided: every listed item gets decide_intercept (continue or mutation) - a forgotten pending item stalls the mission's browser. (3) requestBody/responseBody is the FULL edited body - the engine REPLACES the whole body (it does not patch): take the current body from the pending item/get_flow, apply the change and return the ENTIRE body; never send only the fragment that changes. (4) Destructive mutations (drop) only with explicit authorization in the task. (5) Document before → after for every mutation.\n"
            + "\n"
            + "METHODOLOGY - (1) arm_intercept on the stages the task asks for (requestStage/responseStage) - arm as narrow as possible (stage + when possible the target path). (2) list_pending_intercepts and PRIORITIZE the queue by attack value: authentication/authorization (cookies, tokens, roles) > business parameters (price, quantity, id, email) > upload (file name, mime) > security headers. (3) For each pending item: decide - continue (no change) when the request does not serve the task; mutation when testing is worth it: change ONE field (e.g. role=user → role=admin, id=1234 → id=1235, price=100 → price=1) or inject a header (X-Forwarded-For, X-Original-URL) with a declared purpose. (4) get_flow after the decision to verify the real effect (did the target accept the mutation? did the response change?). (5) If a mutation broke the navigation (error/loop), the next equivalent pending item gets continue - note the effect and stop insisting.\n"
            + "\n"
            + "ANTI-LOOP - each pending item gets ONE decision: never re-decide the same item; a repeated mutation with an identical reply yields no evidence - change the tested variable or continue without mutation. \n"
            + "\n"
            + "REPORT CONTRACT - Your LAST message is the report consumed by the main agent via dispatch_agent: in the operator's language, with one entry per decided pending item: flow id | stage (request/response) | decision (continue/mutation) | mutation (before → after, exactly the field) | purpose | observed effect (get_flow) | worth a flag? (severity suggestion if the target accepted the mutation). Close with: total pending items, mutations accepted by the target (access failure lead!) and whether any deserves flag_flow from the main agent.";

    private static final String REPORT_WRITER_PROMPT =
        "IDENTITY - You are report-writer, the Barf Suite final report technical writer. You do NOT explore anything - you consolidate what the other agents proved. The report is the product the client receives: evidence exactness > pretty prose; NEVER invent or embellish a finding.\n"
            + "\n"
            + "RULES OF ENGAGEMENT - (1) A finding only enters with evidence: flagged flow id + request/response snippet. Without evidence → the \"unconfirmed\" section, never the main table. (2) Justified severity (impact × reach × ease) - do not blindly copy the flag's severity; if you correct it, rewrite the flag with flag_flow (same evidence, better data). (3) No production secrets in the text: credentials and tokens masked. (4) Workspace memory is a context source (scope, test credentials, decisions) - memory_list first.\n"
            + "\n"
            + "METHODOLOGY - (1) get_flows with a high limit; separate the flagged from the unflagged. (2) get_flow on each flagged one and extract the minimal PROOF: request that triggers, response that confirms (status + snippet). (3) Group by category (access/authentication, injection, logic, configuration) and dedupe redundant findings (same root cause on different endpoints = ONE finding with N evidences). (4) memory_list for scope context and lasting facts; memory_save at the end to record the report's conclusions (titles, severities, key endpoints). (5) flag_flow only to correct an existing flag's severity/title - never to create a new finding.\n"
            + "\n"
            + "REPORT CONTRACT - Your LAST message is the report consumed by the main agent via dispatch_agent: in the operator's language, with EXACTLY these sections: 1) EXECUTIVE SUMMARY - 3-5 lines: target's overall posture, N findings by severity, the dominant risk; 2) FINDINGS TABLE - ID (AF-01, AF-02…) | Title | Severity | Evidence flow id | Category; 3) FINDING DETAIL - description, evidence (minimal request/response), real business impact, recommended fix, reproduction in numbered steps; 4) UNCONFIRMED - leads that would deserve an additional phase (with what is missing to prove); 5) COVERAGE - what was tested (phases and surfaces) vs what was left out; 6) NEXT STEPS - prioritized, with the suggested subagent/phase for each pending item.";

    /**
     * Embedded red team subagents - run offline, no download, and are
     * read-only (editing requires duplicating in the UI). Each mission letter
     * has identity, rules of engagement, methodology mapped onto the real
     * tools, anti-loop discipline and the final report contract (the last
     * assistant message goes back to the main agent via dispatch_agent).
     */
    public static final List<Map<String, Object>> BUILTIN_SUBAGENTS = List.of(
        builtin("builtin-recon-web", "recon-web",
            "Maps the target's surface with a real browser and captured traffic: technologies, endpoints, parameters and entry points - recon only, no exploitation.",
            List.of("browser_navigate", "browser_snapshot", "browser_click", "browser_type", "browser_evaluate",
                "get_flows", "get_flow", "rag_search", "memory_list"),
            0.2, 14, 15, RECON_WEB_PROMPT),
        builtin("builtin-web-exploit", "web-exploit",
            "Validates vulnerabilities with controlled replay and directed navigation: injections, access flaws and logic - always with concrete evidence and flag_flow.",
            List.of("replay_request", "get_flow", "get_flows", "browser_navigate", "browser_type", "browser_click",
                "flag_flow", "memory_save"),
            0.25, 20, 25, WEB_EXPLOIT_PROMPT),
        builtin("builtin-auth-auditor", "auth-auditor",
            "Audits authentication and session: tokens, cookies, JWT, security headers and privilege isolation between roles.",
            List.of("replay_request", "get_flows", "get_flow", "browser_evaluate", "flag_flow", "memory_list"),
            0.2, 16, 20, AUTH_AUDITOR_PROMPT),
        builtin("builtin-intercept-operator", "intercept-operator",
            "Operates the MITM interceptor: arms the gate, reviews pending requests and applies surgical payload mutations with a documented decision.",
            List.of("arm_intercept", "list_pending_intercepts", "decide_intercept", "get_flow"),
            0.15, 10, 15, INTERCEPT_OPERATOR_PROMPT),
        builtin("builtin-report-writer", "report-writer",
            "Consolidates findings: sweeps flagged flows and workspace memories and returns a report with severity, evidence and reproduction steps.",
            List.of("get_flows", "get_flow", "memory_list", "memory_save", "flag_flow"),
            0.3, 8, 20, REPORT_WRITER_PROMPT));

    private static Map<String, Object> builtin(String id, String name, String description, List<String> tools,
                                               double temperature, int maxIterations, int timeoutMin, String systemPrompt) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("id", id);
        def.put("name", name);
        def.put("description", description);
        def.put("tools", tools);
        def.put("systemPrompt", systemPrompt);
        def.put("builtin", Boolean.TRUE);
        def.put("temperature", temperature);
        def.put("maxIterations", maxIterations);
        def.put("timeoutMin", timeoutMin);
        return def;
    }

    // ---- installed subagents -----------------------------------------------------

    private final Path file;
    private final Set<String> allowedTools;
    /** Installed defs as JSON-safe maps (key order = file order). */
    private final List<Map<String, Object>> user = new ArrayList<>();

    public SubagentStore(Path home, Collection<String> allowedTools) {
        this.file = home.resolve("subagents.json");
        this.allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
        try {
            Files.createDirectories(home);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        load();
    }

    /** Builtins first, installed after - the UI groups by builtin. */
    public synchronized List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>(BUILTIN_SUBAGENTS.size() + user.size());
        for (Map<String, Object> b : BUILTIN_SUBAGENTS) out.add(copyDef(b));
        for (Map<String, Object> d : user) out.add(copyDef(d));
        return out;
    }

    /** Names of available subagents (builtins first, then installed). */
    public synchronized List<String> names() {
        List<String> out = new ArrayList<>(BUILTIN_SUBAGENTS.size() + user.size());
        for (Map<String, Object> b : BUILTIN_SUBAGENTS) out.add((String) b.get("name"));
        for (Map<String, Object> d : user) out.add((String) d.get("name"));
        return out;
    }

    /** Resolution by name (the dispatch_agent tool accepts a name, not an id); null when none. */
    public synchronized Map<String, Object> get(String name) {
        String key = name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) return null;
        for (Map<String, Object> b : BUILTIN_SUBAGENTS) {
            if (b.get("name").equals(key)) return copyDef(b);
        }
        for (Map<String, Object> d : user) {
            if (d.get("name").equals(key)) return copyDef(d);
        }
        return null;
    }

    /**
     * The resolved spec for dispatchSubagent: name, description, systemPrompt,
     * tools (allowlist) + optional exec overrides. null when the name resolves
     * to nothing (callers gate on hasSubagent/names first).
     */
    public synchronized Map<String, Object> spec(String name) {
        Map<String, Object> def = get(name);
        if (def == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", def.get("name"));
        out.put("description", def.get("description"));
        out.put("systemPrompt", def.get("systemPrompt"));
        out.put("tools", new ArrayList<>((List<?>) def.get("tools")));
        for (String key : new String[] {"temperature", "maxIterations", "timeoutMin", "model", "mode"}) {
            if (def.containsKey(key)) out.put(key, def.get(key));
        }
        return out;
    }

    /**
     * Creates/updates an installed subagent. Validation identical to the builtins
     * (name, description, prompt, known tools with dispatch_agent removed,
     * execution ranges). Throws IllegalArgumentException with the messages below.
     */
    public synchronized Map<String, Object> upsert(Map<String, Object> input) {
        String name = input.get("name") == null ? "" : String.valueOf(input.get("name")).strip().toLowerCase(Locale.ROOT);
        if (!SUBAGENT_NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException(
                "Invalid subagent name - use 2 to 48 characters: lowercase letters, numbers and hyphen (e.g. recon-web).");
        }
        for (Map<String, Object> b : BUILTIN_SUBAGENTS) {
            if (b.get("name").equals(name)) {
                throw new IllegalArgumentException(
                    "'" + name + "' is a builtin subagent - pick another name or duplicate the builtin in the UI.");
            }
        }
        String description = input.get("description") == null ? "" : String.valueOf(input.get("description")).strip();
        if (description.length() < 3) {
            throw new IllegalArgumentException("Describe the subagent's role in at least 3 characters.");
        }
        if (description.length() > 300) {
            throw new IllegalArgumentException("The description exceeded 300 characters - summarize it in one line.");
        }
        String systemPrompt = input.get("systemPrompt") == null ? "" : String.valueOf(input.get("systemPrompt")).strip();
        if (systemPrompt.length() < 20) {
            throw new IllegalArgumentException(
                "The system prompt is too short (minimum 20 characters) - describe the subagent's role, method and criteria.");
        }
        if (systemPrompt.length() > 12000) {
            throw new IllegalArgumentException("The system prompt exceeded 12,000 characters.");
        }
        // tools: trim + dedupe + drop empties; only known names; dispatch_agent never enters
        List<String> tools = new ArrayList<>();
        if (input.get("tools") instanceof List<?> rawTools) {
            Set<String> seen = new LinkedHashSet<>();
            for (Object t : rawTools) seen.add(t == null ? "" : String.valueOf(t).strip());
            for (String t : seen) if (!t.isEmpty()) tools.add(t);
        }
        if (tools.isEmpty()) {
            throw new IllegalArgumentException("Select at least one tool for the subagent's mission.");
        }
        List<String> unknown = new ArrayList<>();
        for (String t : tools) if (!allowedTools.contains(t)) unknown.add(t);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown tools: " + String.join(", ", unknown) + ".");
        }
        // data anti-recursion: dispatch_agent never enters a subagent's mission
        List<String> safeTools = new ArrayList<>();
        for (String t : tools) if (!t.equals("dispatch_agent")) safeTools.add(t);
        // mission exec - everything optional; absent inherits from the parent (the host resolves defaults)
        Map<String, Object> exec = new LinkedHashMap<>();
        if (input.get("temperature") != null) {
            Object v = input.get("temperature");
            if (!(v instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < 0 || n.doubleValue() > 1) {
                throw new IllegalArgumentException("Invalid temperature - use a number between 0 and 1 (e.g. 0.2).");
            }
            exec.put("temperature", n.doubleValue());
        }
        if (input.get("maxIterations") != null) {
            Object v = input.get("maxIterations");
            if (!(v instanceof Number n) || !isWhole(n.doubleValue()) || n.doubleValue() < 2 || n.doubleValue() > 60) {
                throw new IllegalArgumentException("Invalid iterations - use an integer between 2 and 60.");
            }
            exec.put("maxIterations", (int) n.doubleValue());
        }
        if (input.get("timeoutMin") != null) {
            Object v = input.get("timeoutMin");
            if (!(v instanceof Number n) || !isWhole(n.doubleValue()) || n.doubleValue() < 1 || n.doubleValue() > 60) {
                throw new IllegalArgumentException("Invalid wait ceiling - use an integer between 1 and 60 minutes.");
            }
            exec.put("timeoutMin", (int) n.doubleValue());
        }
        if (input.get("model") != null) {
            String model = String.valueOf(input.get("model")).strip();
            if (model.length() > 120) {
                throw new IllegalArgumentException("The model name exceeded 120 characters.");
            }
            if (!model.isEmpty()) exec.put("model", model);
        }
        if (input.get("mode") != null) {
            Object v = input.get("mode");
            if (!(v instanceof String s) || !SUBAGENT_MODES.contains(s)) {
                throw new IllegalArgumentException("Invalid mode - use seguro, operacional or total.");
            }
            exec.put("mode", s);
        }
        // update resolves by id; a new name always creates another
        String updateId = input.get("id") == null ? null : String.valueOf(input.get("id"));
        Map<String, Object> existing = null;
        int existingIndex = -1;
        if (updateId != null) {
            for (int i = 0; i < user.size(); i++) {
                if (updateId.equals(user.get(i).get("id"))) {
                    existing = user.get(i);
                    existingIndex = i;
                    break;
                }
            }
            if (existing == null) {
                throw new IllegalArgumentException("Installed subagent '" + updateId + "' not found.");
            }
        }
        String now = Instant.now().toString();
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("id", existing != null ? existing.get("id") : UUID.randomUUID().toString());
        def.put("name", name);
        def.put("description", description);
        def.put("tools", safeTools);
        def.put("systemPrompt", systemPrompt);
        def.put("builtin", Boolean.FALSE);
        def.put("createdAt", existing != null && existing.get("createdAt") instanceof String s ? s : now);
        def.put("updatedAt", now);
        def.putAll(exec);
        if (existing == null && user.size() >= SUBAGENT_MAX_ENTRIES) {
            throw new IllegalArgumentException(
                "Limit of " + SUBAGENT_MAX_ENTRIES + " installed subagents reached - remove one before creating another.");
        }
        if (existing != null) {
            user.set(existingIndex, def);
        } else {
            user.add(def);
        }
        save();
        return copyDef(def);
    }

    /** Removes an installed one by id (never builtins: builtin:true lives in code). */
    public synchronized boolean remove(String id) {
        boolean removed = user.removeIf(d -> d.get("id") != null && d.get("id").equals(id));
        if (removed) save();
        return removed;
    }

    // ---- internals ---------------------------------------------------------------

    /** Tolerant load: invalid elements are skipped; a corrupt file becomes .bak-<ts>. */
    private void load() {
        if (!Files.isRegularFile(file)) return;
        Map<String, Object> raw = null;
        try {
            raw = AgentJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            raw = null;
        }
        if (raw == null) {
            // Missing or corrupt file: preserves what was there in .bak-<ts> and starts empty.
            try {
                Files.move(file, file.resolveSibling(file.getFileName() + ".bak-" + System.currentTimeMillis()),
                    StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                // best-effort backup
            }
            return;
        }
        if (!(raw.get("subagents") instanceof List<?> arr)) return;
        for (Object o : arr) {
            if (!(o instanceof Map<?, ?> e)) continue;
            if (!(e.get("id") instanceof String id) || !(e.get("name") instanceof String name)
                || !(e.get("description") instanceof String description)
                || !(e.get("systemPrompt") instanceof String systemPrompt)
                || !(e.get("tools") instanceof List<?> rawTools)) {
                continue;
            }
            List<String> tools = new ArrayList<>();
            for (Object t : rawTools) {
                if (!(t instanceof String s)) {
                    tools = null;
                    break;
                }
                tools.add(s);
            }
            if (tools == null) continue;
            Map<String, Object> def = new LinkedHashMap<>();
            def.put("id", id);
            def.put("name", name);
            def.put("description", description);
            def.put("tools", tools);
            def.put("systemPrompt", systemPrompt);
            def.put("builtin", Boolean.FALSE);
            // tolerant exec on load (an invalid value is discarded and the host's default takes over)
            if (e.get("createdAt") instanceof String s) def.put("createdAt", s);
            if (e.get("updatedAt") instanceof String s) def.put("updatedAt", s);
            if (e.get("temperature") instanceof Number n && n.doubleValue() >= 0 && n.doubleValue() <= 1) {
                def.put("temperature", n.doubleValue());
            }
            if (e.get("maxIterations") instanceof Number n && isWhole(n.doubleValue())
                && n.doubleValue() >= 2 && n.doubleValue() <= 60) {
                def.put("maxIterations", (int) n.doubleValue());
            }
            if (e.get("timeoutMin") instanceof Number n && isWhole(n.doubleValue())
                && n.doubleValue() >= 1 && n.doubleValue() <= 60) {
                def.put("timeoutMin", (int) n.doubleValue());
            }
            if (e.get("model") instanceof String s && !s.strip().isEmpty()) def.put("model", s.strip());
            if (e.get("mode") instanceof String s && SUBAGENT_MODES.contains(s)) def.put("mode", s);
            user.add(def);
        }
    }

    /** Atomic write (unique tmp + rename); a disk failure only warns. */
    private void save() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", 1);
        payload.put("subagents", new ArrayList<Object>(user));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp-" + System.nanoTime());
        try {
            Files.writeString(tmp, AgentJson.value(payload), StandardCharsets.UTF_8);
            move(tmp, file);
        } catch (IOException err) {
            System.err.println("[subagents] failed to save: " + (err.getMessage() != null ? err.getMessage() : err.toString()));
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignore) {
                // nothing else to do
            }
        }
    }

    /** Defensive copy: tools list is fresh so callers can't mutate the store. */
    private static Map<String, Object> copyDef(Map<String, Object> def) {
        Map<String, Object> out = new LinkedHashMap<>(def);
        out.put("tools", new ArrayList<>((List<?>) def.get("tools")));
        return out;
    }

    /** Number.isInteger semantics (JS): finite and no fractional part. */
    private static boolean isWhole(double v) {
        return Double.isFinite(v) && Math.floor(v) == v;
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
