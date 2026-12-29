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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A12 post-crash queue: a mission whose JSONL kept a turn.started without its
 * terminal (the process died mid-turn) rehydrates with the interruption closed
 * in the history, and the queued items - which survived on disk - resume
 * processing when the mission is opened. Also exercises the A11 meter end to
 * end (usage + context estimate) over a real streaming turn against a local
 * stub.
 */
public final class AgentQueueRecoveryTest {

    private static final String SID = "sess-recover";

    /** One SSE exchange: a text delta, the final chunk with usage, then DONE. */
    private static final String SSE = "data: {\"choices\":[{\"delta\":{\"content\":\"hello\"}}]}\n\n"
            + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],"
            + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2}}\n\n"
            + "data: [DONE]\n\n";

    public void run() {
        Harness.suite("agent post-crash queue recovery");

        Harness.test("a crashed turn closes as interrupted and the queue drains", () -> {
            HttpServer server = server();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                hits.incrementAndGet();
                body(ex, 200, "text/event-stream", SSE);
            });
            try {
                AgentSessionManager m = manager("http://127.0.0.1:" + server.getAddress().getPort());
                List<Map<String, Object>> events = new ArrayList<>();
                events.add(flat(0, AgentEventModel.TURN_STARTED,
                        map("goal", "crashed mid-turn", "turnId", "turn_0", "sourceCommandId", "cmd_0")));
                events.add(flat(1, AgentEventModel.QUEUE_UPDATED,
                        map("queue", List.of(
                                map("queueItemId", "q1", "text", "recover item A", "position", 0),
                                map("queueItemId", "q2", "text", "recover item B", "position", 1)))));
                m.hydrate(m.config(), events);

                // The derived closure: the open turn left the JSONL, hydration
                // appends the interrupted terminal in memory (facts are not rewritten).
                List<String> terminals = terminalStatuses(m);
                Expect.equal(terminals, List.of("interrupted"), "the crashed turn closes as interrupted");

                m.resumeQueueAfterRecovery();
                await(() -> {
                    Expect.equal(terminalStatuses(m).size(), 3, "both queued items ran");
                    Expect.isFalse(m.isBusy(), "the last turn finished");
                });

                Expect.equal(terminalStatuses(m), List.of("interrupted", "success", "success"),
                        "the interruption first, then the two resumed turns succeed");
                Map<String, Object> snap = m.snapshot();
                Expect.equal(snap.get("queue"), List.of(), "the queue drains");
                Expect.isFalse(m.isBusy(), "no turn left running");
                Expect.equal(hits.get(), 2, "one request per resumed item");

                // A11 meter: provider counts accumulated across the session's turns.
                @SuppressWarnings("unchecked")
                Map<String, Object> su = (Map<String, Object>) snap.get("sessionUsage");
                Expect.equal(su.get("inputTokens"), Long.valueOf(20), "10 in per turn × 2 turns");
                Expect.equal(su.get("outputTokens"), Long.valueOf(4), "2 out per turn × 2 turns");
                Expect.isTrue(usageEvents(m).stream().anyMatch(d -> d.get("contextTokens") instanceof Number n
                                && n.longValue() > 0),
                        "the request's chars/4 estimate rides on the usage event");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("a session with no open work does not resume anything", () -> {
            HttpServer server = server();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                hits.incrementAndGet();
                body(ex, 200, "text/event-stream", SSE);
            });
            try {
                AgentSessionManager m = manager("http://127.0.0.1:" + server.getAddress().getPort());
                List<Map<String, Object>> events = new ArrayList<>();
                events.add(flat(0, AgentEventModel.TURN_STARTED,
                        map("goal", "finished cleanly", "turnId", "turn_0", "sourceCommandId", "cmd_0")));
                events.add(flat(1, AgentEventModel.TURN_TERMINAL, map("status", "success")));
                m.hydrate(m.config(), events);

                m.resumeQueueAfterRecovery();
                try { Thread.sleep(150); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                // a promotion, if any, would have started by now

                Expect.equal(terminalStatuses(m).size(), 1, "no new turn");
                Expect.isFalse(m.isBusy(), "still idle");
                Expect.equal(hits.get(), 0, "no request against the provider");
            } finally {
                server.stop(0);
            }
        });

        Harness.test("a contract failure drains the queue without retries", () -> {
            HttpServer server = server();
            AtomicInteger hits = new AtomicInteger();
            server.createContext("/v1/chat/completions", ex -> {
                hits.incrementAndGet();
                body(ex, 400, "application/json", "{\"error\":{\"message\":\"bad contract\"}}");
            });
            try {
                AgentSessionManager m = manager("http://127.0.0.1:" + server.getAddress().getPort());
                List<Map<String, Object>> events = new ArrayList<>();
                events.add(flat(0, AgentEventModel.TURN_STARTED,
                        map("goal", "crashed mid-turn", "turnId", "turn_0", "sourceCommandId", "cmd_0")));
                events.add(flat(1, AgentEventModel.QUEUE_UPDATED,
                        map("queue", List.of(
                                map("queueItemId", "q1", "text", "recover item A", "position", 0),
                                map("queueItemId", "q2", "text", "recover item B", "position", 1)))));
                m.hydrate(m.config(), events);

                m.resumeQueueAfterRecovery();
                await(() -> {
                    Expect.equal(terminalStatuses(m).size(), 3, "both items resolved");
                    Expect.isFalse(m.isBusy(), "the last turn finished");
                });

                Expect.equal(terminalStatuses(m), List.of("interrupted", "failed", "failed"),
                        "the provider error fails each turn");
                Expect.equal(m.snapshot().get("queue"), List.of(), "the queue still drains");
                Expect.equal(hits.get(), 2, "a 400 is never retried");
            } finally {
                server.stop(0);
            }
        });
    }

    // ── fixtures ──────────────────────────────────────────────────────────────

    /** Config with the provider pointed at the local stub (direct chat: no tools). */
    private static AgentSessionConfig config(String baseUrl) {
        AiTypes.Provider provider = new AiTypes.Provider("stub", "Stub",
                AiTypes.ProviderKind.OPENAI_COMPATIBLE, baseUrl + "/v1", "sk-local-stub", "test-model", true);
        return new AgentSessionConfig("Recovery", null, provider, "test-model", 0.4, 3,
                List.of(), List.of(), null, List.of(), SessionMode.SEGURO, false);
    }

    /** A fresh manager over a live (non-persisted) store, provider at the stub. */
    private static AgentSessionManager manager(String baseUrl) {
        AgentEventStore store = new AgentEventStore();
        return new AgentSessionManager(SID, config(baseUrl), store, null, null, Map.of());
    }

    /** A persisted flat fact, the shape loadEvents hands to hydrate(). */
    private static Map<String, Object> flat(long seq, String kind, Map<String, Object> data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sessionId", SID);
        m.put("eventId", SID + ":" + seq);
        m.put("seq", seq);
        m.put("occurredAt", System.currentTimeMillis() - 60_000 + seq);
        m.put("kind", kind);
        m.putAll(data);
        return m;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static List<String> terminalStatuses(AgentSessionManager m) {
        List<String> out = new ArrayList<>();
        for (AgentEventModel.SessionEvent e : m.events()) {
            if (AgentEventModel.TURN_TERMINAL.equals(e.kind())) out.add(e.str("status"));
        }
        return out;
    }

    private static List<Map<String, Object>> usageEvents(AgentSessionManager m) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentEventModel.SessionEvent e : m.events()) {
            if (AgentEventModel.USAGE_DELTA.equals(e.kind())) out.add(e.data());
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
