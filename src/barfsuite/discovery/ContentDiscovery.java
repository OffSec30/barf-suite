package barfsuite.discovery;

import barfsuite.core.*;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Forced browse: request each candidate path and report the ones that exist.
 * Hits flow into the shared store and site map like any other traffic, and the
 * session hook applies so discovery works against an authenticated target.
 *
 * <p>The run's own 404s teach it what the target's not-found page looks like
 * (see {@link Soft404}), so a custom error page served with a 200 is reported
 * to the listener as a soft 404 instead of a hit.
 */
public final class ContentDiscovery {

    public interface Listener {
        void hit(String path, int status, int length);
        /** A path whose 200 response is the target's learned not-found page: shown, but not a find. */
        default void soft404(String path, int status, int length) {}
        void progress(int done, int total);
        void finished();
    }

    private final SuiteContext ctx;
    private volatile ExecutorService pool;
    private volatile boolean stopped;

    public ContentDiscovery(SuiteContext ctx) { this.ctx = ctx; }

    public void stop() {
        stopped = true;
        if (pool != null) pool.shutdownNow();
    }

    /**
     * A response exists for discovery purposes when it is not a 404, not a
     * server error and not a transport failure. A 3xx counts as a hit: this
     * tool does not follow redirects, so a 301 answering a forced browse is
     * real information about the path. A 5xx is the server failing to answer,
     * not the path existing - it is treated like any other error: nothing is
     * recorded and nothing is reported as found.
     */
    public static boolean isHit(int status) { return status > 0 && status != 404 && status < 500; }

    public void start(HttpService base, List<String> paths, int threads, long throttleMs, Listener l) {
        stopped = false;
        Soft404 soft = new Soft404();   // the run's not-found shapes, learned from its own 404s
        int total = paths.size();
        l.progress(0, total);
        ThreadFactory tf = r -> { Thread t = new Thread(r, "discovery"); t.setDaemon(true); return t; };
        pool = Executors.newFixedThreadPool(Math.max(1, threads), tf);
        AtomicInteger done = new AtomicInteger(0);
        for (String path : paths) {
            pool.submit(() -> {
                try {
                    if (stopped || Thread.currentThread().isInterrupted()) return;
                    if (throttleMs > 0) { try { Thread.sleep(throttleMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; } }
                    probe(base, path, soft, l);
                } catch (Exception e) {
                    // The Future is discarded, so without this the failure is
                    // invisible and the run never reports itself finished.
                    Debug.log("discovery probe " + path + ": " + e);
                } finally {
                    // Counted on every path, including the stopped one, so the
                    // window's progress and finished state always resolve.
                    int d = done.incrementAndGet();
                    l.progress(d, total);
                    if (d == total) l.finished();
                }
            });
        }
        if (total == 0) l.finished();
        pool.shutdown();
    }

    private void probe(HttpService base, String path, Soft404 soft, Listener l) {
        HttpMessage req = new HttpMessage(Bytes.bytes(
                "GET " + path + " HTTP/1.1\r\nHost: " + hostHeader(base)
                        + "\r\nUser-Agent: BarfSuite-discovery\r\nAccept: */*\r\nConnection: close\r\n\r\n"));
        HttpClient.Options opt = new HttpClient.Options();
        opt.followRedirects = false;
        opt.unpackGzip = true;
        if (ctx != null) { opt.session = ctx.sessions(); opt.sessionTool = "discovery"; }
        HttpClient.Result r = new HttpClient().send(base, req, opt);
        if (!r.ok()) return;
        int status = r.response.statusCode();
        // A real 404 teaches the run what this target's not-found page looks
        // like, so a custom error page answering 200 later is not a false hit.
        if (status == 404) { soft.learn(r.response.bodyText()); return; }
        if (!isHit(status)) return;
        if (soft.matches(r.response.bodyText())) { l.soft404(path, status, r.response.length()); return; }

        if (ctx != null) {
            LogEntry e = new LogEntry("discovery", base, req);
            e.setResponse(r.response);
            e.setRemoteIp(r.remoteIp);
            ctx.store().add(e);
            ctx.siteMapChanged(e);
        }
        l.hit(path, status, r.response.length());
    }

    private static String hostHeader(HttpService svc) {
        return svc.defaultPort() ? svc.host() : svc.host() + ":" + svc.port();
    }
}
