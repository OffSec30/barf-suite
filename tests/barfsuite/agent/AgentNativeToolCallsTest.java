package barfsuite.agent;

import barfsuite.ai.AiTypes;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FA5 native tool calling at the ENGINE: a reply carrying structured tool_calls
 * executes the tool through the SAME permission/lifecycle pipeline and follows
 * up in the provider's shape (OpenAI assistant tool_calls + role "tool";
 * Anthropic tool_use + tool_result blocks) - while the JSON-in-text protocol
 * stays the ONLY path when the provider returns no native calls, and a
 * provider that rejects the tool definitions survives via the AI layer's one
 * tools-less retry.
 */
public final class AgentNativeToolCallsTest {

    /** A read-only, approval-free tool the pipeline runs without any gate. */
    private static Map<String, AgentPipeline.RegisteredTool> catalog() {
        AgentToolModel.ToolSpec spec = new AgentToolModel.ToolSpec(
                "echo_test", "Echoes the text back as the observation.",
                "{\"type\":\"object\",\"required\":[\"text\"],\"properties\":{\"text\":{\"type\":\"string\"}}}",
                true, false, AgentToolModel.RiskLevel.LOW, AgentToolModel.SideEffectScope.NONE,
                false, null, 5_000, 4_000);
        return Map.of("echo_test", new AgentPipeline.RegisteredTool(spec,
                (args, ctx) -> "echo: " + args.get("text")));
    }

    /** Agent-mode config: allowlist with the fake tool, provider at the stub. */
    private static AgentSessionManager manager(String sid, HttpServer server, AiTypes.ProviderKind kind,
                                               List<String> tools) {
        AiTypes.Provider provider = new AiTypes.Provider("engine-" + sid, "Stub", kind,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "sk-local-stub", "test-model", true);
        AgentSessionConfig cfg = new AgentSessionConfig("Native", null, provider, "test-model", 0.4, 6,
                tools, List.of(), null, List.of(), SessionMode.SEGURO, false);
        return new AgentSessionManager(sid, cfg, new AgentEventStore(), null, null, catalog());
    }

    public void run() {
        Harness.suite("agent native tool calls");

        Harness.test("a native tool_calls reply executes the tool and follows up as role tool", () -> {
            HttpServer server = server();
            List<String> bodies = new CopyOnWriteArrayList<>();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                int hit = hits.incrementAndGet();
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (hit == 1) {
                    body(ex, 200, "text/event-stream",
                            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\","
                                    + "\"type\":\"function\",\"function\":{\"name\":\"echo_test\","
                                    + "\"arguments\":\"{\\\"text\\\":\\\"pin\"}}]}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,"
                                    + "\"function\":{\"arguments\":\"g\\\"}\"}}]}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n"
                                    + "data: [DONE]\n\n");
                } else {
                    body(ex, 200, "text/event-stream",
                            "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"thought\\\":\\\"done\\\","
                                    + "\\\"final\\\":\\\"all done\\\"}\"}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                                    + "data: [DONE]\n\n");
                }
            });
            try {
                AgentSessionManager m = manager("sess-native-openai", server,
                        AiTypes.ProviderKind.OPENAI_COMPATIBLE, List.of("echo_test"));
                m.send("run the echo tool");
                await(() -> {
                    Expect.equal(lastTerminal(m), "success", "the turn succeeds");
                    Expect.isFalse(m.isBusy(), "the turn ended");
                });

                Expect.equal(hits.get(), 2, "one request per iteration");
                Map<String, Object> req1 = AgentJson.parseObject(bodies.get(0));
                List<Object> offered = (List<Object>) req1.get("tools");
                Expect.isTrue(offered != null && !offered.isEmpty(), "the ToolDefs were offered");
                Expect.equal(req1.get("tool_choice"), "auto", "tool_choice auto");

                Map<String, Object> req2 = AgentJson.parseObject(bodies.get(1));
                List<Object> msgs = (List<Object>) req2.get("messages");
                Map<String, Object> asst = (Map<String, Object>) msgs.get(msgs.size() - 2);
                Expect.equal(asst.get("role"), "assistant", "assistant turn with the calls");
                List<Object> tcs = (List<Object>) asst.get("tool_calls");
                Expect.isTrue(tcs != null && tcs.size() == 1, "one tool_calls entry");
                Map<String, Object> tc = (Map<String, Object>) tcs.get(0);
                Expect.equal(tc.get("id"), "call_1", "the provider's id");
                Map<String, Object> fn = (Map<String, Object>) tc.get("function");
                Expect.equal(fn.get("name"), "echo_test", "the tool name");
                Expect.equal(fn.get("arguments"), "{\"text\":\"ping\"}", "fragmented args joined");
                Map<String, Object> toolMsg = (Map<String, Object>) msgs.get(msgs.size() - 1);
                Expect.equal(toolMsg.get("role"), "tool", "the result rides as role tool");
                Expect.equal(toolMsg.get("tool_call_id"), "call_1", "linked by tool_call_id");
                Expect.isTrue(String.valueOf(toolMsg.get("content")).contains("echo: ping"),
                        "the observation went back to the model");

                Expect.isTrue(lifecyclePhases(m, "echo_test").contains("completed"),
                        "the tool ran through the pipeline's lifecycle");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("the JSON-in-text protocol stays the path when no native calls arrive", () -> {
            HttpServer server = server();
            List<String> bodies = new CopyOnWriteArrayList<>();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                int hit = hits.incrementAndGet();
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (hit == 1) {
                    body(ex, 200, "text/event-stream",
                            "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"thought\\\":\\\"calling\\\","
                                    + "\\\"action\\\":{\\\"tool\\\":\\\"echo_test\\\",\\\"args\\\":{\\\"text\\\":\\\"via-protocol\\\"}}}\"}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                                    + "data: [DONE]\n\n");
                } else {
                    body(ex, 200, "text/event-stream",
                            "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"thought\\\":\\\"ok\\\","
                                    + "\\\"final\\\":\\\"protocol done\\\"}\"}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                                    + "data: [DONE]\n\n");
                }
            });
            try {
                AgentSessionManager m = manager("sess-native-protocol", server,
                        AiTypes.ProviderKind.OPENAI_COMPATIBLE, List.of("echo_test"));
                m.send("run it via the protocol");
                await(() -> {
                    Expect.equal(lastTerminal(m), "success", "the turn succeeds");
                    Expect.isFalse(m.isBusy(), "the turn ended");
                });

                Expect.equal(hits.get(), 2, "one request per iteration");
                Map<String, Object> req2 = AgentJson.parseObject(bodies.get(1));
                List<Object> msgs = (List<Object>) req2.get("messages");
                Map<String, Object> obs = (Map<String, Object>) msgs.get(msgs.size() - 1);
                Expect.equal(obs.get("role"), "user", "the observation rides as a user message, unchanged");
                Expect.isTrue(String.valueOf(obs.get("content")).contains("OBSERVATION (echo_test)"),
                        "the protocol observation format");
                Expect.isTrue(String.valueOf(obs.get("content")).contains("via-protocol"),
                        "the tool executed with the protocol args");
                Expect.isTrue(bodies.get(1).contains("\"tools\""),
                        "the ToolDefs were still offered (offering is not using)");
                boolean anyToolRole = false;
                for (Object o : msgs) {
                    if ("tool".equals(((Map<String, Object>) o).get("role"))) anyToolRole = true;
                }
                Expect.isFalse(anyToolRole, "no role tool message on the protocol path");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("an Anthropic native reply follows up with tool_use/tool_result blocks", () -> {
            HttpServer server = server();
            List<String> bodies = new CopyOnWriteArrayList<>();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/messages", ex -> {
                int hit = hits.incrementAndGet();
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (hit == 1) {
                    body(ex, 200, "text/event-stream",
                            "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":"
                                    + "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"echo_test\",\"input\":{}}}\n\n"
                                    + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":"
                                    + "{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"text\\\":\\\"anth\"}}\n\n"
                                    + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":"
                                    + "{\"type\":\"input_json_delta\",\"partial_json\":\"ropic-call\\\"}\"}}\n\n"
                                    + "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}\n\n"
                                    + "data: {\"type\":\"message_stop\"}\n\n");
                } else {
                    body(ex, 200, "text/event-stream",
                            "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":"
                                    + "{\"type\":\"text\",\"text\":\"\"}}\n\n"
                                    + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":"
                                    + "{\"type\":\"text_delta\",\"text\":\"{\\\"thought\\\":\\\"ok\\\","
                                    + "\\\"final\\\":\\\"anthropic done\\\"}\"}}\n\n"
                                    + "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n"
                                    + "data: {\"type\":\"message_stop\"}\n\n");
                }
            });
            try {
                AgentSessionManager m = manager("sess-native-anthropic", server,
                        AiTypes.ProviderKind.ANTHROPIC, List.of("echo_test"));
                m.send("run the echo tool");
                await(() -> {
                    Expect.equal(lastTerminal(m), "success", "the turn succeeds");
                    Expect.isFalse(m.isBusy(), "the turn ended");
                });

                Map<String, Object> req2 = AgentJson.parseObject(bodies.get(1));
                List<Object> msgs = (List<Object>) req2.get("messages");
                Map<String, Object> asst = (Map<String, Object>) msgs.get(msgs.size() - 2);
                Expect.equal(asst.get("role"), "assistant", "assistant turn");
                List<Object> blocks = (List<Object>) asst.get("content");
                Map<String, Object> blk = (Map<String, Object>) blocks.get(0);
                Expect.equal(blk.get("type"), "tool_use", "tool_use block");
                Expect.equal(blk.get("id"), "toolu_1", "the block id");
                Expect.equal(blk.get("name"), "echo_test", "the tool name");
                Map<String, Object> input = (Map<String, Object>) blk.get("input");
                Expect.equal(input.get("text"), "anthropic-call", "fragmented input joined");
                Map<String, Object> userTurn = (Map<String, Object>) msgs.get(msgs.size() - 1);
                Expect.equal(userTurn.get("role"), "user", "the result rides as a user turn");
                List<Object> results = (List<Object>) userTurn.get("content");
                Map<String, Object> res = (Map<String, Object>) results.get(0);
                Expect.equal(res.get("type"), "tool_result", "tool_result block");
                Expect.equal(res.get("tool_use_id"), "toolu_1", "linked by tool_use_id");
                Expect.isTrue(String.valueOf(res.get("content")).contains("echo: anthropic-call"),
                        "the observation went back to the model");
                Expect.isTrue(lifecyclePhases(m, "echo_test").contains("completed"),
                        "the tool ran through the pipeline's lifecycle");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("a provider that rejects the tool definitions survives via the tools-less retry", () -> {
            HttpServer server = server();
            List<String> bodies = new CopyOnWriteArrayList<>();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                int hit = hits.incrementAndGet();
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (hit == 1) {
                    body(ex, 400, "application/json",
                            "{\"error\":{\"message\":\"tool use is not supported by this model\"}}");
                } else if (hit == 2) {
                    body(ex, 200, "text/event-stream",
                            "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"thought\\\":\\\"fallback\\\","
                                    + "\\\"action\\\":{\\\"tool\\\":\\\"echo_test\\\",\\\"args\\\":{\\\"text\\\":\\\"after-fallback\\\"}}}\"}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                                    + "data: [DONE]\n\n");
                } else {
                    body(ex, 200, "text/event-stream",
                            "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"thought\\\":\\\"ok\\\","
                                    + "\\\"final\\\":\\\"survived\\\"}\"}}]}\n\n"
                                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                                    + "data: [DONE]\n\n");
                }
            });
            try {
                AgentSessionManager m = manager("sess-native-fallback", server,
                        AiTypes.ProviderKind.OPENAI_COMPATIBLE, List.of("echo_test"));
                m.send("run it after the rejection");
                await(() -> {
                    Expect.equal(lastTerminal(m), "success", "the turn survives the rejection");
                    Expect.isFalse(m.isBusy(), "the turn ended");
                });

                Expect.equal(hits.get(), 3, "the tools-less retry consumed no engine turn");
                Expect.isFalse(bodies.get(1).contains("\"tools\""),
                        "the retry went out WITHOUT tools");
                Map<String, Object> req3 = AgentJson.parseObject(bodies.get(2));
                Expect.isFalse(bodies.get(2).contains("\"tools\""),
                        "the provider is remembered: no tools again this process");
                Expect.isTrue(lifecyclePhases(m, "echo_test").contains("completed"),
                        "the tool still executed after the fallback");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("toolDefsFor converts the allowlisted ToolSpecs and normalizes the schema dialect", () -> {
            Map<String, AgentPipeline.RegisteredTool> cat = catalog();
            List<AiTypes.ToolDef> defs = AgentSessionHost.toolDefsFor(List.of("echo_test"), cat);
            Expect.equal(defs.size(), 1, "only the allowlisted tool");
            Expect.equal(defs.get(0).name(), "echo_test", "the name rides");
            Expect.isTrue(defs.get(0).jsonSchema().contains("\"type\":\"object\""), "the spec's schema rides");
            Expect.isTrue(AgentSessionHost.toolDefsFor(List.of("other_tool"), cat).isEmpty(),
                    "an allowlist miss yields no tools");
            Expect.isTrue(AgentSessionHost.toolDefsFor(List.of("echo_test"), Map.of()).isEmpty(),
                    "an empty catalog yields no tools");

            // Suite dialect → plain JSON Schema for the native APIs
            String dialect = "{\"type\":\"object\",\"strict\":true,\"required\":[\"kind\"],\"properties\":"
                    + "{\"kind\":{\"type\":\"enum\",\"values\":[\"decode\",\"encode\"]},"
                    + "\"headers\":{\"type\":\"record\",\"values\":{\"type\":\"string\"}}}}";
            Map<String, Object> sanitized = AgentJson.parseObject(AgentSessionHost.sanitizeSchemaForApi(dialect));
            Expect.isTrue(sanitized != null, "the schema parses");
            Expect.isTrue(sanitized.get("strict") == null, "strict dropped");
            Map<String, Object> props = (Map<String, Object>) sanitized.get("properties");
            Map<String, Object> kind = (Map<String, Object>) props.get("kind");
            Expect.equal(kind.get("type"), "string", "enum becomes string");
            Expect.equal(kind.get("enum"), List.of("decode", "encode"), "values becomes enum");
            Expect.isTrue(kind.get("values") == null, "the dialect key is gone");
            Map<String, Object> headers = (Map<String, Object>) props.get("headers");
            Expect.equal(headers.get("type"), "object", "record becomes object");
            Expect.equal(AgentSessionHost.sanitizeSchemaForApi("not json"), "{}",
                    "unparseable degrades to the empty schema");
        });
    }

    // ── fixtures ──────────────────────────────────────────────────────────────

    private static String lastTerminal(AgentSessionManager m) {
        String last = null;
        for (AgentEventModel.SessionEvent e : m.events()) {
            if (AgentEventModel.TURN_TERMINAL.equals(e.kind())) last = e.str("status");
        }
        return last;
    }

    /** tool.lifecycle phases of one tool name, in order. */
    private static List<String> lifecyclePhases(AgentSessionManager m, String toolName) {
        List<String> out = new ArrayList<>();
        for (AgentEventModel.SessionEvent e : m.events()) {
            if (AgentEventModel.TOOL_LIFECYCLE.equals(e.kind()) && toolName.equals(e.str("toolName"))) {
                out.add(e.str("phase"));
            }
        }
        return out;
    }

    /** Waits for the async turn machinery; rethrows the last failure on timeout. */
    private static void await(Runnable check) {
        long deadline = System.currentTimeMillis() + 15_000;
        AssertionError last = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                check.run();
                return;
            } catch (AssertionError e) {
                last = e;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(ie);
                }
            }
        }
        throw last != null ? last : new AssertionError("condition never held");
    }

    private static HttpServer server() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.setExecutor(null);
            s.start();
            return s;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static void body(HttpExchange ex, int status, String contentType, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
