package barfsuite.agent;

import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tool registry + execution pipeline: result budgets and UTF-8 safe slicing.
 *
 * Pipeline order (fixed):
 *  1. ask_user deletes "answers" from the model-supplied args (no self-answering);
 *  2. unknown tool → error listing valid names;
 *  3. allowlist check → OUTSIDE-ALLOWLIST error observation;
 *  4. permission gate: mode autoAllow emits permission.lifecycle resolved allow
 *     (audit only); otherwise requested (args + derived target host attached so
 *     the operator's card shows WHAT is being approved) → gate.request blocks →
 *     resolved allow (+ signed allowAlways "tool|host") or resolved deny →
 *     "PERMISSION DENIED" observation;
 *  5. strict runtime validation of args against the tool's schema;
 *  6. execution raced against spec.timeoutMs (0 = unbounded) honoring env.abort();
 *     AgentToolModel.ElicitationNeeded → elicitationGate().ask → re-run with
 *     runtime-injected answers under the SAME timeout;
 *  7. result budgeting (byte-exact UTF-8 truncation, honest suffix);
 *  8. tool.lifecycle scheduled/started/completed|failed with durationMs.
 */
public final class AgentToolRegistry {

    private AgentToolRegistry() {}

    // ── build ───────────────────────────────────────────────────────────────────

    /**
     * Builds the tool registry for one session: the 21 builtin tools (browser
     * tools only when browserEnabled) against the Barf Suite bridge. Installs
     * the intercept presenter once (composite over the operator UI's presenter).
     * A caller-supplied AgentHosts wins; null → a fresh BarfSuiteHosts(ctx).
     */
    public static Map<String, AgentPipeline.RegisteredTool> build(AgentHosts hosts, AgentRuntimeSupport support,
                                                                  SuiteContext ctx, List<String> scopeHosts,
                                                                  boolean browserEnabled) {
        AgentHosts h = hosts != null ? hosts : new BarfSuiteHosts(ctx);
        if (h instanceof BarfSuiteHosts oh) oh.installBridges();
        LinkedHashMap<String, AgentPipeline.RegisteredTool> registry = new LinkedHashMap<>();
        for (AgentPipeline.RegisteredTool t : BuiltinTools.create(h, support, scopeHosts, browserEnabled)) {
            registry.put(t.spec().name(), t);
        }
        return registry;
    }

    // ── execution pipeline ───────────────────────────────────────────────────

    public static String executeToolPipeline(String toolCallId, String toolName,
                                             Map<String, Object> args, AgentPipeline.Env env) {
        // 2-pass elicitation: `answers` belongs to the RUNTIME - the model cannot
        // pre-seed it into the args. The runtime injects it on the 2nd pass.
        Map<String, Object> callArgs = new LinkedHashMap<>();
        if (args != null) callArgs.putAll(args);
        if (AgentToolModel.ASK_USER_TOOL.equals(toolName)) callArgs.remove("answers");

        Map<String, Object> scheduled = lifecycle(toolCallId, toolName, "scheduled");
        scheduled.put("input", callArgs);
        emit(env, AgentEventModel.TOOL_LIFECYCLE, scheduled);

        AgentPipeline.RegisteredTool entry = env.catalog().get(toolName);
        if (entry == null) {
            fail(env, toolCallId, toolName, "unknown tool");
            return "Error: tool '" + toolName + "' does not exist. Valid tools: "
                    + String.join(", ", env.catalog().keySet()) + ".";
        }
        if (!env.allowlist().contains(toolName)) {
            fail(env, toolCallId, toolName, "outside the template's allowlist");
            return "Error: tool '" + toolName + "' is not in this template's allowlist ("
                    + (env.allowlist().isEmpty() ? "empty" : String.join(", ", env.allowlist())) + ").";
        }

        Map<String, Object> started = lifecycle(toolCallId, toolName, "started");
        started.put("input", callArgs);
        emit(env, AgentEventModel.TOOL_LIFECYCLE, started);

        // ── Permission gate (deny before executing) ──
        AgentToolModel.ToolSpec spec = entry.spec();
        boolean needsApproval = spec.needsApproval();
        // Signed check: "tool|host" first, then the legacy tool-only entry.
        boolean inAlways = inAlways(toolName, callArgs, spec.inputSchemaJson(), env.allowAlways());
        boolean autoAllow = env.mode().autoAllow(spec);

        if (needsApproval && !inAlways && autoAllow) {
            Map<String, Object> d = permEvent(newId("perm"), toolCallId, toolName, spec, "resolved");
            d.put("reason", env.mode() == SessionMode.TOTAL
                    ? Lang.t("total mode - auto-approved", "modo total - aprovação automática")
                    : Lang.t("operational mode - read-only auto-allowed", "modo operacional - leitura auto-permitida"));
            d.put("decision", "allow");
            emit(env, AgentEventModel.PERMISSION_LIFECYCLE, d);
        } else if (needsApproval && !inAlways) {
            String requestId = newId("perm");
            // The operator decides with eyes open: the requested event carries the
            // FULL args (bounded, honestly truncated) plus the derived target host -
            // the PermCard renders both. The gate's own duplicate requested event
            // (AgentSessionManager, no args) reuses the requestId; the panel keeps
            // the first render, so these fields survive it.
            Map<String, Object> req = permEvent(requestId, toolCallId, toolName, spec, "requested");
            req.put("reason", spec.approvalReason() == null
                    ? Lang.t("This tool requires operator approval.", "A tool exige aprovação do operador.")
                    : spec.approvalReason());
            req.put("args", permArgs(callArgs));
            String targetHost = targetHost(callArgs, spec.inputSchemaJson());
            if (targetHost != null) req.put("targetHost", targetHost);
            emit(env, AgentEventModel.PERMISSION_LIFECYCLE, req);
            AgentPipeline.PermissionGate.Decision decision;
            try {
                decision = env.permissionGate().request(requestId, toolName,
                        spec.approvalReason(), spec.riskLevel().name().toLowerCase(java.util.Locale.ROOT));
            } catch (RuntimeException gate) {
                decision = null;
            }
            if (decision == null || !decision.allowed()) {
                String reason = "denied by the operator";
                Map<String, Object> res = permEvent(requestId, toolCallId, toolName, spec, "resolved");
                res.put("reason", spec.approvalReason() == null ? "" : spec.approvalReason());
                res.put("decision", "deny");
                emit(env, AgentEventModel.PERMISSION_LIFECYCLE, res);
                fail(env, toolCallId, toolName, "permission " + reason);
                return "PERMISSION DENIED: the operator did not authorize '" + toolName + "' (" + reason
                        + "). Adjust the plan and try another path, or ask for authorization again with a justification.";
            }
            if (decision.alwaysAllowThisSession()) {
                // Signed grant: "tool|host" when the args carry a target - one
                // approval of replay_request to A no longer blesses a later replay
                // to B. With no target in the args the signature stays tool-only
                // (exactly the legacy behavior).
                env.allowAlways().add(permissionSignature(toolName, callArgs, spec.inputSchemaJson()));
            }
            Map<String, Object> res = permEvent(requestId, toolCallId, toolName, spec, "resolved");
            res.put("reason", spec.approvalReason() == null ? "" : spec.approvalReason());
            res.put("decision", "allow");
            emit(env, AgentEventModel.PERMISSION_LIFECYCLE, res);
        }

        // ── Runtime validation of the input ──
        List<String> issues = validateArgs(callArgs, spec.inputSchemaJson());
        if (!issues.isEmpty()) {
            String joined = String.join("; ", issues);
            fail(env, toolCallId, toolName, joined);
            return "Argument errors in '" + toolName + "': " + joined + ". Fix them and try again.";
        }

        // ── Execution with timeout + cancellation ──
        // Timer covers execution only - the permission wait is not tool time.
        long timeoutMs = spec.timeoutMs();
        long execStartedAt = System.currentTimeMillis();
        AgentToolModel.Handler handler = entry.handler();
        AgentToolModel.HostContext hctx = env.hostContext();
        try {
            Object result = runTimed(() -> handler.execute(callArgs, hctx), timeoutMs, env);
            long durationMs = System.currentTimeMillis() - execStartedAt;
            String budgeted = applyResultBudget(result == null ? "" : String.valueOf(result), spec.maxOutputBytes());
            Map<String, Object> done = lifecycle(toolCallId, toolName, "completed");
            done.put("input", callArgs);
            done.put("output", budgeted);
            done.put("durationMs", durationMs);
            emit(env, AgentEventModel.TOOL_LIFECYCLE, done);
            return budgeted;
        } catch (AgentToolModel.ElicitationNeeded needed) {
            // ── 2-pass elicitation ──
            Map<String, String> answers = elicit(env, needed.questions, toolCallId);
            if (answers == null) {
                fail(env, toolCallId, toolName, "user did not answer");
                return "The operator did not answer the question. Continue the plan without that decision, or ask in another way.";
            }
            try {
                Map<String, Object> secondArgs = new LinkedHashMap<>(callArgs);
                secondArgs.put("answers", answers);
                Object second = runTimed(() -> handler.execute(secondArgs, hctx), timeoutMs, env);
                String budgeted = applyResultBudget(second == null ? "" : String.valueOf(second), spec.maxOutputBytes());
                Map<String, Object> done = lifecycle(toolCallId, toolName, "completed");
                done.put("input", callArgs);
                done.put("output", budgeted);
                emit(env, AgentEventModel.TOOL_LIFECYCLE, done);
                return budgeted;
            } catch (Exception err2) {
                String message = messageOf(err2);
                fail(env, toolCallId, toolName, message);
                return "Error in '" + toolName + "': " + message;
            }
        } catch (Exception err) {
            if (env.abort() != null && env.abort().aborted()) {
                fail(env, toolCallId, toolName, "interrupted");
                return "INTERRUPTED: the operator stopped the turn.";
            }
            String message = messageOf(err);
            fail(env, toolCallId, toolName, message);
            return "Error in '" + toolName + "': " + message;
        }
    }

    /** Elicitation: request → gate → resolved accept/cancel. */
    private static Map<String, String> elicit(AgentPipeline.Env env, List<Map<String, Object>> questions,
                                              String toolCallId) {
        String requestId = newId("el");
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("requestId", requestId);
        req.put("source", "ask_user");
        req.put("questions", questions);
        req.put("toolCallId", toolCallId);
        emit(env, AgentEventModel.ELICITATION_REQUEST, req);
        Map<String, String> answers;
        boolean resolved = false;
        try {
            answers = env.elicitationGate().ask(requestId, questions);
            resolved = true;
        } catch (RuntimeException gate) {
            answers = null;   // the gate died before resolving: the safety net below cancels
        }
        if (!resolved) {
            // Safety net only: the normal paths are resolved by the gate
            // (accept with answers / deny with reason / cancel).
            Map<String, Object> resv = new LinkedHashMap<>();
            resv.put("requestId", requestId);
            resv.put("action", "cancel");
            emit(env, AgentEventModel.ELICITATION_RESOLVED, resv);
            return null;
        }
        return answers;
    }

    // ── Timeout race (Promise.race([run, delayReject])) ─────────────────────────

    /** Daemon pool so a hung handler never blocks JVM exit. */
    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "agent-tool-exec");
        t.setDaemon(true);
        return t;
    });

    /**
     * operator abort rejects FIRST (with "interrupted") even inside a long
     * handler; deadline → cancel (best effort) + the exact ToolError text.
     */
    private static Object runTimed(java.util.concurrent.Callable<Object> call, long timeoutMs,
                                   AgentPipeline.Env env) throws Exception {
        if (timeoutMs <= 0) return call.call();
        Future<Object> fut = EXEC.submit(call);
        long deadline = System.currentTimeMillis() + timeoutMs;
        try {
            while (true) {
                try {
                    return fut.get(100, TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.TimeoutException poll) {
                    if (env.abort() != null && env.abort().aborted()) {
                        // Same best-effort cancel as the deadline path: an
                        // aborted tool must not keep a worker busy afterwards.
                        fut.cancel(true);
                        throw new IllegalStateException("interrupted");
                    }
                    if (System.currentTimeMillis() >= deadline) {
                        fut.cancel(true);
                        throw new IllegalStateException("timeout: tool exceeded the timeout of " + timeoutMs + "ms");
                    }
                }
            }
        } catch (java.util.concurrent.ExecutionException ee) {
            Throwable c = ee.getCause() != null ? ee.getCause() : ee;
            if (c instanceof Exception e) throw e;
            throw new IllegalStateException(c);
        }
    }

    // ── Result budget ────────────────────────────────────────────────────────

    private static final int MAX_INLINE_BYTES = 4000;
    private static final int PREVIEW_MAX_LINES = 60;

    /** Applies the result budget: truncate inline + head-lines preview, honest suffix. */
    public static String applyResultBudget(String output, int maxOutputBytes) {
        int byteCeiling = Math.min(MAX_INLINE_BYTES, maxOutputBytes);
        byte[] allBytes = output.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (allBytes.length <= byteCeiling) return output;
        // JS split('\n') keeps trailing empty segments - Java needs limit -1.
        String[] lines = output.split("\n", -1);
        StringBuilder preview = new StringBuilder();
        for (int i = 0; i < Math.min(PREVIEW_MAX_LINES, lines.length); i++) {
            if (i > 0) preview.append('\n');
            preview.append(lines[i]);
        }
        String suffix = "\n... (truncated - " + lines.length + " lines, " + allBytes.length + " bytes in total)";
        int suffixBytes = suffix.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        // The suffix counts against the ceiling - the final text truly honors byteCeiling.
        return sliceUtf8(preview.toString(), Math.max(byteCeiling - suffixBytes, suffixBytes)) + suffix;
    }

    /** Cuts by UTF-8 bytes without tearing a code point. */
    public static String sliceUtf8(String s, int maxBytes) {
        if (maxBytes <= 0) return "";
        if (s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= maxBytes) return s;
        StringBuilder cut = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int b = utf8Len(cp);
            if (bytes + b > maxBytes) break;
            cut.appendCodePoint(cp);
            bytes += b;
            i += Character.charCount(cp);
        }
        return cut.toString();
    }

    private static int utf8Len(int cp) {
        if (cp < 0x80) return 1;
        if (cp < 0x800) return 2;
        if (cp < 0x10000) return 3;
        return 4;
    }

    // ── ids ────────────────────────────────────────────────────────────────────

    private static final AtomicLong ID_COUNTER = new AtomicLong();

    /** `${prefix}_${Date.now().toString(36)}_${counter.toString(36)}${random4}` - short unique id. */
    static String newId(String prefix) {
        long n = ID_COUNTER.incrementAndGet();
        int rnd = java.util.concurrent.ThreadLocalRandom.current().nextInt(36 * 36 * 36 * 36);
        String rand = String.format(java.util.Locale.ROOT, "%4s", Integer.toString(rnd, 36)).replace(' ', '0');
        return prefix + "_" + Long.toString(System.currentTimeMillis(), 36) + "_"
                + Long.toString(n, 36) + rand;
    }

    // ── Strict runtime validation ─────────────────────────────────────────────

    /** Validates args against the tool's JSON schema; returns issue strings. */
    static List<String> validateArgs(Map<String, Object> args, String schemaJson) {
        List<String> issues = new ArrayList<>();
        Object schema = AgentJson.unwrap(AgentJson.parse(schemaJson));
        if (!(schema instanceof Map<?, ?> s)) return issues;
        validateObject(args == null ? Map.of() : args, s, "", issues);
        return issues;
    }

    private static void validateObject(Object value, Map<?, ?> schema, String path, List<String> issues) {
        if (!(value instanceof Map<?, ?> m)) {
            issues.add(at(path) + "Expected object, received " + typeName(value));
            return;
        }
        Object props = schema.get("properties");
        Map<?, ?> pm = props instanceof Map<?, ?> p ? p : Map.of();
        if (Boolean.TRUE.equals(schema.get("strict"))) {
            List<String> extra = new ArrayList<>();
            for (Object ko : m.keySet()) {
                String k = String.valueOf(ko);
                if (!pm.containsKey(k)) extra.add("'" + k + "'");
            }
            if (!extra.isEmpty()) {
                issues.add(at(path) + "Unrecognized key(s) in object: " + String.join(", ", extra));
            }
        }
        if (schema.get("required") instanceof List<?> required) {
            for (Object r : required) {
                if (!m.containsKey(String.valueOf(r))) {
                    issues.add(child(path, String.valueOf(r)) + ": Required");
                }
            }
        }
        for (Map.Entry<?, ?> p : pm.entrySet()) {
            String key = String.valueOf(p.getKey());
            if (!m.containsKey(key) || !(p.getValue() instanceof Map<?, ?> ps)) continue;
            validateValue(m.get(key), ps, child(path, key), issues);
        }
    }

    private static void validateValue(Object value, Map<?, ?> schema, String path, List<String> issues) {
        String type = String.valueOf(schema.get("type"));
        switch (type) {
            case "object" -> validateObject(value, schema, path, issues);
            case "string" -> {
                if (!(value instanceof String s)) {
                    issues.add(at(path) + "Expected string, received " + typeName(value));
                    return;
                }
                Number min = num(schema.get("minLength"));
                if (min != null && s.length() < min.intValue()) {
                    issues.add(at(path) + "String must contain at least " + min.intValue() + " character(s)");
                }
                Number max = num(schema.get("maxLength"));
                if (max != null && s.length() > max.intValue()) {
                    issues.add(at(path) + "String must contain at most " + max.intValue() + " character(s)");
                }
            }
            case "integer", "number" -> {
                if (!(value instanceof Number n)) {
                    issues.add(at(path) + "Expected number, received " + typeName(value));
                    return;
                }
                if ("integer".equals(type) && !isIntegerValue(n)) {
                    issues.add(at(path) + "Expected integer, received " + n);
                    return;
                }
                Number min = num(schema.get("minimum"));
                if (min != null && n.doubleValue() < min.doubleValue()) {
                    issues.add(at(path) + "Number must be greater than or equal to " + format(min));
                }
                Number max = num(schema.get("maximum"));
                if (max != null && n.doubleValue() > max.doubleValue()) {
                    issues.add(at(path) + "Number must be less than or equal to " + format(max));
                }
            }
            case "boolean" -> {
                if (!(value instanceof Boolean)) {
                    issues.add(at(path) + "Expected boolean, received " + typeName(value));
                }
            }
            case "enum" -> {
                String received = String.valueOf(value);
                List<String> values = new ArrayList<>();
                boolean ok = false;
                if (schema.get("values") instanceof List<?> vs) {
                    for (Object v : vs) {
                        values.add("'" + v + "'");
                        if (received.equals(String.valueOf(v))) ok = true;
                    }
                }
                if (!ok) {
                    issues.add(at(path) + "Invalid enum value. Expected " + String.join(" | ", values)
                            + ", received '" + received + "'");
                }
            }
            case "array" -> {
                if (!(value instanceof List<?> list)) {
                    issues.add(at(path) + "Expected array, received " + typeName(value));
                    return;
                }
                Number min = num(schema.get("minItems"));
                if (min != null && list.size() < min.intValue()) {
                    issues.add(at(path) + "Array must contain at least " + min.intValue() + " element(s)");
                }
                Number max = num(schema.get("maxItems"));
                if (max != null && list.size() > max.intValue()) {
                    issues.add(at(path) + "Array must contain at most " + max.intValue() + " element(s)");
                }
                if (schema.get("items") instanceof Map<?, ?> items) {
                    for (int i = 0; i < list.size(); i++) {
                        validateValue(list.get(i), items, child(path, String.valueOf(i)), issues);
                    }
                }
            }
            case "record" -> {
                if (!(value instanceof Map<?, ?> m)) {
                    issues.add(at(path) + "Expected object, received " + typeName(value));
                    return;
                }
                if (schema.get("values") instanceof Map<?, ?> vs) {
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        validateValue(e.getValue(), vs, child(path, String.valueOf(e.getKey())), issues);
                    }
                }
            }
            default -> {
                // unknown/absent type → no constraint
            }
        }
    }

    private static boolean isIntegerValue(Number n) {
        if (n instanceof Long || n instanceof Integer) return true;
        double d = n.doubleValue();
        return !Double.isNaN(d) && !Double.isInfinite(d) && d == Math.floor(d);
    }

    private static Number num(Object o) {
        return o instanceof Number n ? n : null;
    }

    private static String format(Number n) {
        double d = n.doubleValue();
        return d == Math.floor(d) && !Double.isInfinite(d)
                ? String.valueOf((long) d) : String.valueOf(d);
    }

    private static String typeName(Object v) {
        if (v == null) return "null";
        if (v instanceof Map<?, ?>) return "object";
        if (v instanceof List<?>) return "array";
        if (v instanceof String) return "string";
        if (v instanceof Boolean) return "boolean";
        if (v instanceof Number) return "number";
        return "unknown";
    }

    /** Issue prefix: the property path joined with dots, then the message. */
    private static String at(String path) {
        return path.isEmpty() ? "" : path + ": ";
    }

    private static String child(String path, String key) {
        return path.isEmpty() ? key : path + "." + key;
    }

    // ── event helpers ───────────────────────────────────────────────────────────

    private static Map<String, Object> lifecycle(String toolCallId, String toolName, String phase) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phase", phase);
        m.put("toolCallId", toolCallId);
        m.put("toolName", toolName);
        return m;
    }

    private static Map<String, Object> permEvent(String requestId, String toolCallId, String toolName,
                                                 AgentToolModel.ToolSpec spec, String phase) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phase", phase);
        m.put("requestId", requestId);
        m.put("toolCallId", toolCallId);
        m.put("toolName", toolName);
        m.put("riskLevel", spec.riskLevel().name().toLowerCase(java.util.Locale.ROOT));
        m.put("sideEffectScope", sideEffectScope(spec));
        return m;
    }

    private static String sideEffectScope(AgentToolModel.ToolSpec spec) {
        return switch (spec.sideEffectScope()) {
            case WORKSPACE -> "workspace";
            case NETWORK -> "network";
            case SESSION -> "session";
            case USER_INTERACTION -> "userInteraction";
            case NONE -> "none";
        };
    }

    // ── permission visibility + signed allow-always ─────────────────────────────

    /** Schema property names that carry the call's network target (url/target/host). */
    private static final Set<String> TARGET_FIELDS = Set.of("url", "target", "host");

    /** Per-string clip inside the permission card payload (keeps the event bounded, honestly marked). */
    private static final int PERM_ARG_STRING_MAX = 4000;
    /** Nesting cap for the payload - deeper values are dumped as (clipped) JSON strings. */
    private static final int PERM_ARG_DEPTH_MAX = 6;

    /**
     * Args attached to the permission requested event for the operator's card:
     * JSON-safe (the event store rejects the whole event otherwise), depth-bounded
     * and with long strings clipped with an honest truncation marker - a hostile
     * 1 MB body cannot bloat the event, and the card says so instead of hiding it.
     */
    static Map<String, Object> permArgs(Map<String, Object> args) {
        if (args == null || args.isEmpty()) return Map.of();
        Object v = permSafe(args, 0);
        if (v instanceof Map<?, ?> m) {
            @SuppressWarnings("unchecked") Map<String, Object> out = (Map<String, Object>) m;
            return out;
        }
        return Map.of();
    }

    private static Object permSafe(Object v, int depth) {
        if (v == null || v instanceof Boolean || v instanceof Number) return v;
        if (v instanceof String s) return clipArg(s);
        if (depth >= PERM_ARG_DEPTH_MAX) return clipArg(AgentJson.value(v));
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put(String.valueOf(e.getKey()), permSafe(e.getValue(), depth + 1));
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) out.add(permSafe(o, depth + 1));
            return out;
        }
        return clipArg(String.valueOf(v));
    }

    private static String clipArg(String s) {
        if (s.length() <= PERM_ARG_STRING_MAX) return s;
        return s.substring(0, PERM_ARG_STRING_MAX)
                + "... (truncated - " + s.length() + " chars in total)";
    }

    /**
     * Destination host ("host:port", lowercase) of the call: reads the
     * url/target/host args the tool's schema declares, normalizes the URL
     * (AgentBrowserController.normalizeUrl) and parses the authority. When a
     * target value exists but cannot be parsed into a host, the trimmed value
     * itself becomes the signature component - a present-but-unparseable target
     * never collapses into the blanket tool-only signature.
     */
    static String targetHost(Map<String, Object> args, String schemaJson) {
        if (args == null || args.isEmpty()) return null;
        for (String field : targetFields(schemaJson)) {
            String host = hostOf(args.get(field) instanceof String s ? s : null);
            if (host != null) return host;
        }
        return null;
    }

    /** url/target/host property names declared by the tool's schema (schema order). */
    private static List<String> targetFields(String schemaJson) {
        Object schema = AgentJson.unwrap(AgentJson.parse(schemaJson));
        if (!(schema instanceof Map<?, ?> s) || !(s.get("properties") instanceof Map<?, ?> props)) return List.of();
        List<String> out = new ArrayList<>();
        for (Object k : props.keySet()) {
            String name = String.valueOf(k);
            if (TARGET_FIELDS.contains(name.toLowerCase(java.util.Locale.ROOT))) out.add(name);
        }
        return out;
    }

    private static String hostOf(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = AgentBrowserController.normalizeUrl(raw);
        String base = normalized != null ? normalized : raw.trim();
        try {
            java.net.URI uri = new java.net.URI(base);
            String host = uri.getHost();
            if (host != null && !host.isBlank()) {
                host = host.toLowerCase(java.util.Locale.ROOT);
                return uri.getPort() >= 0 ? host + ":" + uri.getPort() : host;
            }
        } catch (java.net.URISyntaxException parse) {
            // fall through: the raw target becomes its own signature component
        }
        return base.toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * The allow-always signature: {@code toolName|host} when the args carry a
     * schema-declared target field, else the legacy {@code toolName}.
     */
    static String permissionSignature(String toolName, Map<String, Object> args, String schemaJson) {
        String host = targetHost(args, schemaJson);
        return host == null ? toolName : toolName + "|" + host;
    }

    /**
     * Always-allow check: the signed entry ("tool|host") wins; legacy tool-only
     * entries (granted before the signature, tool-only signatures for tools with
     * no target field) keep working - checked second.
     */
    static boolean inAlways(String toolName, Map<String, Object> args, String schemaJson,
                            Set<String> allowAlways) {
        String sig = permissionSignature(toolName, args, schemaJson);
        if (allowAlways.contains(sig)) return true;
        return allowAlways.contains(toolName);
    }

    private static void fail(AgentPipeline.Env env, String toolCallId, String toolName, String error) {
        Map<String, Object> m = lifecycle(toolCallId, toolName, "failed");
        m.put("error", error);
        emit(env, AgentEventModel.TOOL_LIFECYCLE, m);
    }

    private static void emit(AgentPipeline.Env env, String kind, Map<String, Object> data) {
        try {
            env.emitter().emit(kind, data);
        } catch (RuntimeException ignore) {
            // a broken UI listener never breaks tool execution
        }
    }

    /** ToolError → `code: message`; Error → message; else String(err). */
    private static String messageOf(Throwable err) {
        String m = err.getMessage();
        return m == null || m.isEmpty() ? String.valueOf(err) : m;
    }
}
