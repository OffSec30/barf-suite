package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.ArrayList;
import java.util.List;

/**
 * A11 context/token meter - the pure helpers: the chars/4 estimate (the
 * fallback when the provider sends no usage counts) and the compact counter
 * formatting for the chat's status line. No price tables anywhere, ever.
 */
public final class AiContextMeterTest {

    public void run() {
        Harness.suite("ai context meter");

        Harness.test("estimateTokens counts chars/4 of one text", () -> {
            Expect.equal(AiTypes.estimateTokens((String) null), 0, "null text → 0");
            Expect.equal(AiTypes.estimateTokens(""), 0, "empty text → 0");
            Expect.equal(AiTypes.estimateTokens("12345678"), 2, "8 chars → 2 tokens");
            Expect.equal(AiTypes.estimateTokens("1234567"), 1, "7 chars → 1 token (floor)");
        });

        Harness.test("estimateTokens sums a request payload, tolerating null content", () -> {
            Expect.equal(AiTypes.estimateTokens((List<AiTypes.LlmMessage>) null), 0, "null list → 0");
            Expect.equal(AiTypes.estimateTokens(new ArrayList<AiTypes.LlmMessage>()), 0, "empty list → 0");
            List<AiTypes.LlmMessage> msgs = List.of(
                    new AiTypes.LlmMessage("system", "12345678"),      // 2
                    new AiTypes.LlmMessage("user", null),              // skipped
                    new AiTypes.LlmMessage("user", "123456789012"));   // 3
            Expect.equal(AiTypes.estimateTokens(msgs), 5, "8+0+12 chars → 5 tokens");
        });

        Harness.test("formatTokenCount: plain under 1k, k under 1M, M beyond", () -> {
            Expect.equal(AiTypes.formatTokenCount(0), "0", "zero");
            Expect.equal(AiTypes.formatTokenCount(940), "940", "hundreds stay plain");
            Expect.equal(AiTypes.formatTokenCount(999), "999", "just under 1k stays plain");
            Expect.equal(AiTypes.formatTokenCount(1000), "1.0k", "1k");
            Expect.equal(AiTypes.formatTokenCount(4100), "4.1k", "4.1k");
            Expect.equal(AiTypes.formatTokenCount(12300), "12.3k", "12.3k");
            Expect.equal(AiTypes.formatTokenCount(1_000_000), "1.0M", "1M");
            Expect.equal(AiTypes.formatTokenCount(1_230_000), "1.2M", "1.2M");
            Expect.equal(AiTypes.formatTokenCount(-5), "0", "a negative count shows as zero");
        });
    }
}
