package barfsuite.proxy;

import barfsuite.core.Debug;
import barfsuite.core.SuiteContext;
import barfsuite.core.WebSocketMessage;
import barfsuite.core.WebSocketMessage.Direction;
import barfsuite.core.WebSocketMessage.Op;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One upgraded WebSocket connection. It pumps frames both ways between the
 * browser and the upstream server, recording each into the suite's WebSocket
 * store, optionally pausing text/binary frames for interception, and letting the
 * tester inject new frames (the WebSocket equivalent of Repeater).
 */
public final class WebSocketConnection {

    private static final AtomicInteger IDS = new AtomicInteger();
    private static final List<WebSocketConnection> LIVE = new CopyOnWriteArrayList<>();
    private static final List<Runnable> LIVE_LISTENERS = new CopyOnWriteArrayList<>();

    /** Global toggle, driven by the WebSocket tool's intercept checkbox. */
    public static volatile boolean intercepting = false;
    /** Settings > Tools > Proxy > WebSocket interception rules. */
    public static volatile boolean interceptClientToServer = true, interceptServerToClient = true, interceptInScopeOnly = false;
    /** Says whether a host is in the target scope, for "Only intercept in-scope messages". */
    public static volatile java.util.function.Predicate<String> inScope;

    private boolean held(Direction dir) { return holds(dir == Direction.C2S, host()); }

    /** Whether a message in that direction, to or from that host, is one the interception rules stall. */
    static boolean holds(boolean clientToServer, String host) {
        if (clientToServer ? !interceptClientToServer : !interceptServerToClient) return false;
        if (!interceptInScopeOnly) return true;
        java.util.function.Predicate<String> test = inScope;
        try { return test == null || test.test(host); } catch (RuntimeException e) { return true; }
    }
    private static volatile WsInterceptor interceptor;

    public static List<WebSocketConnection> live()            { return LIVE; }
    public static void setInterceptor(WsInterceptor i)        { interceptor = i; }
    public static void addLiveListener(Runnable r)            { LIVE_LISTENERS.add(r); }
    private static void liveChanged() { for (Runnable r : LIVE_LISTENERS) r.run(); }

    public final int id = IDS.incrementAndGet();
    public final barfsuite.core.HttpService service;
    private final SuiteContext ctx;
    private final OutputStream clientOut; // to the browser (frames unmasked)
    private final OutputStream serverOut; // to the upstream server (frames masked)
    private final List<MatchReplaceRule> rules; // WebSocket match and replace, shared with the proxy
    private volatile boolean open = true;

    public WebSocketConnection(SuiteContext ctx, barfsuite.core.HttpService service,
                               OutputStream clientOut, OutputStream serverOut,
                               List<MatchReplaceRule> rules) {
        this.ctx = ctx;
        this.service = service;
        this.clientOut = clientOut;
        this.serverOut = serverOut;
        this.rules = rules;
    }

    @Override public String toString() { return "#" + id + " " + (service == null ? "" : service.host()); }

    /**
     * Relay until either side closes. Returns at once: both pumps run on their
     * own daemon threads, so the proxy's connection thread is free for the next
     * connection and a socket that stays open for hours cannot hold a pool
     * thread for hours. The cleanup runs once, on whichever relay thread ends
     * first (or, if the client-to-server thread cannot be started at all, on
     * the calling thread), which closes both input streams - and with them the
     * two sockets, so the caller must leave both legs alone from here on.
     */
    public void run(InputStream clientIn, InputStream serverIn) {
        LIVE.add(this);
        liveChanged();
        final Thread[] c2sRef = new Thread[1];
        Thread s2c = new Thread(() -> {
            try { pump(serverIn, Direction.S2C); }
            catch (RuntimeException e) {
                // Normally the IOException path in pump() ends a relay; a
                // runtime failure would otherwise vanish and look like a
                // silently dead direction.
                Debug.error("websocket s2c relay failed for " + service, e);
            }
            finally {
                // Either direction can die first: whichever it is ends both
                // sides, or a dead upstream leaves this relay parked in a read.
                cleanupRelay(clientIn, serverIn, c2sRef[0]);
            }
        }, "ws-s2c-" + id);
        s2c.setDaemon(true);
        Thread c2s = new Thread(() -> {
            try { pump(clientIn, Direction.C2S); }
            catch (RuntimeException e) {
                // Same reasoning as the s2c direction above.
                Debug.error("websocket c2s relay failed for " + service, e);
            }
            finally {
                // Every exit path lands here: a runtime failure in the pump
                // must not leave a stale "live" entry in the WebSockets panel.
                cleanupRelay(clientIn, serverIn, s2c);
            }
        }, "ws-c2s-" + id);
        c2s.setDaemon(true);
        c2sRef[0] = c2s;
        s2c.start();
        try {
            c2s.start();
        } catch (RuntimeException e) {
            // The JVM refused to start the client-to-server thread: without
            // this, the s2c relay would run on alone with nothing to end it or
            // take the connection off the live list.
            Debug.error("websocket c2s relay could not start for " + service, e);
            cleanupRelay(clientIn, serverIn, s2c);
        }
    }

    /**
     * The one relay cleanup: stop both pumps, close the streams (which closes
     * the two sockets, ending the other direction if it is still parked in a
     * read) and take the connection off the live list.
     */
    private final java.util.concurrent.atomic.AtomicBoolean cleaned = new java.util.concurrent.atomic.AtomicBoolean(false);

    private void cleanupRelay(InputStream clientIn, InputStream serverIn, Thread other) {
        if (!cleaned.compareAndSet(false, true)) return;
        open = false;
        if (other != null) {
            try { other.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        try { clientIn.close(); } catch (IOException ignored) { }
        try { serverIn.close(); } catch (IOException ignored) { }
        LIVE.remove(this);
        liveChanged();
    }

    private void pump(InputStream in, Direction dir) {
        try {
            while (open) {
                WebSocketFrame f = WebSocketFrame.read(in);
                if (f == null) break;
                Op op = WebSocketMessage.opFrom(f.opcode);
                byte[] payload = f.payload;
                boolean edited = false;

                // Match and replace runs on whole text messages only (a single
                // unfragmented frame), before interception sees them.
                if (f.fin && op == Op.TEXT && rules != null && !rules.isEmpty()) {
                    String text = new String(payload, StandardCharsets.UTF_8);
                    String replaced = MatchReplaceRule.applyAllWs(rules, text, dir == Direction.C2S);
                    if (!replaced.equals(text)) {
                        payload = replaced.getBytes(StandardCharsets.UTF_8);
                        edited = true;
                    }
                }

                if (intercepting && interceptor != null && (op == Op.TEXT || op == Op.BINARY) && held(dir)) {
                    WebSocketMessage probe = new WebSocketMessage(id, host(), dir, op, payload, false);
                    WsInterceptor.Decision d = interceptor.intercept(probe);
                    if (d != null && d.drop) continue; // drop: do not forward or log
                    if (d != null && d.payload != null && !Arrays.equals(d.payload, payload)) {
                        payload = d.payload;
                        edited = true;
                    }
                }

                ctx.wsStore().add(new WebSocketMessage(id, host(), dir, op, payload, edited));
                OutputStream target = dir == Direction.C2S ? serverOut : clientOut;
                byte[] out = WebSocketFrame.encode(f.fin, f.opcode, payload, dir == Direction.C2S);
                synchronized (target) { target.write(out); target.flush(); }
                if (op == Op.CLOSE) break;
            }
        } catch (IOException ignored) {
        } finally {
            open = false;
        }
    }

    /** Inject a new text frame towards the server, as if the client sent it. */
    public void sendTextToServer(String text) throws IOException {
        byte[] p = text.getBytes(StandardCharsets.UTF_8);
        byte[] frame = WebSocketFrame.encode(true, 1, p, true);
        synchronized (serverOut) { serverOut.write(frame); serverOut.flush(); }
        ctx.wsStore().add(new WebSocketMessage(id, host(), Direction.C2S, Op.TEXT, p, true));
    }

    private String host() { return service == null ? "" : service.host(); }
}
