package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * A10 retry policy - the pure decisions the AI layer shares: the exponential
 * backoff, the Retry-After parser (seconds AND HTTP-date), the can-we-retry
 * class matrix and the final wait that raises the backoff to the server's
 * request, capped so a greedy server cannot stall a turn for minutes.
 */
public final class AiRetryPolicyTest {

    public void run() {
        Harness.suite("ai retry policy");

        Harness.test("backoff doubles per failed attempt and caps", () -> {
            Expect.equal(AiTypes.backoffMillis(-1), 0L, "no attempt failed → no wait");
            Expect.equal(AiTypes.backoffMillis(0), 1_000L, "1st failure → 1s");
            Expect.equal(AiTypes.backoffMillis(1), 2_000L, "2nd failure → 2s");
            Expect.equal(AiTypes.backoffMillis(2), 4_000L, "3rd failure → 4s");
            Expect.equal(AiTypes.backoffMillis(3), 8_000L, "4th failure → 8s");
            Expect.equal(AiTypes.backoffMillis(4), 16_000L, "5th failure → 16s");
            Expect.equal(AiTypes.backoffMillis(5), AiTypes.RETRY_MAX_DELAY_MS, "6th failure hits the cap");
            Expect.equal(AiTypes.backoffMillis(50), AiTypes.RETRY_MAX_DELAY_MS, "deep failure stays at the cap");
        });

        Harness.test("Retry-After parses plain seconds", () -> {
            Expect.equal(AiTypes.retryAfterMillis(null), -1L, "absent header → -1");
            Expect.equal(AiTypes.retryAfterMillis(""), -1L, "empty header → -1");
            Expect.equal(AiTypes.retryAfterMillis("   "), -1L, "blank header → -1");
            Expect.equal(AiTypes.retryAfterMillis("0"), 0L, "zero seconds → immediate retry");
            Expect.equal(AiTypes.retryAfterMillis("5"), 5_000L, "5 seconds");
            Expect.equal(AiTypes.retryAfterMillis(" 12 "), 12_000L, "padded seconds");
            Expect.equal(AiTypes.retryAfterMillis("abc"), -1L, "garbage → -1 (caller falls back to backoff)");
        });

        Harness.test("Retry-After overflow saturates instead of going negative", () -> {
            Expect.equal(AiTypes.retryAfterMillis("99999999999999999999"),
                    Long.MAX_VALUE, "digit soup beyond long saturates");
            Expect.equal(AiTypes.retryAfterMillis("9223372036854775807"),
                    Long.MAX_VALUE, "Long.MAX seconds would overflow ×1000 → saturates");
        });

        Harness.test("Retry-After parses HTTP-dates", () -> {
            String future = DateTimeFormatter.RFC_1123_DATE_TIME
                    .format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(60));
            Expect.isTrue(AiTypes.retryAfterMillis(future) > 0 && AiTypes.retryAfterMillis(future) <= 60_000,
                    "a future date becomes a positive delay");
            String past = DateTimeFormatter.RFC_1123_DATE_TIME
                    .format(ZonedDateTime.now(ZoneOffset.UTC).minusSeconds(60));
            Expect.equal(AiTypes.retryAfterMillis(past), 0L, "a past date retries immediately");
            Expect.equal(AiTypes.retryAfterMillis("Wed, 99 Xxx 2025 07:28:00 GMT"), -1L,
                    "an unparseable date → -1");
        });

        Harness.test("shouldRetry: budget first, then the error class", () -> {
            AiTypes.AiError rate = new AiTypes.AiError("p", "rate limited", 429);
            Expect.isTrue(AiTypes.shouldRetry(0, rate), "1st 429 retries");
            Expect.isTrue(AiTypes.shouldRetry(1, rate), "2nd 429 retries");
            Expect.isTrue(AiTypes.shouldRetry(4, rate), "the 5th 429 retries");
            Expect.isFalse(AiTypes.shouldRetry(5, rate), "the 6th failure exhausts the budget");
            Expect.isTrue(AiTypes.shouldRetry(0, new AiTypes.AiError("p", "boom", 500)), "5xx retries");
            Expect.isTrue(AiTypes.shouldRetry(0, new AiTypes.AiError("p", "slow", 408)), "408 retries");
            Expect.isTrue(AiTypes.shouldRetry(0, new AiTypes.AiError("p", "unreachable", null)),
                    "connection failures retry");
            Expect.isFalse(AiTypes.shouldRetry(0, new AiTypes.AiError("p", "no key", 401)), "auth never retries");
            Expect.isFalse(AiTypes.shouldRetry(0, new AiTypes.AiError("p", "bad request", 400)),
                    "contract 4xx never retries");
            Expect.isFalse(AiTypes.shouldRetry(0, null), "a null error has nothing to retry");
        });

        Harness.test("retryDelayMillis: a 429 without Retry-After waits past the rate window", () -> {
            Expect.equal(AiTypes.retryDelayMillis(0, new AiTypes.AiError("p", "429", 429)),
                    8_000L, "no header → the 8s rate-window floor");
            Expect.equal(AiTypes.retryDelayMillis(4, new AiTypes.AiError("p", "429", 429)),
                    16_000L, "late attempts keep the bigger backoff");
            AiTypes.AiError asked = new AiTypes.AiError("p", "429", 429, 7_000L);
            Expect.equal(AiTypes.retryDelayMillis(0, asked), 7_000L, "the server's ask wins over the backoff");
            Expect.equal(AiTypes.retryDelayMillis(3, asked), 8_000L, "a bigger backoff wins over a small ask");
            AiTypes.AiError greedy = new AiTypes.AiError("p", "429", 429, 120_000L);
            Expect.equal(AiTypes.retryDelayMillis(0, greedy), AiTypes.RETRY_MAX_DELAY_MS,
                    "a greedy ask is capped");
            AiTypes.AiError zero = new AiTypes.AiError("p", "503", 503, 0L);
            Expect.equal(AiTypes.retryDelayMillis(2, zero), 4_000L, "Retry-After 0 never shrinks the backoff");
            Expect.equal(AiTypes.retryDelayMillis(0, null), 1_000L, "a null error falls back to the backoff");
        });

        Harness.test("AiError keeps the Retry-After from the 3-arg constructor as null", () -> {
            AiTypes.AiError e = new AiTypes.AiError("p", "boom", 500);
            Expect.isNull(e.retryAfterMs, "no header → no retryAfterMs");
            AiTypes.AiError with = new AiTypes.AiError("p", "boom", 429, 2_000L);
            Expect.equal(with.retryAfterMs, Long.valueOf(2_000L), "the header rides on the error");
        });
    }
}
