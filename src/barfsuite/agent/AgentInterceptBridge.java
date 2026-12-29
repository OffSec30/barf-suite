package barfsuite.agent;

import barfsuite.core.HttpMessage;
import barfsuite.proxy.InterceptQueue;
import barfsuite.proxy.ProxyServer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

/**
 * The agent bridge over the intercept queue (arm, list pending, decide
 * intercept). One bridge per ProxyServer (static, idempotent install).
 *
 * Strategy: InterceptQueue supports a single Presenter. At install time this
 * class reads (guarded reflection) whatever presenter was set before - the
 * operator's InterceptPanel - keeps it and COMPOSES: every present()/cleared()
 * is recorded into the agent's pending list first, then forwarded to the
 * previous presenter so the operator UI keeps pausing traffic as before.
 * Decisions are claimed under the bridge's lock (first caller wins), resolved
 * with optional edited bytes and pumped via completed().
 *
 * Honesty: when intercept is disarmed (agent arm(false,false) OR the operator's
 * toggle → interceptingEnabled=false → releaseAll), pending()/decide() treat
 * every item as gone - "no longer paused - nothing was applied".
 */
public final class AgentInterceptBridge implements InterceptQueue.Presenter {

    /** One bridge per queue, so repeated build() calls never nest presenters. */
    private static final Map<InterceptQueue, AgentInterceptBridge> INSTALLED = new ConcurrentHashMap<>();

    /**
     * The visual state of the operator's Intercept switch, registered by the
     * Proxy's own panel. arm() runs on a tool thread and the switch is Swing,
     * so the callback is always delivered on the event thread; it must only
     * mirror the state, never fire the switch's action (the flags are already
     * set here, and re-running the action would release all and rewrite
     * settings a second time).
     */
    private static volatile Consumer<Boolean> armListener;

    /**
     * Register the callback that mirrors an agent arm() on the operator's
     * switch. One slot is deliberate: the suite has one Proxy tool per window,
     * and the call comes from the InterceptPanel's constructor, so a panel
     * rebuilt for any reason re-registers here and replaces the slot - the
     * stale panel is discarded with it, and the newest switch is the one that
     * must follow the agent.
     */
    public static void setArmListener(Consumer<Boolean> l) { armListener = l; }

    private final ProxyServer server;
    private final InterceptQueue queue;
    /** The presenter that was installed before us (usually the operator's panel); may be null. */
    private final InterceptQueue.Presenter previous;
    private final Object lock = new Object();
    private final AtomicLong seq = new AtomicLong();
    /** id → JSON-safe snapshot for list_pending_intercepts. */
    private final Map<String, Map<String, Object>> snapshots = new LinkedHashMap<>();
    /** id → live Pending (claimed exactly once). */
    private final Map<String, InterceptQueue.Pending> byId = new LinkedHashMap<>();

    private AgentInterceptBridge(ProxyServer server, InterceptQueue queue, InterceptQueue.Presenter previous) {
        this.server = server;
        this.queue = queue;
        this.previous = previous;
    }

    /** Install (or return the already-installed bridge) as the queue's presenter. */
    public static AgentInterceptBridge install(ProxyServer server) {
        InterceptQueue q = server.interceptQueue();
        AgentInterceptBridge existing = INSTALLED.get(q);
        if (existing != null) return existing;
        AgentInterceptBridge bridge = new AgentInterceptBridge(server, q, readPreviousPresenter(q));
        AgentInterceptBridge raced = INSTALLED.putIfAbsent(q, bridge);
        if (raced != null) return raced;
        q.setPresenter(bridge);
        return bridge;
    }

    /** Guarded reflective read of InterceptQueue's private presenter (null when unavailable). */
    private static InterceptQueue.Presenter readPreviousPresenter(InterceptQueue q) {
        try {
            Field f = InterceptQueue.class.getDeclaredField("presenter");
            f.setAccessible(true);
            Object v = f.get(q);
            return v instanceof InterceptQueue.Presenter p ? p : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Presenter

    @Override
    public void present(InterceptQueue.Pending p) {
        record(p);
        InterceptQueue.Presenter prev = previous;
        if (prev != null) {
            try {
                prev.present(p);
            } catch (RuntimeException e) {
                // a broken operator UI must never stall the intercepted connection
            }
        }
    }

    @Override
    public void cleared(InterceptQueue.Pending p) {
        remove(p);
        InterceptQueue.Presenter prev = previous;
        if (prev != null) {
            try {
                prev.cleared(p);
            } catch (RuntimeException ignore) {
                // same as above
            }
        }
    }

    // ------------------------------------------------------------------ agent API

    /** arm_intercept host: per-stage flags; disarming releases everything pending. */
    public void arm(boolean requestStage, boolean responseStage) {
        server.interceptRequests = requestStage;
        server.interceptResponses = responseStage;
        server.interceptingEnabled = requestStage || responseStage;
        if (!(requestStage || responseStage)) {
            queue.releaseAll();
            synchronized (lock) {
                snapshots.clear();
                byId.clear();
            }
        }
        // The operator's switch follows the agent's arm, not the other way
        // round. Delivered on the event thread because arm() runs on a tool
        // thread and the switch lives in Swing.
        Consumer<Boolean> l = armListener;
        if (l != null) {
            boolean armed = requestStage || responseStage;
            if (SwingUtilities.isEventDispatchThread()) l.accept(armed);
            else SwingUtilities.invokeLater(() -> l.accept(armed));
        }
    }

    /** Truth source is the proxy's own flag - the operator can disarm at any time. */
    public boolean armed() {
        return server.interceptingEnabled;
    }

    /** list_pending_intercepts: snapshots of items this bridge has presented and not decided. */
    public List<Map<String, Object>> pending() {
        if (!server.interceptingEnabled) return List.of();
        synchronized (lock) {
            return new ArrayList<>(snapshots.values());
        }
    }

    /**
     * decide_intercept host: claim → resolve → pump. Returns "applied" or
     * "notFound" (already decided by the operator, expired via releaseAll, or
     * intercept disarmed).
     */
    public String decide(String id, boolean forward, byte[] editedBody) {
        if (id == null || !server.interceptingEnabled) return "notFound";
        InterceptQueue.Pending p;
        synchronized (lock) {
            p = byId.remove(id);
            snapshots.remove(id);
        }
        if (p == null) return "notFound";
        p.resolve(forward ? InterceptQueue.Action.FORWARD : InterceptQueue.Action.DROP,
                buildEdited(p, forward, editedBody));
        queue.completed(p);
        return "applied";
    }

    // ------------------------------------------------------------------ internals

    private void record(InterceptQueue.Pending p) {
        String id = "pi-" + seq.incrementAndGet();
        HttpMessage m = p.message;
        HttpMessage rel = p.relatedRequest;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("stage", p.isRequest ? "request" : "response");
        String method = p.isRequest ? m.method() : (rel != null ? rel.method() : "");
        String target = rel != null ? rel.requestTarget() : m.requestTarget();
        item.put("method", method == null ? "" : method);
        String path = target == null ? "/" : (target.startsWith("/") ? target : "/" + target);
        item.put("url", p.service.url() + path);
        if (!p.isRequest) item.put("statusCode", m.statusCode());
        item.put("headers", String.join("\n", m.headerLines()));
        item.put("body", bodyFor(m));
        synchronized (lock) {
            snapshots.put(id, item);
            byId.put(id, p);
        }
    }

    private void remove(InterceptQueue.Pending p) {
        synchronized (lock) {
            for (var it = byId.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                if (e.getValue() == p) {
                    snapshots.remove(e.getKey());
                    it.remove();
                }
            }
        }
    }

    /** Edited bytes = full message re-serialized with the body replaced; CL recomputed when present. */
    private static byte[] buildEdited(InterceptQueue.Pending p, boolean forward, byte[] editedBody) {
        if (!forward || editedBody == null) return null;
        HttpMessage copy = new HttpMessage(p.message.raw());
        copy.setBody(editedBody);
        if (copy.header("Content-Length") != null) copy.updateContentLength();
        return copy.raw();
    }

    /** Printable body text, or an honest binary note (pending items carry text). */
    private static String bodyFor(HttpMessage m) {
        byte[] b = m.body();
        if (b.length == 0) return "";
        if (barfsuite.core.Bytes.isPrintableText(b, 256)) return m.bodyText();
        return "(binary body - " + b.length + " bytes; see the Traffic tab for the viewer)";
    }
}
