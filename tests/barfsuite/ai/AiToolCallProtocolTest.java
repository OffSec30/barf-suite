package barfsuite.ai;

import barfsuite.agent.AgentJson;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FA5 native tool calling at the AI layer: OpenAI-compatible delta.tool_calls
 * (fragmented across SSE deltas) and Anthropic tool_use blocks (complete or
 * input_json_delta) accumulate into complete StreamResult.toolCalls without
 * ever touching the text channel; the non-stream shapes parse equally; the
 * request body carries the tools in each protocol's shape; and a provider that
 * REJECTS the tool definitions gets exactly one tools-less retry and is
 * remembered for the process. Providers and stubs that never emit tool calls
 * keep StreamResult.toolCalls empty - the JSON-in-text protocol path.
 */
public final class AiToolCallProtocolTest {

    private static final AiTypes.ToolDef GET_FLOW = new AiTypes.ToolDef("get_flow", "Full detail of a flow.",
            "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{\"id\":{\"type\":\"string\"}}}");

    public void run() {
        Harness.suite("ai native tool call protocol");

        Harness.test("OpenAI stream: fragmented delta.tool_calls accumulate into one complete call", () -> {
            HttpServer server = server();
            String sse = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\","
                    + "\"type\":\"function\",\"function\":{\"name\":\"get_flow\",\"arguments\":\"{\\\"id\\\"\"}}]}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,"
                    + "\"function\":{\"arguments\":\":\\\"log-7\\\"}\"}}]}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}],"
                    + "\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":3}}\n\n"
                    + "data: [DONE]\n\n";
            server.createContext("/v1/chat/completions", ex -> body(ex, 200, "text/event-stream", sse));
            try {
                List<AiTypes.StreamChunk> chunks = new ArrayList<>();
                AiTypes.StreamResult r = AiStream.chatStream(provider("proto-openai-stream", server, false),
                        List.of(new AiTypes.LlmMessage("user", "read flow 7")), AiTypes.StreamOptions.defaults(),
                        chunks::add, AiApi.AbortHandle.create(), List.of(GET_FLOW));
                Expect.equal(r.toolCalls().size(), 1, "one native call accumulated");
                AiTypes.ToolCall c = r.toolCalls().get(0);
                Expect.equal(c.id(), "call_1", "the provider's call id");
                Expect.equal(c.name(), "get_flow", "the tool name");
                Expect.equal(c.argumentsJson(), "{\"id\":\"log-7\"}", "argument fragments joined");
                Expect.equal(r.finishReason(), "tool_calls", "the finish reason");
                for (AiTypes.StreamChunk ch : chunks) {
                    Expect.isFalse(ch.delta().contains("log-7"),
                            "the text channel never carries tool call fragments");
                }
            } finally {
                server.stop(0);
            }
        });

        Harness.test("OpenAI non-stream: choices[0].message.tool_calls parse", () -> {
            HttpServer server = server();
            server.createContext("/v1/chat/completions", ex -> body(ex, 200, "application/json",
                    "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"checking\","
                    + "\"tool_calls\":[{\"id\":\"call_9\",\"type\":\"function\","
                    + "\"function\":{\"name\":\"get_flow\",\"arguments\":\"{\\\"id\\\":\\\"log-1\\\"}\"}}]},"
                    + "\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":4,\"completion_tokens\":2}}"));
            try {
                AiTypes.StreamResult r = AiClient.chatResult(provider("proto-openai-nonstream", server, false),
                        List.of(new AiTypes.LlmMessage("user", "read flow 1")), 0.4, 256, List.of(GET_FLOW));
                Expect.equal(r.content(), "checking", "the text content");
                Expect.equal(r.toolCalls().size(), 1, "one native call");
                Expect.equal(r.toolCalls().get(0).id(), "call_9", "the call id");
                Expect.equal(r.toolCalls().get(0).name(), "get_flow", "the tool name");
                Expect.equal(r.toolCalls().get(0).argumentsJson(), "{\"id\":\"log-1\"}", "the arguments");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("Anthropic stream: tool_use block with input_json_delta fragments", () -> {
            HttpServer server = server();
            String sse = "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":7}}}\n\n"
                    + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":"
                    + "{\"type\":\"tool_use\",\"id\":\"toolu_9\",\"name\":\"get_flow\",\"input\":{}}}\n\n"
                    + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":"
                    + "{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"id\\\":\\\"log-\"}}\n\n"
                    + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":"
                    + "{\"type\":\"input_json_delta\",\"partial_json\":\"42\\\"}\"}}\n\n"
                    + "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n"
                    + "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},"
                    + "\"usage\":{\"output_tokens\":4}}\n\n"
                    + "data: {\"type\":\"message_stop\"}\n\n";
            server.createContext("/v1/messages", ex -> body(ex, 200, "text/event-stream", sse));
            try {
                List<AiTypes.StreamChunk> chunks = new ArrayList<>();
                AiTypes.StreamResult r = AiStream.chatStream(provider("proto-anthropic-stream", server, true),
                        List.of(new AiTypes.LlmMessage("user", "read flow 42")), AiTypes.StreamOptions.defaults(),
                        chunks::add, AiApi.AbortHandle.create(), List.of(GET_FLOW));
                Expect.equal(r.toolCalls().size(), 1, "one tool_use block accumulated");
                AiTypes.ToolCall c = r.toolCalls().get(0);
                Expect.equal(c.id(), "toolu_9", "the tool_use id");
                Expect.equal(c.name(), "get_flow", "the tool name");
                Expect.equal(c.argumentsJson(), "{\"id\":\"log-42\"}", "input_json_delta fragments joined");
                for (AiTypes.StreamChunk ch : chunks) {
                    Expect.isFalse(ch.delta().contains("log-42"),
                            "the text channel never swallows tool_use content");
                }
            } finally {
                server.stop(0);
            }
        });

        Harness.test("Anthropic stream: complete input on content_block_start also parses", () -> {
            HttpServer server = server();
            String sse = "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":"
                    + "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"get_flow\","
                    + "\"input\":{\"id\":\"log-1\"}}}\n\n"
                    + "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n";
            server.createContext("/v1/messages", ex -> body(ex, 200, "text/event-stream", sse));
            try {
                AiTypes.StreamResult r = AiStream.chatStream(provider("proto-anthropic-whole", server, true),
                        List.of(new AiTypes.LlmMessage("user", "go")), AiTypes.StreamOptions.defaults(),
                        ch -> { }, AiApi.AbortHandle.create(), List.of(GET_FLOW));
                Expect.equal(r.toolCalls().size(), 1, "one call");
                Expect.equal(r.toolCalls().get(0).argumentsJson(), "{\"id\":\"log-1\"}", "whole input object");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("Anthropic non-stream: content[].tool_use blocks parse", () -> {
            HttpServer server = server();
            server.createContext("/v1/messages", ex -> body(ex, 200, "application/json",
                    "{\"content\":[{\"type\":\"text\",\"text\":\"on it\"},"
                    + "{\"type\":\"tool_use\",\"id\":\"toolu_2\",\"name\":\"get_flow\",\"input\":{\"id\":\"log-2\"}}],"
                    + "\"stop_reason\":\"tool_use\",\"usage\":{\"input_tokens\":3,\"output_tokens\":2}}"));
            try {
                AiTypes.StreamResult r = AiClient.chatResult(provider("proto-anthropic-nonstream", server, true),
                        List.of(new AiTypes.LlmMessage("user", "read flow 2")), 0.4, 256, List.of(GET_FLOW));
                Expect.equal(r.content(), "on it", "the text block");
                Expect.equal(r.toolCalls().size(), 1, "one tool_use block");
                Expect.equal(r.toolCalls().get(0).id(), "toolu_2", "the block id");
                Expect.equal(r.toolCalls().get(0).argumentsJson(), "{\"id\":\"log-2\"}", "the input object");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("chatBody carries the tools in each protocol's shape", () -> {
            AiTypes.Provider openai = new AiTypes.Provider("proto-body-openai", "OpenAI",
                    AiTypes.ProviderKind.OPENAI_COMPATIBLE, "https://api.test/v1", "k", "m", true);
            Map<String, Object> b = AgentJson.parseObject(AiClient.chatBody(openai,
                    List.of(new AiTypes.LlmMessage("user", "hi")), 0.4, 64, false, List.of(GET_FLOW)));
            List<Object> tools = (List<Object>) b.get("tools");
            Expect.isTrue(tools != null && tools.size() == 1, "tools offered");
            Map<String, Object> t0 = (Map<String, Object>) tools.get(0);
            Expect.equal(t0.get("type"), "function", "function type");
            Map<String, Object> fn = (Map<String, Object>) t0.get("function");
            Expect.equal(fn.get("name"), "get_flow", "the tool name rides");
            Expect.isTrue(fn.get("parameters") instanceof Map, "parameters is a schema OBJECT, not a quoted string");
            Expect.equal(b.get("tool_choice"), "auto", "tool_choice auto");

            AiTypes.Provider anthropic = new AiTypes.Provider("proto-body-anthropic", "Anthropic",
                    AiTypes.ProviderKind.ANTHROPIC, "https://api.test/v1", "k", "m", true);
            Map<String, Object> ab = AgentJson.parseObject(AiClient.chatBody(anthropic,
                    List.of(new AiTypes.LlmMessage("user", "hi")), 0.4, 64, false, List.of(GET_FLOW)));
            List<Object> atools = (List<Object>) ab.get("tools");
            Expect.isTrue(atools != null && atools.size() == 1, "tools offered");
            Map<String, Object> at0 = (Map<String, Object>) atools.get(0);
            Expect.equal(at0.get("name"), "get_flow", "the tool name rides");
            Expect.isTrue(at0.get("input_schema") instanceof Map, "input_schema is a schema object");
            Expect.isTrue(ab.get("tool_choice") == null, "Anthropic has no tool_choice");
        });

        Harness.test("chatBody follows up the native exchange in each protocol's shape", () -> {
            AiTypes.Provider openai = new AiTypes.Provider("proto-follow-openai", "OpenAI",
                    AiTypes.ProviderKind.OPENAI_COMPATIBLE, "https://api.test/v1", "k", "m", true);
            List<AiTypes.LlmMessage> msgs = List.of(
                    new AiTypes.LlmMessage("user", "go"),
                    new AiTypes.LlmMessage("assistant", "", List.of(new AiTypes.ToolCall("call_9", "get_flow", "{\"id\":\"log-1\"}"))),
                    new AiTypes.LlmMessage("tool", "OBSERVATION (get_flow):\nflow ok", null, "call_9"));
            Map<String, Object> b = AgentJson.parseObject(AiClient.chatBody(openai, msgs, 0.4, 64, false, null));
            List<Object> m = (List<Object>) b.get("messages");
            Map<String, Object> asst = (Map<String, Object>) m.get(1);
            Expect.equal(asst.get("role"), "assistant", "assistant turn");
            List<Object> tcs = (List<Object>) asst.get("tool_calls");
            Map<String, Object> tc0 = (Map<String, Object>) tcs.get(0);
            Expect.equal(tc0.get("id"), "call_9", "the call id rides on tool_calls");
            Expect.isFalse(asst.get("content") == null, "content present (may be empty)");
            Map<String, Object> toolMsg = (Map<String, Object>) m.get(2);
            Expect.equal(toolMsg.get("role"), "tool", "tool result role");
            Expect.equal(toolMsg.get("tool_call_id"), "call_9", "linked by tool_call_id");

            AiTypes.Provider anthropic = new AiTypes.Provider("proto-follow-anthropic", "Anthropic",
                    AiTypes.ProviderKind.ANTHROPIC, "https://api.test/v1", "k", "m", true);
            List<AiTypes.LlmMessage> two = List.of(
                    new AiTypes.LlmMessage("user", "go"),
                    new AiTypes.LlmMessage("assistant", "", List.of(
                            new AiTypes.ToolCall("call_9", "get_flow", "{\"id\":\"log-1\"}"),
                            new AiTypes.ToolCall("call_10", "get_flow", "{\"id\":\"log-2\"}"))),
                    new AiTypes.LlmMessage("tool", "obs 1", null, "call_9"),
                    new AiTypes.LlmMessage("tool", "obs 2", null, "call_10"));
            Map<String, Object> ab = AgentJson.parseObject(AiClient.chatBody(anthropic, two, 0.4, 64, false, null));
            List<Object> am = (List<Object>) ab.get("messages");
            Map<String, Object> aasst = (Map<String, Object>) am.get(1);
            Expect.equal(aasst.get("role"), "assistant", "assistant turn");
            List<Object> blocks = (List<Object>) aasst.get("content");
            Map<String, Object> blk0 = (Map<String, Object>) blocks.get(0);
            Expect.equal(blk0.get("type"), "tool_use", "tool_use block");
            Expect.equal(blk0.get("id"), "call_9", "the block id");
            Expect.isTrue(blk0.get("input") instanceof Map, "input is an object");
            Map<String, Object> userTurn = (Map<String, Object>) am.get(2);
            Expect.equal(userTurn.get("role"), "user", "tool results ride as ONE user turn");
            List<Object> results = (List<Object>) userTurn.get("content");
            Expect.equal(results.size(), 2, "both tool_result blocks together");
            Map<String, Object> res0 = (Map<String, Object>) results.get(0);
            Expect.equal(res0.get("type"), "tool_result", "tool_result block");
            Expect.equal(res0.get("tool_use_id"), "call_9", "linked by tool_use_id");
        });

        Harness.test("a provider that rejected the tools gets ONE tools-less retry and is remembered", () -> {
            HttpServer server = server();
            List<String> bodies = new CopyOnWriteArrayList<>();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                int hit = hits.incrementAndGet();
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (hit == 1) {
                    body(ex, 400, "application/json",
                            "{\"error\":{\"message\":\"tool use is not supported by this model\"}}");
                } else {
                    body(ex, 200, "application/json",
                            "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"plain answer\"},"
                            + "\"finish_reason\":\"stop\"}]}");
                }
            });
            try {
                AiTypes.StreamResult r = AiClient.chatResult(provider("proto-toolrej", server, false),
                        List.of(new AiTypes.LlmMessage("user", "hi")), 0.4, 256, List.of(GET_FLOW));
                Expect.equal(r.content(), "plain answer", "the tools-less retry answers");
                Expect.equal(hits.get(), 2, "exactly one retry");
                Expect.isTrue(bodies.get(0).contains("\"tools\""), "the first attempt offered tools");
                Expect.isFalse(bodies.get(1).contains("\"tools\""), "the retry goes out WITHOUT tools");
                // remembered: a later call never sends tools again in this process
                String later = AiClient.chatBody(provider("proto-toolrej", server, false),
                        List.of(new AiTypes.LlmMessage("user", "hi")), 0.4, 64, false, List.of(GET_FLOW));
                Expect.isFalse(later.contains("\"tools\""), "the provider is remembered as tool-less");
                Expect.isFalse(AiTypes.disableTools("proto-toolrej"), "the mark happens once");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("a non-tool 400 never triggers the tools-less fallback", () -> {
            HttpServer server = server();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                hits.incrementAndGet();
                body(ex, 400, "application/json", "{\"error\":{\"message\":\"Invalid model specified\"}}");
            });
            try {
                try {
                    AiClient.chatResult(provider("proto-bad400", server, false),
                            List.of(new AiTypes.LlmMessage("user", "hi")), 0.4, 256, List.of(GET_FLOW));
                    Expect.isTrue(false, "a bad-model 400 must surface");
                } catch (AiTypes.AiError e) {
                    Expect.equal(e.status, Integer.valueOf(400), "the real error surfaces");
                }
                Expect.equal(hits.get(), 1, "no tools-less retry for an unrelated 400");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("stubs and providers without tool calls keep an empty toolCalls", () -> {
            HttpServer server = server();
            String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"thought\\\":\\\"t\\\","
                    + "\\\"action\\\":{\\\"tool\\\":\\\"get_flow\\\"}}\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                    + "data: [DONE]\n\n";
            server.createContext("/v1/chat/completions", ex -> body(ex, 200, "text/event-stream", sse));
            try {
                AiTypes.StreamResult r = AiStream.chatStream(provider("proto-plain", server, false),
                        List.of(new AiTypes.LlmMessage("user", "go")), AiTypes.StreamOptions.defaults(),
                        ch -> { }, AiApi.AbortHandle.create(), null);
                Expect.isTrue(r.toolCalls().isEmpty(), "no native calls - the JSON-in-text path stays in charge");
                Expect.isTrue(r.content().contains("\"action\""), "the protocol JSON arrived on the text channel");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("the rejection decision is a message verdict, not a blanket one", () -> {
            Expect.isTrue(AiTypes.looksLikeToolRejection(400, "tools are not supported"), "tools wording matches");
            Expect.isTrue(AiTypes.looksLikeToolRejection(422, "invalid parameters for function"), "422 parameters matches");
            Expect.isTrue(AiTypes.looksLikeToolRejection(400, "input_schema must be an object"), "schema wording matches");
            Expect.isFalse(AiTypes.looksLikeToolRejection(400, "Invalid model specified"), "an unrelated 400 does not match");
            Expect.isFalse(AiTypes.looksLikeToolRejection(500, "tools exploded"), "only contract 4xx match");
            Expect.isFalse(AiTypes.looksLikeToolRejection(400, null), "no message, no fallback");
        });

        Harness.test("chatBody drops the tools for a marked provider without any caller change", () -> {
            String pid = "proto-marked-drop";
            Expect.isTrue(AiTypes.disableTools(pid), "marked");
            AiTypes.Provider p = new AiTypes.Provider(pid, "Marked",
                    AiTypes.ProviderKind.OPENAI_COMPATIBLE, "https://api.test/v1", "k", "m", true);
            String body = AiClient.chatBody(p, List.of(new AiTypes.LlmMessage("user", "hi")), 0.4, 64, false,
                    List.of(GET_FLOW));
            Expect.isFalse(body.contains("\"tools\""), "no tools on the wire");
            Expect.isTrue(AiTypes.toolsDisabled(pid), "toolsDisabled reflects the mark");
        });
    }

    // ── fixtures ──────────────────────────────────────────────────────────────

    /** Provider pointed at the local stub; unique id per test (marks are per-process). */
    private static AiTypes.Provider provider(String id, HttpServer server, boolean anthropic) {
        return new AiTypes.Provider(id, "Stub",
                anthropic ? AiTypes.ProviderKind.ANTHROPIC : AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "sk-local-stub", "test-model", true);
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
