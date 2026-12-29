package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.Map;

/**
 * Salvage of the reasoning-channel protocol: the model sometimes opens the
 * JSON without its leading brace or emits the action object bare, and the
 * stream often ends with the protocol truncated mid-args. Those replies were
 * finalized as errors and retried; they now execute.
 */
public final class AgentJsonSalvageTest {

    public void run() {
        Harness.suite("agent json salvage");

        Harness.test("missing leading brace still parses with the wrapper", () -> {
            String reasoning = "\"thought\": \"Cliquei no botão de busca.\", \"action\": {\"tool\": \"browser_type\", \"args\": {\"selector\": \"input\", \"value\": \"x\"}}";
            Map<String, Object> parsed = AgentJsonRepair.extractJsonObject(reasoning);
            Expect.notNull(parsed, "no leading brace: salvage parse");
            Object action = parsed == null ? null : parsed.get("action");
            Expect.isTrue(action instanceof Map<?, ?> a && "browser_type".equals(a.get("tool")),
                    "action wrapper recovered");
        });

        Harness.test("truncated reasoning without the brace is closed and parsed", () -> {
            String reasoning = "\"thought\": \"Inseri o payload.\", \"action\": {\"tool\": \"browser_type\", \"args\": {\"selector\": \"input\", \"value\": \"<script>alert('XSS')\"";
            Map<String, Object> parsed = AgentJsonRepair.extractJsonObject(reasoning);
            Expect.notNull(parsed, "truncated + no leading brace: salvage parse");
        });

        Harness.test("bare action object parses for the manager to lift", () -> {
            Map<String, Object> parsed = AgentJsonRepair.extractJsonObject("{\"tool\": \"repeater_send\", \"args\": {\"flowId\": \"log-72\"}}");
            Expect.isTrue(parsed != null && parsed.containsKey("tool") && !parsed.containsKey("action"),
                    "the raw shape reaches the manager, which lifts it into the protocol");
        });

        Harness.test("a well-formed protocol is untouched by the salvage", () -> {
            String good = "{\"thought\": \"t\", \"action\": {\"tool\": \"get_flows\", \"args\": {\"limit\": 5}}}";
            Map<String, Object> parsed = AgentJsonRepair.extractJsonObject(good);
            Expect.isTrue(parsed != null && parsed.get("action") instanceof Map<?, ?> a
                    && "get_flows".equals(a.get("tool")), "good protocol intact");
        });

        Harness.test("reasoning without any protocol shape is not fabricated", () -> {
            Map<String, Object> parsed = AgentJsonRepair.extractJsonObject("plain prose with no braces at all");
            Expect.isNull(parsed, "no braces: nothing salvaged");
        });
    }
}
