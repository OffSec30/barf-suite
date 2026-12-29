package barfsuite.agent;

import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.Issue;
import barfsuite.core.LogEntry;
import barfsuite.core.ScanTask;
import barfsuite.core.Scope;
import barfsuite.core.ToolModule;
import barfsuite.core.WebSocketMessage;
import barfsuite.decoder.DecoderTool;
import barfsuite.intruder.IntruderTool;
import barfsuite.intruder.ResultsWindow;
import barfsuite.oast.Interaction;
import barfsuite.organizer.OrganizerItem;
import barfsuite.repeater.RepeaterTool;
import barfsuite.target.TargetTool;

/**
 * The native pentest tools. Every description, input schema
 * (strict, expressed as the project's JSON-schema subset) and metadata
 * (readOnly/destructive/riskLevel/sideEffectScope/needsApproval/approvalReason/
 * timeoutMs/maxOutputBytes) is exact. Extensions (ext_*) are out of scope; four
 * browser tools (browser_wait/screenshot/select/upload) are suite extensions
 * beyond the base set.
 *
 * Handlers run on pipeline threads (never the EDT), never touch Swing and
 * return the same observation strings every time. Scope guards (browser_navigate,
 * replay_request) share the scope guard with the scopeHosts
 * captured at build() time; browser_navigate also arms the agent browser's
 * per-request CDP Fetch guard with the same criterion, so redirects and page
 * subrequests cannot silently leave the scope.
 */
public final class BuiltinTools {

    private final AgentHosts hosts;
    private final AgentRuntimeSupport support;
    private final List<String> scopeHosts;

    private BuiltinTools(AgentHosts hosts, AgentRuntimeSupport support, List<String> scopeHosts) {
        this.hosts = hosts;
        this.support = support;
        this.scopeHosts = scopeHosts;
    }

    /** All builtin tools in registration order (browser tools gated by browserEnabled). */
    public static List<AgentPipeline.RegisteredTool> create(AgentHosts hosts, AgentRuntimeSupport support,
                                                            List<String> scopeHosts, boolean browserEnabled) {
        BuiltinTools b = new BuiltinTools(hosts, support,
                scopeHosts == null ? List.of() : List.copyOf(scopeHosts));
        List<AgentPipeline.RegisteredTool> tools = new ArrayList<>();

        if (browserEnabled) {
            tools.add(b.tool(BROWSER_TABS_SPEC, b::hTabs));
            tools.add(b.tool(BROWSER_NAVIGATE_SPEC, b::hNavigate));
            tools.add(b.tool(BROWSER_SNAPSHOT_SPEC, b::hSnapshot));
            tools.add(b.tool(BROWSER_CLICK_SPEC, b::hClick));
            tools.add(b.tool(BROWSER_TYPE_SPEC, b::hType));
            tools.add(b.tool(BROWSER_EVALUATE_SPEC, b::hEvaluate));
            tools.add(b.tool(BROWSER_WAIT_SPEC, b::hWait));
            tools.add(b.tool(BROWSER_SCREENSHOT_SPEC, b::hScreenshot));
            tools.add(b.tool(BROWSER_SELECT_SPEC, b::hSelect));
            tools.add(b.tool(BROWSER_UPLOAD_SPEC, b::hUpload));
        }
        tools.add(b.tool(GET_FLOWS_SPEC, b::hGetFlows));
        tools.add(b.tool(GET_FLOW_SPEC, b::hGetFlow));
        tools.add(b.tool(FLAG_FLOW_SPEC, b::hFlagFlow));
        tools.add(b.tool(REPLAY_REQUEST_SPEC, b::hReplay));
        tools.add(b.tool(ARM_INTERCEPT_SPEC, b::hArmIntercept));
        tools.add(b.tool(LIST_PENDING_INTERCEPTS_SPEC, b::hListPending));
        tools.add(b.tool(DECIDE_INTERCEPT_SPEC, b::hDecideIntercept));
        tools.add(b.tool(LIST_SKILLS_SPEC, b::hListSkills));
        tools.add(b.tool(LOAD_SKILL_SPEC, b::hLoadSkill));
        tools.add(b.tool(GENERATE_REPORT_SPEC, b::hGenerateReport));
        List<String> sagNames = support == null ? List.of() : support.subagentNames();
        tools.add(b.tool(withDescription(DISPATCH_AGENT_SPEC,
                withDispatchableNames(DISPATCH_AGENT_SPEC.description(), sagNames)), b::hDispatchAgent));
        tools.add(b.tool(MEMORY_SAVE_SPEC, b::hMemorySave));
        tools.add(b.tool(MEMORY_LIST_SPEC, b::hMemoryList));
        tools.add(b.tool(MEMORY_DELETE_SPEC, b::hMemoryDelete));
        tools.add(b.tool(RAG_SEARCH_SPEC, b::hRagSearch));
        tools.add(b.tool(ASK_USER_SPEC, b::hAskUser));
        // Suite-connected tools: the agent reads and drives every tab of the suite.
        tools.add(b.tool(LIST_SUITE_TABS_SPEC, b::hListSuiteTabs));
        tools.add(b.tool(GET_REPEATER_TAB_SPEC, b::hGetRepeaterTab));
        tools.add(b.tool(REPEATER_SEND_SPEC, b::hRepeaterSend));
        tools.add(b.tool(SEND_TO_TAB_SPEC, b::hSendToTab));
        tools.add(b.tool(GET_INTRUDER_ATTACK_SPEC, b::hGetIntruderAttack));
        tools.add(b.tool(INTRUDER_CONFIGURE_SPEC, b::hIntruderConfigure));
        tools.add(b.tool(INTRUDER_START_SPEC, b::hIntruderStart));
        tools.add(b.tool(LIST_INTRUDER_RESULTS_SPEC, b::hListIntruderResults));
        tools.add(b.tool(LIST_ISSUES_SPEC, b::hListIssues));
        tools.add(b.tool(GET_SITEMAP_SPEC, b::hGetSitemap));
        tools.add(b.tool(LIST_TASKS_SPEC, b::hListTasks));
        tools.add(b.tool(LIST_WS_FRAMES_SPEC, b::hListWsFrames));
        tools.add(b.tool(LIST_ORGANIZER_SPEC, b::hListOrganizer));
        tools.add(b.tool(COLLABORATOR_INTERACTIONS_SPEC, b::hCollaboratorInteractions));
        tools.add(b.tool(GET_SCOPE_SPEC, b::hGetScope));
        tools.add(b.tool(SCOPE_ADD_SPEC, b::hScopeAdd));
        tools.add(b.tool(DECODER_TRANSFORM_SPEC, b::hDecoderTransform));
        tools.add(b.tool(LAUNCH_SCAN_SPEC, b::hLaunchScan));
        // Analysis + session tools: comparer diff, sequencer randomness analysis,
        // WebSocket replay, cookie jar and session macros.
        tools.add(b.tool(COMPARE_FLOWS_SPEC, b::hCompareFlows));
        tools.add(b.tool(SEQUENCER_ANALYZE_SPEC, b::hSequencerAnalyze));
        tools.add(b.tool(WS_SEND_FRAME_SPEC, b::hWsSendFrame));
        tools.add(b.tool(GET_COOKIES_SPEC, b::hGetCookies));
        tools.add(b.tool(SESSION_RUN_MACRO_SPEC, b::hSessionRunMacro));
        return tools;
    }

    private AgentPipeline.RegisteredTool tool(AgentToolModel.ToolSpec spec, AgentToolModel.Handler handler) {
        return new AgentPipeline.RegisteredTool(spec, handler);
    }

    // ── Schemas (strict → project's JSON-schema subset) ────────────────────────
    // Declared BEFORE the specs: static initializers run in textual order, and
    // the specs embed their schema constant.

    /**
     * Optional tab index shared by every browser tool: which open tab of the
     * suite browser to act on (omitted → the tab the last action touched).
     */
    private static final String TAB_PROP =
            ",\"tab\":{\"type\":\"integer\",\"minimum\":0}";

    private static final String SCHEMA_NAVIGATE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"url\"],\"properties\":"
                    + "{\"url\":{\"type\":\"string\",\"minLength\":1}" + TAB_PROP + "}}";
    private static final String SCHEMA_EMPTY =
            "{\"type\":\"object\",\"strict\":true,\"properties\":{}}";
    /** Schema of the page-wide browser tools (snapshot/screenshot): just the tab selector. */
    private static final String SCHEMA_PAGE =
            "{\"type\":\"object\",\"strict\":true,\"properties\":{"
                    + "\"tab\":{\"type\":\"integer\",\"minimum\":0}}}";
    private static final String SCHEMA_CLICK =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"selector\"],\"properties\":"
                    + "{\"selector\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":300}"
                    + TAB_PROP + "}}";
    private static final String SCHEMA_TYPE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"selector\",\"value\"],\"properties\":"
                    + "{\"selector\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":300},"
                    + "\"value\":{\"type\":\"string\",\"maxLength\":4000},"
                    + "\"submit\":{\"type\":\"boolean\"}" + TAB_PROP + "}}";
    private static final String SCHEMA_EVALUATE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"expression\"],\"properties\":"
                    + "{\"expression\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":20000}"
                    + TAB_PROP + "}}";
    private static final String SCHEMA_WAIT =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"selector\"],\"properties\":"
                    + "{\"selector\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":300},"
                    + "\"timeoutMs\":{\"type\":\"integer\",\"minimum\":100,\"maximum\":15000},"
                    + "\"visible\":{\"type\":\"boolean\"}" + TAB_PROP + "}}";
    private static final String SCHEMA_SELECT =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"selector\"],\"properties\":"
                    + "{\"selector\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":300},"
                    + "\"value\":{\"type\":\"string\",\"maxLength\":400},"
                    + "\"label\":{\"type\":\"string\",\"maxLength\":400}" + TAB_PROP + "}}";
    private static final String SCHEMA_UPLOAD =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"selector\",\"files\"],\"properties\":"
                    + "{\"selector\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":300},"
                    + "\"files\":{\"type\":\"array\",\"minItems\":1,\"maxItems\":10,"
                    + "\"items\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":2000}"
                    + TAB_PROP + "}}";
    private static final String SCHEMA_FLOW_LIST =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":100}}}";
    private static final String SCHEMA_FLOW_GET =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"id\"],\"properties\":"
                    + "{\"id\":{\"type\":\"string\",\"minLength\":1}}}";
    private static final String SCHEMA_FLAG =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"id\",\"severity\",\"title\"],\"properties\":"
                    + "{\"id\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"severity\":{\"type\":\"enum\",\"values\":[\"critical\",\"high\",\"medium\",\"low\",\"info\"]},"
                    + "\"title\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":200},"
                    + "\"payload\":{\"type\":\"string\",\"maxLength\":20000},"
                    + "\"note\":{\"type\":\"string\",\"maxLength\":2000}}}";
    private static final String SCHEMA_REPLAY =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"method\",\"url\"],\"properties\":"
                    + "{\"method\":{\"type\":\"enum\",\"values\":[\"GET\",\"POST\",\"PUT\",\"PATCH\",\"DELETE\",\"HEAD\",\"OPTIONS\"]},"
                    + "\"url\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"headers\":{\"type\":\"record\",\"values\":{\"type\":\"string\"}},"
                    + "\"body\":{\"type\":\"string\"},"
                    + "\"timeoutMs\":{\"type\":\"integer\",\"minimum\":1000,\"maximum\":60000}}}";
    private static final String SCHEMA_ARM =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"requestStage\":{\"type\":\"boolean\"},\"responseStage\":{\"type\":\"boolean\"}}}";
    private static final String SCHEMA_DECIDE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"id\",\"action\"],\"properties\":"
                    + "{\"id\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"action\":{\"type\":\"enum\",\"values\":[\"continue\",\"drop\"]},"
                    + "\"requestBody\":{\"type\":\"string\"},\"responseBody\":{\"type\":\"string\"}}}";
    private static final String SCHEMA_SKILL_LOAD =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"name\"],\"properties\":"
                    + "{\"name\":{\"type\":\"string\",\"minLength\":1}}}";
    private static final String SCHEMA_RAG =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"query\"],\"properties\":"
                    + "{\"query\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"k\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":20}}}";
    private static final String SCHEMA_MEMORY_SAVE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"content\"],\"properties\":"
                    + "{\"content\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":2000},"
                    + "\"tags\":{\"type\":\"array\",\"maxItems\":8,"
                    + "\"items\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":32}}}}";
    private static final String SCHEMA_MEMORY_DELETE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"id\"],\"properties\":"
                    + "{\"id\":{\"type\":\"string\",\"minLength\":1}}}";
    private static final String SCHEMA_REPORT =
            "{\"type\":\"object\",\"properties\":"
                    + "{\"findings\":{\"type\":\"string\",\"enum\":[\"flagged\",\"all\"],"
                    + "\"description\":\"flagged (default) = ONLY the findings you confirmed with flag_flow (each with its PoC); "
                    + "all = every issue the suite holds, automatic scanner findings included. Pass 'all' only when the operator asks "
                    + "for the complete picture; when they ask for confirmed findings only, keep the default\"},"
                    + "\"includeTraffic\":{\"type\":\"boolean\","
                    + "\"description\":\"true (default) = attach the full PoC request/response per finding; false = summary only\"}}}";
    private static final String SCHEMA_DISPATCH =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"agent\",\"task\"],\"properties\":"
                    + "{\"agent\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":64},"
                    + "\"task\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":4000}}}";
    /** QuestionInputSchema (ask_user items) - declared WITHOUT .strict(), unlike the rest. */
    private static final String QUESTION_SCHEMA =
            "{\"type\":\"object\",\"strict\":false,\"required\":[\"header\",\"question\",\"options\"],\"properties\":"
                    + "{\"header\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":60},"
                    + "\"question\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":2000},"
                    + "\"options\":{\"type\":\"array\",\"minItems\":2,\"maxItems\":4,\"items\":"
                    + "{\"type\":\"object\",\"strict\":false,\"required\":[\"label\"],\"properties\":"
                    + "{\"label\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":200},"
                    + "\"description\":{\"type\":\"string\",\"maxLength\":1000},"
                    + "\"preview\":{\"type\":\"string\",\"maxLength\":4000}}}}}}";
    private static final String SCHEMA_ASK_USER =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"questions\"],\"properties\":"
                    + "{\"questions\":{\"type\":\"array\",\"minItems\":1,\"maxItems\":4,\"items\":"
                    + QUESTION_SCHEMA + "},"
                    + "\"answers\":{\"type\":\"record\",\"values\":{\"type\":\"string\"}}}}";

    // ── Suite-connected schemas ──────────────────────────────────────────────────

    private static final String SCHEMA_TAB_INDEX =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"index\"],\"properties\":"
                    + "{\"index\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":1000}}}";
    private static final String SCHEMA_REPEATER_SEND =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"index\"],\"properties\":"
                    + "{\"index\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":1000},"
                    + "\"request\":{\"type\":\"string\",\"maxLength\":65536},"
                    + "\"timeoutSeconds\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":300}}}";
    private static final String SCHEMA_SEND_TO_TAB =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"flowId\",\"sink\"],\"properties\":"
                    + "{\"flowId\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"sink\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":60}}}";
    private static final String SCHEMA_INTRUDER_CONFIGURE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"index\"],\"properties\":"
                    + "{\"index\":{\"type\":\"integer\",\"minimum\":-1,\"maximum\":1000},"
                    + "\"markedRequest\":{\"type\":\"string\",\"maxLength\":65536},"
                    + "\"attackType\":{\"type\":\"string\",\"maxLength\":40},"
                    + "\"payloads\":{\"type\":\"array\",\"maxItems\":8,"
                    + "\"items\":{\"type\":\"array\",\"maxItems\":5000,"
                    + "\"items\":{\"type\":\"string\",\"maxLength\":4000}}}}}";
    private static final String SCHEMA_RESULT_LIMIT =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":200}}}";
    private static final String SCHEMA_SITEMAP =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"prefix\":{\"type\":\"string\",\"maxLength\":300},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":200}}}";
    private static final String SCHEMA_WS_FRAMES =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":100}}}";
    private static final String SCHEMA_SCOPE_ADD =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"url\"],\"properties\":"
                    + "{\"url\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":2000},"
                    + "\"exclude\":{\"type\":\"boolean\"}}}";
    private static final String SCHEMA_DECODER =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"kind\",\"data\"],\"properties\":"
                    + "{\"kind\":{\"type\":\"enum\",\"values\":[\"decode\",\"encode\",\"hash\",\"guess\"]},"
                    + "\"name\":{\"type\":\"string\",\"maxLength\":60},"
                    + "\"data\":{\"type\":\"string\",\"maxLength\":200000}}}";
    private static final String SCHEMA_LAUNCH_SCAN =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"url\"],\"properties\":"
                    + "{\"url\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"audit\":{\"type\":\"boolean\"},"
                    + "\"auditOn\":{\"type\":\"boolean\"},"
                    + "\"speed\":{\"type\":\"enum\",\"values\":[\"LOW\",\"MEDIUM\",\"HIGH\"]},"
                    + "\"accuracy\":{\"type\":\"enum\",\"values\":[\"LOW\",\"MEDIUM\",\"HIGH\"]}}}";

    // ── Analysis + session schemas ───────────────────────────────────────────────

    private static final String SCHEMA_COMPARE =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"a\",\"b\"],\"properties\":"
                    + "{\"a\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":200000},"
                    + "\"b\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":200000},"
                    + "\"words\":{\"type\":\"boolean\"}}}";
    private static final String SCHEMA_SEQUENCER =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"token\":{\"type\":\"string\",\"maxLength\":100000},"
                    + "\"tokens\":{\"type\":\"array\",\"maxItems\":5000,"
                    + "\"items\":{\"type\":\"string\",\"maxLength\":4000}}}}";
    private static final String SCHEMA_WS_SEND =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"id\",\"text\"],\"properties\":"
                    + "{\"id\":{\"type\":\"integer\",\"minimum\":1},"
                    + "\"text\":{\"type\":\"string\",\"maxLength\":65536}}}";
    private static final String SCHEMA_GET_COOKIES =
            "{\"type\":\"object\",\"strict\":true,\"properties\":"
                    + "{\"host\":{\"type\":\"string\",\"maxLength\":300}}}";
    private static final String SCHEMA_MACRO =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"name\"],\"properties\":"
                    + "{\"name\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":200}}}";

    // ── Specs ────────────────────────────────────────────────────────────────────

    private static final AgentToolModel.ToolSpec BROWSER_TABS_SPEC = spec(
            "browser_tabs",
            "Lists the suite browser's open tabs as JSON (index, url, title, active). Pass an index in the optional tab parameter of every browser tool to act in that tab; omit it to act in the tab the last action touched. Use it first whenever the operator may be working in several tabs.",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 2000);

    private static final AgentToolModel.ToolSpec BROWSER_NAVIGATE_SPEC = spec(
            "browser_navigate",
            "Navigates a tab of the suite browser (the same browser the operator uses; pick it with the optional tab index) to the URL (traffic capture follows along).",
            SCHEMA_NAVIGATE, false, false, Risk("low"), Scope("network"), false, null, 30_000, 4000);

    private static final AgentToolModel.ToolSpec BROWSER_SNAPSHOT_SPEC = spec(
            "browser_snapshot",
            "Outline of a page in the suite browser: title, headings, buttons, links, fields and forms. Use after navigating to decide where to click/fill.",
            SCHEMA_PAGE, true, false, Risk("low"), Scope("none"), false, null, 15_000, 8000);

    private static final AgentToolModel.ToolSpec BROWSER_CLICK_SPEC = spec(
            "browser_click",
            "Clicks a page element by CSS selector or visible text (buttons, links, tabs). Triggers the real navigation/request so it shows up in the traffic.",
            SCHEMA_CLICK, false, false, Risk("medium"), Scope("userInteraction"), true, null, 15_000, 2000);

    private static final AgentToolModel.ToolSpec BROWSER_TYPE_SPEC = spec(
            "browser_type",
            "Fills a field (input/textarea) by CSS selector, placeholder or name - with real events that SPA frameworks see. submit:true submits the form.",
            SCHEMA_TYPE, false, false, Risk("medium"), Scope("userInteraction"), true, null, 15_000, 2000);

    private static final AgentToolModel.ToolSpec BROWSER_EVALUATE_SPEC = spec(
            "browser_evaluate",
            "Runs JS in the page (async supported): inspect globals, localStorage, internal fetches, read .js file code and front-end hooks.",
            SCHEMA_EVALUATE, false, true, Risk("high"), Scope("userInteraction"), true, null, 20_000, 8000);

    private static final AgentToolModel.ToolSpec BROWSER_WAIT_SPEC = spec(
            "browser_wait",
            "Waits (polling every 250ms) for a CSS selector to exist - or become visible with visible:true - up to timeoutMs (default 10000). Use after clicks that trigger async rendering (SPAs): an immediate snapshot/evaluate would read stale state.",
            SCHEMA_WAIT, true, false, Risk("low"), Scope("none"), false, null, 20_000, 2000);

    private static final AgentToolModel.ToolSpec BROWSER_SCREENSHOT_SPEC = spec(
            "browser_screenshot",
            "Captures a PNG screenshot of a suite browser tab and saves it under the suite home (agent/screenshots/). Returns the file path and dimensions - the operator can open the image; use it when visual context matters (canvas, captcha, overlays, dark patterns).",
            SCHEMA_PAGE, false, false, Risk("low"), Scope("workspace"), false, null, 20_000, 2000);

    private static final AgentToolModel.ToolSpec BROWSER_SELECT_SPEC = spec(
            "browser_select",
            "Selects an option in a <select> dropdown by value and/or visible label (an option matching either) and dispatches real input/change events SPA frameworks see - like browser_type for dropdowns.",
            SCHEMA_SELECT, false, false, Risk("medium"), Scope("userInteraction"), true, null, 15_000, 2000);

    private static final AgentToolModel.ToolSpec BROWSER_UPLOAD_SPEC = spec(
            "browser_upload",
            "Stages local files on an <input type=file> (CSS selector) so the next form submit uploads them. File paths require operator approval. After staging, submit the form (browser_click on the submit button) - the files only hit the wire then.",
            SCHEMA_UPLOAD, false, false, Risk("medium"), Scope("userInteraction"), true,
            "Uploading sends local file contents to the target - the operator approves the file paths.", 20_000, 2000);

    private static final AgentToolModel.ToolSpec GET_FLOWS_SPEC = spec(
            "get_flows",
            "Lists the captured HTTP flows (most recent first).",
            SCHEMA_FLOW_LIST, true, false, Risk("low"), Scope("none"), false, null, 10_000, 4000);

    private static final AgentToolModel.ToolSpec GET_FLOW_SPEC = spec(
            "get_flow",
            "Full detail of a flow (request/response headers and bodies).",
            SCHEMA_FLOW_GET, true, false, Risk("low"), Scope("none"), false, null, 10_000, 8000);

    private static final AgentToolModel.ToolSpec FLAG_FLOW_SPEC = spec(
            "flag_flow",
            "Flags a vulnerability finding on a traffic flow - the line is highlighted in red in the Traffic tab with the payload used, and the output returns the FULL PROOF (raw request/response + curl). Use ALWAYS when confirming a vulnerability with evidence: severity, short title, exact payload and a note with the observed evidence (what the response showed that proves the flaw).",
            SCHEMA_FLAG, true, false, Risk("low"), Scope("workspace"), false, null, 10_000, 9000);

    private static final AgentToolModel.ToolSpec REPLAY_REQUEST_SPEC = spec(
            "replay_request",
            "Sends a raw HTTP request (REST, webhook, SOAP) and records the result in history. Use to test method, header and body variations.",
            SCHEMA_REPLAY, false, true, Risk("high"), Scope("network"), true,
            "Replay sends AI-crafted requests directly to the target - may change state.", 30_000, 8000);

    private static final AgentToolModel.ToolSpec ARM_INTERCEPT_SPEC = spec(
            "arm_intercept",
            "Arms/disarms traffic interception per stage.",
            SCHEMA_ARM, false, false, Risk("medium"), Scope("session"), false, null, 10_000, 2000);

    private static final AgentToolModel.ToolSpec LIST_PENDING_INTERCEPTS_SPEC = spec(
            "list_pending_intercepts",
            "Lists requests/responses currently paused by interception.",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 4000);

    private static final AgentToolModel.ToolSpec DECIDE_INTERCEPT_SPEC = spec(
            "decide_intercept",
            "Decides a paused item: allow (with editable body) or drop.",
            SCHEMA_DECIDE, false, false, Risk("high"), Scope("session"), true, null, 10_000, 2000);

    private static final AgentToolModel.ToolSpec LIST_SKILLS_SPEC = spec(
            "list_skills",
            "Lists the available skills (reusable procedures).",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 4000);

    private static final AgentToolModel.ToolSpec LOAD_SKILL_SPEC = spec(
            "load_skill",
            "Loads the full content of a skill to guide execution.",
            SCHEMA_SKILL_LOAD, true, false, Risk("low"), Scope("none"), false, null, 10_000, 8000);

    private static final AgentToolModel.ToolSpec GENERATE_REPORT_SPEC = spec(
            "generate_report",
            "Generates the HTML pentest report (professional design, in the interface's language). DEFAULT: only the findings YOU confirmed with flag_flow, each with its full proof of concept (raw request/response + reproducible curl), impact and remediation - a precise report. Only pass findings=\"all\" when the operator explicitly asks for everything the suite holds. includeTraffic=false builds a summary without the raw traffic. Saves to disk and opens in the operator's default browser.",
            SCHEMA_REPORT, false, false, Risk("low"), Scope("workspace"), false, null, 30_000, 2000);

    private static final AgentToolModel.ToolSpec DISPATCH_AGENT_SPEC = spec(
            "dispatch_agent",
            "Dispatches a specialist red team subagent to run a sub-task as its own mission (its own tools and system prompt, with its own execution settings when defined) and returns the final report - the turn waits for the subagent to finish. Available: %DISPATCHABLE%. Delegate whole phases (recon, exploitation, auth auditing, interception, reporting) and consolidate the report into your final finding; pass the complete instruction in task, with target and scope.",
            SCHEMA_DISPATCH, false, false, Risk("low"), Scope("workspace"), false, null, 3_660_000L, 8000);

    private static final AgentToolModel.ToolSpec MEMORY_SAVE_SPEC = spec(
            "memory_save",
            "Saves a durable fact to the workspace memory (operator preferences, target structure, test credentials, project decisions). The content comes back in the prompt of new missions. Do not save production secrets or sensitive client data. Re-saving the same fact updates it instead of duplicating.",
            SCHEMA_MEMORY_SAVE, false, false, Risk("low"), Scope("workspace"), false, null, 10_000, 2000);

    private static final AgentToolModel.ToolSpec MEMORY_LIST_SPEC = spec(
            "memory_list",
            "Lists the workspace's saved memories (most recent first).",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 4000);

    private static final AgentToolModel.ToolSpec MEMORY_DELETE_SPEC = spec(
            "memory_delete",
            "Removes a workspace memory by id (see ids in memory_list). Use to clear obsolete facts.",
            SCHEMA_MEMORY_DELETE, false, true, Risk("low"), Scope("workspace"), true,
            "Deletes a memory saved by the operator/agent - irreversible action on local disk.", 10_000, 2000);

    private static final AgentToolModel.ToolSpec RAG_SEARCH_SPEC = spec(
            "rag_search",
            "Semantic search in the user-configured knowledge base (RAG).",
            SCHEMA_RAG, true, false, Risk("low"), Scope("network"), false, null, 30_000, 4000);

    private static final AgentToolModel.ToolSpec ASK_USER_SPEC = spec(
            "ask_user",
            "Asks the user an objective question with options. Use when an operator decision is missing (choosing a target, confirming a payload, authorizing a risky step).",
            SCHEMA_ASK_USER, true, false, Risk("low"), Scope("userInteraction"), false, null, 0L, 4000);

    // ── Suite-connected specs: the agent sees and drives ALL suite tabs ──────────

    private static final AgentToolModel.ToolSpec LIST_SUITE_TABS_SPEC = spec(
            "list_suite_tabs",
            "Live map of the suite: open Repeater tabs (index, title, method, path, target), Intruder attacks (type, positions, target), result windows, counts of issues/tasks/organizer/WebSocket frames/captured flows. Call BEFORE any read to discover indices.",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 15_000, 6000);

    private static final AgentToolModel.ToolSpec GET_REPEATER_TAB_SPEC = spec(
            "get_repeater_tab",
            "Reads a Repeater tab: full raw request (editable and re-sendable via repeater_send), status and response preview. Use to iterate on what the operator is manipulating.",
            SCHEMA_TAB_INDEX, true, false, Risk("low"), Scope("none"), false, null, 15_000, 20000);

    private static final AgentToolModel.ToolSpec REPEATER_SEND_SPEC = spec(
            "repeater_send",
            "Executes a Repeater tab's request (optionally replacing the raw request first) and writes the response back to the tab and history - exactly as if the operator pressed Send. Use to iterate: read the tab, mutate the request, send, read the response.",
            SCHEMA_REPEATER_SEND, false, false, Risk("high"), Scope("network"), true,
            "Sending a Repeater tab's request from the agent fires requests at the target - may change state.", 150_000, 8000);

    private static final AgentToolModel.ToolSpec SEND_TO_TAB_SPEC = spec(
            "send_to_tab",
            "Pushes a flow from history to a suite tab (repeater, intruder, decoder, organizer…), like the operator's 'Send to' menu. Discover the valid destinations in the returned sink list when you get it wrong.",
            SCHEMA_SEND_TO_TAB, false, false, Risk("low"), Scope("workspace"), false, null, 15_000, 2000);

    private static final AgentToolModel.ToolSpec GET_INTRUDER_ATTACK_SPEC = spec(
            "get_intruder_attack",
            "Full configuration of an Intruder attack: request marked with §…§ positions, type (sniper/battering ram/pitchfork/cluster bomb), per-payload-set counts and engine config.",
            SCHEMA_TAB_INDEX, true, false, Risk("low"), Scope("none"), false, null, 15_000, 20000);

    private static final AgentToolModel.ToolSpec INTRUDER_CONFIGURE_SPEC = spec(
            "intruder_configure",
            "Sets up an Intruder attack in the real tabs: marked request (positions with §…§), attack type and payload lists (one list per position, like simple list). index -1 opens a new attack.",
            SCHEMA_INTRUDER_CONFIGURE, false, false, Risk("medium"), Scope("workspace"), false, null, 15_000, 2000);

    private static final AgentToolModel.ToolSpec INTRUDER_START_SPEC = spec(
            "intruder_start",
            "Starts the configured attack on an Intruder tab - opens the results window that fills in real time (track it with list_intruder_results). Validate the target and payloads FIRST: every position fires real requests at the target.",
            SCHEMA_TAB_INDEX, false, false, Risk("high"), Scope("network"), true,
            "Intruder attacks send thousands of automated requests at the target.", 30_000, 2000);

    private static final AgentToolModel.ToolSpec LIST_INTRUDER_RESULTS_SPEC = spec(
            "list_intruder_results",
            "Results from the open Intruder attack windows (payload, status, size, time, error), per window, most recent last.",
            SCHEMA_RESULT_LIMIT, true, false, Risk("low"), Scope("none"), false, null, 15_000, 12000);

    private static final AgentToolModel.ToolSpec LIST_ISSUES_SPEC = spec(
            "list_issues",
            "Issues registered in the suite (severity, title, URL, parameter, detail) - most recent first.",
            SCHEMA_RESULT_LIMIT, true, false, Risk("low"), Scope("none"), false, null, 10_000, 8000);

    private static final AgentToolModel.ToolSpec GET_SITEMAP_SPEC = spec(
            "get_sitemap",
            "Site map discovered by the suite (method, URL, status, type) with a URL prefix filter - log-N ids ready for flag_flow/send_to_tab.",
            SCHEMA_SITEMAP, true, false, Risk("low"), Scope("none"), false, null, 15_000, 12000);

    private static final AgentToolModel.ToolSpec LIST_TASKS_SPEC = spec(
            "list_tasks",
            "Scan tasks in progress or finished: type, state, item progress, findings per severity.",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 6000);

    private static final AgentToolModel.ToolSpec LIST_WS_FRAMES_SPEC = spec(
            "list_ws_frames",
            "Captured WebSocket frames (connection, direction, op, preview) - most recent first.",
            SCHEMA_WS_FRAMES, true, false, Risk("low"), Scope("none"), false, null, 10_000, 8000);

    private static final AgentToolModel.ToolSpec LIST_ORGANIZER_SPEC = spec(
            "list_organizer",
            "Organizer items (caption, status, collection, target, notes).",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 6000);

    private static final AgentToolModel.ToolSpec COLLABORATOR_INTERACTIONS_SPEC = spec(
            "collaborator_interactions",
            "Collaborator OOB payload URL + received interactions (protocol, origin, time). For blind flaws (SSRF/XXE/blind): send a payload with the OOB domain and check here who called.",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("network"), false, null, 15_000, 6000);

    private static final AgentToolModel.ToolSpec GET_SCOPE_SPEC = spec(
            "get_scope",
            "Suite scope rules: what is included in and excluded from capture and attacks.",
            SCHEMA_EMPTY, true, false, Risk("low"), Scope("none"), false, null, 10_000, 4000);

    private static final AgentToolModel.ToolSpec SCOPE_ADD_SPEC = spec(
            "scope_add",
            "Adds (or excludes, exclude:true) a URL to the suite's capture scope - changes what the proxy captures and what attacks take into account.",
            SCHEMA_SCOPE_ADD, false, false, Risk("medium"), Scope("workspace"), true,
            "Changing the scope changes what the suite captures and goes on to attack.", 10_000, 2000);

    private static final AgentToolModel.ToolSpec DECODER_TRANSFORM_SPEC = spec(
            "decoder_transform",
            "Decoder transformations as a pure function: decode/encode (url, html, base64, hex, octal, binary, gzip, deflate, brotli) and hash (MD5, SHA-1, SHA-256…); kind:guess suggests the likely encoding. Without touching the UI.",
            SCHEMA_DECODER, true, false, Risk("low"), Scope("none"), false, null, 10_000, 8000);

    private static final AgentToolModel.ToolSpec LAUNCH_SCAN_SPEC = spec(
            "launch_scan",
            "Starts a crawl (+ active audit with audit/auditOn, default true) via the Dashboard launcher, as the operator would. Optional speed and accuracy (LOW/MEDIUM/HIGH) ride along as the requested scan tuning - the suite's launcher starts the engine owner's own configuration and reports whether the tuning could be applied. Track with list_tasks.",
            SCHEMA_LAUNCH_SCAN, false, false, Risk("high"), Scope("network"), true,
            "Active audit scans the target and may change state.", 30_000, 2000);

    // ── Analysis + session specs ────────────────────────────────────────────────

    private static final AgentToolModel.ToolSpec COMPARE_FLOWS_SPEC = spec(
            "compare_flows",
            "Compares two texts with the Comparer's word-level diff engine: each side (a, b) is a flow id from history (log-N - the response body is compared, falling back to the request body) or raw text. Returns the difference count and the first differing blocks - use for differential testing: replay a mutated request and compare the responses to prove the mutation changed behavior.",
            SCHEMA_COMPARE, true, false, Risk("low"), Scope("none"), false, null, 15_000, 8000);

    private static final AgentToolModel.ToolSpec SEQUENCER_ANALYZE_SPEC = spec(
            "sequencer_analyze",
            "Runs the Sequencer's token randomness analysis as a pure function (no capture, no requests): FIPS monobit/poker/runs/long-run, spectral, chi-square, serial correlation and compression, plus the effective-entropy grade and sample reliability. Pass ONE token (token) or a list (tokens, one per entry - about 100+ tokens make the verdict reliable). Use to judge whether session tokens, csrf nonces or reset tokens are predictable.",
            SCHEMA_SEQUENCER, true, false, Risk("low"), Scope("none"), false, null, 30_000, 8000);

    private static final AgentToolModel.ToolSpec WS_SEND_FRAME_SPEC = spec(
            "ws_send_frame",
            "Sends a text frame into a LIVE WebSocket connection towards the server (the WebSockets panel's replay box): the frame is recorded in the WebSocket history and the result confirms the connection state plus any server reply captured within ~3s. Get the connection id from list_ws_frames ('#<id>').",
            SCHEMA_WS_SEND, false, false, Risk("medium"), Scope("network"), true,
            "Sending a frame injects the agent's data into the target's live WebSocket connection.", 15_000, 4000);

    private static final AgentToolModel.ToolSpec GET_COOKIES_SPEC = spec(
            "get_cookies",
            "Cookies in the suite's session cookie jar (name, value, domain, path, secure, expiry) with an optional host filter. Values come back exactly as stored - use to spot weak session values, role hints and auth cookies worth replaying.",
            SCHEMA_GET_COOKIES, true, false, Risk("low"), Scope("none"), false, null, 10_000, 4000);

    private static final AgentToolModel.ToolSpec SESSION_RUN_MACRO_SPEC = spec(
            "session_run_macro",
            "Runs a registered session macro by name (the Session handling tab's macros) synchronously: replays its recorded requests carrying the cookie jar, logs the traffic, and returns each step (method, URL, status) plus the captured extraction values. Use to obtain or refresh a session the same way the operator's automation would.",
            SCHEMA_MACRO, false, false, Risk("high"), Scope("network"), true,
            "Running a macro replays its recorded requests against the target - real traffic that may change state.", 60_000, 4000);

    private static AgentToolModel.ToolSpec spec(String name, String description, String schema, boolean readOnly,
                                                boolean destructive, AgentToolModel.RiskLevel risk,
                                                AgentToolModel.SideEffectScope scope, boolean needsApproval,
                                                String approvalReason, long timeoutMs, int maxOutputBytes) {
        return new AgentToolModel.ToolSpec(name, description, schema, readOnly, destructive, risk, scope,
                needsApproval, approvalReason, timeoutMs, maxOutputBytes);
    }

    private static AgentToolModel.RiskLevel Risk(String v) {
        return switch (v) {
            case "medium" -> AgentToolModel.RiskLevel.MEDIUM;
            case "high" -> AgentToolModel.RiskLevel.HIGH;
            default -> AgentToolModel.RiskLevel.LOW;
        };
    }

    private static AgentToolModel.SideEffectScope Scope(String v) {
        return switch (v) {
            case "workspace" -> AgentToolModel.SideEffectScope.WORKSPACE;
            case "network" -> AgentToolModel.SideEffectScope.NETWORK;
            case "session" -> AgentToolModel.SideEffectScope.SESSION;
            case "userInteraction" -> AgentToolModel.SideEffectScope.USER_INTERACTION;
            default -> AgentToolModel.SideEffectScope.NONE;
        };
    }

    /** dispatch_agent's description embeds the live subagent names at registration. */
    public static String withDispatchableNames(String description, List<String> names) {
        return description.replace("%DISPATCHABLE%", String.join(", ", names));
    }

    private static AgentToolModel.ToolSpec withDescription(AgentToolModel.ToolSpec s, String description) {
        return new AgentToolModel.ToolSpec(s.name(), description, s.inputSchemaJson(), s.readOnly(), s.destructive(),
                s.riskLevel(), s.sideEffectScope(), s.needsApproval(), s.approvalReason(), s.timeoutMs(),
                s.maxOutputBytes());
    }

    // ── Handlers ────────────────────────────────────────────────────────────────

    /**
     * browser_navigate: normalize (scheme allowlist) → scope guard →
     * navigate → page state. Before navigating, the same scope criterion is
     * armed on the agent browser as a per-request CDP Fetch guard, so redirects
     * and page-initiated requests to out-of-scope hosts are blocked by the
     * browser itself and reported back in this observation.
     */
    private Object hNavigate(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        String url = getStr(args, "url");
        // normalize BEFORE guardScope: a non-allowlisted scheme must never reach
        // the scope check, and the guard parses the URL (bare hosts need the prefix)
        String target = AgentBrowserController.normalizeUrl(url);
        if (target == null) {
            String t = url.trim();
            return "URL scheme not allowed (use http, https, ws or wss): '"
                    + t.substring(0, Math.min(80, t.length())) + "'. "
                    + "DO NOT retry this action: confirm the target address with the operator before trying to navigate again.";
        }
        String blocked = guardScope(target);
        if (blocked != null) return blocked;
        AgentBrowserController browser = browser();
        if (browser != null) browser.setNavigationScopeGuard(candidate -> inScope(candidate, scopeHosts));
        hosts.browserNavigate(target, optTab(args));
        return "Navigated to " + target + pageState();
    }

    private Object hTabs(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        return hosts.browserTabs() + browserNotices();
    }

    private Object hSnapshot(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        return hosts.browserSnapshot(optTab(args)) + browserNotices();
    }

    /** isError when the page snippet reported '"ok":false'. */
    private Object hClick(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        String r = hosts.browserClick(getStr(args, "selector"), optTab(args));
        return r.contains("\"ok\":true") ? r + pageState() : r + browserNotices();
    }

    private Object hType(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        String r = hosts.browserType(getStr(args, "selector"), getStr(args, "value"),
                Boolean.TRUE.equals(args.get("submit")), optTab(args));
        return r.contains("\"ok\":true") ? r + pageState() : r + browserNotices();
    }

    private Object hEvaluate(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        return hosts.browserEvaluate(getStr(args, "expression"), optTab(args)) + browserNotices();
    }

    // ── Browser extensions (browser_wait / screenshot / select / upload) ───────

    private Object hWait(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        AgentBrowserController browser = browser();
        if (browser == null) return BROWSER_HOST_UNAVAILABLE;
        Number timeoutMs = optNum(args, "timeoutMs");
        return browser.waitFor(getStr(args, "selector"),
                timeoutMs == null ? 10_000L : timeoutMs.longValue(),
                Boolean.TRUE.equals(args.get("visible")), optTab(args));
    }

    private Object hScreenshot(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        AgentBrowserController browser = browser();
        if (browser == null) return BROWSER_HOST_UNAVAILABLE;
        return browser.screenshot(optTab(args));
    }

    private Object hSelect(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        String value = optStr(args, "value");
        String label = optStr(args, "label");
        if ((value == null || value.isEmpty()) && (label == null || label.isEmpty())) {
            return "Provide the option's value and/or visible label to select.";
        }
        AgentBrowserController browser = browser();
        if (browser == null) return BROWSER_HOST_UNAVAILABLE;
        String r = browser.select(getStr(args, "selector"), value, label, optTab(args));
        return r.contains("\"ok\":true") ? r + pageState() : r + browserNotices();
    }

    private Object hUpload(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        List<String> files = new ArrayList<>();
        if (args.get("files") instanceof List<?> fs) {
            for (Object f : fs) files.add(String.valueOf(f));
        }
        if (files.isEmpty()) return "Provide at least one local file path in files.";
        AgentBrowserController browser = browser();
        if (browser == null) return BROWSER_HOST_UNAVAILABLE;
        return browser.upload(getStr(args, "selector"), files, optTab(args));
    }

    /** The optional tab index argument, or null (act in the tab the last action touched). */
    private static Integer optTab(Map<String, Object> args) {
        Number n = optNum(args, "tab");
        return n == null ? null : n.intValue();
    }

    /** The agent's browser controller, or null when the hosts implementation has none. */
    private AgentBrowserController browser() {
        return hosts instanceof BarfSuiteHosts barf ? barf.browserController() : null;
    }

    /** Message when the browser controller cannot be reached from this hosts set. */
    private static final String BROWSER_HOST_UNAVAILABLE =
            "The agent browser host is not available in this session.";

    /**
     * Blocked-scope requests and auto-accepted JS dialogs since the last
     * observation, as extra observation lines ("" when none / no controller).
     */
    private String browserNotices() {
        AgentBrowserController browser = browser();
        if (browser == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String note : browser.takeBlockedScopeNotes()) sb.append('\n').append(note);
        String dialog = browser.takeDialogNotice();
        if (!dialog.isEmpty()) sb.append('\n').append(dialog);
        return sb.toString();
    }

    /**
     * Compact page state appended to successful browser actions - iteration fuel
     * ("" when no browser/page is available, e.g. right after a failed launch) -
     * plus any scope-guard/dialog notices the action produced.
     */
    private String pageState() {
        String s = hosts.browserPageState();
        String notices = browserNotices();
        boolean hasState = s != null && !s.isBlank();
        if (!hasState && notices.isEmpty()) return "";
        return (hasState ? "\nPAGE STATE: " + s : "") + notices;
    }

    private Object hGetFlows(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        Number limit = optNum(args, "limit");
        List<Map<String, Object>> flows = hosts.flows(limit == null ? 20 : limit.intValue());
        if (flows.isEmpty()) return "No flows captured yet.";
        return flows.stream().map(BuiltinTools::summarizeFlow).collect(Collectors.joining("\n"));
    }

    private Object hGetFlow(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String id = getStr(args, "id");
        Map<String, Object> flow = hosts.flow(id);
        if (flow == null) return "Flow '" + id + "' not found. Use get_flows first.";
        List<String> parts = new ArrayList<>();
        parts.add("id=" + id + " | " + flow.get("method") + " " + flow.get("url"));
        parts.add("status: " + (flow.get("status") == null ? "-" : flow.get("status"))
                + " " + str(flow.get("statusText"))
                + " | type: " + (flow.get("mimeType") == null ? "-" : flow.get("mimeType")));
        if (flow.get("flag") instanceof Map<?, ?> f) {
            String line = "FLAG: " + String.valueOf(f.get("severity")).toUpperCase(Locale.ROOT)
                    + " - " + f.get("title");
            if (f.get("note") != null) line += " (" + f.get("note") + ")";
            parts.add(line);
        }
        parts.add("--- request headers ---");
        parts.add(headerLinesText(flow.get("requestHeaders")));
        if (flow.get("requestBody") != null) parts.add("--- request body ---\n" + flow.get("requestBody"));
        parts.add("--- response headers ---");
        parts.add(headerLinesText(flow.get("responseHeaders")));
        if (flow.get("responseBody") != null) parts.add("--- response body ---\n" + flow.get("responseBody"));
        return parts.stream().filter(s -> !s.isEmpty()).collect(Collectors.joining("\n"));
    }

    /** flag_flow: raises the Issue and prints the full PoC. */
    private Object hFlagFlow(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String id = getStr(args, "id");
        String severity = getStr(args, "severity");
        String title = getStr(args, "title");
        String payload = optStr(args, "payload");
        String note = optStr(args, "note");
        if (hosts.flow(id) == null) return "Flow '" + id + "' not found. Use get_flows first.";
        Map<String, Object> poc = hosts.flagFlow(id, severity, title, payload, note, ctx.sessionId());
        if (poc == null) return "Flow '" + id + "' not found.";
        List<String> lines = new ArrayList<>();
        lines.add("FINDING RECORDED - " + severity.toUpperCase(Locale.ROOT) + " - " + title);
        if (note != null && !note.isEmpty()) lines.add("Observed evidence: " + note);
        if (payload != null && !payload.isEmpty()) lines.add("Payload: " + payload);
        lines.add("═══ RAW REQUEST ═══");
        lines.add(str(poc.get("rawRequest")));
        lines.add("═══ RAW RESPONSE ═══");
        lines.add(str(poc.get("rawResponse")));
        lines.add("═══ CURL (exact reproduction) ═══");
        lines.add(str(poc.get("curl")));
        String joined = lines.stream().filter(s -> !s.isEmpty()).collect(Collectors.joining("\n"));
        return joined.length() > 6500
                ? joined.substring(0, 6500)
                        + "\n… [PoC truncated - full request/response in the Traffic tab, flow " + id + "]"
                : joined;
    }

    /** replay_request: scope guard → structured input → raw request (fetch-equivalent) → hosts.replay. */
    private Object hReplay(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        String method = getStr(args, "method");
        String url = getStr(args, "url");
        @SuppressWarnings("unchecked")
        Map<String, Object> headers = (Map<String, Object>) args.get("headers");
        String body = optStr(args, "body");
        Number timeoutMs = optNum(args, "timeoutMs");
        // normalize BEFORE guardScope, same contract as hNavigate: non-allowlisted
        // schemes never reach the scope check, and bare hosts get the http prefix.
        String target = AgentBrowserController.normalizeUrl(url);
        if (target == null) {
            return "URL scheme not allowed (use http, https, ws or wss). "
                    + "DO NOT retry this action: confirm the target address with the operator before trying again.";
        }
        String blocked = guardScope(target);
        if (blocked != null) return blocked;
        String raw = buildReplayRaw(method, target, headers, body);
        Map<String, Object> result = hosts.replay(raw, Math.max(1, (timeoutMs == null ? 15_000 : timeoutMs.intValue()) / 1000));
        if (result.get("error") instanceof String e && !e.isEmpty()) {
            throw new IllegalStateException(e);
        }
        StringBuilder sb = new StringBuilder("HTTP ").append(result.get("status")).append(' ')
                .append(str(result.get("statusText")));
        if (result.get("headers") instanceof Map<?, ?> hs) {
            for (Map.Entry<?, ?> e : hs.entrySet()) {
                sb.append('\n').append(e.getKey()).append(": ").append(e.getValue());
            }
        }
        sb.append("\n\n").append(str(result.get("body")));
        return sb.toString();
    }

    private Object hArmIntercept(Map<String, Object> args, AgentToolModel.HostContext ctx) throws Exception {
        boolean requestStage = Boolean.TRUE.equals(args.get("requestStage"));
        boolean responseStage = Boolean.TRUE.equals(args.get("responseStage"));
        hosts.interceptArm(requestStage, responseStage);
        if (!requestStage && !responseStage) return "Intercept disarmed.";
        return "Intercept armed - requests: " + requestStage + ", responses: " + responseStage
                + ". Traffic will pause; use list_pending_intercepts and decide_intercept.";
    }

    private Object hListPending(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        List<Map<String, Object>> pending = hosts.interceptPending();
        if (pending.isEmpty()) return "No paused items.";
        return pending.stream()
                .map(p -> p.get("id") + " [" + p.get("stage") + "] " + p.get("method")
                        + " " + (p.get("statusCode") == null ? "" : p.get("statusCode")) + " " + p.get("url"))
                .collect(Collectors.joining("\n"));
    }

    private Object hDecideIntercept(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String id = getStr(args, "id");
        String action = getStr(args, "action");
        String requestBody = optStr(args, "requestBody");
        String responseBody = optStr(args, "responseBody");
        // The CDP host applies requestBody to request pauses, responseBody to
        // response pauses - look the stage up from the live pending list.
        String stage = null;
        for (Map<String, Object> p : hosts.interceptPending()) {
            if (id.equals(str(p.get("id")))) {
                stage = str(p.get("stage"));
                break;
            }
        }
        String body;
        if ("response".equals(stage)) {
            body = responseBody != null && !responseBody.isEmpty() ? responseBody
                    : requestBody != null && !requestBody.isEmpty() ? requestBody : null;
        } else {
            body = requestBody != null && !requestBody.isEmpty() ? requestBody
                    : responseBody != null && !responseBody.isEmpty() ? responseBody : null;
        }
        byte[] edited = body == null ? null : body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String outcome = hosts.interceptDecide(id, "continue".equals(action), edited);
        return "applied".equals(outcome)
                ? "Decision applied: " + action + " on " + id
                : "Item " + id + " is no longer paused (expired or already decided) - nothing was applied. "
                        + "Re-list the pending items (list_pending_intercepts) and decide again.";
    }

    private Object hListSkills(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        refreshSkills();
        List<Map<String, Object>> skills = support.listSkills();
        if (skills.isEmpty()) return "No skills installed.";
        return skills.stream().map(s -> s.get("name") + ": " + s.get("description"))
                .collect(Collectors.joining("\n"));
    }

    private Object hLoadSkill(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String name = getStr(args, "name");
        refreshSkills();
        String content = support.loadSkill(name);
        if (content == null) return "Skill '" + name + "' not found. Use list_skills.";
        return content;
    }

    /** Skills may be added/edited on disk while the app runs - rescan before reading. */
    private void refreshSkills() {
        if (support instanceof BarfSuiteSupport bs) bs.skills().refresh();
    }

    private Object hGenerateReport(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String findings = getStr(args, "findings");
        boolean includeTraffic = !(args.get("includeTraffic") instanceof Boolean b) || b;
        String path = hosts.generateReport(ctx.sessionId(), findings, includeTraffic);
        int count = hosts instanceof BarfSuiteHosts oh ? oh.lastReportFindings() : 0;
        return "Pentest report generated with " + count + " finding" + (count == 1 ? "" : "s")
                + ("all".equals(findings)
                        ? " (every issue the suite holds)"
                        : " (confirmed via flag_flow only - PoC included)")
                + (includeTraffic ? ", full PoC traffic attached" : ", summary without raw traffic")
                + ": " + path + " - opened in the operator's default browser.";
    }

    private Object hDispatchAgent(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String agent = getStr(args, "agent");
        String task = getStr(args, "task");
        Map<String, Object> specMap = support.subagentSpec(agent);
        if (specMap == null) {
            return "Subagent '" + agent + "' not found. Available: "
                    + String.join(", ", support.subagentNames()) + ".";
        }
        List<String> filtered = new ArrayList<>();
        if (specMap.get("tools") instanceof List<?> ts) {
            for (Object t : ts) {
                if (!"dispatch_agent".equals(t)) filtered.add(String.valueOf(t));
            }
        }
        if (filtered.isEmpty()) {
            return "Subagent '" + specMap.get("name") + "' ended up with no tools after the anti-recursion filter.";
        }
        Number timeoutMin = specMap.get("timeoutMin") instanceof Number n ? n : null;
        // The parent's abort handle rides along: aborting the mission stops the
        // child too (BarfSuiteSupport polls the handle and stops the child session).
        Map<String, Object> res = support.dispatchSubagent(agent, task, ctx.sessionId(), ctx.abort(),
                timeoutMin == null ? 0L : timeoutMin.longValue());
        String status = str(res.get("status"));
        String suffix = !"success".equals(status) && !status.isEmpty()
                ? " (status: " + status + " - report may be partial)" : "";
        return "Report from subagent '" + specMap.get("name") + "'" + suffix + " - mission "
                + res.get("sessionId") + ":\n\n" + str(res.get("report"));
    }

    private Object hMemorySave(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String content = getStr(args, "content");
        List<String> tags = new ArrayList<>();
        if (args.get("tags") instanceof List<?> ts) {
            for (Object t : ts) tags.add(String.valueOf(t));
        }
        Map<String, Object> saved = support.memorySave(content, tags, ctx.sessionId(), null);
        String id = str(saved.get("id"));
        String tagsTxt = tags.isEmpty() ? "" : " [" + String.join(", ", tags) + "]";
        return "Memory saved (id " + shortId(id) + "): \"" + saved.get("content") + "\"" + tagsTxt
                + ". It will be injected into the prompt of upcoming missions while the workspace memory is active.";
    }

    private Object hMemoryList(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        List<Map<String, Object>> items = support.memoryList(ctx.sessionId());
        if (items.isEmpty()) return "No memories saved yet - use memory_save to persist a fact.";
        List<String> lines = new ArrayList<>();
        for (Map<String, Object> m : items) {
            Object tags = m.get("tags");
            String tagsTxt = tags instanceof List<?> t && !t.isEmpty()
                    ? " [" + t.stream().map(String::valueOf).collect(Collectors.joining(", ")) + "]" : "";
            String missionId = str(m.get("missionId"));
            String origin = missionId.isEmpty() ? " (workspace)"
                    : " (mission: " + (m.get("missionTitle") == null ? missionId : m.get("missionTitle")) + ")";
            lines.add("- id=" + shortId(str(m.get("id"))) + " " + m.get("content") + tagsTxt + origin);
        }
        return String.join("\n", lines);
    }

    private Object hMemoryDelete(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String id = getStr(args, "id");
        Map<String, Object> target = null;
        for (Map<String, Object> m : support.memoryList(ctx.sessionId())) {
            if (str(m.get("id")).equals(id)) {
                target = m;
                break;
            }
        }
        if (target == null) {
            List<Map<String, Object>> hits = new ArrayList<>();
            for (Map<String, Object> m : support.memoryList(ctx.sessionId())) {
                if (str(m.get("id")).startsWith(id)) hits.add(m);
            }
            // A prefix may name several memories; deleting the first silently
            // would be wrong, so ambiguity is refused with the candidates.
            if (hits.size() == 1) target = hits.get(0);
            else if (hits.size() > 1)
                return "Memory id '" + id + "' is ambiguous - " + hits.size() + " memories share the prefix."
                        + " Use a longer id. Matches: "
                        + hits.stream().map(m -> shortId(str(m.get("id")))).collect(Collectors.joining(", ")) + ".";
        }
        if (target == null) return "Memory '" + id + "' not found. Use memory_list to see the ids.";
        support.memoryDelete(str(target.get("id")));
        return "Memory removed: \"" + target.get("content") + "\"";
    }

    private Object hRagSearch(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String query = getStr(args, "query");
        Number k = optNum(args, "k");
        List<Map<String, Object>> results = support.ragSearch(query, k == null ? 5 : k.intValue());
        if (results.isEmpty()) return "No RAG results.";
        return results.stream()
                .map(r -> "[" + r.get("source") + "] ("
                        + String.format(Locale.ROOT, "%.3f", r.get("score") instanceof Number n ? n.doubleValue() : 0d)
                        + ") " + r.get("text"))
                .collect(Collectors.joining("\n---\n"));
    }

    /** ask_user: 1st pass (no answers) → ElicitationNeeded; 2nd pass formats the operator's replies. */
    private Object hAskUser(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (args.get("answers") == null) {
            List<Map<String, Object>> questions = new ArrayList<>();
            if (args.get("questions") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        questions.add(castMap(m));
                    }
                }
            }
            throw new AgentToolModel.ElicitationNeeded(questions);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> answers = (Map<String, Object>) args.get("answers");
        List<String> lines = new ArrayList<>();
        if (args.get("questions") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> q)) continue;
                String header = str(q.get("header"));
                String answer = answers.get(header) == null ? "" : String.valueOf(answers.get(header));
                boolean blank = answer.trim().isEmpty();
                lines.add("- " + header + ": " + (blank ? "(no answer - the user skipped)" : answer));
            }
        }
        return "The user answered your questions:\n" + String.join("\n", lines)
                + "\n\nUse these answers as the operator's decision.";
    }

    // ── Suite-connected handlers: the living organism - every tab talks ────────

    /** A suite tool module by name, or null (the agent reads/drives through these). */
    private ToolModule suiteTool(String name) {
        barfsuite.core.SuiteContext suite = hosts.suite();
        if (suite == null) return null;
        for (ToolModule t : suite.tools()) if (name.equals(t.name())) return t;
        return null;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…[" + s.length() + " chars]";
    }

    private Object hListSuiteTabs(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        barfsuite.core.SuiteContext suite = hosts.suite();
        if (suite == null) return "Suite unavailable.";
        List<String> lines = new ArrayList<>();
        if (suiteTool("repeater") instanceof RepeaterTool rt) {
            List<RepeaterTool.AgentTab> tabs = rt.agentTabs();
            lines.add("repeater: " + tabs.size() + " tab(s)");
            for (RepeaterTool.AgentTab t : tabs)
                lines.add("  [" + t.index() + "] '" + t.title() + "' " + t.method() + " " + t.path() + " → " + t.target());
        }
        if (suiteTool("intruder") instanceof IntruderTool it) {
            List<IntruderTool.AgentAttack> as = it.agentAttacks();
            lines.add("intruder: " + as.size() + " attack(s)");
            for (IntruderTool.AgentAttack a : as)
                lines.add("  [" + a.index() + "] '" + a.title() + "' " + a.attackType().toLowerCase(Locale.ROOT).replace('_', ' ')
                        + ", " + a.positionCount() + " position(s), target " + a.target());
            int windows = 0, rows = 0;
            for (ResultsWindow w : ResultsWindow.live()) { windows++; rows += w.rows().size(); }
            lines.add("intruder results: " + windows + " window(s) open, " + rows + " result(s)");
        }
        lines.add("issues: " + suite.issues().size() + " | tasks: " + suite.tasks().size()
                + " | organizer: " + suite.organizer().all().size()
                + " | ws frames: " + suite.wsStore().size()
                + " | captured flows: " + suite.store().all().size());
        lines.add("sinks 'send to': " + String.join(", ", suite.sinkNames()));
        return String.join("\n", lines);
    }

    private Object hGetRepeaterTab(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (!(suiteTool("repeater") instanceof RepeaterTool rt)) return "Repeater tab not found.";
        Number n = optNum(args, "index");
        int index = n == null ? -1 : n.intValue();
        List<RepeaterTool.AgentTab> tabs = rt.agentTabs();
        if (index < 0 || index >= tabs.size())
            return "Invalid index (there are " + tabs.size() + " tab(s) - use list_suite_tabs).";
        RepeaterTool.AgentTabRead r = rt.agentReadTab(index);
        StringBuilder sb = new StringBuilder();
        sb.append("tab '").append(r.title()).append("' - ").append(r.target()).append("\n");
        sb.append("═══ REQUEST (edit and re-send with repeater_send) ═══\n").append(r.request()).append("\n");
        sb.append("═══ RESPONSE ═══\n");
        sb.append(str(r.responseStatus())).append("\n");
        sb.append("type: ").append(str(r.responseMime())).append(" | size: ").append(r.responseLength());
        if (r.responseBase64()) sb.append(" (binary - preview omitted)");
        if (!r.responseBase64() && !str(r.responsePreview()).isEmpty())
            sb.append("\n--- body (preview) ---\n").append(r.responsePreview());
        return sb.toString();
    }

    private Object hRepeaterSend(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (!(suiteTool("repeater") instanceof RepeaterTool rt)) return "Repeater tab not found.";
        Number n = optNum(args, "index");
        if (n == null) return "Provide the tab index (use list_suite_tabs).";
        int index = n.intValue();
        if (index < 0 || index >= rt.agentTabs().size())
            return "Invalid index (there are " + rt.agentTabs().size() + " tab(s)).";
        String rawReq = optStr(args, "request");
        Number timeout = optNum(args, "timeoutSeconds");
        int timeoutS = timeout == null ? 30 : Math.max(1, Math.min(300, timeout.intValue()));
        byte[] raw = rawReq == null || rawReq.isBlank() ? null
                : rawReq.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        RepeaterTool.TabSendOut out = rt.agentSendTab(index, raw, timeoutS);
        if (out == null) return "The tab could not be sent.";
        StringBuilder sb = new StringBuilder();
        if (str(out.error()).isEmpty()) {
            sb.append("status: ").append(str(out.statusLine()).isEmpty() ? "-" : out.statusLine()).append("\n");
            sb.append("size: ").append(out.length()).append(out.base64() ? " (binary)" : "").append("\n");
            if (out.entryNumber() > 0)
                sb.append("recorded in history as log-").append(out.entryNumber())
                        .append(" - the response is in the Repeater tab.\n");
            if (!out.base64() && !str(out.preview()).isEmpty())
                sb.append("--- body (preview) ---\n").append(out.preview());
        } else {
            sb.append("ERROR: ").append(out.error()).append("\n");
            if (out.entryNumber() > 0)
                sb.append("but the send was recorded as log-").append(out.entryNumber())
                        .append(" - the response may still arrive in the tab.\n");
        }
        return sb.toString();
    }

    private Object hSendToTab(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String id = getStr(args, "flowId");
        String sink = getStr(args, "sink");
        barfsuite.core.SuiteContext suite = hosts.suite();
        if (suite == null) return "Suite unavailable.";
        if (!suite.sinkNames().contains(sink))
            return "Sink '" + sink + "' does not exist. Valid sinks: " + String.join(", ", suite.sinkNames());
        LogEntry e = resolveFlow(suite, id);
        if (e == null) return "Flow '" + id + "' not found. Use get_flows first.";
        if (e.request() == null) return "Flow '" + id + "' has no request.";
        suite.sendTo(sink, e.service(), e.request(), e.response(), "agent");
        return "Flow " + id + " (" + e.request().method() + " " + e.request().path() + ") sent to " + sink + ".";
    }

    /** flowId → LogEntry ("log-N" or the bare number). */
    private static LogEntry resolveFlow(barfsuite.core.SuiteContext suite, String id) {
        String n = id.startsWith("log-") ? id.substring(4) : id;
        try {
            int num = Integer.parseInt(n.trim());
            for (LogEntry e : suite.store().all()) if (e.number() == num) return e;
        } catch (NumberFormatException ignored) { }
        return null;
    }

    private Object hGetIntruderAttack(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (!(suiteTool("intruder") instanceof IntruderTool it)) return "Intruder tab not found.";
        List<IntruderTool.AgentAttack> as = it.agentAttacks();
        Number n = optNum(args, "index");
        int index = n == null ? 0 : n.intValue();
        if (index < 0 || index >= as.size())
            return "Invalid index (there are " + as.size() + " attack(s) - use list_suite_tabs).";
        IntruderTool.AgentAttack a = as.get(index);
        StringBuilder sb = new StringBuilder();
        sb.append("attack [").append(a.index()).append("] '").append(a.title()).append("' - ").append(a.attackType())
                .append(", ").append(a.positionCount()).append(" position(s), target: ").append(str(a.target())).append("\n");
        sb.append("payload sets (counts): ").append(a.payloadCounts()).append("\n");
        if (!a.config().isEmpty()) sb.append("config: ").append(String.join("; ", a.config())).append("\n");
        sb.append("═══ MARKED REQUEST (§ position §) ═══\n").append(a.markedRequest());
        return sb.toString();
    }

    private Object hIntruderConfigure(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (!(suiteTool("intruder") instanceof IntruderTool it)) return "Intruder tab not found.";
        Number n = optNum(args, "index");
        int index = n == null ? -1 : n.intValue();
        String marked = optStr(args, "markedRequest");
        String type = optStr(args, "attackType");
        List<List<String>> payloads = null;
        if (args.get("payloads") instanceof List<?> l) {
            payloads = new ArrayList<>();
            for (Object o : l) {
                List<String> items = new ArrayList<>();
                if (o instanceof List<?> inner) for (Object s : inner) items.add(String.valueOf(s));
                payloads.add(items);
            }
        }
        IntruderTool.AgentOp op = it.agentConfigureAttack(index, marked, type, payloads);
        return (op.ok() ? "OK - " : "ERROR - ") + op.message();
    }

    private Object hIntruderStart(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (!(suiteTool("intruder") instanceof IntruderTool it)) return "Intruder tab not found.";
        Number n = optNum(args, "index");
        if (n == null) return "Provide the attack index (use list_suite_tabs).";
        IntruderTool.AgentOp op = it.agentStartAttack(n.intValue());
        return (op.ok() ? "OK - " : "ERROR - ") + op.message();
    }

    private Object hListIntruderResults(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        Number limitN = optNum(args, "limit");
        int limit = limitN == null ? 50 : Math.max(1, Math.min(200, limitN.intValue()));
        List<ResultsWindow> windows = ResultsWindow.live();
        if (windows.isEmpty()) return "No Intruder result windows open.";
        List<String> out = new ArrayList<>();
        for (ResultsWindow w : windows) {
            List<ResultsWindow.Result> rows = w.rows();
            out.add("═══ " + w.getTitle() + " - " + rows.size() + " result(s) ═══");
            int from = Math.max(0, rows.size() - limit);
            for (int i = from; i < rows.size(); i++) {
                ResultsWindow.Result r = rows.get(i);
                out.add("#" + r.number() + " payload=" + clip(r.payload(), 80)
                        + " status=" + (r.status() > 0 ? r.status() : "-")
                        + " len=" + r.length() + " ms=" + r.millis()
                        + (str(r.error()).isEmpty() ? "" : " error=" + clip(r.error(), 80)));
            }
        }
        return String.join("\n", out);
    }

    private Object hListIssues(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        Number limitN = optNum(args, "limit");
        int limit = limitN == null ? 50 : Math.max(1, Math.min(100, limitN.intValue()));
        List<Issue> issues = hosts.suite().issues();
        if (issues.isEmpty()) return "No issues registered.";
        List<String> out = new ArrayList<>();
        int shown = 0;
        for (int i = issues.size() - 1; i >= 0 && shown < limit; i--) {
            Issue iss = issues.get(i);
            out.add("- [" + iss.severity() + "] " + iss.title()
                    + " - " + (iss.service() != null ? iss.service().url() : "")
                    + (iss.param() == null || iss.param().isEmpty() ? "" : " (param: " + iss.param() + ")"));
            if (iss.detail() != null && !iss.detail().isBlank())
                out.add("  " + clip(iss.detail().replaceAll("\\s+", " "), 300));
            shown++;
        }
        return issues.size() + " issue(s)"
                + (shown < issues.size() ? " (showing the " + shown + " most recent)" : "") + ":\n"
                + String.join("\n", out);
    }

    private Object hGetSitemap(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        if (!(suiteTool("target") instanceof TargetTool tt)) return "Site map not found.";
        String prefix = optStr(args, "prefix");
        Number limitN = optNum(args, "limit");
        int limit = limitN == null ? 100 : Math.max(1, Math.min(200, limitN.intValue()));
        List<LogEntry> all = tt.siteMap().allEntries();
        if (all.isEmpty()) return "Site map is empty.";
        List<String> out = new ArrayList<>();
        for (LogEntry e : all) {
            String url = (e.service() != null ? e.service().url() : "")
                    + (e.request() != null ? e.request().path() : "");
            if (prefix != null && !prefix.isBlank()
                    && !url.toLowerCase(Locale.ROOT).contains(prefix.toLowerCase(Locale.ROOT))) continue;
            out.add("log-" + e.number() + " " + (e.request() != null ? e.request().method() : "?") + " " + url
                    + " " + (e.response() != null ? e.response().startLine() : "-")
                    + (e.response() != null && !str(e.response().mimeType()).isEmpty() ? " " + e.response().mimeType() : ""));
            if (out.size() >= limit) break;
        }
        return out.isEmpty() ? "Nothing in the site map matches the filter '" + prefix + "'." : String.join("\n", out);
    }

    private Object hListTasks(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        List<ScanTask> tasks = hosts.suite().tasks();
        if (tasks.isEmpty()) return "No scan tasks.";
        List<String> out = new ArrayList<>();
        for (int i = tasks.size() - 1; i >= 0; i--) {
            ScanTask t = tasks.get(i);
            ScanTask.Snapshot s = t.snapshot();
            out.add("#" + s.number() + " [" + t.type() + " / " + t.state() + "] " + clip(t.title(), 80)
                    + " - " + s.itemsDone() + "/" + s.itemsTotal() + " items"
                    + (s.auditItemsTotal() > 0 ? ", audit " + s.discoveredLocations() + "/" + s.auditItemsTotal() : "")
                    + " | sev: H" + s.high() + " M" + s.medium() + " L" + s.low() + " I" + s.info());
        }
        return String.join("\n", out);
    }

    private Object hListWsFrames(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        Number limitN = optNum(args, "limit");
        int limit = limitN == null ? 30 : Math.max(1, Math.min(100, limitN.intValue()));
        List<WebSocketMessage> frames = hosts.suite().wsStore().recent(limit);
        if (frames.isEmpty()) return "No WebSocket frames captured.";
        List<String> out = new ArrayList<>();
        for (int i = frames.size() - 1; i >= 0; i--) {
            WebSocketMessage m = frames.get(i);
            out.add("#" + m.connectionId + " "
                    + (m.direction == WebSocketMessage.Direction.C2S ? "→" : "←") + " "
                    + m.host + " [" + m.op + "] " + clip(m.preview(), 160));
        }
        return String.join("\n", out);
    }

    private Object hListOrganizer(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        List<OrganizerItem> items = hosts.suite().organizer().all();
        if (items.isEmpty()) return "The Organizer is empty.";
        List<String> out = new ArrayList<>();
        for (int i = items.size() - 1; i >= 0; i--) {
            OrganizerItem it = items.get(i);
            out.add("- '" + it.caption + "' [" + it.status + "] collection: " + it.collection
                    + (it.service != null ? " - " + it.service.url() : "")
                    + (it.notes == null || it.notes.isBlank() ? ""
                            : " | notes: " + clip(it.notes.replaceAll("\\s+", " "), 160)));
        }
        return String.join("\n", out);
    }

    private Object hCollaboratorInteractions(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        barfsuite.oast.Collaborator collab = hosts.suite().collaborator();
        StringBuilder sb = new StringBuilder();
        sb.append("status: ").append(collab.isRunning() ? "running" : "stopped")
                .append(" | payload OOB: ").append(str(collab.payloadUrl()).isEmpty() ? "-" : collab.payloadUrl()).append("\n");
        List<Interaction> its = collab.interactions();
        if (its.isEmpty()) {
            sb.append("No interactions yet. For blind flaws, send a payload whose host is the OOB payload above ")
                    .append("(e.g. http://<payload>/x?url=http://<payload>) and check the interactions here.");
        } else {
            sb.append(its.size()).append(" interaction(s), most recent first:\n");
            int from = Math.max(0, its.size() - 30);
            for (int i = its.size() - 1; i >= from; i--) {
                Interaction it = its.get(i);
                sb.append("- ").append(it.protocol()).append(" from ").append(it.remoteAddress())
                        .append(" at ").append(it.timestamp())
                        .append(it.isDns() && it.queryType() != null ? " (" + it.queryType() + ")" : "").append("\n");
            }
        }
        return sb.toString();
    }

    private Object hGetScope(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        Scope scope = hosts.suite().scope();
        StringBuilder sb = new StringBuilder();
        sb.append("INCLUDE:\n");
        if (scope.include().isEmpty()) sb.append("  (empty - nothing is in scope)\n");
        for (Scope.Rule r : scope.include()) if (r.enabled) sb.append("  + ").append(r.describe()).append("\n");
        sb.append("EXCLUDE:\n");
        if (scope.exclude().isEmpty()) sb.append("  (empty)\n");
        for (Scope.Rule r : scope.exclude()) if (r.enabled) sb.append("  - ").append(r.describe()).append("\n");
        return sb.toString();
    }

    private Object hScopeAdd(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String url = getStr(args, "url");
        boolean exclude = Boolean.TRUE.equals(args.get("exclude"));
        URI u;
        try { u = new URI(url.trim()); } catch (Exception e) { return "Invalid URL: " + url; }
        String host = u.getHost();
        if (host == null || host.isBlank()) return "Invalid URL (no host): " + url;
        int port = u.getPort();
        boolean secure = "https".equalsIgnoreCase(u.getScheme());
        HttpService svc = new HttpService(host, port == -1 ? (secure ? 443 : 80) : port, secure);
        String path = u.getRawPath() == null ? "" : u.getRawPath();
        Scope scope = hosts.suite().scope();
        if (exclude) scope.excludeUrl(svc, path, path.isEmpty() || "/".equals(path));
        else scope.includeUrl(svc, path, path.isEmpty() || "/".equals(path));
        hosts.suite().saveDropScope();
        hosts.suite().touch();
        return (exclude ? "Removed from scope: " : "Added to scope: ") + svc.url() + path + "\n"
                + hGetScope(args, ctx);
    }

    private Object hDecoderTransform(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String kind = getStr(args, "kind");
        String data = getStr(args, "data");
        String name = optStr(args, "name");
        byte[] in = data.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        if ("guess".equals(kind)) {
            String g = DecoderTool.agentGuess(in);
            return g == null ? "No encoding recognized in the data."
                    : "Guess: decode with kind=decode, name=" + g.trim();
        }
        if (name == null || name.isBlank())
            return "Provide 'name'. Valid lists - decode: " + DecoderTool.agentDecodeItems()
                    + "; encode: " + DecoderTool.agentEncodeItems()
                    + "; hash: " + DecoderTool.agentHashItems();
        try {
            return formatBytes(DecoderTool.agentApply(kind, name, in));
        } catch (Exception e) {
            return "Failed (" + kind + " '" + name + "'): " + e.getMessage();
        }
    }

    /** Text when the bytes are printable, otherwise a base64 digest of the binary. */
    private static String formatBytes(byte[] b) {
        if (b == null) return "(empty)";
        boolean printable = b.length <= 8192;
        for (int i = 0; i < b.length && printable; i++) {
            int v = b[i] & 0xFF;
            if (v < 0x20 && v != '\t' && v != '\r' && v != '\n') printable = false;
        }
        if (printable) return new String(b, java.nio.charset.StandardCharsets.ISO_8859_1);
        String b64 = Base64.getEncoder().encodeToString(b);
        return "(binary, " + b.length + " bytes) base64: "
                + (b64.length() > 6000 ? b64.substring(0, 6000) + "…" : b64);
    }

    /** launch_scan: optional auditOn (alias of audit), speed/accuracy tuning; all optional for compatibility. */
    private Object hLaunchScan(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String url = getStr(args, "url");
        boolean audit = args.get("auditOn") instanceof Boolean b ? b
                : !Boolean.FALSE.equals(args.get("audit"));
        String speed = canonicalTuning(args, "speed");
        String accuracy = canonicalTuning(args, "accuracy");
        // normalize BEFORE guardScope (same contract as hNavigate).
        String target = AgentBrowserController.normalizeUrl(url);
        if (target == null) {
            return "URL scheme not allowed (use http, https, ws or wss). DO NOT retry this action.";
        }
        String blocked = guardScope(target);
        if (blocked != null) return blocked;
        barfsuite.core.SuiteContext suite = hosts.suite();
        if (!suite.canScan()) return "The scan launcher is not available in this session.";
        Map<String, Object> r = hosts.launchScan(target, audit, speed, accuracy);
        if (!Boolean.TRUE.equals(r.get("started"))) {
            return "The scan could not start: " + str(r.get("error"));
        }
        StringBuilder sb = new StringBuilder(audit ? "Audit (crawl + active scan) started" : "Crawl started")
                .append(" on ").append(target).append(" - track with list_tasks.");
        if (Boolean.TRUE.equals(r.get("tuned"))) {
            sb.append("\nRequested tuning - speed: ").append(speed == null ? "-" : speed)
                    .append(", accuracy: ").append(accuracy == null ? "-" : accuracy)
                    .append(". ").append(str(r.get("note")));
        }
        return sb.toString();
    }

    /** LOW/MEDIUM/HIGH, case-insensitive; null when absent or blank (the schema enum rejects the rest). */
    static String canonicalTuning(Map<String, Object> args, String key) {
        String v = optStr(args, key);
        if (v == null || v.isBlank()) return null;
        return switch (v.trim().toUpperCase(Locale.ROOT)) {
            case "LOW" -> "LOW";
            case "MEDIUM" -> "MEDIUM";
            case "HIGH" -> "HIGH";
            default -> null;
        };
    }

    // ── Analysis + session handlers ─────────────────────────────────────────────

    /** Flow ids look like "log-12" or a bare number; anything else is raw text to compare. */
    private static boolean looksLikeFlowId(String v) {
        return v != null && v.matches("(?i)^(log-)?\\d{1,9}$");
    }

    /** The text a compare side stands for: the flow's response body, else its request body. */
    private static String compareTextOf(LogEntry e) {
        HttpMessage resp = e.response();
        if (resp != null && resp.body().length > 0) return resp.bodyText();
        HttpMessage req = e.request();
        return req == null ? "" : req.bodyText();
    }

    /**
     * One compare side: flow id → the flow's text, else the raw text itself.
     * An id that names no flow is an error (a bare number is ambiguous, so it
     * is reported instead of silently compared as text).
     */
    private String compareSide(barfsuite.core.SuiteContext suite, String value, String arg,
                               StringBuilder problem) {
        String v = value.trim();
        if (!looksLikeFlowId(v)) return value;
        LogEntry e = resolveFlow(suite, v);
        if (e == null) {
            problem.append("Argument '").append(arg).append("': flow '").append(v)
                    .append("' not found - pass raw text to compare literal text.\n");
            return null;
        }
        return compareTextOf(e);
    }

    private Object hCompareFlows(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        barfsuite.core.SuiteContext suite = hosts.suite();
        if (suite == null) return "Suite unavailable.";
        StringBuilder problem = new StringBuilder();
        String ta = compareSide(suite, getStr(args, "a"), "a", problem);
        String tb = compareSide(suite, getStr(args, "b"), "b", problem);
        if (problem.length() > 0) return problem.toString().trim();
        boolean words = !Boolean.FALSE.equals(args.get("words"));
        Map<String, Object> d = hosts.compareTexts(ta, tb, words);
        int diffs = d.get("differences") instanceof Number n ? n.intValue() : 0;
        StringBuilder sb = new StringBuilder(words ? "WORD-LEVEL DIFF" : "BYTE-LEVEL DIFF")
                .append(": ").append(diffs).append(" difference(s)");
        if (diffs == 0) sb.append(" - the two sides are identical.");
        int shown = 0;
        if (d.get("blocks") instanceof List<?> blocks) {
            for (Object o : blocks) {
                if (!(o instanceof Map<?, ?> bl)) continue;
                String kind = str(bl.get("kind"));
                String line = switch (kind) {
                    case "MODIFIED" -> "'" + bl.get("left") + "' → '" + bl.get("right") + "'";
                    case "DELETED" -> "− '" + bl.get("left") + "'";
                    default -> "+ '" + bl.get("right") + "'";
                };
                if (sb.length() + line.length() > 7600) {
                    sb.append("\n… output cap reached - ").append(diffs)
                            .append(" difference(s) in total");
                    return sb.toString();
                }
                sb.append('\n').append(++shown).append(". ").append(kind).append(": ").append(line);
            }
        }
        if (Boolean.TRUE.equals(d.get("blocksTruncated")) && diffs > shown)
            sb.append("\n… ").append(diffs - shown).append(" more difference(s) omitted");
        return sb.toString();
    }

    private Object hSequencerAnalyze(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        List<String> tokens = new ArrayList<>();
        if (args.get("tokens") instanceof List<?> l) {
            for (Object o : l) tokens.add(String.valueOf(o));
        }
        String token = optStr(args, "token");
        if (token != null && !token.isBlank()) tokens.add(token);
        if (tokens.isEmpty()) {
            return "Provide the sample to analyze: token (one token string) or tokens (a list, one per "
                    + "entry - about 100+ tokens make the verdict reliable).";
        }
        Map<String, Object> r = hosts.analyzeTokens(tokens);
        StringBuilder sb = new StringBuilder("TOKEN ANALYSIS - ").append(r.get("tokens")).append(" token(s), ")
                .append(r.get("shortest")).append("-").append(r.get("longest")).append(" chars, ")
                .append(r.get("bits")).append(" bits\n")
                .append("Effective entropy: ").append(r.get("effectiveEntropyBits")).append(" bits - grade: ")
                .append(r.get("grade")).append(" - reliability: ").append(r.get("reliability"))
                .append(" (sample of ").append(r.get("tokens")).append(")\n");
        if (r.get("tests") instanceof List<?> tests) {
            for (Object o : tests) {
                if (!(o instanceof Map<?, ?> t)) continue;
                sb.append(t.get("test")).append(": ").append(t.get("verdict"));
                String detail = str(t.get("detail"));
                if (!detail.isEmpty()) sb.append(" (").append(detail).append(")");
                sb.append('\n');
            }
        }
        sb.append("OVERALL: ").append(r.get("verdict"));
        return clip(sb.toString(), 8000);
    }

    private Object hWsSendFrame(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        Number n = optNum(args, "id");
        if (n == null) return "Provide the connection id (the '#<id>' shown by list_ws_frames).";
        Map<String, Object> r = hosts.wsSendFrame(n.intValue(), getStr(args, "text"));
        if (!Boolean.TRUE.equals(r.get("ok"))) {
            StringBuilder sb = new StringBuilder("ERROR: ").append(str(r.get("error"))).append('\n');
            if (r.get("connections") instanceof List<?> cs && !cs.isEmpty()) {
                sb.append("Live connections: ");
                boolean first = true;
                for (Object o : cs) {
                    if (!(o instanceof Map<?, ?> c)) continue;
                    if (!first) sb.append(", ");
                    sb.append("#").append(c.get("id")).append(' ').append(c.get("host"));
                    first = false;
                }
            } else {
                sb.append("No live WebSocket connections - they appear once the proxy relays a ws:// or wss:// request.");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder("Frame sent on connection #").append(r.get("id"))
                .append(" (").append(str(r.get("host"))).append(") - ").append(r.get("sentLength"))
                .append(" bytes, connection live: ")
                .append(Boolean.TRUE.equals(r.get("live")) ? "yes" : "no").append('\n');
        String echo = str(r.get("echo"));
        if (!echo.isEmpty()) sb.append("Server replied within ~3s: ").append(clip(echo, 300));
        else sb.append(str(r.get("note")));
        return sb.toString();
    }

    private Object hGetCookies(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String host = optStr(args, "host");
        List<Map<String, Object>> cookies = hosts.cookies(host);
        String filter = host == null || host.isBlank() ? "" : " matching '" + host + "'";
        if (cookies.isEmpty()) return "No cookies in the session jar" + filter + ".";
        StringBuilder sb = new StringBuilder(cookies.size() + " cookie(s) in the session jar" + filter + ":\n");
        int shown = 0;
        for (Map<String, Object> c : cookies) {
            String line = c.get("name") + "=" + c.get("value") + " | domain=" + c.get("domain")
                    + " | path=" + c.get("path")
                    + (Boolean.TRUE.equals(c.get("secure")) ? " | secure" : "")
                    + " | expires=" + c.get("expires");
            // Values stay as stored; only the total output is capped (~4 KB).
            if (sb.length() + line.length() > 3900) {
                sb.append("… [truncated - ").append(cookies.size() - shown).append(" more not shown]");
                break;
            }
            sb.append(line).append('\n');
            shown++;
        }
        return sb.toString();
    }

    private Object hSessionRunMacro(Map<String, Object> args, AgentToolModel.HostContext ctx) {
        String name = getStr(args, "name");
        Map<String, Object> r = hosts.runSessionMacro(name);
        if (r == null || !Boolean.TRUE.equals(r.get("ok"))) {
            String names = r != null && r.get("names") instanceof List<?> l && !l.isEmpty()
                    ? l.stream().map(String::valueOf).collect(Collectors.joining(", ")) : "none";
            return "Macro '" + name + "' not found. Registered macros: " + names
                    + " (recorded on the Session handling tab).";
        }
        StringBuilder sb = new StringBuilder("MACRO '").append(r.get("name")).append("' - ")
                .append(r.get("stepsTotal")).append(" step(s): ").append(r.get("stepsOk")).append(" ok, ")
                .append(r.get("stepsFailed")).append(" failed")
                .append(Boolean.TRUE.equals(r.get("timedOut"))
                        ? " - TIMED OUT, the macro keeps running in the background" : "")
                .append('\n');
        if (r.get("steps") instanceof List<?> steps) {
            int i = 0;
            for (Object o : steps) {
                if (!(o instanceof Map<?, ?> s)) continue;
                sb.append(++i).append(". ").append(s.get("method")).append(' ').append(s.get("url"))
                        .append(" → ").append(s.get("status")).append('\n');
            }
        }
        if (r.get("extractions") instanceof Map<?, ?> ex && !ex.isEmpty()) {
            sb.append("Extractions:\n");
            for (Map.Entry<?, ?> e : ex.entrySet()) {
                sb.append("  ").append(e.getKey()).append(" = ")
                        .append(clip(String.valueOf(e.getValue()), 200)).append('\n');
            }
        } else {
            sb.append("Extractions: (none)");
        }
        String note = str(r.get("note"));
        if (!note.isEmpty()) sb.append('\n').append(note);
        return clip(sb.toString(), 4000);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** summarizeFlow: `id=${f.id} | ${f.method} ${f.status ?? '…'} ${f.url} [${f.state}]${[FLAG X]}` */
    private static String summarizeFlow(Map<String, Object> f) {
        String flagSeverity = str(f.get("flagSeverity"));
        String flag = flagSeverity.isEmpty() ? "" : " [FLAG " + flagSeverity.toUpperCase(Locale.ROOT) + "]";
        return "id=" + f.get("id") + " | " + f.get("method") + " "
                + (f.get("status") == null ? "…" : f.get("status")) + " " + f.get("url")
                + " [" + str(f.get("state")) + "]" + flag;
    }

    /** The OUT OF SCOPE error text. */
    private String guardScope(String url) {
        if (inScope(url, scopeHosts)) return null;
        return "OUT OF SCOPE: '" + url + "' is not among the allowed hosts ("
                + String.join(", ", scopeHosts) + "). Ask the user to widen the template scope if needed.";
    }

    /** Scope match: suffix match; "host:port" entries require an exact host:port. */
    static boolean inScope(String url, List<String> scopeHosts) {
        if (scopeHosts.isEmpty()) return true;
        String hostname;
        String host;
        try {
            URI u = new URI(url.trim());
            hostname = u.getHost();
            if (hostname == null) return false;
            hostname = hostname.toLowerCase(Locale.ROOT);
            host = u.getPort() == -1 ? hostname : hostname + ":" + u.getPort();
        } catch (Exception e) {
            return false;
        }
        for (String h : scopeHosts) {
            if (h == null || h.isEmpty()) continue;
            if (h.contains(":")) {
                if (host.equals(h.toLowerCase(Locale.ROOT))) return true;
            } else if (hostname.equals(h.toLowerCase(Locale.ROOT)) || hostname.endsWith("." + h.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Structured replay input → raw request text with fetch semantics: origin
     * form, Host from the URL, user Host/content-length dropped (fetch recomputes).
     */
    static String buildReplayRaw(String method, String url, Map<String, Object> headers, String body) {
        URI u;
        try {
            u = new URI(url.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid URL: " + url);
        }
        String host = u.getHost();
        if (host == null) throw new IllegalArgumentException("Invalid URL: " + url);
        int port = u.getPort();
        boolean secure = "https".equalsIgnoreCase(u.getScheme());
        boolean defaultPort = port == -1 || port == (secure ? 443 : 80);
        String hostHeader = defaultPort ? host : host + ":" + port;
        String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        if (u.getRawQuery() != null) path += "?" + u.getRawQuery();

        // The request line is built from user input too: the method must be an
        // HTTP token or a CR/LF could smuggle a whole extra request.
        String m = method == null || method.trim().isEmpty() ? "GET" : method.trim().toUpperCase(Locale.ROOT);
        if (!m.matches("[A-Z0-9!#$%&'*+.^_`|~-]+")) {
            throw new IllegalArgumentException("invalid HTTP method");
        }
        StringBuilder sb = new StringBuilder();
        sb.append(m).append(' ').append(path).append(" HTTP/1.1\r\n");
        sb.append("Host: ").append(hostHeader).append("\r\n");
        if (headers != null) {
            for (Map.Entry<String, Object> e : headers.entrySet()) {
                if (e.getKey() == null) continue;
                String k = e.getKey().trim();
                String kl = k.toLowerCase(Locale.ROOT);
                // fetch is a forbidden/ignored header for Host and recomputes content-length.
                if (kl.equals("host") || kl.equals("content-length")) continue;
                String v = String.valueOf(e.getValue());
                // a CR/LF in name or value smuggles extra request lines (header
                // injection could steer the replay outside the scope guard)
                if (k.isEmpty()) {
                    throw new IllegalArgumentException("header name is empty");
                }
                if (k.indexOf('\r') >= 0 || k.indexOf('\n') >= 0
                        || v.indexOf('\r') >= 0 || v.indexOf('\n') >= 0) {
                    throw new IllegalArgumentException("header '" + k + "' contains forbidden CR/LF");
                }
                sb.append(k).append(": ").append(v).append("\r\n");
            }
        }
        sb.append("\r\n");
        String effectiveBody = ("GET".equals(m) || "HEAD".equals(m)) ? null : body;
        if (effectiveBody != null && !effectiveBody.isEmpty()) sb.append(effectiveBody);
        return sb.toString();
    }

    private static String headerLinesText(Object headersMap) {
        if (!(headersMap instanceof Map<?, ?> m)) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey()).append(": ").append(e.getValue());
        }
        return sb.toString();
    }

    private static String getStr(Map<String, Object> input, String key) {
        return input != null && input.get(key) instanceof String s ? s : "";
    }

    private static String optStr(Map<String, Object> input, String key) {
        String s = getStr(input, key);
        return s.isEmpty() ? null : s;
    }

    private static Number optNum(Map<String, Object> input, String key) {
        return input != null && input.get(key) instanceof Number n ? n : null;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String shortId(String id) {
        return id.length() > 8 ? id.substring(0, 8) : id;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }
}
