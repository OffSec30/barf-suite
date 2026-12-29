package barfsuite.agent;

import barfsuite.ai.AiTypes;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * A10 stream retry rule: the engine may re-open the request only while the
 * response has not started - after the first SSE byte the partial answer is
 * already live on the operator's screen and is never repeated.
 */
public final class AgentStreamRetryRuleTest {

    public void run() {
        Harness.suite("agent stream retry rule");

        Harness.test("a retryable failure with no streamed chunk retries", () -> {
            Expect.isTrue(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "rate limited", 429), false), "429 before chunks → retry");
            Expect.isTrue(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "bad gateway", 502), false), "5xx before chunks → retry");
            Expect.isTrue(AgentSessionManager.streamRetryAllowed(1,
                    new AiTypes.AiError("p", "unreachable", null), false), "connection failures retry");
        });

        Harness.test("once a chunk arrived the stream is never repeated", () -> {
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "rate limited", 429), true), "a live response is not replayed");
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "bad gateway", 500), true), "a mid-stream failure is not replayed");
        });

        Harness.test("auth and contract 4xx never retry", () -> {
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "invalid key", 401), false), "401 fails fast");
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "bad request", 400), false), "400 fails fast");
        });

        Harness.test("the attempt budget bounds stream retries too", () -> {
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(5,
                    new AiTypes.AiError("p", "rate limited", 429), false), "the 6th failure exhausts the budget");
            Expect.isTrue(AgentSessionManager.streamRetryAllowed(4,
                    new AiTypes.AiError("p", "rate limited", 429), false), "the 5th failure still has budget");
        });

        // The mission loop re-streams with fresh attempt-scoped partIds; a live
        // partial answer repeated this way orphaned the drafts and finalized
        // them into stale truncated "Thinking" panels (the thought bug).
        Harness.test("a mission stream that delivered chunks is never retried", () -> {
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "idle watchdog", null), true), "a stalled live response is not replayed");
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(0,
                    new AiTypes.AiError("p", "connection reset", null), true), "a dropped live response is not replayed");
        });

        Harness.test("plain runtime errors follow the same budget", () -> {
            Expect.isTrue(AgentSessionManager.streamRetryAllowed(0, new RuntimeException("boom"), false),
                    "an unknown failure may retry");
            Expect.isFalse(AgentSessionManager.streamRetryAllowed(5, new RuntimeException("boom"), false),
                    "but not past the budget");
        });
    }
}
