package barfsuite.ai;

import java.util.List;
import java.util.function.Consumer;

/**
 * The AI layer's contract:

 *
 * Ported behaviors that MUST survive the port:
 * - Anthropic native Messages API vs OpenAI-compatible /chat/completions.
 * - SSE parsing tolerant of CRLF and multi-line data events; flush trailing buffer.
 * - Dual channels: provider reasoning (reasoning_content / thinking_delta) streams
 *   as "thought", the answer as "text".
 * - Two clocks: wall-clock timeout AND an inactivity timer that aborts on silence
 *   (AiError status 408) because dead SSE connections stay quiet.
 * - stream_options.include_usage forced on OpenAI-compatible so token counts arrive.
 * - Non-stream fallback when a provider ignores stream:true.
 * - finishReason "length" surfaced so the engine can retry with a doubled budget.
 * - GLM rescue lives in the ENGINE, not here: empty content with a reasoning body.
 */
public final class AiApi {
    private AiApi() {}

    /** Non-streaming chat. Hoists system messages for Anthropic. Throws AiError. */
    public static String chat(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                              double temperature, int maxTokens) {
        return AiClient.chat(p, messages, temperature, maxTokens);
    }

    /**
     * Streaming chat. Calls onChunk for every delta ("thought" or "text" channel).
     * Returns the final StreamResult. Abort via the returned Abort handle or the
     * options' timeout clocks. Throws AiError (status 408 = idle timeout).
     */
    public static AiTypes.StreamResult chatStream(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                  AiTypes.StreamOptions opts, Consumer<AiTypes.StreamChunk> onChunk,
                                                  AbortHandle abort) {
        return AiStream.chatStream(p, messages, opts, onChunk, abort);
    }

    /**
     * FA5 streaming chat that OFFERS native tool definitions: fragments of the
     * provider's tool calls accumulate in the layer and surface complete in
     * {@code StreamResult.toolCalls} - empty result for providers/stubs without
     * tool support, which keeps the JSON-in-text protocol in charge. A provider
     * that rejects the definitions (400/422) retries once without them and is
     * remembered for the process.
     */
    public static AiTypes.StreamResult chatStream(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                  AiTypes.StreamOptions opts, Consumer<AiTypes.StreamChunk> onChunk,
                                                  AbortHandle abort, List<AiTypes.ToolDef> tools) {
        return AiStream.chatStream(p, messages, opts, onChunk, abort, tools);
    }

    /**
     * FA5 non-streaming chat with tool definitions: content plus the provider's
     * structured tool calls ({@code StreamResult.toolCalls}). Same defensive
     * one-shot fallback to a tools-less request.
     */
    public static AiTypes.StreamResult chatResult(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                  double temperature, int maxTokens, List<AiTypes.ToolDef> tools) {
        return AiClient.chatResult(p, messages, temperature, maxTokens, tools);
    }

    /** OpenAI /embeddings protocol against the given provider (used by RAG). */
    public static double[] embed(AiTypes.Provider p, String text) {
        return AiClient.embed(p, text);
    }

    /** Tiny connectivity/credential probe: "Reply with only: ok", 16 tokens, temp 0. */
    public static String ping(AiTypes.Provider p) {
        return AiClient.ping(p);
    }

    /** Probe with explicit temperature/max_tokens/transport - for provider diagnosis. */
    public static String probe(AiTypes.Provider p, double temperature, int maxTokens, boolean forceHttp11) {
        return AiClient.ping(p, temperature, maxTokens, forceHttp11);
    }

    /** The provider's model catalogue (GET {base}/models), sorted. Throws AiError. */
    public static List<String> models(AiTypes.Provider p) {
        return AiClient.models(p);
    }

    /** Cancellation handle for an in-flight stream (wired to a UI "parar" button). */
    public interface AbortHandle { void abort(); boolean aborted(); static AbortHandle create() { return new AbortHandle() {
        private volatile boolean done;
        public void abort() { done = true; }
        public boolean aborted() { return done; }
    }; } }
}
