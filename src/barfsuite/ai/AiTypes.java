package barfsuite.ai;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Shared types for the AI layer:
 * one place, so the client, streaming and the agent
 * engine agree on shapes.
 */
public final class AiTypes {
    private AiTypes() {}

    // ── retry policy (A10) ─────────────────────────────────────────────────────
    /** Total attempts per AI call (the first try included) when the failure is retryable. Six, because flash tiers rate-limit per minute and a turn must outlive the whole window. */
    public static final int RETRY_MAX_ATTEMPTS = 6;
    /** Ceiling of ONE retry wait - a server asking for minutes must not stall a turn. */
    public static final long RETRY_MAX_DELAY_MS = 30_000;

    /**
     * Exponential backoff between retries: 1s, 2s, 4s, 8s… capped at
     * {@link #RETRY_MAX_DELAY_MS}. {@code failedAttemptIndex} is the 0-based
     * index of the attempt that just failed (0 → 1s before the 2nd attempt).
     */
    public static long backoffMillis(int failedAttemptIndex) {
        if (failedAttemptIndex < 0) return 0;
        long ms = 1_000;
        for (int i = 0; i < failedAttemptIndex; i++) {
            ms <<= 1;
            if (ms >= RETRY_MAX_DELAY_MS) return RETRY_MAX_DELAY_MS;
        }
        return Math.min(ms, RETRY_MAX_DELAY_MS);
    }

    /**
     * Parse the {@code Retry-After} response header (A10): plain seconds or an
     * HTTP-date → the delay in ms from now. -1 when the header is absent or
     * unparseable; a date in the past → 0 (retry immediately); an absurd value
     * saturates so the caller's cap still applies.
     */
    public static long retryAfterMillis(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) return -1;
        String v = headerValue.trim();
        boolean digits = !v.isEmpty();
        for (int i = 0; i < v.length() && digits; i++) {
            char c = v.charAt(i);
            if (c < '0' || c > '9') digits = false;
        }
        if (digits) {
            try {
                long seconds = Long.parseLong(v);
                // seconds * 1000 must not overflow into a negative "delay"
                return seconds >= Long.MAX_VALUE / 1000 ? Long.MAX_VALUE : seconds * 1000;
            } catch (NumberFormatException huge) {
                return Long.MAX_VALUE; // digit soup beyond long - treat as "wait as long as it takes"
            }
        }
        ZonedDateTime date = parseHttpDate(v);
        if (date == null) return -1;
        return Math.max(0, Duration.between(Instant.now(), date.toInstant()).toMillis());
    }

    /** RFC 7231 accepts three date shapes; real servers send RFC 1123. */
    private static ZonedDateTime parseHttpDate(String v) {
        try { return ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME); } catch (RuntimeException ignore) { }
        try {
            return ZonedDateTime.parse(v, DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss zzz", Locale.US));
        } catch (RuntimeException ignore) { }
        try { // asctime carries no zone; RFC 7231 fixes it to GMT
            return LocalDateTime.parse(v, DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss yyyy", Locale.US))
                    .atZone(ZoneOffset.UTC);
        } catch (RuntimeException ignore) { }
        return null;
    }

    /**
     * The can-we-try-again decision (A10): budget first (at most
     * {@link #RETRY_MAX_ATTEMPTS} total attempts), then the error class -
     * 429/5xx/timeouts/network yes, auth/contract 4xx never.
     * {@code failedAttemptIndex} is the 0-based index of the attempt that just failed.
     */
    public static boolean shouldRetry(int failedAttemptIndex, AiError e) {
        return e != null && e.retryable() && failedAttemptIndex + 1 < RETRY_MAX_ATTEMPTS;
    }

    /**
     * Wait before the next attempt: the exponential backoff, raised to the
     * server's {@code Retry-After} when the server asked for longer, never
     * beyond {@link #RETRY_MAX_DELAY_MS}.
     */
    public static long retryDelayMillis(int failedAttemptIndex, AiError e) {
        long retryAfter = e == null || e.retryAfterMs == null ? -1 : e.retryAfterMs;
        long delay = Math.max(backoffMillis(failedAttemptIndex), Math.max(0, retryAfter));
        // A 429 without Retry-After is a per-minute rate window: the plain
        // backoff (1-16s) spends the whole budget inside the SAME window and
        // every attempt trips again. A floor of 8s spreads six attempts over
        // ~40s plus their request time - the window rolls over mid-retry.
        if (e != null && e.status != null && e.status == 429 && retryAfter < 0)
            delay = Math.max(delay, 8_000);
        return Math.min(delay, RETRY_MAX_DELAY_MS);
    }

    // ── context/token meter (A11) ──────────────────────────────────────────────

    /**
     * Rough token estimate of one text - chars/4, the documented heuristic for
     * when the provider does not send usage counts. No price tables here, ever.
     */
    public static int estimateTokens(String text) {
        return text == null ? 0 : text.length() / 4;
    }

    /** Rough token estimate of a whole request payload (sum of chars/4 per message). */
    public static int estimateTokens(List<LlmMessage> msgs) {
        int chars = 0;
        if (msgs != null) {
            for (LlmMessage m : msgs) chars += m.content() == null ? 0 : m.content().length();
        }
        return chars / 4;
    }

    /** Compact token count for the meter line: 940 → "940", 12300 → "12.3k", 1230000 → "1.2M". */
    public static String formatTokenCount(long n) {
        if (n < 0) n = 0;
        if (n < 1000) return Long.toString(n);
        if (n < 1_000_000L) return String.format(Locale.ROOT, "%.1fk", n / 1000.0);
        return String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0);
    }

    /** Which protocol a provider speaks. Everything except Anthropic is OpenAI-compatible. */
    public enum ProviderKind { OPENAI_COMPATIBLE, ANTHROPIC }

    /**
     * One configured provider. Stored (with the key) in the AI settings file,
     * never logged. {@code label} is what the UI shows; {@code id} is stable.
     * {@code embeddingModel} names the model for the /embeddings endpoint (RAG);
     * empty falls back to {@code model} - a chat model there usually 400s, so
     * presets carry a real embeddings model per provider.
     */
    public record Provider(String id, String label, ProviderKind kind, String baseUrl,
                           String apiKey, String model, String embeddingModel, boolean enabled) {
        /** compat: 7-arg constructions (no embedding model) keep compiling. */
        public Provider(String id, String label, ProviderKind kind, String baseUrl,
                        String apiKey, String model, boolean enabled) {
            this(id, label, kind, baseUrl, apiKey, model, "", enabled);
        }
        public Provider {
            if (embeddingModel == null) embeddingModel = "";
        }
        public Provider withKey(String key) {
            return new Provider(id, label, kind, baseUrl, key, model, embeddingModel, enabled);
        }
        public Provider withEnabled(boolean enabled) {
            return new Provider(id, label, kind, baseUrl, apiKey, model, embeddingModel, enabled);
        }
        public Provider withEmbeddingModel(String embeddingModel) {
            return new Provider(id, label, kind, baseUrl, apiKey, model, embeddingModel, enabled);
        }
        /** Chat model for chat calls; embeddings model when set, else the chat model. */
        public String embedModel() {
            return embeddingModel == null || embeddingModel.isBlank() ? model() : embeddingModel;
        }
        /**
         * Masked toString - the generated record one prints {@code apiKey} in
         * plain text and would leak it into logs and error messages.
         */
        @Override
        public String toString() {
            String key = apiKey == null || apiKey.isEmpty() ? "" : "••••••••";
            return "Provider[id=" + id + ", label=" + label + ", kind=" + kind + ", baseUrl=" + baseUrl
                    + ", apiKey=" + key + ", model=" + model + ", embeddingModel=" + embeddingModel
                    + ", enabled=" + enabled + "]";
        }
        public Provider masked() {
            return new Provider(id, label, kind, baseUrl, apiKey.isEmpty() ? "" : "••••••••",
                    model, embeddingModel, enabled);
        }
    }

    /**
     * One message in a chat completion request. role: "system" | "user" |
     * "assistant" | "tool" (FA5 native tool results).
     *
     * <p>FA5 native tool calling extras: {@code toolCalls} carries the calls the
     * MODEL asked for on an assistant message (serialized as
     * {@code tool_calls}/{@code tool_use} blocks per provider kind) and
     * {@code toolCallId} links a "tool" result message to its call. Both default
     * to null/empty - every existing construction keeps its shape.
     */
    public record LlmMessage(String role, String content, List<ToolCall> toolCalls, String toolCallId) {
        /** compat: the plain text message every caller used before FA5. */
        public LlmMessage(String role, String content) { this(role, content, null, null); }
        /** compat: an assistant message that carries native tool calls. */
        public LlmMessage(String role, String content, List<ToolCall> toolCalls) { this(role, content, toolCalls, null); }
        public LlmMessage {
            if (toolCalls == null) toolCalls = List.of();
        }
        public boolean hasToolCalls() { return toolCalls != null && !toolCalls.isEmpty(); }
    }

    /**
     * FA5 native tool calling - one tool offered to the model. {@code jsonSchema}
     * is a JSON-Schema object (as a string) describing the arguments.
     */
    public record ToolDef(String name, String description, String jsonSchema) {}

    /** FA5 native tool calling - one structured call the provider returned. */
    public record ToolCall(String id, String name, String argumentsJson) {}

    /** A streamed delta. channel "thought" (reasoning) or "text" (the answer). */
    public record StreamChunk(String channel, String delta) {}

    /**
     * Final result of a stream. finishReason: "stop" | "length" | null when
     * unknown. FA5: {@code toolCalls} carries the native tool calls the provider
     * returned (accumulated across the SSE deltas) - empty when there were none,
     * which keeps the JSON-in-text protocol path in charge.
     */
    public record StreamResult(String content, String reasoning, Integer inputTokens,
                               Integer outputTokens, String finishReason, List<ToolCall> toolCalls) {
        /** compat: the 5-field construction - no native tool calls. */
        public StreamResult(String content, String reasoning, Integer inputTokens,
                            Integer outputTokens, String finishReason) {
            this(content, reasoning, inputTokens, outputTokens, finishReason, null);
        }
        public StreamResult {
            if (toolCalls == null) toolCalls = List.of();
        }
    }

    /** Provider failure with the HTTP status when there was one. */
    public static class AiError extends RuntimeException {
    public static final long serialVersionUID = -6091091795286468295L;
        public final String providerId;
        public final Integer status;
        /**
         * The failing response's {@code Retry-After} (seconds or HTTP-date) in
         * ms when the server sent it - the retry waits honor it; null otherwise.
         */
        public final Long retryAfterMs;
        public AiError(String providerId, String message, Integer status) {
            this(providerId, message, status, null);
        }
        public AiError(String providerId, String message, Integer status, Long retryAfterMs) {
            super(message);
            this.providerId = providerId;
            this.status = status;
            this.retryAfterMs = retryAfterMs;
        }
        public boolean retryable() {
            if (status == null) return true;
            int s = status;
            return s == 408 || s == 429 || s >= 500;
        }
    }

    /** Small option bundle for one streaming call. */
    public record StreamOptions(double temperature, int maxTokens, long timeoutMs) {
        public static StreamOptions defaults() { return new StreamOptions(0.4, 4096, 180_000); }
    }

    // ── FA5 native tool support ─────────────────────────────────────────────────

    /**
     * Providers that REJECTED the tool definitions once (per process): a
     * 400/422 whose message points at tools/parameters/schemas. After the mark,
     * chatBody drops the tools for this provider for the rest of the process -
     * the engine's JSON-in-text protocol keeps working untouched.
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> TOOLS_DISABLED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** true once this provider rejected tool definitions in this process. */
    public static boolean toolsDisabled(String providerId) {
        return providerId != null && Boolean.TRUE.equals(TOOLS_DISABLED.get(providerId));
    }

    /**
     * Marks the provider as tool-less for the rest of the process. Returns true
     * ONLY on the first mark - the caller's "retry once without tools" hinges on
     * it, so a second rejection can never loop.
     */
    public static boolean disableTools(String providerId) {
        return providerId != null && TOOLS_DISABLED.putIfAbsent(providerId, Boolean.TRUE) == null;
    }

    /**
     * Did the provider reject the TOOL DEFINITIONS themselves? Only a
     * 400/422 (contract) whose message names tools/functions/schemas/parameters
     * counts - every other 400 (context overflow, bad model…) must surface
     * untouched. The message is the provider's error text, never a body dump,
     * and never carries a key.
     */
    public static boolean looksLikeToolRejection(Integer status, String message) {
        if (status == null || message == null || message.isBlank()) return false;
        int s = status;
        if (s != 400 && s != 422) return false;
        String m = message.toLowerCase(Locale.ROOT);
        return m.contains("tool") || m.contains("function") || m.contains("schema")
                || m.contains("parameter");
    }

    /** Convenience for building message lists. */
    public static List<LlmMessage> messages(LlmMessage... msgs) { return List.of(msgs); }
}
