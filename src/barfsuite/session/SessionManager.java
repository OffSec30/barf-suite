package barfsuite.session;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.core.SessionHook;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Holds the cookie jar, the macros and the session-handling rules, and drives
 * them as the {@link SessionHook} the HttpClient consults around every send.
 *
 * <p>Any tool that passes this on its send options gets: cookies from the jar
 * applied to matching requests, Set-Cookie responses learned back into the jar,
 * and automatic re-authentication when a rule's trigger fires.
 */
public final class SessionManager implements SessionHook {

    private final SuiteContext ctx;
    private final CookieJar jar = new CookieJar();
    private final List<SessionRule> rules = new CopyOnWriteArrayList<>();
    private final List<Macro> macros = new CopyOnWriteArrayList<>();

    public SessionManager(SuiteContext ctx) {
        this.ctx = ctx;
        rules.add(defaultRule());
    }

    /** The rule a new project starts with: the scanner's requests carry the jar's cookies. */
    public static SessionRule defaultRule() {
        SessionRule r = new SessionRule();
        r.name = Lang.t("Use cookies from the cookie jar", "Usar cookies do cookie jar");
        r.tools.add("scanner");
        r.trigger = SessionRule.Trigger.NONE;
        return r;
    }

    /** The tools whose traffic can update the cookie jar, and whether each does unless set otherwise. */
    public static final String[] JAR_TOOLS = { "proxy", "scanner", "repeater", "intruder", "sequencer", "extensions" };
    public static String jarKey(String tool) { return "sessions.jar." + tool; }

    /** Whether responses this tool receives update the cookie jar. */
    public boolean learnsFrom(String tool) {
        if (tool == null || ctx == null) return true;
        boolean known = false;
        for (String t : JAR_TOOLS) known |= t.equals(tool);
        if (!known) return true;   // discovery and the like have no tick box of their own
        return "true".equals(ctx.settings().get(jarKey(tool), "proxy".equals(tool) ? "true" : "false"));
    }

    // ---- tracer ----

    /** One thing the session handling did, for the sessions tracer. */
    public record Trace(long time, String tool, String url, String rule, String action) {}

    private static final int TRACE_CAP = 1000;
    private final java.util.ArrayDeque<Trace> trace = new java.util.ArrayDeque<>();
    private final List<Runnable> traceListeners = new CopyOnWriteArrayList<>();
    private volatile boolean tracing;

    /** Tracing costs a little on every request, so it only runs while a tracer window is open. */
    public void setTracing(boolean on) { tracing = on; }
    public boolean tracing() { return tracing; }
    public void addTraceListener(Runnable r) { traceListeners.add(r); }
    public void removeTraceListener(Runnable r) { traceListeners.remove(r); }
    public List<Trace> trace() { synchronized (trace) { return new ArrayList<>(trace); } }
    public void clearTrace() { synchronized (trace) { trace.clear(); } for (Runnable r : traceListeners) r.run(); }

    private void traced(String tool, HttpService svc, HttpMessage req, SessionRule rule, String action) {
        if (!tracing) return;
        String url = svc == null ? "" : svc.url() + (req == null ? "" : req.path());
        synchronized (trace) {
            trace.addLast(new Trace(System.currentTimeMillis(), tool == null ? "" : tool, url, rule == null ? "" : rule.name, action));
            while (trace.size() > TRACE_CAP) trace.removeFirst();
        }
        for (Runnable r : traceListeners) r.run();
    }

    public CookieJar jar()          { return jar; }
    public List<SessionRule> rules(){ return rules; }
    public List<Macro> macros()     { return macros; }

    private final List<Runnable> changeListeners = new CopyOnWriteArrayList<>();
    public void addChangeListener(Runnable r) { changeListeners.add(r); }
    private void fireChanged() { for (Runnable r : changeListeners) r.run(); }

    /**
     * Append a request to a macro, used by the "send to session macro" action.
     * Adds to the last macro, creating a "login" macro if there are none, so the
     * action works whether or not the session-handling window is open.
     */
    public void recordToMacro(HttpService svc, HttpMessage req) {
        if (svc == null || req == null) return;
        Macro m = macros.isEmpty() ? null : macros.get(macros.size() - 1);
        if (m == null) { m = new Macro("login"); macros.add(m); }
        m.items.add(new Macro.Item(svc, req.copy()));
        if (ctx != null) ctx.alert("session", Lang.t("added a request to macro '", "requisição adicionada à macro '") + m.name + "'");
        fireChanged();
    }

    public Macro macro(String name) {
        if (name == null) return null;
        for (Macro m : macros) if (name.equals(m.name)) return m;
        return null;
    }

    // ---- SessionHook ----

    @Override public void beforeSend(String tool, HttpService svc, HttpMessage req) {
        if (svc == null || req == null || !req.isRequest()) return;
        SessionRule apply = null;
        for (SessionRule r : rules) if (r.useCookieJar && r.appliesTo(tool, svc)) { apply = r; break; }
        if (apply == null) return;
        String before = req.header("Cookie");
        String merged = jar.headerFor(svc, req, before);
        if (merged != null && !merged.isEmpty()) req.setHeader("Cookie", merged);
        traced(tool, svc, req, apply, merged == null || merged.isEmpty() || merged.equals(before)
                ? Lang.t("No cookies in the jar for this request", "Sem cookies no jar para esta requisição")
                : Lang.t("Set the Cookie header from the jar: ", "Header Cookie definido a partir do jar: ") + merged);
    }

    @Override public boolean afterResponse(String tool, HttpService svc, HttpMessage req, HttpMessage resp) {
        if (svc == null || resp == null) return false;
        if (learnsFrom(tool)) {
            jar.updateFrom(svc, resp);
            if (tracing && resp.hasHeader("Set-Cookie")) traced(tool, svc, req, null,
                    Lang.t("Updated the cookie jar from the response", "Cookie jar atualizado a partir da resposta"));
        }
        for (SessionRule r : rules) {
            if (r.appliesTo(tool, svc) && r.triggered(resp)) {
                Macro m = macro(r.macroName);
                if (m != null) {
                    traced(tool, svc, req, r, Lang.t("Session invalid (status ", "Sessão inválida (status ")
                            + resp.statusCode() + Lang.t("); ran macro '", "); executou a macro '")
                            + m.name + Lang.t("' and resent the request", "' e reenviou a requisição"));
                    runMacro(m);
                    return true; // re-auth, then retry once
                }
                traced(tool, svc, req, r, Lang.t("Session invalid, but macro '", "Sessão inválida, mas a macro '")
                        + r.macroName + Lang.t("' does not exist", "' não existe"));
            }
        }
        return false;
    }

    /** Run a macro now, logging its traffic so it is visible in the Logger. */
    public Map<String, String> runMacro(Macro m) {
        if (m == null) return Map.of();
        Macro.Recorder rec = ctx == null ? null : (svc, rq, rp) -> {
            LogEntry e = new LogEntry("session", svc, rq);
            e.setResponse(rp);
            ctx.store().add(e);
            ctx.siteMapChanged(e);
        };
        Map<String, String> vals = m.run(jar, rec);
        if (ctx != null) {
            ctx.alert("session", Lang.t("ran macro '", "executou a macro '") + m.name + "'"
                    + (vals.isEmpty() ? "" : Lang.t(", extracted ", ", extrações: ") + vals.keySet()));
        }
        return vals;
    }

    /** One macro step's outcome, for the agent's macro summary. */
    public record MacroStep(String method, String url, int status) {}

    /**
     * Run a macro synchronously with a hard wait bound, for callers outside the
     * UI (the agent): every exchange is logged in the store exactly as
     * {@link #runMacro} does, and each completed step is summarized. Requests
     * that fail at the network level never reach the recorder, so
     * stepsFailed = total - ok. On timeout the worker keeps running (it is a
     * daemon - the macro finishes on its own) and the summary reports what
     * landed so far with timedOut set.
     *
     * <p>Shaped for the agent tool: every value is JSON-safe and long
     * extraction values are the caller's to clip.
     */
    public Map<String, Object> runMacroTraced(Macro m, long timeoutMs) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", m == null ? "" : m.name);
        int total = m == null ? 0 : m.items.size();
        out.put("stepsTotal", total);
        if (m == null) return out;

        List<MacroStep> steps = new CopyOnWriteArrayList<>();
        Map<String, String> vals = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean(false);
        Thread worker = new Thread(() -> {
            final Macro.Recorder rec = ctx == null ? null : (svc, rq, rp) -> {
                LogEntry e = new LogEntry("session", svc, rq);
                e.setResponse(rp);
                ctx.store().add(e);
                ctx.siteMapChanged(e);
                steps.add(new MacroStep(rq.method(), svc.url() + rq.path(), rp == null ? 0 : rp.statusCode()));
            };
            vals.putAll(m.run(jar, rec));
            if (ctx != null) ctx.alert("session", Lang.t("ran macro '", "executou a macro '") + m.name + "'");
            finished.set(true);
        }, "session-macro-agent");
        worker.setDaemon(true);
        worker.start();
        try {
            worker.join(Math.max(1, timeoutMs));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean timedOut = !finished.get();

        out.put("timedOut", timedOut);
        out.put("stepsOk", steps.size());
        out.put("stepsFailed", Math.max(0, total - steps.size()));
        List<Map<String, Object>> stepMaps = new ArrayList<>();
        for (MacroStep s : steps) {
            if (stepMaps.size() >= 50) break;
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("method", s.method());
            sm.put("url", s.url());
            sm.put("status", s.status());
            stepMaps.add(sm);
        }
        out.put("steps", stepMaps);
        out.put("extractions", new LinkedHashMap<>(vals));
        if (timedOut) {
            out.put("note", "the macro is still running in the background - this summary covers what completed "
                    + "within " + timeoutMs + " ms");
        }
        return out;
    }

    // ---- persistence ----

    public State snapshot() {
        State s = new State();
        s.jar = jar.all();
        s.rules = new ArrayList<>(rules);
        s.macros = new ArrayList<>(macros);
        return s;
    }

    public void restore(State s) {
        if (s == null) return;
        jar.clear();
        if (s.jar != null) for (Cookie c : s.jar) jar.set(c);
        rules.clear();
        if (s.rules != null) rules.addAll(s.rules);
        macros.clear();
        if (s.macros != null) macros.addAll(s.macros);
        // A project restore replaces the whole state at once; the change event
        // is what makes an open sessions panel re-render it, exactly as it does
        // for a rule or macro edited by hand.
        fireChanged();
    }

    public static final class State implements Serializable {
        private static final long serialVersionUID = 1L;
        public List<Cookie> jar;
        public List<SessionRule> rules;
        public List<Macro> macros;
    }
}
