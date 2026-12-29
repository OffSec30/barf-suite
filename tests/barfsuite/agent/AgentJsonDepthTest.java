package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;
import barfsuite.testkit.SmallStack;

/**
 * Nesting depth of the agent's JSON: the hand-rolled parser used to recurse
 * once per nesting level with no bound, so a hostile document (a model's
 * response, a page's CDP traffic) could throw StackOverflowError past the
 * RuntimeException the agent catches, taking the caller's thread down. The
 * contract now: nesting past the parser's bound comes back as a parse error
 * (null, like any other unparsable text), shallow nesting parses as before,
 * and none of it escapes on a deliberately small stack.
 */
public final class AgentJsonDepthTest {

    /** A JSON array nested {@code n} levels deep: "[[[...]]]" with nothing inside. */
    private static String nested(int n) {
        return "[".repeat(n) + "]".repeat(n);
    }

    /** A JSON object nested {@code n} levels deep under the key "a". */
    private static String nestedObject(int n) {
        return "{\"a\":".repeat(n) + "1" + "}".repeat(n);
    }

    public void run() {
        Harness.suite("agent JSON nesting depth");

        Harness.test("a document nested far past the bound comes back as a parse error, not a crash", () -> {
            MapResult r = onProbeStack(nested(100_000));
            Expect.isNull(r.escaped, "nothing escapes the parse (got " + r.escaped + ")");
            Expect.isNull(r.object, "an unparsable document parses to null, by contract");
        });

        Harness.test("nesting just past the bound is refused without a deep stack either", () -> {
            Expect.isNull(AgentJson.parse(nested(1_000)), "past the bound: null, and at once");
        });

        Harness.test("shallow nesting parses as before", () -> {
            MapResult r = onProbeStack(nestedObject(150));
            Expect.isNull(r.escaped, "150 levels are well inside the bound");
            Expect.notNull(r.object, "the object parses");
            Expect.notNull(r.object.get("a"), "the nest is under \"a\"");
            Expect.equal(((java.util.Map<?, ?>) r.object.get("a")).size(), 1, "one level in, one key");
        });

        Harness.test("a shallow array parses on the probe stack too", () -> {
            java.util.concurrent.atomic.AtomicReference<Object> got = new java.util.concurrent.atomic.AtomicReference<>();
            Throwable escaped = SmallStack.probe(() -> got.set(AgentJson.parseArray(nested(150))));
            Expect.isNull(escaped, "nothing escapes");
            Expect.notNull(got.get(), "the array parses");
            Expect.equal(((java.util.List<?>) got.get()).size(), 1, "one element, one level in");
        });
    }

    /** parseObject's outcome on the probe thread: what it returned and what escaped it. */
    private record MapResult(java.util.Map<String, Object> object, Throwable escaped) {}

    private static MapResult onProbeStack(String text) {
        java.util.concurrent.atomic.AtomicReference<Object> got = new java.util.concurrent.atomic.AtomicReference<>();
        Throwable escaped = SmallStack.probe(() -> got.set(AgentJson.parseObject(text)));
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> map = (java.util.Map<String, Object>) got.get();
        return new MapResult(map, escaped);
    }
}
