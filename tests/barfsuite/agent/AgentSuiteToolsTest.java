package barfsuite.agent;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.core.SuiteContext;
import barfsuite.decoder.DecoderTool;
import barfsuite.target.SiteMap;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * The suite-connected agent tools: every name registered and allowlisted, the
 * risk gates right, and the pure bridges (decoder, site map, empty-suite
 * handlers, repeater/intruder guards) answering without a UI.
 */
public final class AgentSuiteToolsTest {

    /** The suite-connected tool names, as registered and allowlisted. */
    private static final List<String> SUITE_TOOLS = List.of(
            "list_suite_tabs", "get_repeater_tab", "repeater_send", "send_to_tab",
            "get_intruder_attack", "intruder_configure", "intruder_start", "list_intruder_results",
            "list_issues", "get_sitemap", "list_tasks", "list_ws_frames", "list_organizer",
            "collaborator_interactions", "get_scope", "scope_add", "decoder_transform", "launch_scan");

    public void run() {
        Harness.suite("agent suite tools");

        SuiteContext ctx = new SuiteContext();
        BarfSuiteHosts hosts = new BarfSuiteHosts(ctx);
        Map<String, AgentPipeline.RegisteredTool> registry =
                AgentToolRegistry.build(hosts, null, ctx, List.of(), true);
        AgentToolModel.HostContext hctx = new AgentToolModel.HostContext("test", hosts, null, null);

        Harness.test("the suite-connected tools are registered and allowlisted", () -> {
            for (String name : SUITE_TOOLS) {
                Expect.isTrue(registry.containsKey(name), name + " missing from the registry");
                Expect.isTrue(AgentSessionHost.AGENT_TOOLS.contains(name), name + " missing from AGENT_TOOLS");
            }
        });

        Harness.test("risky suite tools ask for approval; reads do not", () -> {
            Expect.isTrue(registry.get("repeater_send").spec().needsApproval(), "repeater_send asks");
            Expect.isTrue(registry.get("intruder_start").spec().needsApproval(), "intruder_start asks");
            Expect.isTrue(registry.get("launch_scan").spec().needsApproval(), "launch_scan asks");
            Expect.isTrue(registry.get("scope_add").spec().needsApproval(), "scope_add asks");
            Expect.isTrue(registry.get("repeater_send").spec().riskLevel() == AgentToolModel.RiskLevel.HIGH,
                    "repeater_send is high risk");
            Expect.isTrue(!registry.get("list_suite_tabs").spec().needsApproval(), "listing is free");
            Expect.isTrue(!registry.get("get_repeater_tab").spec().needsApproval(), "reading a tab is free");
        });

        Harness.test("hosts.suite() hands back the live context", () -> {
            Expect.isTrue(hosts.suite() == ctx, "the same context");
        });

        Harness.test("list_suite_tabs answers an empty suite", () -> {
            String out = runTool(registry, "list_suite_tabs", Map.of(), hctx);
            Expect.isTrue(out.contains("issues: 0"), out);
        });

        Harness.test("send_to_tab names the valid sinks when the sink is unknown", () -> {
            String out = runTool(registry, "send_to_tab",
                    Map.<String, Object>of("flowId", "log-1", "sink", "nope"), hctx);
            Expect.isTrue(out.contains("Valid sinks"), out);
        });

        Harness.test("send_to_tab reports an unknown flow", () -> {
            ctx.registerSink("repeater", (svc, req, resp, cap) -> { });
            String out = runTool(registry, "send_to_tab",
                    Map.<String, Object>of("flowId", "log-999", "sink", "repeater"), hctx);
            Expect.isTrue(out.contains("not found"), out);
        });

        Harness.test("decoder transforms are reachable as pure functions", () -> {
            Expect.isTrue(DecoderTool.agentDecodeItems().contains("base64"), "the decode list");
            Expect.isTrue(DecoderTool.agentEncodeItems().contains("url"), "the encode list");
            byte[] round;
            try {
                round = DecoderTool.agentApply("decode", "base64",
                        DecoderTool.agentApply("encode", "base64", "Barf".getBytes(StandardCharsets.UTF_8)));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            Expect.equal(new String(round, StandardCharsets.UTF_8), "Barf", "base64 round trip");
            Expect.equal(DecoderTool.agentHashItems().contains("SHA-256"), true, "the hash list");
            byte[] gz = gzip("some compressible text text text");
            Expect.equal(DecoderTool.agentGuess(gz).trim(), "gzip", "gzip guessed");
        });

        Harness.test("scope_add includes a host and get_scope describes it", () -> {
            String add = runTool(registry, "scope_add",
                    Map.<String, Object>of("url", "https://target.test/panel"), hctx);
            Expect.isTrue(add.startsWith("Added to scope"), add);
            String scope = runTool(registry, "get_scope", Map.of(), hctx);
            Expect.isTrue(scope.contains("target.test"), scope);
        });

        Harness.test("the site map exposes a deduplicated entry snapshot", () -> {
            SiteMap map = new SiteMap();
            HttpService svc = new HttpService("target.test", 80, false);
            map.add(new LogEntry("proxy", svc, msg("GET /a")));
            map.add(new LogEntry("proxy", svc, msg("GET /a")));
            map.add(new LogEntry("proxy", svc, msg("GET /b")));
            Expect.equal(map.allEntries().size(), 2, "same path dedupes, others stay");
        });

        Harness.test("the repeater bridge answers an empty tool instead of crashing", () -> {
            barfsuite.repeater.RepeaterTool rt = new barfsuite.repeater.RepeaterTool();
            Expect.isTrue(rt.agentTabs().isEmpty(), "no tabs before the tool is opened");
            barfsuite.repeater.RepeaterTool.TabSendOut out = rt.agentSendTab(0, null, 5);
            Expect.isTrue(out != null && !out.error().isEmpty(), "an error, not a crash");
        });

        Harness.test("the intruder bridge guards a start without positions", () -> {
            barfsuite.intruder.IntruderTool it = new barfsuite.intruder.IntruderTool(ctx);
            ctx.registerTool(it);   // the handlers find their tool through the suite context
            Expect.isTrue(it.agentAttacks().isEmpty(), "no attacks yet");
            String out = runTool(registry, "intruder_start", Map.<String, Object>of("index", 0), hctx);
            Expect.isTrue(out.contains("ERROR"), out);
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

    private static HttpMessage msg(String requestLine) {
        return new HttpMessage((requestLine + "\r\nHost: target.test\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
    }

    private static byte[] gzip(String text) {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(buf)) {
                gz.write(text.getBytes(StandardCharsets.UTF_8));
            }
            return buf.toByteArray();
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }
}
