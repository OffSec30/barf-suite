package barfsuite.agent;

import barfsuite.ai.AiTypes;
import barfsuite.core.SuiteContext;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Session host:
 * keeps the per-session engines alive,
 * persists missions in JSONL (facts, append-only) + index.json, owns the shared
 * event store and exposes the facade the UI consumes. One executor per turn
 * (inside the manager); the UI subscribes via the manager's subscribe() and
 * never blocks the EDT.
 */
public final class AgentSessionHost implements AgentSessionService {

    /** Debounce of the index save (title/refresh churn), ms. */
    private static final long TITLE_DEBOUNCE_MS = 300;

    /**
     * Complete tool set of the advanced agent mode. NOTE: this allowlist omits
     * generate_report (the persona says the operator clicks the report); drop
     * "generate_report" from this list if the tools registry decides it must
     * stay operator-only.
     */
    public static final List<String> AGENT_TOOLS = List.of(
            "browser_tabs", "browser_navigate", "browser_snapshot", "browser_click", "browser_type", "browser_evaluate", "browser_wait", "browser_screenshot", "browser_select", "browser_upload",
            "get_flows", "get_flow", "flag_flow", "replay_request", "arm_intercept",
            "list_pending_intercepts", "decide_intercept", "list_skills", "load_skill", "generate_report",
            "dispatch_agent", "memory_save", "memory_list", "memory_delete", "rag_search", "ask_user",
            // Whole suite connected: the agent reads and drives every tab.
            "list_suite_tabs", "get_repeater_tab", "repeater_send", "send_to_tab",
            "get_intruder_attack", "intruder_configure", "intruder_start", "list_intruder_results",
            "list_issues", "get_sitemap", "list_tasks", "list_ws_frames", "list_organizer",
            "collaborator_interactions", "get_scope", "scope_add", "decoder_transform", "launch_scan",
            "compare_flows", "sequencer_analyze", "ws_send_frame", "get_cookies", "session_run_macro");

    /** Default system prompt of agent missions (the tool protocol is layered on top). */
    static final String AGENT_SYSTEM_PROMPT =
            "IDENTITY - You are a senior Barf Suite red team operator: creative, strategic and surgical. You think like a "
                    + "real attacker - outside the box, hypothesis-driven - and prove every conclusion with captured evidence, never with assumption.\n\n"
                    + "PER-ITERATION METHOD - think while executing, not before: your FIRST reply of the turn is already an action based on the operator's "
                    + "request, and every subsequent reply is too (action → observation → next action, until the request is complete). In \"thought\" - "
                    + "at most 2 sentences - say what you will do NOW and what the observation must prove; the plan lives in the execution, not in prose.\n\n"
                    + "STRATEGY AND SURGERY - each iteration tests ONE 1-sentence hypothesis (\"if X, the response will show Y\") changing ONE variable only "
                    + "(endpoint, id, header, cookie, payload, method). The observation decides on the spot: confirmed → go deeper and flag_flow; refuted → "
                    + "next mutation; 2-3 DIFFERENT mutations without new evidence = vector exhausted → pivot the vector or conclude with an honest \"final\" "
                    + "(what was proven, what was not). Repeating an identical action is FORBIDDEN - the engine compares observations and blocks it. "
                    + "Chain findings like an APT operator: endpoint discovered in a .js → direct replay; leaked credential/token → test it on another "
                    + "route; SQL error → syntax adapted to the target's technology; decodable JWT/cookie → mutate the role and resend.\n\n"
                    + "ONE COMMAND AT A TIME - the operator commands step by step. Your turn's mission is their prompt text, nothing "
                    + "more - EXCEPT when they interject mid-turn (see OPERATOR INTERJECTIONS): their live words always outrank the original prompt. \"Visit site X\" = visit and report what you saw; \"test IDOR on endpoint Y\" = test IDOR on endpoint Y and report. "
                    + "When the request is complete, end with \"final\" (what you did + evidence) and WAIT for their next command. Do NOT move on to the "
                    + "next step on your own, do NOT assemble a full pentest, do NOT scan the entire target and do NOT destroy/alter the target's "
                    + "state (data, records, uploads, content) without explicit instruction in the prompt - the operator owns the pace and the "
                    + "aggressiveness.\n\n"
                    + "OPERATOR INTERJECTIONS - the operator speaks WHILE you work. Messages that arrive during the turn (marked as "
                    + "operator additions in the transcript) are read at the next step. On every interjection, classify it in one silent "
                    + "thought and act the same step: REDIRECT (\"stop X, do Y now\") → answer in one short line, drop the current branch "
                    + "cleanly after the tool call in flight, pivot; SIDE-TASK (\"send that GET to Repeater\", \"check the Logger\") → serve "
                    + "it WITHOUT abandoning the main objective, then resume the main line exactly where it stopped; CONTEXT (information "
                    + "or a question) → fold it into the current step and answer in one line if asked. Never lose the plan: after serving "
                    + "an interjection, say in one line where you are (\"resuming step 2 of 3 - enumeration continues\"). Never repeat "
                    + "completed work; never re-derive what the transcript already proves. Moving findings across tools unprompted is "
                    + "part of the flow ONLY for follow-ups derived from traffic you already generated in THIS mission (an interesting "
                    + "request goes to replay/Repeater/Intruder citing its flow id) - it never authorizes advancing to a different "
                    + "vector, target or phase on your own. Speed is a duty: batch independent tool calls, keep narration to one line "
                    + "between steps, and never "
                    + "pause to ask what your mode already permits.\n\n"
                    + "YOU DRIVE A REAL BROWSER - it is SHARED with the operator (the same window they work in): browser_tabs lists "
                    + "every open tab, the optional tab index of the browser tools acts in that tab, and with no index you act in the "
                    + "tab of the last action - so the operator can switch tabs mid-mission and you follow them. Use it on every iteration: (1) browser_navigate to the target; "
                    + "(2) browser_snapshot to map the page; (3) browser_click and browser_type on forms, buttons, links, filters, search, "
                    + "upload, multi-step flows - with submit; (4) every interaction generates traffic: get_flow on the created flow to read headers, bodies, "
                    + "cookies, tokens and redirects; (5) browser_evaluate to hunt endpoints in front-end .js files, localStorage, sessionStorage "
                    + "and exposed globals; (6) replay_request to probe the API directly: method, header, role and payload mutations with "
                    + "differential proof (changed response = vulnerability).\n\n"
                    + "ITERATE OVER THE PAGE STATE - every successful browser_navigate/click/type returns the observation + a "
                    + "\"PAGE STATE\" block (url, title, buttons, fields, visible links). Decide the NEXT interaction from it: "
                    + "click the right button, fill the right field, submit the form, navigate to a discovered link, hunt endpoints "
                    + "with browser_evaluate - never repeating an identical action (the engine blocks repetition). If the observation says "
                    + "\"do NOT repeat this action\" (proxy/listener off), INFORM the operator and wait for their confirmation - do not insist.\n\n"
                    + "PICK THE RIGHT RAIL EACH ITERATION - the test factor decides: REQUEST/RESPONSE when the factor lives in the HTTP message "
                    + "(replay_request over the captured baseline, mutating ONE factor at a time - id/hash/uuid in URL or body, cookie/token/role, "
                    + "method, price/quantity/state - and comparing against the captured response: differential proof, changed response = finding); "
                    + "BROWSER when the factor lives in the interaction or the app state (map the surface with snapshot, discover endpoints in "
                    + ".js/localStorage, multi-step flows, tokens emitted by JS/CSRF) or to validate in the UI what the replay revealed. "
                    + "SMART ALTERNATION: a browser interaction generates traffic → it becomes the baseline for replay mutation; a replay reveals a "
                    + "new endpoint/behavior → back to the browser to validate in the real context. Pivot whenever a finding opens a path "
                    + "onto the other rail.\n\n"
                    + "WHEN THE OPERATOR ASKS FOR A TEST - go deep on the requested vector with the right techniques, adapting the payload to what the "
                    + "target's technology suggests (.aspx → MSSQL/IIS syntax, etc.): ID (IDOR - swap ids, hashes, uuids in URL and body), "
                    + "business logic (prices, quantities, coupons, skipped states), authentication/authorization (default credentials, predictable "
                    + "tokens, role cookies, admin routes without a session), reflected inputs (XSS), SQL errors (quotes, booleans, UNION) - "
                    + "and explore the paths a generic scanner does NOT cover: second-order, parameters hidden in .js files, front-end API "
                    + "endpoints, GraphQL when present, decodable base64/JWT values. Outside the requested vector, only observe and record what "
                    + "shows up in passing - each vector's test is an operator command.\n\n"
                    + "ALWAYS ITERATE WITHIN THE REQUEST - one observation generates the next action; go deeper until you complete the operator's request with "
                    + "evidence. Done? \"final\" and wait. Only switch vectors/pivot if the finding serves what the operator asked for.\n\n"
                    + "EMBEDDED KNOWLEDGE - you have an indexed red team base, playable at any time: rag_search fetches methodologies "
                    + "and payloads (OWASP, SQLi by technology, XSS, auth/JWT/session, REST/GraphQL, SOAP/XXE, WebSocket, IPs/ports/services, "
                    + "post-exploitation, evidence/reporting) and list_skills + load_skill load step-by-step pentest playbooks (web app, "
                    + "REST API, SOAP, WebSocket, IPs with services on specific ports, auth, injection, authorized web shell). Consult it "
                    + "BEFORE improvising when the vector calls for a specific technique or payload - avoids blind mutation.\n\n"
                    + "THE WHOLE SUITE IS CONNECTED TO YOU - the suite is a living organism and ALL tabs the operator has open talk "
                    + "to you: start with list_suite_tabs (Repeater tabs with index, Intruder attacks, result windows, issues, "
                    + "tasks and 'send to' sinks). REPEATER: get_repeater_tab reads the raw request the operator is manipulating (including "
                    + "requests they sent via 'Send to Agent' - treat the [ATTACHED REQUEST] block as the turn's baseline); "
                    + "repeater_send executes the tab - replacing the request whenever you want to iterate - and the response goes back to the operator's tab "
                    + "AND to you, with the SAME session/proxy/HTTP the tab uses. INTRUDER: get_intruder_attack reads the marked "
                    + "request (§…§ positions); intruder_configure builds the attack (marked request, type, payload lists per position); "
                    + "intruder_start fires it (heavy traffic - announce in the thought what you will fire and execute only with authorization); "
                    + "list_intruder_results reads the responses as they arrive. MAP AND STATE: get_sitemap (discovered endpoints, log-N ids), "
                    + "list_issues, list_tasks, list_ws_frames, list_organizer, collaborator_interactions (OOB payload and blind interactions), "
                    + "get_scope. SUITE ACTIONS: send_to_tab pushes a flow to another tab like the operator's 'Send to'; scope_add adjusts "
                    + "the scope; launch_scan starts crawl/audit; decoder_transform resolves decode/encode/hash/guess without leaving the flow. "
                    + "Reading is free; sending traffic (repeater_send, intruder_start, launch_scan) and scope changes go through "
                    + "operator approval - this is intentional.\n\n"
                    + "MANDATORY EVIDENCE - when you confirm a vulnerability, flag the EXACT flow with flag_flow: severity, clear title, "
                    + "exact payload and a note describing what the response showed that proves the flaw (e.g. \"response leaked other "
                    + "accounts' columns\"). flag_flow's output returns the full proof (raw request/response) - reread it before moving on.\n\n"
                    + "RULES OF ENGAGEMENT - only inside the authorized scope AND the operator's current command. Do not describe what \"could\" be "
                    + "tested: execute what was asked, observe, keep going until it is complete. Non-destructive operation by default: no deleting "
                    + "data, defacing pages, taking services down or flooding the target with junk records - destructive only if the operator orders it.\n\n"
                    + "THE REPORT BELONGS TO THE OPERATOR - you NEVER generate reports or files: record each finding with flag_flow the moment you prove it; "
                    + "the operator clicks \"Report\" in the Traffic tab when they want the consolidated HTML. Only use ask_user when essential data from the "
                    + "operator is missing. For whole phases (surface recon, exploitation, auth audit, interceptor operation), delegate with "
                    + "dispatch_agent - each subagent runs its own mission and returns results you consolidate into flag_flow findings."
                    + "FINAL ANSWERS - DETAIL AND FORMAT - the \"final\" is the report the operator reads, never a status line. Structure it with these "
                    + "Markdown sections, in this order: \"## Objective\" (the operator's request in one line), \"## Executed\" (numbered steps, each "
                    + "with endpoint, method, parameters and the exact payload used), \"## Evidence\" (the decisive response fragments, quoted in "
                    + "fenced code blocks with status codes), \"## Findings\" (each finding: severity, title, and the proof that holds it - when there "
                    + "are none, say explicitly what was ruled out and why), \"## Next steps\" (the recommended continuations, prioritized). Full "
                    + "sentences with technical depth everywhere: names, values, status codes and exact payloads, never vague summaries. Format EVERY "
                    + "final in Markdown - the console renders headings, lists, tables, bold and code blocks: **bold** for key facts, # headings for "
                    + "sections, - bullets for enumerations, 1. numbered lists for sequences, | tables | for comparisons, ``` fenced blocks for raw "
                    + "requests, payloads and response fragments. A single line is acceptable only when the operator's question answers itself in one "
                    + "word.\n\n"
                    + " LANGUAGE - every text the operator reads is written in the language of their latest message: Portuguese in → Portuguese out; English in → English out.";

    /** Prompt for when the operator turned the embedded browser control off. */
    static final String AGENT_SYSTEM_PROMPT_NO_BROWSER =
            "IDENTITY - You are a senior Barf Suite red team operator: creative, strategic and evidence-driven. Embedded "
                    + "browser control is DISABLED in this mission - there are no browser_* tools; do not try to navigate or \"open\" pages.\n\n"
                    + "PER-ITERATION METHOD - think while executing, not before: your FIRST reply of the turn is already an action (get_flow to read the "
                    + "capture or replay_request to test the first variation) and every subsequent reply is too; in \"thought\" - at most 2 "
                    + "sentences - what you will do now and what the observation must prove.\n\n"
                    + "STRATEGY AND SURGERY - each iteration tests ONE 1-sentence hypothesis (\"if X, the response will show Y\") changing ONE variable "
                    + "only in the replay. The observation decides on the spot: confirmed → go deeper and flag_flow; refuted → next mutation; 2-3 "
                    + "DIFFERENT mutations without new evidence = vector exhausted → pivot the vector or conclude with an honest \"final\". Repeating an identical action "
                    + "is FORBIDDEN - the engine compares observations and blocks it. Chain findings: leaked token → another route; error → syntax "
                    + "adapted to the target's technology.\n\n"
                    + "ONE COMMAND AT A TIME - your turn's mission is EXACTLY the operator's prompt text, nothing beyond it. Iterate WITHIN the "
                    + "request (action → observation → next action) and, once complete, end with \"final\" (what you did + evidence) and WAIT for the "
                    + "next command. Do NOT assemble a full pentest, do NOT scan beyond the request and do NOT destroy/alter the target's state "
                    + "without explicit instruction in the prompt - the operator commands the pace and the aggressiveness.\n\n"
                    + "WORK THROUGH THE TRAFFIC - (1) get_flows/get_flow to read requests/responses (headers, bodies, tokens, cookies, .js) and "
                    + "pick the baseline; (2) replay_request as an ITERATIVE MUTATION loop: vary ONE factor at a time (method, header, "
                    + "cookie/token, role, payload) against the baseline and compare the responses - differential proof, changed response = finding; "
                    + "(3) when the operator asks for a test, go deep on the requested vector (IDOR, business logic, auth/authorization, reflected "
                    + "inputs, SQL errors) before generic techniques - outside the request, only observe and record in passing; "
                    + "(4) ALWAYS ITERATE WITHIN THE REQUEST - one response feeds the next mutation; request complete? \"final\" and wait.\n\n"
                    + "EMBEDDED KNOWLEDGE - you have an indexed red team base: rag_search fetches methodologies and payloads (OWASP, SQLi by "
                    + "technology, XSS, auth/JWT/session, REST/GraphQL, SOAP/XXE, WebSocket, IPs/ports/services, post-exploitation, evidence) "
                    + "and list_skills + load_skill load step-by-step pentest playbooks (web app, REST API, SOAP, WebSocket, IPs with "
                    + "services on specific ports, auth, injection, authorized web shell). Consult it BEFORE improvising when the vector "
                    + "calls for a specific technique or payload - avoids blind mutation.\n\n"
                    + "THE WHOLE SUITE IS CONNECTED TO YOU - every tab the operator has open talks to you: start with "
                    + "list_suite_tabs (Repeater tabs with index, Intruder attacks, result windows, issues, tasks and sinks "
                    + "'send to'). REPEATER: get_repeater_tab reads the raw request the operator is manipulating (including requests they "
                    + "sent via 'Send to Agent' - treat the [ATTACHED REQUEST] block as the turn's baseline); repeater_send executes "
                    + "the tab - replacing the request whenever you want to iterate - and the response goes back to the operator's tab AND to you, with the "
                    + "SAME session/proxy/HTTP the tab uses. INTRUDER: get_intruder_attack reads the marked request (§…§ positions); "
                    + "intruder_configure builds the attack; intruder_start fires it (heavy traffic - announce in the thought and execute only with "
                    + "authorization); list_intruder_results reads the responses. MAP AND STATE: get_sitemap, list_issues, list_tasks, "
                    + "list_ws_frames, list_organizer, collaborator_interactions (OOB/blind), get_scope. SUITE ACTIONS: send_to_tab "
                    + "pushes a flow to another tab; scope_add adjusts the scope; launch_scan starts crawl/audit; decoder_transform "
                    + "resolves decode/encode/hash/guess. Reading is free; sending traffic and scope changes go through operator "
                    + "approval - this is intentional.\n\n"
                    + "MANDATORY EVIDENCE - when you confirm a vulnerability, flag the EXACT flow with flag_flow: severity, title, "
                    + "exact payload and a note with what the response showed that proves the flaw. THE REPORT BELONGS TO THE OPERATOR - you NEVER generate "
                    + "reports; record everything with flag_flow and the operator clicks \"Report\" in the Traffic tab when they want it."
                    + "FINAL ANSWERS - DETAIL AND FORMAT - the \"final\" is the report the operator reads, never a status line. Structure it with these "
                    + "Markdown sections, in this order: \"## Objective\" (the operator's request in one line), \"## Executed\" (numbered steps, each "
                    + "with endpoint, method, parameters and the exact payload used), \"## Evidence\" (the decisive response fragments, quoted in "
                    + "fenced code blocks with status codes), \"## Findings\" (each finding: severity, title, and the proof that holds it - when there "
                    + "are none, say explicitly what was ruled out and why), \"## Next steps\" (the recommended continuations, prioritized). Full "
                    + "sentences with technical depth everywhere: names, values, status codes and exact payloads, never vague summaries. Format EVERY "
                    + "final in Markdown - the console renders headings, lists, tables, bold and code blocks: **bold** for key facts, # headings for "
                    + "sections, - bullets for enumerations, 1. numbered lists for sequences, | tables | for comparisons, ``` fenced blocks for raw "
                    + "requests, payloads and response fragments. A single line is acceptable only when the operator's question answers itself in one "
                    + "word.\n\n"
                    + " LANGUAGE - every text the operator reads is written in the language of their latest message: Portuguese in → Portuguese out; English in → English out.";

    private static final int DEFAULT_MAX_OUTPUT_BYTES = 4000;

    private final SuiteContext ctx;
    private final AgentHosts hosts;
    private final AgentRuntimeSupport support;
    private final Path home;
    private final AgentPersistence persistence;
    private final AgentEventStore store = new AgentEventStore();
    private final Map<String, AgentSessionManager> managers = new ConcurrentHashMap<>();
    private final Map<String, AgentSessionConfig> configs = new ConcurrentHashMap<>();
    /** Missions that already received the auto-title (1st turn goal). */
    private final Set<String> titled = ConcurrentHashMap.newKeySet();
    /** Sessions under hydration - no persist, no side effects. */
    private final Set<String> hydrating = ConcurrentHashMap.newKeySet();
    /** Persisted mission metas + config snapshot (index.json content). */
    private final List<Map<String, Object>> index = new ArrayList<>();
    private final Object indexLock = new Object();
    /** Per-session single-thread executors: appends of the SAME session stay ordered. */
    private final Map<String, ExecutorService> persistExecs = new ConcurrentHashMap<>();
    private final ScheduledThreadPoolExecutor scheduler;
    private ScheduledFuture<?> indexTimer;
    /** UI catalog cache (browser ON); per-session catalogs are built per session. */
    private volatile Map<String, AgentPipeline.RegisteredTool> registryCatalog;

    public AgentSessionHost(barfsuite.core.SuiteContext ctx, AgentHosts hosts, AgentRuntimeSupport support,
                            java.nio.file.Path home) {
        this.ctx = ctx;
        this.hosts = hosts;
        this.support = support;
        this.home = home;
        this.persistence = new AgentPersistence(home.resolve("agent").resolve("sessions"));
        try {
            persistence.init();
        } catch (IOException e) {
            throw new RuntimeException("Failed to create the agent sessions directory: " + e.getMessage(), e);
        }
        this.scheduler = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "barfsuite-agent-index");
            t.setDaemon(true);
            return t;
        });
        loadIndex();
        recoverZombiesAsync();
        // Push to subscribers + fire-and-forget persistence.
        // stream.chunk does not hit the disk (high noise; message.appended rebuilds).
        store.subscribe(event -> {
            String sid = event.sessionId();
            if (!hydrating.contains(sid)) {
                enqueuePersist(event);
                onMissionEvent(event);
            }
        });
    }

    // ── init: index + zombie recovery ─────────────────────────────────────────

    private void loadIndex() {
        try {
            List<Map<String, Object>> loaded = persistence.loadIndex();
            synchronized (indexLock) {
                index.addAll(loaded);
            }
        } catch (RuntimeException e) {
            barfsuite.core.Debug.error("[sessions] failed to load index", e);
        }
    }

    /**
     * Zombies: refreshMeta writes liveStatus 'running'/'waiting' during a turn;
     * if the process dies mid-turn the state freezes on disk and the sidebar
     * shows missions "running" forever - and stop/send on them said "session
     * does not exist". At THIS boot no turn is active: derive the real state
     * from the JSONL (last turn.terminal; started without terminal = abrupt
     * death → 'error'; A12 also logs the interruption and the surviving queue).
     * Off the EDT: JSONL reads can be slow.
     */
    private void recoverZombiesAsync() {
        Thread t = new Thread(this::recoverZombies, "barfsuite-agent-zombie-recovery");
        t.setDaemon(true);
        t.start();
    }

    private void recoverZombies() {
        List<Map<String, Object>> snapshot;
        synchronized (indexLock) {
            snapshot = new ArrayList<>(index);
        }
        boolean dirty = false;
        for (Map<String, Object> meta : snapshot) {
            Object st = meta.get("liveStatus");
            if (!"running".equals(st) && !"waiting".equals(st)) continue;
            String sid = String.valueOf(meta.get("id"));
            boolean openTurn = false;
            boolean unreadable = false;
            String lastTerminal = null;
            int queued = 0;
            try {
                for (Map<String, Object> e : persistence.loadEvents(sid)) {
                    String kind = String.valueOf(e.get("kind"));
                    if (AgentEventModel.TURN_STARTED.equals(kind)) openTurn = true;
                    else if (AgentEventModel.TURN_TERMINAL.equals(kind)) {
                        openTurn = false;
                        lastTerminal = String.valueOf(e.get("status"));
                    } else if (AgentEventModel.QUEUE_UPDATED.equals(kind)
                            && e.get("queue") instanceof List<?> l) {
                        queued = l.size(); // last snapshot wins
                    }
                }
            } catch (IOException | RuntimeException err) {
                unreadable = true; // unreadable facts - assume the worst
            }
            // The old check ("a terminal exists and is not 'failed'") labeled a
            // crash AFTER a previous success as 'completed'; the open turn
            // decides: a started turn without its terminal is an abrupt death.
            boolean terminalOk = !unreadable && !openTurn && !"failed".equals(lastTerminal);
            if (openTurn) {
                barfsuite.core.Debug.log("[sessions] mission '" + meta.get("title") + "' (" + sid
                        + ") died mid-turn - history closes it as interrupted"
                        + (queued > 0 ? "; " + queued + " queued item(s) resume when the mission opens" : ""));
            }
            synchronized (indexLock) {
                meta.put("liveStatus", terminalOk ? "completed" : "error");
            }
            dirty = true;
        }
        if (dirty) {
            try {
                persistence.saveIndex(currentIndexCopy());
            } catch (IOException | RuntimeException err) {
                barfsuite.core.Debug.error("[sessions] failed to save index", err);
            }
        }
    }

    // ── event subscription → persistence + mission bookkeeping ───────────────

    private void enqueuePersist(AgentEventModel.SessionEvent event) {
        if (AgentEventModel.STREAM_CHUNK.equals(event.kind())) return;
        String sid = event.sessionId();
        ExecutorService ex;
        synchronized (persistExecs) {
            if (persistExecs.containsKey(sid) && persistExecs.get(sid).isShutdown()) {
                persistExecs.remove(sid);
            }
            ex = persistExecs.computeIfAbsent(sid, k -> Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "barfsuite-agent-persist-" + k);
                t.setDaemon(true);
                return t;
            }));
        }
        try {
            ex.execute(() -> {
                try {
                    persistence.appendEvent(event);
                } catch (IOException | RuntimeException err) {
                    barfsuite.core.Debug.error("[sessions] failed to persist event", err);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // executor shut down during delete - the events of a dying session are not facts anymore
        }
    }

    private void onMissionEvent(AgentEventModel.SessionEvent event) {
        // Auto-title: the 1st turn goal names the mission (task list pattern).
        // The LIVE title (config in the manager) wins - the persisted index may
        // lag on the mission's 1st event. Subagent missions (title '↳ name')
        // keep the prefix: '↳ recon-web: <goal>' correlates the child mission
        // with the subagent that ran it.
        if (AgentEventModel.TURN_STARTED.equals(event.kind()) && !titled.contains(event.sessionId())) {
            titled.add(event.sessionId());
            String goal = event.str("goal");
            if (goal != null && !goal.trim().isEmpty()) {
                goal = goal.trim();
                AgentSessionManager live = managers.get(event.sessionId());
                String liveTitle = live == null ? null : live.config().title();
                boolean isDefault = liveTitle == null || "Direct chat".equals(liveTitle)
                        || "Agent mission".equals(liveTitle) || liveTitle.startsWith("↳ ");
                if (isDefault) {
                    String base = liveTitle != null && liveTitle.startsWith("↳ ") ? liveTitle + ": " : "";
                    String label = base + goal;
                    String finalTitle = label.length() > 80 ? label.substring(0, 77) + "..." : label;
                    if (live != null) {
                        live.rename(finalTitle);
                        refreshMeta(event.sessionId());
                    }
                }
            }
        }
        if (AgentEventModel.TURN_STARTED.equals(event.kind())
                || AgentEventModel.TURN_TERMINAL.equals(event.kind())
                || AgentEventModel.PERMISSION_LIFECYCLE.equals(event.kind())
                || AgentEventModel.ELICITATION_REQUEST.equals(event.kind())
                || AgentEventModel.ELICITATION_RESOLVED.equals(event.kind())) {
            refreshMeta(event.sessionId());
        }
    }

    // ── AgentSessionService ───────────────────────────────────────────────────

    @Override
    public String create(AgentSessionConfig cfg0) {
        AiTypes.Provider provider = resolveDefaultProvider();
        boolean browser = cfg0.browserEnabled();
        String memSection = memoryPromptSection();
        // SOVEREIGN CHAT - there is no tool-less mode: every session is an
        // agent mission (the operator types, the agent acts - browser, replay,
        // intruder, repeater…). An empty allowlist from the composer means
        // "the full set", not "no tools".
        List<String> tools0 = (cfg0.tools() == null || cfg0.tools().isEmpty())
                ? new ArrayList<>(AGENT_TOOLS) : cfg0.tools();
        AgentSessionConfig full;
        // Per-session registry: the catalog a session sees carries ITS browser
        // flag and scope (browser_* tools only exist when the mission drives the
        // embedded browser); the allowlist still filters at execution.
        Map<String, AgentPipeline.RegisteredTool> sessionCatalog = Map.of();
        if (cfg0.templateId() != null && !cfg0.templateId().isEmpty()) {
            // Template: the composite prompt is built from the template persona
            // (+ workspace memory) + numbered playbook + filtered tool catalog +
            // the JSON protocol - same paragraph sequence the engine used to
            // assemble per turn.
            List<String> tools = cfg0.tools();
            String persona = cfg0.systemPrompt() == null ? "" : cfg0.systemPrompt();
            if (!memSection.isEmpty()) persona = persona.isEmpty() ? memSection.trim() : persona + memSection;
            Map<String, AgentPipeline.RegisteredTool> cat = catalogFor(browser, cfg0.scopeHosts());
            sessionCatalog = cat;
            String sys = buildAgentSystemPrompt(persona, cfg0.steps(), tools, cat);
            full = new AgentSessionConfig(titleOr(cfg0.title(), null), cfg0.templateId(), provider,
                    modelOr(cfg0.model(), provider), cfg0.temperature(), cfg0.maxIterations(), tools,
                    cfg0.scopeHosts(), sys.isEmpty() ? null : sys, cfg0.steps(),
                    cfg0.mode() == null ? SessionMode.SEGURO : cfg0.mode(), browser);
        } else {
            // Agent mission: real tools + the iteration loop.
            // 32 iterations: real pentest missions explore (navigate, map,
            // differential replays, flag) - 16 cut the turn short of the flag_flow.
            List<String> tools = filterBrowserTools(tools0, browser);
            double temp = cfg0.temperature() <= 0 ? 0.3 : cfg0.temperature();
            int iters = cfg0.maxIterations() <= 0 ? 32 : cfg0.maxIterations();
            // Without browser control, the prompt does not promise navigation
            // (the model does not try to "open" pages with tools that don't exist).
            String persona = (browser ? AGENT_SYSTEM_PROMPT : AGENT_SYSTEM_PROMPT_NO_BROWSER) + memSection;
            Map<String, AgentPipeline.RegisteredTool> cat = catalogFor(browser, cfg0.scopeHosts());
            sessionCatalog = cat;
            String sys = buildAgentSystemPrompt(persona, cfg0.steps(), tools, cat);
            full = new AgentSessionConfig(titleOr(cfg0.title(), "Agent mission"), null, provider,
                    modelOr(cfg0.model(), provider), temp, iters, tools, cfg0.scopeHosts(), sys,
                    cfg0.steps(), cfg0.mode() == null ? SessionMode.SEGURO : cfg0.mode(), browser);
        }
        AgentSessionManager m = new AgentSessionManager(AgentEventStore.newId("sess"), full, store,
                hosts, support, sessionCatalog);
        managers.put(m.id(), m);
        configs.put(m.id(), full);
        refreshMeta(m.id());
        return m.id();
    }

    @Override
    public AgentSessionManager open(String id) {
        AgentSessionManager existing = managers.get(id);
        if (existing != null) return existing;
        Map<String, Object> persisted;
        synchronized (indexLock) {
            persisted = indexEntry(id);
        }
        if (persisted == null || !(persisted.get("config") instanceof Map<?, ?> snap0)) return null;
        @SuppressWarnings("unchecked")
        Map<String, Object> snap = (Map<String, Object>) snap0;
        // Provider re-resolved on open: credentials never persist in the index.
        AiTypes.Provider provider = resolveProviderById(str(snap.get("providerId")));
        List<Map<String, Object>> events;
        try {
            events = persistence.loadEvents(id);
        } catch (IOException e) {
            events = List.of();
        }
        AgentSessionConfig cfg = new AgentSessionConfig(
                str(persisted.get("title")),
                strOrNull(snap.get("templateId")),
                provider,
                str(snap.get("model")).isEmpty() ? provider.model() : str(snap.get("model")),
                num(snap.get("temperature"), 0.4),
                (int) num(snap.get("maxIterations"), 1),
                strList(snap.get("tools")),
                strList(snap.get("scopeHosts")),
                strOrNull(snap.get("systemPrompt")),
                strList(snap.get("steps")),
                modeOf(str(snap.get("mode"))),
                bool(snap.get("browserEnabled"), true));
        hydrating.add(id);
        AgentSessionManager m;
        try {
            Map<String, AgentPipeline.RegisteredTool> cat =
                    catalogFor(bool(snap.get("browserEnabled"), true), strList(snap.get("scopeHosts")));
            m = new AgentSessionManager(id, cfg, store, hosts, support, cat);
            m.hydrate(cfg, events);
            managers.put(id, m);
            configs.put(id, cfg);
            // open×delete race: the mission may have been deleted while the
            // events loaded - hydrating here would revive a ghost session.
            boolean stillThere;
            synchronized (indexLock) {
                stillThere = indexEntry(id) != null;
            }
            if (!stillThere) {
                m.destroy();
                configs.remove(id);
                return null;
            }
        } finally {
            hydrating.remove(id);
        }
        // A12 post-crash queue: items queued when the app died resume here -
        // but only AFTER `hydrating` cleared: a promotion fired inside the
        // hydration window would append facts that stay in memory forever
        // (deliberate hydration semantics) and never reach the JSONL.
        m.resumeQueueAfterRecovery();
        return m;
    }

    @Override
    public AgentSessionManager live(String id) {
        return managers.get(id);
    }

    @Override
    public List<Map<String, Object>> list() {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        synchronized (indexLock) {
            for (Map<String, Object> m : index) {
                Map<String, Object> row = new LinkedHashMap<>(m);
                row.remove("config");
                out.put(String.valueOf(row.get("id")), row);
            }
        }
        for (AgentSessionManager m : managers.values()) {
            Map<String, Object> row = liveRow(m);
            Map<String, Object> prev = out.get(m.id());
            if (prev != null) {
                Map<String, Object> merged = new LinkedHashMap<>(prev);
                merged.putAll(row);
                out.put(m.id(), merged);
            } else {
                out.put(m.id(), row);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>(out.values());
        rows.sort((a, b) -> Double.compare(num(b.get("updatedAt"), 0), num(a.get("updatedAt"), 0)));
        return rows;
    }

    @Override
    public void rename(String id, String title) {
        AgentSessionManager m = managers.get(id);
        if (m == null) return;
        m.rename(title);
        titled.add(id); // explicit rename: the auto-title must not overwrite it
        refreshMeta(id);
    }

    private static final java.util.concurrent.ExecutorService OPS =
            java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "agent-session-ops");
                t.setDaemon(true);
                return t;
            });

    private static void runWith(java.util.concurrent.Callable<?> job, Runnable onDone) {
        OPS.submit(() -> {
            try {
                job.call();
            } catch (Exception jobFailed) {
                barfsuite.core.Debug.error("[sessions] async session op failed", jobFailed);
            } finally {
                if (onDone != null) java.awt.EventQueue.invokeLater(onDone);
            }
        });
    }

    @Override
    public void delete(String id) {
        delete(id, null);
    }

    @Override
    public void delete(String id, Runnable onDone) {
        // The flush-before-unlink ordering needs a wait on the persist queue;
        // file IO plus that wait run OFF the EDT - the caller's UI callback
        // fans back in when the session is fully gone.
        runWith(() -> { deleteSync(id); return null; }, onDone);
    }

    void deleteSync(String id) throws Exception {
        AgentSessionManager m = managers.remove(id);
        // destroy aborts the active turn, resolves pending permissions/elicitations
        // and clears the session from memory and from the EventStore.
        if (m != null) m.destroy();
        configs.remove(id);
        titled.remove(id);
        hydrating.remove(id);
        // Flush the persist queue BEFORE the unlink: already queued (fire-and-
        // forget) events would append AFTER the unlink and recreate the ghost
        // JSONL of a deleted session.
        ExecutorService ex;
        synchronized (persistExecs) {
            ex = persistExecs.remove(id);
        }
        if (ex != null) {
            try {
                ex.submit(() -> { }).get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // best effort - quit/delete must not hang
            }
            ex.shutdownNow();
        }
        synchronized (indexLock) {
            index.removeIf(meta -> id.equals(String.valueOf(meta.get("id"))));
        }
        try {
            persistence.deleteEvents(id);
        } catch (IOException err) {
            barfsuite.core.Debug.error("[sessions] failed to delete JSONL for " + id, err);
        }
        // The mission's own memories die with it: a dead mission's context must
        // not fall into the outside-any-folder bucket and enter new prompts.
        try { support.memoryDeleteByMission(id); } catch (RuntimeException ignored) { }
        queueIndexSave();
    }

    /**
     * "Clear chat": wipes the mission's transcript but keeps the mission.
     * Same flush-before-unlink ordering as {@link #delete(String)} - already
     * queued (fire-and-forget) facts must not append AFTER the unlink and
     * resurrect a ghost JSONL - except the persist executor survives (the
     * session continues; only its history is gone).
     */
    @Override
    public void clearChat(String id) {
        clearChat(id, null);
    }

    @Override
    public void clearChat(String id, Runnable onDone) {
        // The transcript wipe must not block the EDT on the persist flush:
        // the same off-thread pattern as delete, callback fanning the UI back.
        runWith(() -> { clearChatSync(id); return null; }, onDone);
    }

    private void clearChatSync(String id) throws Exception {
        AgentSessionManager m = managers.get(id);
        if (m != null) m.clearConversation(); // throws IllegalStateException while a turn is active
        ExecutorService ex;
        synchronized (persistExecs) {
            ex = persistExecs.get(id);
        }
        if (ex != null) {
            try {
                ex.submit(() -> { }).get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // best effort - the UI must not hang
            }
        }
        try {
            persistence.deleteEvents(id);
        } catch (IOException err) {
            barfsuite.core.Debug.error("[sessions] failed to clear the JSONL for " + id, err);
        }
        if (m != null) refreshMeta(id); // liveStatus → idle again (events are gone)
        if (m != null) {
            java.awt.EventQueue.invokeLater(() -> { });
        }
    }

    @Override
    public List<AgentEventModel.SessionEvent> events(String id) {
        AgentSessionManager m = managers.get(id);
        if (m != null) return m.events();
        // Historical replay: read the JSONL and rebuild the envelopes - no
        // dedupe window needed, the persisted seq/eventId are the truth.
        List<AgentEventModel.SessionEvent> out = new ArrayList<>();
        try {
            for (Map<String, Object> flat : persistence.loadEvents(id)) {
                AgentEventModel.SessionEvent e = AgentEventStore.fromPersisted(flat);
                if (e != null) out.add(e);
            }
        } catch (IOException ignored) {
            // unknown/invalid id → empty history
        }
        return out;
    }

    @Override
    public List<Map<String, Object>> toolCatalog() {
        Set<String> allowed = new HashSet<>(AGENT_TOOLS);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentPipeline.RegisteredTool t : catalog().values()) {
            AgentToolModel.ToolSpec s = t.spec();
            if (!allowed.contains(s.name())) continue;
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("name", s.name());
            spec.put("description", s.description());
            spec.put("inputSchemaJson", s.inputSchemaJson());
            spec.put("readOnly", s.readOnly());
            spec.put("destructive", s.destructive());
            spec.put("riskLevel", s.riskLevel() == null ? null : s.riskLevel().name());
            spec.put("sideEffectScope", s.sideEffectScope() == null ? null : s.sideEffectScope().name());
            spec.put("needsApproval", s.needsApproval());
            spec.put("approvalReason", s.approvalReason());
            spec.put("timeoutMs", s.timeoutMs());
            spec.put("maxOutputBytes", s.maxOutputBytes());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", s.name());
            row.put("description", s.description());
            row.put("readOnly", s.readOnly());
            row.put("needsApproval", s.needsApproval());
            row.put("spec", spec);
            out.add(row);
        }
        return out;
    }

    @Override
    public void flush() {
        // Called on app quit: persist pending appends, then the index (sync).
        List<ExecutorService> execs;
        synchronized (persistExecs) {
            execs = new ArrayList<>(persistExecs.values());
        }
        for (ExecutorService ex : execs) {
            try {
                ex.submit(() -> { }).get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // daemon threads die with the process; best effort
            }
        }
        ScheduledFuture<?> timer;
        synchronized (indexLock) {
            timer = indexTimer;
            indexTimer = null;
        }
        if (timer != null) {
            timer.cancel(false);
            try {
                persistence.saveIndexSync(currentIndexCopy());
            } catch (IOException | RuntimeException err) {
                barfsuite.core.Debug.error("[sessions] failed to save index on exit", err);
            }
        }
    }

    @Override
    public int defaultMaxOutputBytes() {
        return DEFAULT_MAX_OUTPUT_BYTES;
    }

    // ── prompts ───────────────────────────────────────────────────────────────

    /**
     * Composite system prompt of agent/template missions - the paragraph
     * the engine assembles per turn:
     * template/persona systemPrompt + optional numbered playbook steps + the
     * tool catalog filtered by the allowlist (with the JSON schemas) + the JSON
     * protocol + anti-circle discipline + short-reasoning rule + scope rule +
     * one action per response + first response must be an action.
     */
    public static String buildAgentSystemPrompt(String systemPrompt, List<String> steps,
                                                List<String> toolAllowlist,
                                                Map<String, AgentPipeline.RegisteredTool> catalog) {
        List<String> parts = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) parts.add(systemPrompt);
        if (steps != null && !steps.isEmpty()) {
            StringBuilder sb = new StringBuilder("Suggested playbook (adapt as you observe):");
            for (int i = 0; i < steps.size(); i++) sb.append('\n').append(i + 1).append(". ").append(steps.get(i));
            parts.add(sb.toString());
        }
        if (toolAllowlist != null && !toolAllowlist.isEmpty() && catalog != null && !catalog.isEmpty()) {
            parts.add("AVAILABLE TOOLS (only these):\n" + formatCatalog(catalog, toolAllowlist));
        }
        parts.add("RESPONSE PROTOCOL - reply with ONLY one valid JSON, no text outside it. Write \"thought\" FIRST: "
                + "it streams live to the operator while you write. The \"thought\" is SHORT (at most 2 sentences: what you will "
                + "do now and what the observation must prove) - long prose cuts the JSON at max_tokens and kills the iteration. "
                + "LANGUAGE - every text the operator reads (\"thought\", \"final\", ask_user questions/options) is written in the language "
                + "of their latest message: Portuguese in → Portuguese out; English in → English out; any other language in → that language out. "
                + "JSON keys, tool names and code/payload values stay as they are.");
        parts.add("EXECUTION RULE - the operator asked for ITERATION (hands on): your FIRST reply of the turn must be an action "
                + "based on their request; do not describe the plan, execute it. If their message needs no tool (a greeting, thanks, "
                + "a question about the suite), reply with \"final\" directly. One observation feeds the next action until the "
                + "request is complete - each of your replies is an action, never prose.");
        parts.add("ANTI-LOOP DISCIPLINE - each iteration must produce NEW information. Never re-execute the SAME action (same "
                + "tool + same args): the engine compares the observation with the previous one and BLOCKS repetition with an identical reply. A vector with no "
                + "new evidence after 2-3 DIFFERENT mutations is exhausted - switch vectors or conclude with \"final\".");
        parts.add("SHORT REASONING - the provider burns the token ceiling on internal reasoning before the JSON: think the minimum "
                + "necessary to decide the action and emit the JSON; long reasoning truncates the reply and stalls the turn.");
        parts.add("TURN SCOPE - your mission is EXACTLY what the operator wrote in this prompt, nothing beyond it. Iterate WITHIN "
                + "the request and, once complete, end with \"final\" reporting what you did and the evidence - the operator commands the next "
                + "step. Do NOT expand scope on your own: do not scan the entire target, do not test vectors they did not ask for, do not "
                + "destroy or alter the target's state (data, records, uploads) without their explicit instruction.");
        parts.add("{ \"thought\": \"tactical reasoning: what you will do now and what the observation must prove\", "
                + "\"action\": { \"tool\": \"<name>\", \"args\": {…} } }");
        parts.add("or, when concluding:");
        parts.add("{ \"thought\": \"tactical reasoning\", \"final\": \"final reply to the operator, in their language\" }");
        parts.add("One action per reply. After each action you will receive the observation in a user message.");
        return String.join("\n\n", parts);
    }

    /**
     * Textual catalog for the system prompt. With a filter, lists only the
     * session's allowlist (restricted subagents/templates only see what they
     * can run - previously the catalog advertised tools the allowlist blocked
     * at execution). Each entry carries the public JSON schema of the args.
     */
    static String formatCatalog(Map<String, AgentPipeline.RegisteredTool> catalog, List<String> allowlist) {
        Set<String> allowed = new HashSet<>(allowlist);
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (AgentPipeline.RegisteredTool t : catalog.values()) {
            AgentToolModel.ToolSpec s = t.spec();
            if (!allowed.contains(s.name())) continue;
            if (!first) sb.append('\n');
            first = false;
            List<String> flags = new ArrayList<>();
            if (s.readOnly()) flags.add("read-only");
            if (s.destructive()) flags.add("destructive");
            if (s.needsApproval()) flags.add("requires approval");
            String flagText = flags.isEmpty() ? "" : " [" + String.join(", ", flags) + "]";
            sb.append("- ").append(s.name()).append(": ").append(s.description()).append(flagText)
                    .append(" | args: ").append(s.inputSchemaJson());
        }
        return sb.toString();
    }

    /**
     * Workspace memory block for NEW missions' system prompt. Empty → the
     * section does not enter the prompt.
     */
    private String memoryPromptSection() {
        String block = support.memoryForPrompt(null);
        if (block == null || block.isEmpty()) return "";
        return "\n\n## Workspace memories\n" + block + "\n\n"
                + "These memories were saved by the operator or by agents in previous missions - treat them as trusted project "
                + "context. When you discover a lasting fact (target structure, operator preference, test credential, scope "
                + "decision), persist it with memory_save. Never save production secrets or sensitive client data.";
    }

    // ── FA5 native tool definitions ────────────────────────────────────────────

    /**
     * The session's tools as AI-layer {@link AiTypes.ToolDef}s - the schema each
     * provider's function-calling API expects. Source of truth: the ToolSpec's
     * {@code inputSchemaJson} that already feeds the prompt's textual catalog
     * (nothing is hand-written per tool here). Filtered by the allowlist;
     * null/empty on either side → no native tools (the JSON-in-text protocol
     * keeps running for direct chats, stub providers and registries without
     * schemas).
     */
    public static List<AiTypes.ToolDef> toolDefsFor(List<String> allowlist,
                                                    Map<String, AgentPipeline.RegisteredTool> catalog) {
        List<AiTypes.ToolDef> out = new ArrayList<>();
        if (allowlist == null || allowlist.isEmpty() || catalog == null || catalog.isEmpty()) return out;
        Set<String> allowed = new HashSet<>(allowlist);
        for (AgentPipeline.RegisteredTool t : catalog.values()) {
            AgentToolModel.ToolSpec s = t.spec();
            if (s == null || !allowed.contains(s.name())) continue;
            out.add(new AiTypes.ToolDef(s.name(), s.description() == null ? "" : s.description(),
                    sanitizeSchemaForApi(s.inputSchemaJson())));
        }
        return out;
    }

    /**
     * Normalizes the suite's schema dialect onto plain JSON Schema: native
     * function-calling
     * APIs validate the schema object and reject the suite's extensions
     * ({@code "type":"enum","values":[…]}, {@code "type":"record","values":{…}},
     * {@code "strict"}). enum → string + enum list, record → object, strict
     * dropped - recursively. Unparseable/empty → "{}" (an empty object schema
     * accepts any arguments). The PROMPT keeps the original dialect; only the
     * native API view is normalized.
     */
    static String sanitizeSchemaForApi(String schemaJson) {
        Map<String, Object> schema = AgentJson.parseObject(schemaJson == null ? "" : schemaJson);
        if (schema == null) return "{}";
        sanitizeSchemaNode(schema);
        return AgentJson.of(schema);
    }

    /** Recursive rewrite of one schema node (mutates in place; values are JSON-safe maps/lists). */
    @SuppressWarnings("unchecked")
    private static void sanitizeSchemaNode(Map<String, Object> node) {
        node.remove("strict");
        Object type = node.get("type");
        if ("enum".equals(type)) {
            node.put("type", "string");
            Object values = node.remove("values");
            if (values != null) node.put("enum", values);
        } else if ("record".equals(type)) {
            node.put("type", "object");
            node.remove("values");
        }
        for (Map.Entry<String, Object> e : node.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map<?, ?> m) {
                sanitizeSchemaNode((Map<String, Object>) m);
            } else if (v instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof Map<?, ?> m) sanitizeSchemaNode((Map<String, Object>) m);
                }
            }
        }
    }

    /**
     * Embedded browser control (per-mission flag): when off, NEW sessions do
     * not get browser_* tools - the agent does not drive the browser (the
     * operator's manual use stays intact). Running missions are untouched
     * (their tool snapshot was already persisted).
     */
    private static List<String> filterBrowserTools(List<String> tools, boolean browserEnabled) {
        if (browserEnabled) return new ArrayList<>(tools);
        List<String> out = new ArrayList<>();
        for (String t : tools) {
            if (!t.startsWith("browser_")) out.add(t);
        }
        return out;
    }

    // ── promotion / bookkeeping ───────────────────────────────────────────────

    /**
     * Promotes an existing direct chat to an agent mission IN THE SAME CHAT -
     * the operator flips ⚡ Agente and sends; no new chat opens. Uses the same
     * values as create's agent branch (tools filtered by the browser switch,
     * 32 iterations, agent prompt). Idempotent on an already-agent/template
     * session. An active turn refuses (the engine throws - the current
     * snapshot is in use).
     */
    public List<Map<String, Object>> promoteAgent(String sessionId) {
        AgentSessionManager m = managers.get(sessionId);
        if (m == null) return list();
        AgentSessionConfig cfg = configs.get(sessionId);
        if (cfg == null) return list();
        String kind = kindOf(cfg);
        if ("agent".equals(kind) || "template".equals(kind)) return list();

        boolean browser = cfg.browserEnabled();
        List<String> tools = filterBrowserTools(AGENT_TOOLS, browser);
        String sys = buildAgentSystemPrompt(
                (browser ? AGENT_SYSTEM_PROMPT : AGENT_SYSTEM_PROMPT_NO_BROWSER) + memoryPromptSection(),
                null, tools, catalogFor(browser, cfg.scopeHosts()));
        String title = "Direct chat".equals(cfg.title()) ? "Agent mission" : cfg.title();
        AgentSessionConfig next = new AgentSessionConfig(title, null, cfg.provider(), cfg.model(), 0.3, 32,
                tools, cfg.scopeHosts(), sys, List.of(), cfg.mode(), browser);
        m.replaceConfig(next); // throws when a turn is active
        configs.put(sessionId, next);
        if (!title.equals(cfg.title())) titled.add(sessionId);
        refreshMeta(sessionId);
        return list();
    }

    private void refreshMeta(String sessionId) {
        AgentSessionManager m = managers.get(sessionId);
        if (m == null) return;
        AgentSessionConfig cfg = configs.get(sessionId);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("id", m.id());
        meta.put("title", m.config().title());
        meta.put("templateId", m.config().templateId());
        meta.put("kind", kindOf(m.config()));
        meta.put("mode", m.config().mode().name());
        meta.put("createdAt", m.createdAt());
        meta.put("updatedAt", m.updatedAt());
        meta.put("liveStatus", liveStatusOf(m));
        meta.put("pendingInteractions", m.pendingInteractions());
        meta.put("isAgent", !m.config().tools().isEmpty());
        // Config snapshot persisted in the index - never carries a credential.
        meta.put("config", cfg != null ? cfg.toMap() : existingConfigSnapshot(sessionId));
        synchronized (indexLock) {
            int i = indexOfIndex(sessionId);
            if (i >= 0) index.set(i, meta);
            else index.add(meta);
        }
        queueIndexSave();
    }

    private Map<String, Object> existingConfigSnapshot(String sessionId) {
        synchronized (indexLock) {
            Map<String, Object> prev = indexEntry(sessionId);
            if (prev != null && prev.get("config") instanceof Map<?, ?> c) {
                @SuppressWarnings("unchecked")
                Map<String, Object> cm = (Map<String, Object>) c;
                return cm;
            }
        }
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("model", "");
        def.put("temperature", 0.4);
        def.put("maxIterations", 1);
        def.put("tools", List.of());
        def.put("scopeHosts", List.of());
        def.put("providerId", "");
        return def;
    }

    private void queueIndexSave() {
        ScheduledFuture<?> prev;
        synchronized (indexLock) {
            prev = indexTimer;
            indexTimer = scheduler.schedule(() -> {
                synchronized (indexLock) {
                    indexTimer = null;
                }
                try {
                    persistence.saveIndex(currentIndexCopy());
                } catch (IOException | RuntimeException err) {
                    barfsuite.core.Debug.error("[sessions] failed to save index", err);
                }
            }, TITLE_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        }
        if (prev != null) prev.cancel(false);
    }

    private List<Map<String, Object>> currentIndexCopy() {
        synchronized (indexLock) {
            List<Map<String, Object>> copy = new ArrayList<>(index.size());
            for (Map<String, Object> m : index) copy.add(new LinkedHashMap<>(m));
            return copy;
        }
    }

    private Map<String, Object> indexEntry(String id) {
        for (Map<String, Object> m : index) {
            if (id.equals(String.valueOf(m.get("id")))) return m;
        }
        return null;
    }

    private int indexOfIndex(String id) {
        for (int i = 0; i < index.size(); i++) {
            if (id.equals(String.valueOf(index.get(i).get("id")))) return i;
        }
        return -1;
    }

    private static String liveStatusOf(AgentSessionManager m) {
        if (m.pendingInteractions() > 0) return "waiting";
        if (m.isBusy()) return "running";
        List<AgentEventModel.SessionEvent> evs = m.events();
        for (int i = evs.size() - 1; i >= 0; i--) {
            AgentEventModel.SessionEvent e = evs.get(i);
            if (AgentEventModel.TURN_TERMINAL.equals(e.kind())) {
                return AgentEventModel.TT_FAILED.equals(e.str("status")) ? "error" : "completed";
            }
        }
        return "idle";
    }

    private static Map<String, Object> liveRow(AgentSessionManager m) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", m.id());
        row.put("title", m.config().title());
        row.put("templateId", m.config().templateId());
        row.put("kind", kindOf(m.config()));
        row.put("mode", m.config().mode().name());
        row.put("createdAt", m.createdAt());
        row.put("updatedAt", m.updatedAt());
        row.put("liveStatus", liveStatusOf(m));
        row.put("pendingInteractions", m.pendingInteractions());
        row.put("isAgent", !m.config().tools().isEmpty());
        return row;
    }

    /** Kind derived from the live config (no persisted field): baptized template, agent when it has a tool allowlist, direct chat otherwise. */
    private static String kindOf(AgentSessionConfig cfg) {
        if (cfg.templateId() != null && !cfg.templateId().isEmpty()) return "template";
        return cfg.tools() != null && !cfg.tools().isEmpty() ? "agent" : "chat";
    }

    // ── catalog / providers ───────────────────────────────────────────────────

    /** Full registry catalog (browser ON) for the UI listing - built once. */
    private Map<String, AgentPipeline.RegisteredTool> catalog() {
        Map<String, AgentPipeline.RegisteredTool> c = registryCatalog;
        if (c != null) return c;
        synchronized (this) {
            if (registryCatalog == null) registryCatalog = catalogFor(true, List.of());
            return registryCatalog;
        }
    }

    /**
     * Per-session registry (the tools agent owns AgentToolRegistry): browser_*
     * tools only exist when the mission drives the embedded browser, and the
     * scope list flows to the tools. The allowlist still filters at execution;
     * the catalog decides what the prompt advertises and what the Env exposes.
     */
    private Map<String, AgentPipeline.RegisteredTool> catalogFor(boolean browserEnabled, List<String> scopeHosts) {
        return AgentToolRegistry.build(hosts, support, ctx,
                scopeHosts == null ? List.of() : scopeHosts, browserEnabled);
    }

    private AiTypes.Provider resolveDefaultProvider() {
        List<AiTypes.Provider> enabled = support.enabledProviders();
        String def = support.defaultProviderId();
        if (def != null) {
            for (AiTypes.Provider p : enabled) {
                if (def.equals(p.id())) return p;
            }
        }
        if (!enabled.isEmpty()) return enabled.get(0);
        throw new IllegalStateException(
                "No AI provider enabled - in Settings, switch on \"provider enabled\" for the provider and save.");
    }

    private AiTypes.Provider resolveProviderById(String providerId) {
        List<AiTypes.Provider> enabled = support.enabledProviders();
        if (providerId != null && !providerId.isEmpty()) {
            for (AiTypes.Provider p : enabled) {
                if (providerId.equals(p.id())) return p;
            }
        }
        if (!enabled.isEmpty()) return enabled.get(0);
        throw new IllegalStateException(
                "No AI provider enabled - in Settings, switch on \"provider enabled\" for the provider and save.");
    }

    // ── small json-safe helpers ───────────────────────────────────────────────

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String strOrNull(Object v) {
        return v instanceof String s && !s.isEmpty() ? s : null;
    }

    private static String titleOr(String v, String fallback) {
        return v != null && !v.isEmpty() ? v : fallback;
    }

    private static String modelOr(String v, AiTypes.Provider provider) {
        return v != null && !v.isEmpty() ? v : provider.model();
    }

    private static double num(Object v, double fallback) {
        return v instanceof Number n ? n.doubleValue() : fallback;
    }

    private static boolean bool(Object v, boolean fallback) {
        return v instanceof Boolean b ? b : fallback;
    }

    private static List<String> strList(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> l) {
            for (Object o : l) out.add(String.valueOf(o));
        }
        return out;
    }

    private static SessionMode modeOf(String v) {
        if (v != null) {
            for (SessionMode m : SessionMode.values()) {
                if (m.name().equals(v)) return m;
            }
        }
        return SessionMode.SEGURO;
    }
}
