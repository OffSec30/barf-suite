package barfsuite.ai;

import barfsuite.agent.AgentJson;
import barfsuite.ui.Lang;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unified non-streaming chat.
 * Routes by the provider kind: native Anthropic (/messages, x-api-key +
 * anthropic-version 2023-06-01, system hoisted) or OpenAI-compatible
 * (/chat/completions, Bearer). The URL/body/auth/error helpers are shared
 * with AiStream.
 */
public final class AiClient {
    private AiClient() {}

    private static final long DEFAULT_TIMEOUT_MS = 120_000;
    private static final int DEFAULT_MAX_TOKENS = 4096;

    /** one HttpClient for the whole AI layer (connect 10s, undici's default). */
    static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** the same client forced to HTTP/1.1 - some CDNs reject our HTTP/2 POSTs. */
    static final HttpClient HTTP11 = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    /** unified chat - routes by the provider kind. Throws AiError. */
    public static String chat(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                              double temperature, int maxTokens) {
        return chat(p, messages, temperature, maxTokens, DEFAULT_TIMEOUT_MS, false);
    }

    /**
     * FA5 non-streaming chat that offers native tool definitions and returns the
     * full result: content, reasoning and the provider's structured tool calls
     * (choices[0].message.tool_calls or Anthropic content[].tool_use blocks).
     * Defensively, a 400/422 that clearly REJECTS the tool definitions retries
     * ONCE without them and marks the provider ({@link AiTypes#disableTools})
     * so no later call sends tools again in this process. Logs carry no body
     * and no keys.
     */
    public static AiTypes.StreamResult chatResult(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                  double temperature, int maxTokens, List<AiTypes.ToolDef> tools) {
        try {
            return chatResultOnce(p, messages, temperature, maxTokens, tools);
        } catch (AiTypes.AiError e) {
            if (tools != null && !tools.isEmpty()
                    && AiTypes.looksLikeToolRejection(e.status, e.getMessage())
                    && AiTypes.disableTools(p.id())) {
                barfsuite.core.Debug.log("ai '" + p.id()
                        + "' rejected the tool definitions (HTTP " + e.status + ") - retrying once without tools");
                return chatResultOnce(p, messages, temperature, maxTokens, null);
            }
            throw e;
        }
    }

    private static AiTypes.StreamResult chatResultOnce(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                                                       double temperature, int maxTokens, List<AiTypes.ToolDef> tools) {
        int cap = maxTokens > 0 ? maxTokens : DEFAULT_MAX_TOKENS;
        boolean isAnthropic = p.kind() == AiTypes.ProviderKind.ANTHROPIC;
        List<AiTypes.ToolDef> effective = tools == null || tools.isEmpty() || AiTypes.toolsDisabled(p.id())
                ? null : tools;
        Object payload = postJson(p.id(), joinUrl(p.baseUrl(), isAnthropic ? "/messages" : "/chat/completions"),
                chatHeaders(p, isAnthropic), chatBody(p, messages, temperature, cap, false, effective),
                DEFAULT_TIMEOUT_MS);
        Integer[] usage = AiStream.extractUsage(payload);
        return new AiTypes.StreamResult(extractContent(payload), extractReasoning(payload),
                usage[0], usage[1], nonStreamFinishReason(payload), AiClient.extractToolCalls(payload));
    }

    private static String chat(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                               double temperature, int maxTokens, long timeoutMs, boolean forceHttp11) {
        int cap = maxTokens > 0 ? maxTokens : DEFAULT_MAX_TOKENS;
        boolean isAnthropic = p.kind() == AiTypes.ProviderKind.ANTHROPIC;
        Object payload = postJson(p.id(), joinUrl(p.baseUrl(), isAnthropic ? "/messages" : "/chat/completions"),
                chatHeaders(p, isAnthropic), chatBody(p, messages, temperature, cap, false), timeoutMs, forceHttp11);
        return extractContent(payload);
    }

    /** embeddings (for RAG) - OpenAI-compatible protocol, always Bearer. */
    public static double[] embed(AiTypes.Provider p, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        // The embeddings endpoint needs an embeddings model - the chat model
        // usually 400s there, so the provider carries its own (preset default).
        body.put("model", p.embedModel());
        body.put("input", List.of(text));
        Map<String, String> headers = new LinkedHashMap<>();
        // No key configured → no header at all: the server's 401 is the honest
        // outcome, not a literal "Bearer null" leaking into the request.
        if (p.apiKey() != null && !p.apiKey().isEmpty())
            headers.put("authorization", "Bearer " + p.apiKey());
        Object payload = postJson(p.id(), joinUrl(p.baseUrl(), "/embeddings"), headers, body, 60_000);
        Object data = asMap(payload).get("data");
        if (!(data instanceof List<?> list)) {
            throw new AiTypes.AiError(p.id(),
                    Lang.t("Unexpected embeddings response from provider '", "Resposta de embeddings inesperada do provedor '")
                            + p.id() + "'", null);
        }
        // one input text → the first data[] vector. An item without an
        // embedding - or with an empty one, or no item at all - is a contract
        // breach, reported like any other unexpected response above: a vector
        // returned in silence would be scored by the RAG layer as a match
        // against everything.
        if (list.isEmpty()) {
            throw new AiTypes.AiError(p.id(),
                    Lang.t("Unexpected embeddings response from provider '", "Resposta de embeddings inesperada do provedor '")
                            + p.id() + "'", null);
        }
        for (Object d : list) {
            Object embedding = asMap(d).get("embedding");
            if (!(embedding instanceof List<?> vector) || vector.isEmpty()) {
                throw new AiTypes.AiError(p.id(),
                        Lang.t("Unexpected embeddings response from provider '", "Resposta de embeddings inesperada do provedor '")
                                + p.id() + "'", null);
            }
            double[] out = new double[vector.size()];
            for (int i = 0; i < vector.size(); i++) {
                // non-number element becomes 0
                out[i] = vector.get(i) instanceof Number num ? num.doubleValue() : 0;
            }
            return out;
        }
        // unreachable: a non-empty list always returns or throws above
        throw new AiTypes.AiError(p.id(),
                Lang.t("Unexpected embeddings response from provider '", "Resposta de embeddings inesperada do provedor '")
                        + p.id() + "'", null);
    }

    /** quick connectivity/credential probe: 16 tokens, 20s, temperature 0. */
    public static String ping(AiTypes.Provider p) {
        return ping(p, 0, 16, false);
    }

    /** Probe with explicit body/transport knobs - diagnosis for picky providers. */
    public static String ping(AiTypes.Provider p, double temperature, int maxTokens, boolean forceHttp11) {
        String result = chat(p, List.of(new AiTypes.LlmMessage("user", "Reply with only: ok")),
                temperature, maxTokens, 20_000, forceHttp11);
        String trimmed = result.trim();
        if (trimmed.length() > 40) trimmed = trimmed.substring(0, 40);
        return trimmed.isEmpty() ? "ok" : trimmed;
    }

    /** The provider's model catalogue (GET {base}/models), sorted by id. */
    public static List<String> models(AiTypes.Provider p) {
        Object payload = getJson(p.id(), joinUrl(p.baseUrl(), "/models"),
                chatHeaders(p, p.kind() == AiTypes.ProviderKind.ANTHROPIC), 30_000);
        Object data = payload instanceof Map<?, ?> m ? m.get("data") : payload;
        List<String> out = new ArrayList<>();
        if (data instanceof List<?> list) {
            for (Object d : list) {
                Object id = d instanceof Map<?, ?> m ? m.get("id") : d;
                if (id instanceof String s && !s.isBlank()) out.add(s);
            }
        }
        if (out.isEmpty()) throw new AiTypes.AiError(p.id(),
                Lang.t("No models in the response from provider '",
                        "Nenhum modelo na resposta do provedor '") + p.id() + "'", null);
        java.util.Collections.sort(out);
        return out;
    }

    // ---- request plumbing (shared with AiStream) --------------------------------

    /** auth headers per protocol; shared with AiStream. */
    static Map<String, String> chatHeaders(AiTypes.Provider p, boolean isAnthropic) {
        Map<String, String> headers = new LinkedHashMap<>();
        // No key configured → no credential header at all: the server's 401 is
        // the honest outcome, not a literal "Bearer null"/empty x-api-key.
        if (isAnthropic) {
            if (p.apiKey() != null && !p.apiKey().isEmpty()) headers.put("x-api-key", p.apiKey());
            headers.put("anthropic-version", "2023-06-01");
        } else if (p.apiKey() != null && !p.apiKey().isEmpty()) {
            headers.put("authorization", "Bearer " + p.apiKey());
        }
        return headers;
    }

    /** POST JSON body as-is when it is already a JSON String, else serialize the Map. */
    static String jsonOf(Object body) {
        return body instanceof String s ? s : AgentJson.value(body);
    }

    /** POST JSON with a wall-clock ceiling and failures translated to AiError. */
    static Object postJson(String providerId, String url, Map<String, String> headers,
                           Object body, long timeoutMs) {
        return postJson(providerId, url, headers, body, timeoutMs, false);
    }

    /**
     * POST JSON with a wall-clock ceiling and failures translated to AiError.
     * A10: retryable failures (429/5xx/connection) get up to
     * {@link AiTypes#RETRY_MAX_ATTEMPTS} attempts with exponential backoff,
     * honoring the server's {@code Retry-After} when it sends one; auth and
     * contract 4xx fail on the first try.
     */
    static Object postJson(String providerId, String url, Map<String, String> headers,
                           Object body, long timeoutMs, boolean forceHttp11) {
        // body arrives as ready-made JSON (chatBody) or as a Map (embed) - re-serializing
        // the String through AgentJson.value would double-encode it into "\"{\\\"model\\\"…}\"".
        String json = jsonOf(body);
        AiTypes.AiError lastFailure = null;
        for (int attempt = 0; attempt < AiTypes.RETRY_MAX_ATTEMPTS; attempt++) {
            if (attempt > 0) sleepBeforeRetry(providerId, "POST", url, attempt - 1, lastFailure);
            HttpRequest.Builder b = requestBuilder(providerId, url)
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("content-type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            headers.forEach(b::header);
            HttpResponse<String> response;
            try {
                response = (forceHttp11 ? HTTP11 : HTTP).send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                AiTypes.AiError err = networkError(providerId, e);
                if (!AiTypes.shouldRetry(attempt, err)) throw err;
                lastFailure = err;
                continue;
            }
            String text = response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logRequest("POST", providerId, url, json);
                AiTypes.AiError err = statusError(providerId, response.statusCode(), text,
                        response.headers().firstValue("retry-after").orElse(null));
                if (!AiTypes.shouldRetry(attempt, err)) throw err;
                lastFailure = err;
                continue;
            }
            Object payload = parseJson(text);
            if (payload == null) throw new AiTypes.AiError(providerId,
                    Lang.t("Non-JSON response from provider '", "Resposta não-JSON do provedor '") + providerId + "'", null);
            return payload;
        }
        throw lastFailure; // the loop only continues after a retryable failure
    }

    /**
     * GET JSON with a wall-clock ceiling and failures translated to AiError.
     * Same A10 retry policy as {@link #postJson}.
     */
    static Object getJson(String providerId, String url, Map<String, String> headers, long timeoutMs) {
        AiTypes.AiError lastFailure = null;
        for (int attempt = 0; attempt < AiTypes.RETRY_MAX_ATTEMPTS; attempt++) {
            if (attempt > 0) sleepBeforeRetry(providerId, "GET", url, attempt - 1, lastFailure);
            HttpRequest.Builder b = requestBuilder(providerId, url)
                    .timeout(Duration.ofMillis(timeoutMs))
                    .GET();
            headers.forEach(b::header);
            HttpResponse<String> response;
            try {
                response = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                AiTypes.AiError err = networkError(providerId, e);
                if (!AiTypes.shouldRetry(attempt, err)) throw err;
                lastFailure = err;
                continue;
            }
            String text = response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logRequest("GET", providerId, url, null);
                AiTypes.AiError err = statusError(providerId, response.statusCode(), text,
                        response.headers().firstValue("retry-after").orElse(null));
                if (!AiTypes.shouldRetry(attempt, err)) throw err;
                lastFailure = err;
                continue;
            }
            Object payload = parseJson(text);
            if (payload == null) throw new AiTypes.AiError(providerId,
                    Lang.t("Non-JSON response from provider '", "Resposta não-JSON do provedor '") + providerId + "'", null);
            return payload;
        }
        throw lastFailure; // the loop only continues after a retryable failure
    }

    /**
     * The wait between attempts of the non-streaming calls: abortable waits do
     * not exist here (no AbortHandle reaches this layer), so the sleep runs to
     * completion unless interrupted. The log carries the attempt, the status
     * class and the wait - never the response body and never a key.
     */
    private static void sleepBeforeRetry(String providerId, String method, String url,
                                         int failedAttemptIndex, AiTypes.AiError err) {
        long delayMs = AiTypes.retryDelayMillis(failedAttemptIndex, err);
        String reason = err.status != null ? "HTTP " + err.status : "connection failure";
        boolean honored = err.retryAfterMs != null && err.retryAfterMs > 0;
        barfsuite.core.Debug.log("ai '" + providerId + "' " + method + " " + url + " failed (" + reason
                + ") - attempt " + (failedAttemptIndex + 2) + "/" + AiTypes.RETRY_MAX_ATTEMPTS
                + " in " + delayMs + "ms" + (honored ? " (Retry-After)" : ""));
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw err; // interrupted while waiting: surface the last failure, do not retry
        }
    }

    /** The exact failing request (URL + body, never headers/auth) beside the response body. */
    private static void logRequest(String method, String providerId, String url, String body) {
        barfsuite.core.Debug.error("ai '" + providerId + "' " + method + " " + url
                + (body == null ? "" : " body: " + slice(body, 2000)), null);
    }

    /** chat body for both protocols; streaming forces stream + include_usage. */
    static String chatBody(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                           double temperature, int maxTokens, boolean stream) {
        return chatBody(p, messages, temperature, maxTokens, stream, null);
    }

    /**
     * chat body with FA5 native tool definitions. {@code tools} null/empty (or a
     * provider that rejected tool definitions once -
     * {@link AiTypes#toolsDisabled}) sends the plain body, so providers and test
     * stubs without tool support keep the JSON-in-text protocol untouched.
     */
    static String chatBody(AiTypes.Provider p, List<AiTypes.LlmMessage> messages,
                           double temperature, int maxTokens, boolean stream, List<AiTypes.ToolDef> tools) {
        boolean isAnthropic = p.kind() == AiTypes.ProviderKind.ANTHROPIC;
        Map<String, Object> body = new LinkedHashMap<>();
        boolean includeTools = tools != null && !tools.isEmpty() && !AiTypes.toolsDisabled(p.id());
        if (isAnthropic) {
            body.put("model", p.model());
            body.put("max_tokens", maxTokens);
            body.put("temperature", temperature);
            if (includeTools) {
                List<Map<String, Object>> defs = new ArrayList<>();
                for (AiTypes.ToolDef t : tools) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("name", t.name());
                    d.put("description", t.description() == null ? "" : t.description());
                    d.put("input_schema", schemaObject(t.jsonSchema()));
                    defs.add(d);
                }
                body.put("tools", defs);
            }
            // system hoisted: all system messages become ONE field at the top
            String system = "";
            List<Map<String, Object>> turns = new ArrayList<>();
            List<Map<String, Object>> toolResults = new ArrayList<>(); // consecutive tool results → ONE user turn
            for (AiTypes.LlmMessage m : messages) {
                if ("system".equals(m.role())) {
                    // a system message may carry null content; the rest of the
                    // body reads null as empty, and the hoist must not NPE on
                    // the isEmpty() below or when a second system message joins
                    String c = m.content() == null ? "" : m.content();
                    system = system.isEmpty() ? c : system + "\n\n" + c;
                    continue;
                }
                if ("tool".equals(m.role())) { // FA5: a tool result rides as a user tool_result block
                    Map<String, Object> tr = new LinkedHashMap<>();
                    tr.put("type", "tool_result");
                    tr.put("tool_use_id", m.toolCallId() == null ? "" : m.toolCallId());
                    tr.put("content", m.content() == null ? "" : m.content());
                    toolResults.add(tr);
                    continue;
                }
                if (!toolResults.isEmpty()) {
                    turns.add(Map.of("role", "user", "content", toolResults));
                    toolResults = new ArrayList<>();
                }
                if (m.hasToolCalls()) { // FA5: assistant turn with tool_use blocks
                    List<Map<String, Object>> blocks = new ArrayList<>();
                    if (m.content() != null && !m.content().isEmpty()) {
                        blocks.add(Map.of("type", "text", "text", m.content()));
                    }
                    for (AiTypes.ToolCall tc : m.toolCalls()) {
                        Map<String, Object> b = new LinkedHashMap<>();
                        b.put("type", "tool_use");
                        b.put("id", tc.id() == null ? "" : tc.id());
                        b.put("name", tc.name());
                        b.put("input", schemaObject(tc.argumentsJson()));
                        blocks.add(b);
                    }
                    turns.add(Map.of("role", "assistant", "content", blocks));
                } else {
                    turns.add(Map.of("role", m.role(), "content", m.content() == null ? "" : m.content()));
                }
            }
            if (!toolResults.isEmpty()) turns.add(Map.of("role", "user", "content", toolResults));
            if (!stream || !system.isEmpty()) body.put("system", system);
            if (stream) body.put("stream", true);
            body.put("messages", turns);
        } else {
            body.put("model", p.model());
            body.put("temperature", temperature);
            body.put("max_tokens", maxTokens);
            if (includeTools) {
                List<Map<String, Object>> defs = new ArrayList<>();
                for (AiTypes.ToolDef t : tools) {
                    Map<String, Object> fn = new LinkedHashMap<>();
                    fn.put("name", t.name());
                    fn.put("description", t.description() == null ? "" : t.description());
                    fn.put("parameters", schemaObject(t.jsonSchema()));
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("type", "function");
                    d.put("function", fn);
                    defs.add(d);
                }
                body.put("tools", defs);
                body.put("tool_choice", "auto");
            }
            if (stream) {
                body.put("stream", true);
                // without this, OpenAI-compatible providers (Together, OpenAI) never
                // send usage on the stream - the UI token counter stays at zero.
                Map<String, Object> so = new LinkedHashMap<>();
                so.put("include_usage", true);
                body.put("stream_options", so);
            }
            List<Map<String, Object>> msgs = new ArrayList<>();
            for (AiTypes.LlmMessage m : messages) {
                Map<String, Object> jm = new LinkedHashMap<>();
                jm.put("role", m.role());
                jm.put("content", m.content() == null ? "" : m.content());
                if (m.hasToolCalls()) { // FA5: assistant message with tool_calls
                    List<Map<String, Object>> tcs = new ArrayList<>();
                    for (AiTypes.ToolCall tc : m.toolCalls()) {
                        Map<String, Object> fn = new LinkedHashMap<>();
                        fn.put("name", tc.name());
                        fn.put("arguments", tc.argumentsJson() == null ? "{}" : tc.argumentsJson());
                        Map<String, Object> tcJson = new LinkedHashMap<>();
                        tcJson.put("id", tc.id() == null ? "" : tc.id());
                        tcJson.put("type", "function");
                        tcJson.put("function", fn);
                        tcs.add(tcJson);
                    }
                    jm.put("tool_calls", tcs);
                }
                if ("tool".equals(m.role()) && m.toolCallId() != null) { // FA5: result of one call
                    jm.put("tool_call_id", m.toolCallId());
                }
                msgs.add(jm);
            }
            body.put("messages", msgs);
        }
        return AgentJson.of(body);
    }

    /**
     * The ToolDef/arguments JSON string as a JSON OBJECT for the wire: providers
     * demand an object for parameters/input_schema/tool input, not a quoted
     * string. Unparseable or empty → an empty object schema (accepts anything).
     */
    private static Map<String, Object> schemaObject(String json) {
        Map<String, Object> v = json == null || json.isBlank() ? null : AgentJson.parseObject(json);
        return v == null ? Map.of() : v;
    }

    /** joinUrl: strips every trailing slash off the base before appending. */
    static String joinUrl(String base, String path) {
        // null base behaves like "" - the resulting relative URL is rejected as AiError
        return (base == null ? "" : base).replaceAll("/+$", "") + path;
    }

    /**
     * Request builder that translates a malformed base URL (raw characters,
     * relative/hostless after join) into the client's AiError - chat, embed and
     * models all build their request here, so a bad baseUrl never escapes as a
     * raw IllegalArgumentException or NPE.
     */
    private static HttpRequest.Builder requestBuilder(String providerId, String url) {
        URI uri;
        try {
            uri = URI.create(url);
            if (uri.getScheme() == null) throw new IllegalArgumentException("URL without scheme");
        } catch (IllegalArgumentException e) {
            throw new AiTypes.AiError(providerId,
                    Lang.t("Invalid base URL configured for provider '",
                            "URL base inválida configurada para o provedor '")
                            + providerId + "': " + slice(url, 200), null);
        }
        return HttpRequest.newBuilder(uri);
    }

    /** parse any JSON (object, array, literal) - null when the text is not valid JSON. */
    static Object parseJson(String text) {
        var v = AgentJson.parse(text);
        return v == null ? null : AgentJson.unwrap(v);
    }

    static AiTypes.AiError networkError(String providerId, Throwable t) {
        String msg = t.getMessage() != null ? t.getMessage() : String.valueOf(t);
        return new AiTypes.AiError(providerId,
                Lang.t("Network failure in provider '", "Falha de rede no provedor '") + providerId + "': " + msg, null);
    }

    static AiTypes.AiError statusError(String providerId, int status, String body) {
        return statusError(providerId, status, body, null);
    }

    /** Same, carrying the response's {@code Retry-After} header when present (A10 waits honor it). */
    static AiTypes.AiError statusError(String providerId, int status, String body, String retryAfterHeader) {
        long retryAfter = AiTypes.retryAfterMillis(retryAfterHeader);
        // the provider's own message ("not a valid model id", "invalid_api_key"…)
        // is what the operator needs; the raw body only when there is nothing to extract.
        String detail = serverMessage(body);
        if (detail == null || detail.isBlank()) detail = slice(body, 400);
        String hint = platformCodeHint(body);
        // The platform's own message often says the same thing the hint adds
        // ("overloaded" twice in a row read like a glitch): only the hint the
        // detail does not already carry is appended.
        if (!hint.isEmpty() && !detail.toLowerCase().contains(hint.toLowerCase().substring(0, Math.min(12, hint.length()))))
            detail = detail + " - " + hint;
        // full server body to the suite log - the UI clips, the log does not
        barfsuite.core.Debug.error("provider '" + providerId + "' HTTP " + status
                + " body: " + slice(body, 4000), null);
        return new AiTypes.AiError(providerId,
                Lang.t("Provider '", "Provedor '") + providerId
                        + Lang.t("' responded ", "' respondeu ") + status + ": " + slice(detail, 300), status,
                retryAfter < 0 ? null : retryAfter);
    }

    /**
     * A plain-language hint for the platform error codes seen in the wild:
     * Z.ai answers in a foreign language with numeric codes, and 1113 is the
     * one an operator needs to understand at a glance.
     */
    static String platformCodeHint(String body) {
        Object v = parseJson(body);
        if (!(v instanceof Map<?, ?> root)) return "";
        Object err = root.get("error");
        Object code = err instanceof Map<?, ?> m ? m.get("code") : null;
        return switch (String.valueOf(code)) {
            case "1113" -> Lang.t("your account has no balance/resource package for this model - check the plan in the provider's console",
                    "sua conta não tem saldo/pacote de recursos para este modelo - confira o plano no console do provedor");
            case "1211" -> Lang.t("unknown model id for this account",
                    "id de modelo desconhecido para esta conta");
            case "1305" -> Lang.t("the service is momentarily overloaded - the suite retries automatically",
                    "o serviço está momentaneamente sobrecarregado - o suite repete automaticamente");
            default -> "";
        };
    }

    /** The server's error text from the OpenAI/Anthropic shapes, or null. */
    static String serverMessage(String body) {
        Object v = parseJson(body);
        if (!(v instanceof Map<?, ?> root)) return null;
        Object err = root.get("error");
        if (err instanceof String s) return s;
        if (err instanceof Map<?, ?> m) {
            Object msg = m.get("message");
            if (msg instanceof String s) return s;
        }
        Object msg = root.get("message");
        return msg instanceof String s ? s : null;
    }

    static String slice(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max);
    }

    // ---- response extraction -----------------------------------------------------

    /**
     * FA5: the native tool calls of a non-stream payload - OpenAI
     * {@code choices[0].message.tool_calls[]} ({@code function.arguments} is a
     * JSON STRING) or Anthropic {@code content[]} blocks of type
     * {@code tool_use} ({@code input} is already an object). Empty when the
     * payload has none, which keeps every provider/stub without tool support on
     * the JSON-in-text protocol.
     */
    static List<AiTypes.ToolCall> extractToolCalls(Object payload) {
        Map<String, Object> p = asMap(payload);
        List<AiTypes.ToolCall> out = new ArrayList<>();
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Object tcs = asMap(asMap(list.get(0)).get("message")).get("tool_calls");
            if (tcs instanceof List<?> calls) {
                for (Object c : calls) {
                    Map<String, Object> cm = asMap(c);
                    Map<String, Object> fn = asMap(cm.get("function"));
                    if (!(fn.get("name") instanceof String name) || name.isBlank()) continue;
                    String argsJson;
                    if (fn.get("arguments") instanceof String s && !s.isBlank()) argsJson = s;
                    else if (fn.get("arguments") != null) argsJson = AgentJson.value(fn.get("arguments"));
                    else argsJson = "{}";
                    out.add(new AiTypes.ToolCall(cm.get("id") instanceof String id ? id : "",
                            name, argsJson));
                }
            }
            return out; // OpenAI shape - tool calls never ride anywhere else
        }
        Object content = p.get("content");
        if (content instanceof List<?> blocks) {
            for (Object b : blocks) {
                Map<String, Object> bm = asMap(b);
                if (!"tool_use".equals(bm.get("type"))) continue;
                if (!(bm.get("name") instanceof String name) || name.isBlank()) continue;
                String argsJson = bm.get("input") instanceof Map<?, ?> ? AgentJson.value(bm.get("input")) : "{}";
                out.add(new AiTypes.ToolCall(bm.get("id") instanceof String id ? id : "",
                        name, argsJson));
            }
        }
        return out;
    }

    /** GLM/DeepSeek providers answer in message.reasoning_content / message.reasoning. */
    private static String extractReasoning(Object payload) {
        Map<String, Object> p = asMap(payload);
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Map<String, Object> m = asMap(asMap(list.get(0)).get("message"));
            if (m.get("reasoning_content") instanceof String r) return r;
            if (m.get("reasoning") instanceof String r) return r;
        }
        return "";
    }

    /** choices[0].finish_reason (OpenAI shape) or the root stop_reason (Anthropic shape). */
    private static String nonStreamFinishReason(Object payload) {
        Map<String, Object> p = asMap(payload);
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Object fr = asMap(list.get(0)).get("finish_reason");
            return fr instanceof String s ? s : null;
        }
        return p.get("stop_reason") instanceof String s ? s : null;
    }

    /** OpenAI choices[0].message.content; fallback reasoning_content; Anthropic content[].text. */
    private static String extractContent(Object payload) {
        Map<String, Object> p = asMap(payload);
        Object choices = p.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Map<String, Object> message = asMap(asMap(list.get(0)).get("message"));
            Object content = message.get("content");
            // reasoning models served via OpenAI-compatible (GLM, DeepSeek-R1 on
            // Together) may return the text in reasoning_content.
            if (content instanceof String s && !s.isEmpty()) return s;
            if (message.get("reasoning_content") instanceof String rc) return rc;
        }
        Object content = p.get("content");
        if (content instanceof List<?> parts) {
            StringBuilder sb = new StringBuilder();
            for (Object part : parts) {
                if (asMap(part).get("text") instanceof String t) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(t);
                }
            }
            if (sb.length() > 0) return sb.toString();
        }
        return "";
    }

    static Map<String, Object> asMap(Object v) {
        return v instanceof Map<?, ?> m ? castMap(m) : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) { return (Map<String, Object>) m; }
}
