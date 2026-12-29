package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * Provider HTTP errors must surface the server's own message ("not a valid
 * model id", "invalid_api_key"…) - that is what tells the operator which field
 * to fix - falling back to the raw body only when nothing can be extracted.
 */
public final class ProviderErrorTest {

    public void run() {
        Harness.suite("provider error messages");

        Harness.test("statusError extracts the OpenAI error message", () -> {
            AiTypes.AiError e = AiClient.statusError("together", 400,
                    "{\"id\":\"abc\",\"error\":{\"message\":\"Input validation error: 'model' is not a valid model id\","
                            + "\"type\":\"invalid_request_error\",\"code\":\"invalid_model\"}}");
            Expect.isTrue(e.getMessage().contains("not a valid model id"), e.getMessage());
            Expect.isTrue(!e.getMessage().contains("\"type\""), "no raw JSON when a message exists");
        });

        Harness.test("statusError extracts plain-string and root-level messages", () -> {
            AiTypes.AiError a = AiClient.statusError("glm", 429, "{\"error\": \"rate limit exceeded\"}");
            Expect.isTrue(a.getMessage().contains("rate limit exceeded"), a.getMessage());
            AiTypes.AiError b = AiClient.statusError("openai", 500, "{\"message\":\"upstream failure\"}");
            Expect.isTrue(b.getMessage().contains("upstream failure"), b.getMessage());
        });

        Harness.test("statusError falls back to the raw body", () -> {
            AiTypes.AiError e = AiClient.statusError("together", 502, "<html>bad gateway</html>");
            Expect.isTrue(e.getMessage().contains("<html>bad gateway</html>"), e.getMessage());
        });

        Harness.test("the error keeps the provider id and status", () -> {
            AiTypes.AiError e = AiClient.statusError("together", 400, "{\"error\":{\"message\":\"x\"}}");
            Expect.equal(e.providerId, "together", "provider id");
            Expect.isTrue(e.status == 400, "status");
        });
    }
}
