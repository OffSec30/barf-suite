package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The POST body must reach the wire exactly once-serialized. chatBody returns a
 * ready-made JSON String; running it through AgentJson.value again used to
 * double-encode it into "\"{\\\"model\\\"…}\"" - a JSON string literal - which
 * providers reject with a generic 400 "Invalid request" while GET /models kept
 * working, hiding the bug.
 */
public final class AiRequestBodyTest {

    public void run() {
        Harness.suite("ai request body serialization");

        Harness.test("a ready-made JSON String passes through untouched", () -> {
            String body = "{\"model\":\"zai-org/GLM-5.3-Flash\",\"messages\":[]}";
            Expect.equal(AiClient.jsonOf(body), body, "no re-serialization");
        });

        Harness.test("a Map body is serialized once", () -> {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "user");
            msg.put("content", "hi");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", "m");
            body.put("messages", List.of(msg));
            Expect.equal(AiClient.jsonOf(body),
                    "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                    "single serialization");
        });

        Harness.test("chatBody output is accepted verbatim (no double encoding)", () -> {
            AiTypes.Provider p = new AiTypes.Provider("together", "Together AI",
                    AiTypes.ProviderKind.OPENAI_COMPATIBLE, "https://api.together.xyz/v1", "k",
                    "zai-org/GLM-5.3-Flash", true);
            String body = AiClient.chatBody(p, List.of(new AiTypes.LlmMessage("user", "Reply with only: ok")), 0, 16, false);
            Expect.isTrue(body.startsWith("{\"model\""), "starts as a JSON object, not a quoted string");
            Expect.equal(AiClient.jsonOf(body), body, "wire body identical to chatBody output");
        });
    }
}
