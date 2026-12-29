package barfsuite.agent.ui;

import barfsuite.agent.AgentJsonRepair;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.List;
import java.util.Map;

/**
 * The thought pipeline, end to end at the contract level:
 *
 * <p>1. the live protocol-thought extractor must be monotonic - the operator
 * reads the reasoning WHILE it streams, so each longer raw must decode to a
 * text that extends the previous one (escapes split across chunk boundaries
 * included), never a shrunk or garbled panel;
 *
 * <p>2. the never-repeat rule for mission streams is pinned in
 * AgentStreamRetryRuleTest (same package as the engine's rule);
 *
 * <p>3. the direct-chat channel rescue (whole answer on the reasoning channel,
 * GLM behavior) promotes the thought to the answer body - the reducer must
 * treat the live draft as covered by the finalized message, or the same text
 * prints twice (once inside "Thinking", once as the reply).
 */
public final class AgentThoughtStreamTest {

    public void run() {
        Harness.suite("agent thought stream");

        // ── 1. live extraction monotonicity ──────────────────────────────────
        Harness.test("the live thought grows monotonically across split chunks", () -> {
            String thought = "Escaneando o alvo com \"foco\" no endpoint /api\\v2. Acentuação: café.";
            String encoded = jsonEscape(thought);
            String prev = "";
            StringBuilder raw = new StringBuilder("{\"thought\": \"");
            // Feed the encoded value one char at a time - worst-case split points,
            // every escape boundary crossed mid-chunk.
            for (int i = 0; i < encoded.length(); i++) {
                raw.append(encoded.charAt(i));
                String t = AgentJsonRepair.extractJsonStringField(raw.toString(), "thought");
                Expect.isTrue(t.startsWith(prev), "the decoded prefix only grows (step " + i + ")");
                prev = t;
            }
            Expect.equal(prev, thought, "the final decode matches the source");
        });

        Harness.test("an incomplete \\u escape waits instead of corrupting", () -> {
            String step1 = AgentJsonRepair.extractJsonStringField("{\"thought\": \"caf\\u00", "thought");
            String step2 = AgentJsonRepair.extractJsonStringField("{\"thought\": \"caf\\u00e9 e mais", "thought");
            Expect.equal(step1, "caf", "the pending escape contributes nothing yet");
            Expect.equal(step2, "café e mais", "the resolved escape decodes once");
            Expect.isTrue(step2.startsWith(step1), "monotonic across the escape");
        });

        Harness.test("a trailing backslash never swallows the next chunk's quote", () -> {
            String step1 = AgentJsonRepair.extractJsonStringField("{\"thought\": \"scan\\", "thought");
            String step2 = AgentJsonRepair.extractJsonStringField("{\"thought\": \"scan\\\"target\\\" now", "thought");
            Expect.equal(step1, "scan", "the orphan escape waits");
            Expect.equal(step2, "scan\"target\" now", "the escaped quotes decode");
            Expect.isTrue(step2.startsWith(step1), "monotonic across the escape");
        });

        Harness.test("a field that has not started yields empty", () -> {
            Expect.equal(AgentJsonRepair.extractJsonStringField("{\"thought\"", "thought"), "", "key not closed");
            Expect.equal(AgentJsonRepair.extractJsonStringField("{\"action\": {}}", "thought"), "", "absent key");
            Expect.equal(AgentJsonRepair.extractJsonStringField("{\"thought\": ", "thought"), "", "value not open");
        });

        // ── 2. the never-repeat rule for mission streams lives in
        //      AgentStreamRetryRuleTest (same package as the engine's rule). ──

        // ── 3. the rescue: the thought became the answer ─────────────────────
        Harness.test("a draft whose text was promoted to the answer body is covered", () -> {
            // runDirectTurn after the rescue: the reasoning part is gone, the
            // whole text rides the text part. partId cannot match - the body must.
            Map<String, Object> rescued = Map.of(
                    "type", "text", "partId", "part_answer", "text", "relatório da varredura");
            Expect.isTrue(AgentChatPanel.partsCoverThought(List.of(rescued), "part_thought",
                    "relatório da varredura"), "the promoted thought is covered by the answer");
        });

        Harness.test("a reasoning part still covers by partId or text", () -> {
            Map<String, Object> reasoning = Map.of(
                    "type", "reasoning", "partId", "part_r", "text", "pensamento tático");
            Map<String, Object> body = Map.of("type", "text", "partId", "part_t", "text", "resposta");
            Expect.isTrue(AgentChatPanel.partsCoverThought(List.of(reasoning, body), "part_r",
                    "pensamento tático"), "same partId covers");
            Expect.isTrue(AgentChatPanel.partsCoverThought(List.of(reasoning, body), "part_other",
                    "pensamento tático"), "same text in a reasoning part covers");
            Expect.isFalse(AgentChatPanel.partsCoverThought(List.of(reasoning, body), "part_other",
                    "outro pensamento"), "different text on a different partId does not");
        });

        Harness.test("an answer-only message never covers an unrelated thought", () -> {
            Map<String, Object> body = Map.of("type", "text", "partId", "part_t", "text", "resposta final");
            Expect.isFalse(AgentChatPanel.partsCoverThought(List.of(body), "part_thought",
                    "o rascunho ao vivo"), "only the promoted text covers");
        });
    }

    /** Minimal JSON string encoder for the fixtures (quotes, backslash, control chars). */
    private static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.toString();
    }
}
