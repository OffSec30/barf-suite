package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A10 end-to-end: the client retries a retryable failure (429, honoring the
 * server's Retry-After) and fails fast on a contract 4xx. A local stub keeps
 * the test off the network and fast - the only sleep is the one the policy
 * itself orders.
 */
public final class AiClientRetryTest {

    public void run() {
        Harness.suite("ai client retry");

        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        AtomicInteger retryHits = new AtomicInteger();
        AtomicInteger contractHits = new AtomicInteger();
        server.createContext("/retry", ex -> {
            int hit = retryHits.incrementAndGet();
            if (hit == 1) {
                ex.getResponseHeaders().add("Retry-After", "2");
                body(ex, 429, "{\"error\":{\"message\":\"rate limited\"}}");
            } else {
                body(ex, 200, "{\"ok\":true}");
            }
        });
        server.createContext("/contract", ex -> {
            contractHits.incrementAndGet();
            body(ex, 400, "{\"error\":{\"message\":\"bad contract\"}}");
        });
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "barfsuite-test-stub");
            t.setDaemon(true);
            return t;
        }));
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            Harness.test("429 with Retry-After retries once and succeeds", () -> {
                long t0 = System.nanoTime();
                Object result = AiClient.postJson("stub", base + "/retry", Map.of(),
                        "{\"model\":\"test-model\"}", 10_000);
                long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
                Expect.notNull(result, "the retried call returns the payload");
                Expect.equal(retryHits.get(), 2, "one retry, not two");
                // Retry-After: 2 must raise the wait above the plain 1s backoff.
                Expect.isTrue(elapsedMs >= 1_900, "elapsed >= 1.9s (Retry-After honored), was " + elapsedMs + "ms");
                Expect.isTrue(elapsedMs < 10_000, "no runaway wait, was " + elapsedMs + "ms");
            });

            Harness.test("a contract 4xx fails on the first try", () -> {
                try {
                    AiClient.postJson("stub", base + "/contract", Map.of(),
                            "{\"model\":\"test-model\"}", 10_000);
                    Expect.isTrue(false, "the 400 must throw");
                } catch (AiTypes.AiError e) {
                    Expect.isTrue(e.status == 400, "status surfaces");
                    Expect.isFalse(e.retryable(), "a 400 is not retryable");
                }
                Expect.equal(contractHits.get(), 1, "no retry on a contract error");
            });
        } finally {
            server.stop(0);
        }
    }

    private static void body(HttpExchange ex, int status, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
