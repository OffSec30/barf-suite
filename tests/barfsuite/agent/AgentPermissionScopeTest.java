package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Two security wave contracts around the permission gate.
 *
 * <p>Blind approval (P1): the requested event carries the FULL args
 * ({@code args}, bounded and honestly truncated) plus the derived
 * {@code targetHost} - the PermCard has something to show beyond the
 * tool name and the risk chip.
 *
 * <p>Blanket always-allow (P1): "always" used to be signed by tool name
 * alone, so one approval of replay_request to A authorized a later replay
 * to B. The grant is now signed {@code toolName|host} whenever the args
 * carry a schema-declared url/target/host field; legacy tool-only entries
 * keep working (checked second).
 */
public final class AgentPermissionScopeTest {

    /** replay_request's schema shape (url declared). */
    private static final String REPLAY_SCHEMA =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"method\",\"url\"],\"properties\":"
                    + "{\"method\":{\"type\":\"enum\",\"values\":[\"GET\",\"POST\"]},"
                    + "\"url\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"headers\":{\"type\":\"record\",\"values\":{\"type\":\"string\"}},"
                    + "\"body\":{\"type\":\"string\"}}}";

    /** decide_intercept's schema shape (no target field). */
    private static final String NO_TARGET_SCHEMA =
            "{\"type\":\"object\",\"strict\":true,\"required\":[\"id\",\"action\"],\"properties\":"
                    + "{\"id\":{\"type\":\"string\",\"minLength\":1},"
                    + "\"action\":{\"type\":\"enum\",\"values\":[\"continue\",\"drop\"]}}}";

    public void run() {
        Harness.suite("agent permission scope (visible args + signed always-allow)");

        Harness.test("host is extracted from url args: scheme, bare host, port, case", () -> {
            Expect.equal(AgentToolRegistry.targetHost(Map.of("url", "https://alvo.local/api"), REPLAY_SCHEMA),
                    "alvo.local", "explicit https URL → bare host");
            Expect.equal(AgentToolRegistry.targetHost(Map.of("url", "alvo.local:8080/api"), REPLAY_SCHEMA),
                    "alvo.local:8080", "bare host:port normalizes to http and keeps the port");
            Expect.equal(AgentToolRegistry.targetHost(Map.of("url", "http://ALVO.local/x"), REPLAY_SCHEMA),
                    "alvo.local", "host is lowercased");
            Expect.equal(AgentToolRegistry.targetHost(Map.of("url", "http://alvo.local:8443/x"), REPLAY_SCHEMA),
                    "alvo.local:8443", "explicit non-default port is part of the host");
        });

        Harness.test("signature is tool|host for target tools, tool-only otherwise", () -> {
            Expect.equal(AgentToolRegistry.permissionSignature("replay_request",
                            Map.of("method", "POST", "url", "https://alvo.local/api"), REPLAY_SCHEMA),
                    "replay_request|alvo.local", "target args → signed signature");
            Expect.equal(AgentToolRegistry.permissionSignature("replay_request",
                            Map.of("method", "POST", "url", "https://alvo.local/api"), NO_TARGET_SCHEMA),
                    "replay_request", "an undeclared url arg never signs (schema-driven fields only)");
            Expect.equal(AgentToolRegistry.permissionSignature("decide_intercept",
                            Map.of("id", "f1", "action", "drop"), NO_TARGET_SCHEMA),
                    "decide_intercept", "tool without a target field keeps the legacy signature");
        });

        Harness.test("a signed grant covers the same host only (the blanket-approval P1)", () -> {
            Set<String> allowAlways = ConcurrentHashMap.newKeySet();
            allowAlways.add(AgentToolRegistry.permissionSignature("replay_request",
                    Map.of("url", "https://alvo.local/api"), REPLAY_SCHEMA));
            Expect.isTrue(AgentToolRegistry.inAlways("replay_request",
                            Map.of("method", "POST", "url", "https://alvo.local/api"), REPLAY_SCHEMA, allowAlways),
                    "same host, another path: no new card");
            Expect.isFalse(AgentToolRegistry.inAlways("replay_request",
                            Map.of("url", "https://other.local/api"), REPLAY_SCHEMA, allowAlways),
                    "another host needs a new card");
            Expect.isFalse(AgentToolRegistry.inAlways("replay_request",
                            Map.of("url", "https://alvo.local.evil.com/"), REPLAY_SCHEMA, allowAlways),
                    "a sibling host is not covered");
            Expect.isFalse(AgentToolRegistry.inAlways("replay_request",
                            Map.of("url", "http://alvo.local:8443/"), REPLAY_SCHEMA, allowAlways),
                    "another port is another target");
            Expect.isFalse(AgentToolRegistry.inAlways("browser_click", Map.of(), NO_TARGET_SCHEMA, allowAlways),
                    "other tools are not covered");
        });

        Harness.test("legacy tool-only entries keep working (compatibility)", () -> {
            Set<String> allowAlways = ConcurrentHashMap.newKeySet();
            allowAlways.add("replay_request");
            Expect.isTrue(AgentToolRegistry.inAlways("replay_request",
                            Map.of("url", "https://anything.local/"), REPLAY_SCHEMA, allowAlways),
                    "a pre-signature grant still covers the tool on any target");
            Expect.isFalse(AgentToolRegistry.inAlways("decide_intercept",
                    Map.of("id", "f1", "action", "drop"), NO_TARGET_SCHEMA, allowAlways),
                    "other tools are not covered");
        });

        Harness.test("grant → check round-trips through the same signature", () -> {
            Set<String> allowAlways = ConcurrentHashMap.newKeySet();
            Map<String, Object> args = Map.of("url", "alvo.local", "method", "POST", "body", "x=1");
            allowAlways.add(AgentToolRegistry.permissionSignature("replay_request", args, REPLAY_SCHEMA));
            Expect.isTrue(AgentToolRegistry.inAlways("replay_request", new HashMap<>(args), REPLAY_SCHEMA, allowAlways),
                    "the same target re-approves without a new card");
        });

        Harness.test("unparseable targets never collapse into the tool-only signature", () -> {
            String filePasswd = AgentToolRegistry.permissionSignature("replay_request",
                    Map.of("url", "file:///etc/passwd"), REPLAY_SCHEMA);
            Expect.equal(filePasswd, "replay_request|file:///etc/passwd",
                    "host-less URL falls back to the exact raw target as its own signature");
            Expect.isFalse(AgentToolRegistry.permissionSignature("replay_request",
                            Map.of("url", "file:///etc/shadow"), REPLAY_SCHEMA).equals(filePasswd),
                    "different raw targets never share a signature");
        });

        Harness.test("the requested event payload carries bounded, honest args", () -> {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("url", "https://alvo.local/api");
            args.put("method", "POST");
            args.put("body", "y".repeat(6000));
            Map<String, Object> payload = AgentToolRegistry.permArgs(args);
            Expect.equal(payload.get("url"), "https://alvo.local/api", "short values ride untouched");
            Expect.equal(payload.get("method"), "POST", "the method survives for the summary line");
            String body = String.valueOf(payload.get("body"));
            Expect.isTrue(body.startsWith("yyy"), "clip keeps the head of the value");
            Expect.isTrue(body.contains("truncated"), "clip marks the truncation honestly");
            Expect.isTrue(body.length() < 4200, "clip keeps the event payload bounded");
            Expect.equal(payload.size(), 3, "no keys are dropped");

            Map<String, Object> deep = Map.of("f", "g");
            for (String k : new String[]{"e", "d", "c", "b", "a"}) deep = Map.of(k, deep);
            Map<String, Object> nested = new LinkedHashMap<>();
            nested.put("headers", Map.of("host", "alvo.local"));
            nested.put("deep", deep);
            Map<String, Object> safe = AgentToolRegistry.permArgs(nested);
            Expect.isTrue(safe.get("headers") instanceof Map<?, ?>, "shallow maps stay maps (renderable)");
            Map<?, ?> m = (Map<?, ?>) safe.get("deep");
            for (String k : new String[]{"a", "b", "c", "d"}) m = (Map<?, ?>) m.get(k);
            Expect.equal(m.get("e"), "{\"f\":\"g\"}", "the over-deep map is dumped as a JSON string");
        });

        Harness.test("args without a target still render a usable summary", () -> {
            Map<String, Object> payload = AgentToolRegistry.permArgs(
                    Map.of("id", "flow-1", "action", "drop"));
            Expect.equal(payload.size(), 2, "no target args ride untouched");
            Expect.isNull(AgentToolRegistry.targetHost(payload, NO_TARGET_SCHEMA),
                    "no target field → no host → the card stays on the tool-wide Always scope");
        });
    }
}
