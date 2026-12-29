package barfsuite.ai;

import barfsuite.agent.AgentJson;
import barfsuite.ui.Lang;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Unified SSE streaming for both provider kinds:
 * emits chunks per channel - 'thought' (model
 * reasoning when the provider exposes it) and 'text' (final content) - and
 * accumulates the full result. Channel 'thought': OpenAI-compatible uses
 * delta.reasoning_content / delta.reasoning (GLM/DeepSeek style, also the
 * parts-style arrays); Anthropic uses thinking_delta.
 *
 * Abort on the JDK: cancelling the CompletableFuture plus closing the body
 * stream unblocks the blocking read() - no Electron fetch race needed. Both
 * clocks (wall-clock and inactivity) and the operator abort kill the connection
 * through the same path, and the reader loop translates the outcome.
 */
public final class AiStream {
    private AiStream() {}

    private static final long DEFAULT_TIMEOUT_MS = 180_000;
    private static final long DEFAULT_IDLE_MS = 120_000;
    private static final int DEFAULT_MAX_TOKENS = 4096;

    /**
     * Streaming chat without tool definitions (compat). Calls onChunk for every
     * delta. Throws AiError (status 408 = idle/wall timeout); a plain
     * RuntimeException on operator abort.
     */
    public static AiTypes.StreamResult chatStream(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                  AiTypes.StreamOptions opts, Consumer<AiTypes.StreamChunk> onChunk,
                                                  AiApi.AbortHandle abort) {
        return chatStream(p, messages, opts, onChunk, abort, null);
    }

    /**
     * FA5 streaming chat that OFFERS native tool definitions: the SSE deltas
     * carrying tool-call fragments accumulate invisibly (never on the text
     * channel) and surface complete in {@code StreamResult.toolCalls}. The text
     * channel keeps its meaning, so providers/stubs that never emit tool calls
     * keep the JSON-in-text protocol intact.
     *
     * <p>Defensive fallback: a 400/422 whose message clearly REJECTS the tool
     * definitions retries ONCE without them and marks the provider
     * ({@link AiTypes#disableTools}) so the rest of the process never sends
     * tools to it again. The log line carries the provider id and status -
     * never a body and never a key.
     */
    public static AiTypes.StreamResult chatStream(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                  AiTypes.StreamOptions opts, Consumer<AiTypes.StreamChunk> onChunk,
                                                  AiApi.AbortHandle abort, List<AiTypes.ToolDef> tools) {
        List<AiTypes.ToolDef> effective = tools == null || tools.isEmpty() ? null : tools;
        try {
            return chatStreamOnce(p, messages, opts, onChunk, abort, effective);
        } catch (AiTypes.AiError e) {
            if (effective != null && AiTypes.looksLikeToolRejection(e.status, e.getMessage())
                    && AiTypes.disableTools(p.id())) {
                barfsuite.core.Debug.log("ai '" + p.id()
                        + "' rejected the tool definitions (HTTP " + e.status + ") - retrying once without tools");
                return chatStreamOnce(p, messages, opts, onChunk, abort, null);
            }
            throw e;
        }
    }

    private static AiTypes.StreamResult chatStreamOnce(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                       AiTypes.StreamOptions opts, Consumer<AiTypes.StreamChunk> onChunk,
                                                       AiApi.AbortHandle abort, List<AiTypes.ToolDef> tools) {
        AiTypes.StreamOptions o = opts != null ? opts : AiTypes.StreamOptions.defaults();
        long timeoutMs = o.timeoutMs() > 0 ? o.timeoutMs() : DEFAULT_TIMEOUT_MS;
        int maxTokens = o.maxTokens() > 0 ? o.maxTokens() : DEFAULT_MAX_TOKENS;
        boolean isAnthropic = p.kind() == AiTypes.ProviderKind.ANTHROPIC;
        String url = AiClient.joinUrl(p.baseUrl(), isAnthropic ? "/messages" : "/chat/completions");

        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        AiClient.chatBody(p, messages, o.temperature(), maxTokens, true, tools), StandardCharsets.UTF_8));
        AiClient.chatHeaders(p, isAnthropic).forEach(rb::header);

        // dedicated watchdog: two clocks cancel the request when they fire
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ai-stream-watchdog");
            t.setDaemon(true);
            return t;
        });
        CompletableFuture<HttpResponse<InputStream>> future =
                AiClient.HTTP.sendAsync(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
        AtomicReference<AiTypes.AiError> pending = new AtomicReference<>();
        AtomicBoolean done = new AtomicBoolean(false);
        AtomicReference<InputStream> bodyRef = new AtomicReference<>();
        AtomicReference<ScheduledFuture<?>> idleRef = new AtomicReference<>();

        // kill the connection both ways: cancel (connect phase) and close of the
        // body stream (read phase) - the blocking read() wakes with an IOException
        Runnable kill = () -> {
            InputStream s = bodyRef.get();
            if (s != null) {
                try { s.close(); } catch (IOException ignore) { /* already closed */ }
            }
            future.cancel(true);
        };
        // two clocks: total ceiling (wall-clock) and INACTIVITY - dead connections
        // stay absolutely silent between chunks; without a chunk for idleMs, abort
        // with AiError 408 so the turn's retry acts instead of hanging the wall clock.
        long idleMs = Math.min(timeoutMs, DEFAULT_IDLE_MS);
        Runnable idleFire = () -> {
            if (done.get()) return;
            pending.compareAndSet(null, new AiTypes.AiError(p.id(),
                    Lang.t("Provider '", "Provedor '") + p.id()
                            + Lang.t("' stream had no chunks for ", "' sem chunks por ") + (idleMs / 1000)
                            + "s" + Lang.t(" - connection stuck (idle).", " - conexão travada (inatividade)."), 408));
            kill.run();
        };
        Runnable wallFire = () -> {
            if (done.get()) return;
            pending.compareAndSet(null, new AiTypes.AiError(p.id(),
                    Lang.t("Provider '", "Provedor '") + p.id()
                            + Lang.t("' stream exceeded the cap of ", "' excedeu o teto de ") + (timeoutMs / 1000)
                            + "s" + Lang.t(" (context prefill may be long).", " (prefill do contexto pode estar longo)."), 408));
            kill.run();
        };
        // the operator's stop must not wait for the next chunk or for the idle
        // clock: a light watcher closes the stream the moment the abort flips,
        // so stop lands in well under a second whatever the provider is doing.
        watchdog.scheduleWithFixedDelay(() -> {
            if (!done.get() && abort != null && abort.aborted()) kill.run();
        }, 150, 150, TimeUnit.MILLISECONDS);
        // re-armed after every received chunk
        Runnable armIdle = () -> {
            ScheduledFuture<?> old = idleRef.get();
            if (old != null) old.cancel(false);
            idleRef.set(watchdog.schedule(idleFire, idleMs, TimeUnit.MILLISECONDS));
        };

        InputStream in = null;
        // the wall clock is armed once, here: it is the whole turn's ceiling,
        // while the idle clock below re-arms after every chunk. Both ride on
        // the same watchdog, so the shutdownNow in the finally cancels the two
        // together and neither clock can outlive the turn.
        watchdog.schedule(wallFire, timeoutMs, TimeUnit.MILLISECONDS);
        armIdle.run(); // covers the connection wait + the first chunk
        try {
            HttpResponse<InputStream> response;
            try {
                response = future.join();
            } catch (CompletionException e) {
                throw mapConnectFailure(p, abort, pending, e);
            }
            in = response.body();
            bodyRef.set(in);
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                String text = readAll(p, abort, pending, timeoutMs, in);
                // the Retry-After header rides on the error so the engine's retry
                // waits (AgentSessionManager) can honor it
                throw AiClient.statusError(p.id(), status, text,
                        response.headers().firstValue("retry-after").orElse(null));
            }

            String contentType = response.headers().firstValue("content-type").orElse("");
            if (!contentType.contains("text/event-stream")) {
                // provider ignored stream:true - single JSON response
                ScheduledFuture<?> idle = idleRef.get();
                if (idle != null) idle.cancel(false);
                String text = readAll(p, abort, pending, timeoutMs, in);
                Object payload = AiClient.parseJson(text);
                if (payload == null) {
                    throw new AiTypes.AiError(p.id(),
                            Lang.t("Non-JSON response from provider '", "Resposta não-JSON do provedor '") + p.id() + "'", null);
                }
                String content = extractNonStreamContent(payload);
                String reasoning = extractNonStreamReasoning(payload);
                if (!content.isEmpty()) onChunk.accept(new AiTypes.StreamChunk("text", content));
                if (!reasoning.isEmpty()) onChunk.accept(new AiTypes.StreamChunk("thought", reasoning));
                Integer[] usage = extractUsage(payload);
                // FA5: the single-JSON fallback still carries native tool calls
                return new AiTypes.StreamResult(content, reasoning, usage[0], usage[1],
                        extractNonStreamFinishReason(payload), AiClient.extractToolCalls(payload));
            }

            // ---- SSE body ----
            Acc acc = new Acc();
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
            StringBuilder buffer = new StringBuilder();
            List<String> dataLines = new ArrayList<>();
            byte[] buf = new byte[8192];
            boolean finished = false;
            while (!finished) {
                // belt and suspenders: if the operator abort fired, leave now - even
                // if the network stack keeps delivering buffered chunks.
                if (abort != null && abort.aborted()) {
                    kill.run();
                    throw new RuntimeException("stream aborted");
                }
                int n;
                try {
                    n = in.read(buf);
                } catch (IOException e) {
                    // the watchdog or the operator closed the stream underneath: translate
                    throw mapReadFailure(p, abort, pending, timeoutMs, e);
                }
                if (n < 0) break;
                try {
                    buffer.append(dec.decode(ByteBuffer.wrap(buf, 0, n)));
                } catch (CharacterCodingException e) {
                    throw new IllegalStateException("utf-8 decode failed", e); // unreachable with REPLACE
                }
                // normalize CRLF: the SSE spec closes events with \r\n\r\n - accepting
                // only \n\n hung the whole stream (zero chunks) until the timeout on
                // CRLF-strict providers.
                for (int i = buffer.indexOf("\r\n"); i >= 0; i = buffer.indexOf("\r\n", i)) buffer.deleteCharAt(i);
                int boundary;
                while ((boundary = buffer.indexOf("\n\n")) >= 0) {
                    String rawEvent = buffer.substring(0, boundary);
                    buffer.delete(0, boundary + 2);
                    for (String line : rawEvent.split("\n", -1)) {
                        if (line.startsWith("data:")) {
                            String d = line.substring(5).trim();
                            if (!d.isEmpty()) dataLines.add(d);
                        }
                    }
                    // spec SSE: one event can split its payload across MULTIPLE data:
                    // lines - they CONCATENATE with \n.
                    String payload = String.join("\n", dataLines);
                    dataLines.clear();
                    if (!payload.isEmpty()) {
                        finished = handleEvent(p, isAnthropic, payload, acc, onChunk, armIdle);
                    }
                }
            }
            if (!finished) {
                // flush what is left: the last event may arrive without the final \n\n
                String rest = buffer.toString().trim();
                if (rest.startsWith("data:")) {
                    String d = rest.substring(5).trim();
                    if (!d.isEmpty()) dataLines.add(d);
                }
                String payload = String.join("\n", dataLines);
                if (!payload.isEmpty()) handleEvent(p, isAnthropic, payload, acc, onChunk, armIdle);
            }
            return new AiTypes.StreamResult(acc.content.toString(), acc.reasoning.toString(),
                    acc.inputTokens, acc.outputTokens, acc.finishReason, acc.toolCalls());
        } finally {
            // turn over (normal, error or abort): the watchdog (both clocks, idle
            // and wall) must not linger and the connection is released - without
            // close, the provider SSE socket stays open.
            done.set(true);
            watchdog.shutdownNow();
            if (in != null) {
                try { in.close(); } catch (IOException ignore) { /* best-effort close */ }
            }
            future.cancel(true);
        }
    }

    // ---- stream state accumulator ------------------------------------------------

    private static final class Acc {
        final StringBuilder content = new StringBuilder();
        final StringBuilder reasoning = new StringBuilder();
        Integer inputTokens;
        Integer outputTokens;
        String finishReason;
        /** FA5: native tool calls by index - OpenAI delta.tool_calls / Anthropic block index. */
        final Map<Integer, ToolAcc> toolAccs = new LinkedHashMap<>();

        /** Complete calls, ordered by index; fragments with no name are dropped. */
        List<AiTypes.ToolCall> toolCalls() {
            List<AiTypes.ToolCall> out = new ArrayList<>();
            new TreeMap<>(toolAccs).values().forEach(t -> {
                if (!t.name.isEmpty()) {
                    out.add(new AiTypes.ToolCall(t.id, t.name.toString(),
                            t.args.isEmpty() ? "{}" : t.args.toString()));
                }
            });
            return out;
        }
    }

    /** FA5 accumulator for ONE native tool call - id/name/args arrive as fragments across deltas. */
    private static final class ToolAcc {
        String id = "";
        final StringBuilder name = new StringBuilder();
        final StringBuilder args = new StringBuilder();
    }

    /** The provider's block/delta index (absent → 0). */
    private static int indexOf(Map<String, Object> pm) {
        return pm.get("index") instanceof Number n ? n.intValue() : 0;
    }

    /** process one 'data:' payload; returns true when the stream is over ([DONE]). */
    private static boolean handleEvent(AiTypes.Provider p, boolean isAnthropic, String dataLine, Acc acc,
                                       Consumer<AiTypes.StreamChunk> onChunk, Runnable armIdle) {
        if ("[DONE]".equals(dataLine)) return true;
        Object payload = AiClient.parseJson(dataLine);
        if (payload == null) return false; // non-JSON line: skip
        Map<String, Object> pm = AiClient.asMap(payload);

        if (isAnthropic) {
            String type = str(pm.get("type"));
            if ("message_start".equals(type)) {
                acc.inputTokens = extractUsage(payload)[0];
            } else if ("content_block_start".equals(type)) {
                // FA5: a tool_use block opens here - id/name arrive whole, the
                // input may arrive COMPLETE on this event or fragment later
                // through input_json_delta deltas (same block index).
                Map<String, Object> block = AiClient.asMap(pm.get("content_block"));
                if ("tool_use".equals(str(block.get("type")))) {
                    AiStream.ToolAcc t = new ToolAcc();
                    String id = str(block.get("id"));
                    if (id != null) t.id = id;
                    String name = str(block.get("name"));
                    if (name != null && !name.isEmpty()) t.name.append(name);
                    if (block.get("input") instanceof Map<?, ?> in && !in.isEmpty()) {
                        t.args.append(AgentJson.value(in));
                    }
                    acc.toolAccs.put(indexOf(pm), t);
                    armIdle.run();
                }
            } else if ("content_block_delta".equals(type)) {
                Map<String, Object> delta = AiClient.asMap(pm.get("delta"));
                String dt = str(delta.get("type"));
                if ("text_delta".equals(dt) && delta.get("text") instanceof String t && !t.isEmpty()) {
                    acc.content.append(t);
                    onChunk.accept(new AiTypes.StreamChunk("text", t));
                    armIdle.run();
                } else if ("thinking_delta".equals(dt) && delta.get("thinking") instanceof String th && !th.isEmpty()) {
                    acc.reasoning.append(th);
                    onChunk.accept(new AiTypes.StreamChunk("thought", th));
                    armIdle.run();
                } else if ("input_json_delta".equals(dt)) {
                    // FA5: tool arguments fragment - accumulated silently; the
                    // text channel never sees them (and the idle clock re-arms:
                    // an args-only stream must not trip the inactivity abort).
                    AiStream.ToolAcc t = acc.toolAccs.get(indexOf(pm));
                    if (t == null) {
                        t = new ToolAcc();
                        acc.toolAccs.put(indexOf(pm), t);
                    }
                    if (delta.get("partial_json") instanceof String pj && !pj.isEmpty()) t.args.append(pj);
                    armIdle.run();
                }
            } else if ("message_delta".equals(type)) {
                Integer out = extractUsage(payload)[1];
                if (out != null) acc.outputTokens = out;
                String stopReason = str(AiClient.asMap(pm.get("delta")).get("stop_reason"));
                if (stopReason != null) {
                    // 'max_tokens' = cut by the ceiling; 'end_turn'/'stop_sequence' = natural.
                    acc.finishReason = "max_tokens".equals(stopReason) ? "length" : stopReason;
                }
            }
            return false;
        }

        // OpenAI-compatible: delta via choices[0].
        Object choices = pm.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Map<String, Object> first = AiClient.asMap(list.get(0));
            // finish_reason arrives on the final chunk (empty delta) - the only way to
            // know the answer was CUT by the ceiling ('length') instead of ending.
            String fr = str(first.get("finish_reason"));
            if (fr != null) acc.finishReason = fr;
            Map<String, Object> d = AiClient.asMap(first.get("delta"));
            Object rc = d.get("reasoning_content");
            // reasoning_content (string or parts-array) takes priority over reasoning
            String think = joinPartsDelta(rc instanceof String || rc instanceof List ? rc : d.get("reasoning"));
            if (think != null && !think.isEmpty()) {
                acc.reasoning.append(think);
                onChunk.accept(new AiTypes.StreamChunk("thought", think));
                armIdle.run();
            }
            String textDelta = joinPartsDelta(d.get("content"));
            if (textDelta != null && !textDelta.isEmpty()) {
                acc.content.append(textDelta);
                onChunk.accept(new AiTypes.StreamChunk("text", textDelta));
                armIdle.run();
            }
            // FA5: native tool-call fragments - id/name on the first delta of the
            // index, arguments in pieces after. Accumulated per index and NEVER
            // published on the text channel (the JSON-in-text path stays clean).
            Object tcs = d.get("tool_calls");
            if (tcs instanceof List<?> calls) {
                for (Object c : calls) {
                    Map<String, Object> cm = AiClient.asMap(c);
                    int idx = cm.get("index") instanceof Number n ? n.intValue() : 0;
                    AiStream.ToolAcc t = acc.toolAccs.computeIfAbsent(idx, k -> new ToolAcc());
                    if (cm.get("id") instanceof String id && !id.isEmpty() && t.id.isEmpty()) t.id = id;
                    Map<String, Object> fn = AiClient.asMap(cm.get("function"));
                    if (fn.get("name") instanceof String n && !n.isEmpty() && t.name.isEmpty()) t.name.append(n);
                    if (fn.get("arguments") instanceof String a && !a.isEmpty()) t.args.append(a);
                    armIdle.run();
                }
            }
        }
        if (pm.get("usage") != null) {
            Integer[] usage = extractUsage(payload);
            if (usage[0] != null) acc.inputTokens = usage[0];
            if (usage[1] != null) acc.outputTokens = usage[1];
        }
        return false;
    }

    // ---- helpers -----------------------------------------------------------------

    private static String str(Object v) { return v instanceof String s ? s : null; }

    /** string OR array of parts [{type:'text',text:'…'},…] (OpenRouter/Gemini-compat). */
    private static String joinPartsDelta(Object v) {
        if (v instanceof String s) return s;
        if (v instanceof List<?> parts) {
            StringBuilder sb = new StringBuilder();
            for (Object part : parts) {
                if (AiClient.asMap(part).get("text") instanceof String t) sb.append(t);
            }
            return sb.length() > 0 ? sb.toString() : null;
        }
        return null;
    }

    /** prompt_tokens ?? input_tokens, completion_tokens ?? output_tokens - finite numbers only. */
    static Integer[] extractUsage(Object payload) {
        Map<String, Object> u = AiClient.asMap(AiClient.asMap(payload).get("usage"));
        Integer input = num(u.get("prompt_tokens"));
        if (input == null) input = num(u.get("input_tokens"));
        Integer output = num(u.get("completion_tokens"));
        if (output == null) output = num(u.get("output_tokens"));
        return new Integer[] { input, output };
    }

    private static Integer num(Object v) {
        if (v instanceof Double d) return Double.isFinite(d) ? (int) Math.round(d) : null;
        if (v instanceof Float f) return Float.isFinite(f) ? (int) Math.round(f) : null;
        if (v instanceof Number n) return (int) Math.round(n.doubleValue());
        return null;
    }

    // ---- non-stream fallback -----------------------------------------------------

    /** GLM/DeepSeek providers return the reasoning in message.reasoning_content
     *  (sometimes message.reasoning) - without this the thought channel stayed empty. */
    private static String extractNonStreamReasoning(Object payload) {
        Map<String, Object> p = AiClient.asMap(payload);
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Map<String, Object> m = AiClient.asMap(AiClient.asMap(list.get(0)).get("message"));
            if (m.get("reasoning_content") instanceof String r) return r;
            if (m.get("reasoning") instanceof String r) return r;
        }
        return "";
    }

    private static String extractNonStreamFinishReason(Object payload) {
        Map<String, Object> p = AiClient.asMap(payload);
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Object fr = AiClient.asMap(list.get(0)).get("finish_reason");
            return fr instanceof String s ? s : null;
        }
        return null;
    }

    private static String extractNonStreamContent(Object payload) {
        Map<String, Object> p = AiClient.asMap(payload);
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Object c = AiClient.asMap(AiClient.asMap(list.get(0)).get("message")).get("content");
            if (c instanceof String s) return s;
        }
        Object content = p.get("content");
        if (content instanceof List<?> parts) {
            StringBuilder sb = new StringBuilder();
            for (Object part : parts) {
                if (AiClient.asMap(part).get("text") instanceof String t) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(t);
                }
            }
            if (sb.length() > 0) return sb.toString();
        }
        return "";
    }

    // ---- failure mapping -----------------------------------------------------------

    /** connect/headers phase: raw operator abort, idle pending, else network. */
    private static RuntimeException mapConnectFailure(AiTypes.Provider p, AiApi.AbortHandle abort,
                                                      AtomicReference<AiTypes.AiError> pending, Throwable t) {
        if (abort != null && abort.aborted()) return new RuntimeException("stream aborted");
        AiTypes.AiError pend = pending.get();
        if (pend != null) return pend;
        return AiClient.networkError(p.id(), unwrap(t));
    }

    /** read phase: raw abort; watchdog pending (idle/wall); else network. */
    private static RuntimeException mapReadFailure(AiTypes.Provider p, AiApi.AbortHandle abort,
                                                   AtomicReference<AiTypes.AiError> pending, long timeoutMs,
                                                   Throwable t) {
        if (abort != null && abort.aborted()) return new RuntimeException("stream aborted");
        AiTypes.AiError pend = pending.get();
        if (pend != null) return pend;
        Throwable cause = unwrap(t);
        if (cause instanceof HttpTimeoutException) return wallError(p, timeoutMs);
        if (cause instanceof CancellationException) return new RuntimeException("stream aborted");
        return AiClient.networkError(p.id(), cause);
    }

    private static AiTypes.AiError wallError(AiTypes.Provider p, long timeoutMs) {
        return new AiTypes.AiError(p.id(),
                Lang.t("Provider '", "Provedor '") + p.id()
                        + Lang.t("' stream exceeded the cap of ", "' excedeu o teto de ") + (timeoutMs / 1000)
                        + "s" + Lang.t(" (context prefill may be long).", " (prefill do contexto pode estar longo)."), 408);
    }

    private static Throwable unwrap(Throwable t) {
        while ((t instanceof CompletionException || t instanceof IllegalStateException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    private static String readAll(AiTypes.Provider p, AiApi.AbortHandle abort,
                                  AtomicReference<AiTypes.AiError> pending, long timeoutMs, InputStream in) {
        try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw mapReadFailure(p, abort, pending, timeoutMs, e);
        }
    }
}
