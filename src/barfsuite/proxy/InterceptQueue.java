package barfsuite.proxy;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Hands a message to the UI and blocks the connection thread until the user
 * forwards or drops it. One item is presented at a time, which is what makes
 * the intercept tab comprehensible.
 */
public class InterceptQueue {

    public enum Action { FORWARD, DROP }

    public static class Pending {
        public final HttpService service;
        public final HttpMessage message;
        public final boolean isRequest;
        public final HttpMessage relatedRequest;
        private final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        private final java.util.concurrent.atomic.AtomicBoolean decided = new java.util.concurrent.atomic.AtomicBoolean();
        private volatile Action action = Action.FORWARD;
        private volatile byte[] edited;

        public Pending(HttpService service, HttpMessage message, boolean isRequest, HttpMessage relatedRequest) {
            this.service = service; this.message = message;
            this.isRequest = isRequest; this.relatedRequest = relatedRequest;
        }

        public void resolve(Action a, byte[] editedBytes) {
            // One decision per pending: a releaseAll that races the user's
            // forward (or a second click) must not overwrite the first call,
            // or an edit the operator never confirmed would go out.
            if (!decided.compareAndSet(false, true)) return;
            this.action = a;
            this.edited = editedBytes;
            latch.countDown();
        }

        public Action await() {
            try { latch.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return action;
        }

        public byte[] editedBytes() { return edited; }
        public boolean wasEdited()  { return edited != null && !java.util.Arrays.equals(edited, message.raw()); }
    }

    public interface Presenter { void present(Pending p); void cleared(Pending p); }

    private final LinkedBlockingQueue<Pending> queue = new LinkedBlockingQueue<>();
    private volatile Presenter presenter;
    private volatile Pending current;

    public void setPresenter(Presenter p) { this.presenter = p; }

    /** Called on a connection thread. Blocks until the user decides. */
    public Action submit(Pending p) {
        try {
            // The put and the pump share the queue's lock, so a releaseAll
            // running at the same moment cannot slip between them and leave a
            // pending blocking its connection thread with nobody to decide it.
            synchronized (this) {
                queue.put(p);
                pump();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Action.FORWARD;
        }
        return p.await();
    }

    private synchronized void pump() {
        if (current != null) return;
        Pending next = queue.poll();
        if (next == null) return;
        current = next;
        Presenter pr = presenter;
        if (pr != null) pr.present(next);
        else next.resolve(Action.FORWARD, null);
    }

    /** Called by the UI once the user has acted on the current item. */
    public synchronized void completed(Pending p) {
        if (current == p) {
            current = null;
            Presenter pr = presenter;
            if (pr != null) pr.cleared(p);
            pump();
        }
    }

    public Pending current() { return current; }

    /** The items waiting to be shown, plus the one being shown. */
    public int pendingCount() { return queue.size() + (current == null ? 0 : 1); }

    /** Release everything, used when interception is switched off. */
    public synchronized void releaseAll() {
        Pending c = current;
        if (c != null) {
            c.resolve(Action.FORWARD, null);
            Presenter pr = presenter;
            if (pr != null) pr.cleared(c);   // the tab must not keep showing it
        }
        current = null;
        Pending p;
        while ((p = queue.poll()) != null) p.resolve(Action.FORWARD, null);
    }

    public boolean awaitIdle(long millis) {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            if (current == null && queue.isEmpty()) return true;
            try { TimeUnit.MILLISECONDS.sleep(20); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }
}
