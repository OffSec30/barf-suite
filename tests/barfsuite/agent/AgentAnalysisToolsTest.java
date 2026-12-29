package barfsuite.agent;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.core.SuiteContext;
import barfsuite.sequencer.TokenAnalysis;
import barfsuite.session.Cookie;
import barfsuite.session.Macro;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The analysis + session agent tools (FA3): registration, risk gates, schema
 * validation, and the handlers answering over a bare SuiteContext - diff,
 * token randomness, WebSocket guards, cookie jar, session macros and the
 * refined launch_scan.
 */
public final class AgentAnalysisToolsTest {

    /** The tools this milestone adds or refines, as registered in the built-in registry. */
    private static final List<String> NEW_TOOLS = List.of(
            "compare_flows", "sequencer_analyze", "ws_send_frame", "get_cookies",
            "session_run_macro", "launch_scan");

    public void run() {
        Harness.suite("agent analysis + session tools");

        SuiteContext ctx = new SuiteContext();
        BarfSuiteHosts hosts = new BarfSuiteHosts(ctx);
        Map<String, AgentPipeline.RegisteredTool> registry =
                AgentToolRegistry.build(hosts, null, ctx, List.of(), true);
        AgentToolModel.HostContext hctx = new AgentToolModel.HostContext("test", hosts, null, null);

        Harness.test("the analysis and session tools are registered", () -> {
            for (String name : NEW_TOOLS) {
                Expect.isTrue(registry.containsKey(name), name + " missing from the registry");
            }
        });

        Harness.test("risk gates: writes ask for approval, reads are free", () -> {
            AgentToolModel.ToolSpec ws = registry.get("ws_send_frame").spec();
            Expect.isTrue(ws.needsApproval(), "ws_send_frame asks");
            Expect.equal(ws.riskLevel(), AgentToolModel.RiskLevel.MEDIUM, "ws_send_frame is medium");
            AgentToolModel.ToolSpec macro = registry.get("session_run_macro").spec();
            Expect.isTrue(macro.needsApproval(), "session_run_macro asks");
            Expect.equal(macro.riskLevel(), AgentToolModel.RiskLevel.HIGH, "session_run_macro is high");
            for (String name : List.of("compare_flows", "sequencer_analyze", "get_cookies")) {
                AgentToolModel.ToolSpec s = registry.get(name).spec();
                Expect.isTrue(s.readOnly(), name + " is read-only");
                Expect.isTrue(!s.needsApproval(), name + " runs free");
                Expect.equal(s.riskLevel(), AgentToolModel.RiskLevel.LOW, name + " is low risk");
            }
            Expect.isTrue(registry.get("launch_scan").spec().needsApproval(), "launch_scan still asks");
            Expect.equal(registry.get("launch_scan").spec().riskLevel(), AgentToolModel.RiskLevel.HIGH,
                    "launch_scan is still high risk");
        });

        Harness.test("schemas enforce required keys, strict keys, integers and enums", () -> {
            String compare = registry.get("compare_flows").spec().inputSchemaJson();
            Expect.isTrue(AgentToolRegistry.validateArgs(Map.of("b", "x"), compare)
                    .stream().anyMatch(i -> i.contains("Required")), "compare_flows needs a");
            Expect.isTrue(AgentToolRegistry.validateArgs(Map.of("a", "x", "b", "y", "extra", "1"), compare)
                    .stream().anyMatch(i -> i.contains("Unrecognized")), "compare_flows is strict");
            String ws = registry.get("ws_send_frame").spec().inputSchemaJson();
            Expect.isTrue(AgentToolRegistry.validateArgs(Map.of("id", 1.5, "text", "hi"), ws)
                    .stream().anyMatch(i -> i.contains("Expected integer")), "ws id must be an integer");
            String scan = registry.get("launch_scan").spec().inputSchemaJson();
            Expect.isTrue(scan.contains("auditOn") && scan.contains("speed") && scan.contains("accuracy"),
                    "launch_scan declares the refined args");
            Expect.isTrue(AgentToolRegistry.validateArgs(Map.of("url", "http://t.test/", "speed", "FAST"), scan)
                    .stream().anyMatch(i -> i.contains("Invalid enum value")), "speed is an enum");
            Expect.isTrue(AgentToolRegistry.validateArgs(Map.<String, Object>of(
                    "url", "http://t.test/", "auditOn", true, "speed", "HIGH", "accuracy", "LOW"), scan).isEmpty(),
                    "the refined launch_scan args validate");
        });

        Harness.test("canonicalTuning normalizes the tuning and defaults to null", () -> {
            Expect.equal(BuiltinTools.canonicalTuning(Map.of("speed", "high"), "speed"), "HIGH", "case-insensitive");
            Expect.equal(BuiltinTools.canonicalTuning(Map.of("speed", "  MEDIUM "), "speed"), "MEDIUM", "trimmed");
            Expect.isTrue(BuiltinTools.canonicalTuning(Map.of("speed", "FAST"), "speed") == null, "unknown → null");
            Expect.isTrue(BuiltinTools.canonicalTuning(Map.of("accuracy", " "), "accuracy") == null, "blank → null");
            Expect.isTrue(BuiltinTools.canonicalTuning(Map.of(), "speed") == null, "absent → null");
        });

        Harness.test("compare_flows diffs raw text at the word level by default", () -> {
            String out = runTool(registry, "compare_flows",
                    Map.of("a", "hello world", "b", "hello there"), hctx);
            Expect.isTrue(out.startsWith("WORD-LEVEL DIFF: 1 difference(s)"), out);
            Expect.isTrue(out.contains("MODIFIED: 'world' → 'there'"), out);
        });

        Harness.test("compare_flows can drop to the byte level", () -> {
            String out = runTool(registry, "compare_flows",
                    Map.<String, Object>of("a", "hello world", "b", "hello there", "words", false), hctx);
            Expect.isTrue(out.startsWith("BYTE-LEVEL DIFF"), out);
            Expect.isTrue(out.contains("difference(s)"), out);
        });

        Harness.test("compare_flows reports identical text with zero differences", () -> {
            String out = runTool(registry, "compare_flows",
                    Map.of("a", "same text", "b", "same text"), hctx);
            Expect.isTrue(out.contains("0 difference(s)"), out);
            Expect.isTrue(out.contains("identical"), out);
        });

        Harness.test("compare_flows resolves flow ids to the response bodies", () -> {
            HttpService svc = new HttpService("target.test", 80, false);
            LogEntry a = new LogEntry("proxy", svc, req("POST /login HTTP/1.1\r\nHost: target.test\r\n\r\nuser=admin"));
            a.setResponse(resp("Welcome admin, you have 3 messages"));
            ctx.store().add(a);
            LogEntry b = new LogEntry("proxy", svc, req("POST /login HTTP/1.1\r\nHost: target.test\r\n\r\nuser=admin"));
            b.setResponse(resp("Welcome admin, you have 5 messages"));
            ctx.store().add(b);
            String out = runTool(registry, "compare_flows",
                    Map.of("a", "log-" + a.number(), "b", "log-" + b.number()), hctx);
            Expect.isTrue(out.contains("1 difference(s)"), out);
            Expect.isTrue(out.contains("MODIFIED: '3' → '5'"), out);
        });

        Harness.test("compare_flows reports a flow id that names no flow", () -> {
            String out = runTool(registry, "compare_flows",
                    Map.of("a", "log-9999999", "b", "x"), hctx);
            Expect.isTrue(out.contains("flow 'log-9999999' not found"), out);
            Expect.isTrue(out.contains("raw text"), out);
        });

        Harness.test("compare_flows caps the block list and says what was omitted", () -> {
            StringBuilder a = new StringBuilder();
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 100; i++) {
                a.append("same w").append(i).append(' ');
                b.append("same x").append(i).append(' ');
            }
            String out = runTool(registry, "compare_flows",
                    Map.of("a", a.toString().trim(), "b", b.toString().trim()), hctx);
            Expect.isTrue(out.contains("more difference(s) omitted"), out);
            Expect.isTrue(out.startsWith("WORD-LEVEL DIFF: "), out);
        });

        Harness.test("TokenAnalysis fails a predictable token sample", () -> {
            List<String> tokens = new ArrayList<>();
            for (int i = 0; i < 2500; i++) tokens.add("aaaaaaaaaa");
            Map<String, Object> r = TokenAnalysis.analyze(tokens);
            Expect.equal(r.get("tokens"), 2500, "token count");
            Expect.equal(r.get("bits"), 20000, "the stream is the full 20000 bits");
            Expect.isTrue(String.valueOf(r.get("verdict")).startsWith("FAIL"), String.valueOf(r.get("verdict")));
            List<?> tests = (List<?>) r.get("tests");
            Expect.equal(tests.size(), 8, "all eight tests ran");
            boolean monobitFail = false, runsFail = false, longRunPass = false;
            for (Object o : tests) {
                Map<?, ?> t = (Map<?, ?>) o;
                if ("FIPS monobit".equals(t.get("test"))) monobitFail = "FAIL".equals(t.get("verdict"));
                if ("FIPS runs".equals(t.get("test"))) runsFail = "FAIL".equals(t.get("verdict"));
                if ("FIPS long run".equals(t.get("test"))) longRunPass = "PASS".equals(t.get("verdict"));
            }
            Expect.isTrue(monobitFail, "monobit fails: every byte carries 3 one-bits");
            Expect.isTrue(runsFail, "runs fail: the pattern repeats every 8 bits");
            Expect.isTrue(longRunPass, "no run of identical bits exceeds 4");
        });

        Harness.test("sequencer_analyze handler reports the FIPS verdicts", () -> {
            List<String> tokens = new ArrayList<>();
            for (int i = 0; i < 2500; i++) tokens.add("aaaaaaaaaa");
            String out = runTool(registry, "sequencer_analyze", Map.of("tokens", tokens), hctx);
            Expect.isTrue(out.contains("TOKEN ANALYSIS - 2500 token(s)"), out);
            Expect.isTrue(out.contains("FIPS monobit: FAIL"), out);
            Expect.isTrue(out.contains("OVERALL: FAIL"), out);
        });

        Harness.test("sequencer_analyze accepts a single token and asks when none is given", () -> {
            String one = runTool(registry, "sequencer_analyze", Map.of("token", "aaaaaaaaaa"), hctx);
            Expect.isTrue(one.contains("TOKEN ANALYSIS - 1 token(s)"), one);
            String none = runTool(registry, "sequencer_analyze", Map.of(), hctx);
            Expect.isTrue(none.contains("Provide the sample"), none);
        });

        Harness.test("ws_send_frame guards the missing id and dead connections", () -> {
            String noId = runTool(registry, "ws_send_frame", Map.of(), hctx);
            Expect.isTrue(noId.contains("connection id"), noId);
            String dead = runTool(registry, "ws_send_frame",
                    Map.<String, Object>of("id", 999999, "text", "ping"), hctx);
            Expect.isTrue(dead.contains("ERROR"), dead);
            Expect.isTrue(dead.contains("no live WebSocket connection #999999"), dead);
            Expect.isTrue(dead.contains("No live WebSocket connections"), dead);
            Expect.isTrue(hosts.wsConnections().isEmpty(), "no live relays in a bare suite");
        });

        Harness.test("get_cookies lists the jar and filters by host", () -> {
            ctx.sessions().jar().set(new Cookie("SID", "s3cret", "target.test", "/", false, 0));
            String out = runTool(registry, "get_cookies", Map.of(), hctx);
            Expect.isTrue(out.contains("SID=s3cret"), out);
            Expect.isTrue(out.contains("domain=target.test"), out);
            Expect.isTrue(out.contains("expires=session"), out);
            String filtered = runTool(registry, "get_cookies", Map.of("host", "target"), hctx);
            Expect.isTrue(filtered.contains("SID=s3cret"), filtered);
            String none = runTool(registry, "get_cookies", Map.of("host", "elsewhere.test"), hctx);
            Expect.isTrue(none.contains("No cookies in the session jar matching 'elsewhere.test'"), none);
        });

        Harness.test("session_run_macro names the registered macros when the name is unknown", () -> {
            String out = runTool(registry, "session_run_macro", Map.of("name", "ghost"), hctx);
            Expect.isTrue(out.contains("Macro 'ghost' not found"), out);
            Expect.isTrue(out.contains("none"), out);
        });

        Harness.test("session_run_macro runs an empty macro without touching the network", () -> {
            ctx.sessions().macros().add(new Macro("refresh"));
            String out = runTool(registry, "session_run_macro", Map.of("name", "refresh"), hctx);
            Expect.isTrue(out.startsWith("MACRO 'refresh' - 0 step(s): 0 ok, 0 failed"), out);
            Expect.isTrue(out.contains("Extractions: (none)"), out);
            String again = runTool(registry, "session_run_macro", Map.of("name", "ghost"), hctx);
            Expect.isTrue(again.contains("refresh"), "the registered macro is now listed");
        });

        Harness.test("launch_scan reports when the launcher is unavailable", () -> {
            String out = runTool(registry, "launch_scan",
                    Map.of("url", "http://target.test/panel"), hctx);
            Expect.isTrue(out.contains("not available in this session"), out);
        });

        Harness.test("launch_scan starts through the suite launcher and records the tuning", () -> {
            AtomicReference<String> launchedUrl = new AtomicReference<>();
            AtomicBoolean launchedAudit = new AtomicBoolean(true);
            ctx.setScanLauncher((url, audit) -> { launchedUrl.set(url); launchedAudit.set(audit); });
            String out = runTool(registry, "launch_scan",
                    Map.<String, Object>of("url", "target.test/panel", "audit", false,
                            "speed", "HIGH", "accuracy", "LOW"), hctx);
            Expect.isTrue(out.startsWith("Crawl started on http://target.test/panel"), out);
            Expect.equal(launchedUrl.get(), "http://target.test/panel", "the launcher got the normalized url");
            Expect.isTrue(!launchedAudit.get(), "audit:false reached the launcher");
            Expect.isTrue(out.contains("Requested tuning - speed: HIGH, accuracy: LOW"), out);
            Expect.isTrue(out.contains("launcher takes only url+audit"), out);
        });
    }

    /** Handlers declare throws Exception; a throw here is a failure with its cause. */
    private static String runTool(Map<String, AgentPipeline.RegisteredTool> registry, String name,
                                  Map<String, Object> args, AgentToolModel.HostContext hctx) {
        try {
            return String.valueOf(registry.get(name).handler().execute(args, hctx));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static HttpMessage req(String raw) {
        return new HttpMessage(raw.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** A 200 OK response carrying body as its body text. */
    private static HttpMessage resp(String body) {
        return new HttpMessage(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\n" + body)
                .getBytes(StandardCharsets.ISO_8859_1));
    }
}
