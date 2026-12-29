package barfsuite.discovery;

import barfsuite.core.HttpService;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Tests soft-404 detection: the shape baseline learned from a target's real
 * 404s (pure cases), and a live discovery run where the target answers its
 * custom error page with a 200 - those paths are reported as soft 404, not as
 * finds, while a genuinely existing page still is.
 */
public final class Soft404Test {

    /** The target's custom not-found page, with only the request id changing. */
    private static final String NOT_FOUND = "Error 404: the page you asked for was not found. Request id 12345.";

    public void run() {
        Harness.suite("soft 404");

        Harness.test("normalise collapses digit runs and squeezes whitespace", () -> {
            Expect.equal(Soft404.normalize("Page 12 not found, id 345"), "Page # not found, id #", "digit runs");
            Expect.equal(Soft404.normalize("a  \t\n b"), "a b", "whitespace squeeze");
            Expect.equal(Soft404.normalize("  trailing "), "trailing", "trimmed");
            Expect.equal(Soft404.normalize(null), "", "null is empty");
            Expect.equal(Soft404.normalize(""), "", "empty is empty");
        });

        Harness.test("a 200 whose body matches a learned 404 is a soft 404", () -> {
            Soft404 soft = new Soft404();
            Expect.isFalse(soft.matches(NOT_FOUND), "nothing learned yet, nothing matches");
            soft.learn("HTTP body of a 404: " + NOT_FOUND);
            Expect.isTrue(soft.learned(), "the baseline was learned");
            // Same page with a different id in it: the shape is the same.
            Expect.isTrue(soft.matches("HTTP body of a 200: " + NOT_FOUND.replace("12345", "98765")),
                    "same shape, different digits");
            Expect.isFalse(soft.matches("<html><body>Welcome to the admin panel</body></html>"),
                    "a real page is not a soft 404");
            Expect.isFalse(soft.matches("Error 404"), "a fragment of the page is not the page");
        });

        Harness.test("the raw size must be close to the baseline's, not just the shape", () -> {
            Soft404 soft = new Soft404();
            soft.learn(NOT_FOUND);
            // The same shape after normalisation, but twice the raw length: every
            // space doubled. The shape matches, the size guard refuses it.
            StringBuilder padded = new StringBuilder();
            for (char c : NOT_FOUND.toCharArray()) {
                padded.append(c);
                if (c == ' ') padded.append(' ');
            }
            Expect.isTrue(padded.length() > NOT_FOUND.length(), "the padded body is longer");
            Expect.isFalse(soft.matches(padded.toString()), "same shape but far longer does not match");
            Expect.isFalse(soft.matches(NOT_FOUND.replace(" ", "   ")), "nor with tripled spaces");
        });

        Harness.test("learning keeps at most the first shapes and forgets nothing live", () -> {
            Soft404 soft = new Soft404();
            // Thirteen genuinely distinct shapes (digits would all normalise alike).
            for (int n = 0; n < Soft404.MAX_BASELINES + 5; n++) soft.learn("not found kind " + (char) ('a' + n) + ".");
            Expect.isTrue(soft.baselines().size() <= Soft404.MAX_BASELINES, "capped at MAX_BASELINES");
            Expect.equal(soft.baselines().size(), Soft404.MAX_BASELINES, "the cap is reached");
            // The same shape twice is stored once.
            Soft404 once = new Soft404();
            once.learn(NOT_FOUND);
            once.learn(NOT_FOUND.replace("12345", "5"));
            Expect.equal(once.baselines().size(), 1, "one shape, one baseline");
        });

        Harness.test("a live run reports the custom error page as soft 404 and real pages as hits", () -> {
            ServerSocket server;
            try { server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress()); }
            catch (Exception e) { throw new RuntimeException(e); }
            Thread t = new Thread(() -> serve(server), "soft404-fake");
            t.setDaemon(true);
            t.start();

            ContentDiscovery disco = new ContentDiscovery(null); // null ctx: no store side effects
            ConcurrentHashMap<String, Integer> hits = new ConcurrentHashMap<>();
            ConcurrentHashMap<String, Integer> softs = new ConcurrentHashMap<>();
            CountDownLatch done = new CountDownLatch(1);
            // One thread, in this order: the 404s are learned before the paths
            // whose 200 body copies the error page arrive.
            List<String> paths = List.of("/missing1", "/missing2", "/soft1", "/soft2", "/admin");
            disco.start(new HttpService("127.0.0.1", server.getLocalPort(), false), paths, 1, 0,
                    new ContentDiscovery.Listener() {
                        public void hit(String path, int status, int length) { hits.put(path, status); }
                        public void soft404(String path, int status, int length) { softs.put(path, status); }
                        public void progress(int d, int total) {}
                        public void finished() { done.countDown(); }
                    });
            try { Expect.isTrue(done.await(10, TimeUnit.SECONDS), "run finished in time"); }
            catch (InterruptedException e) { throw new RuntimeException(e); }
            try { server.close(); } catch (Exception ignored) {}

            Expect.isTrue(hits.containsKey("/admin"), "the real page is a hit");
            Expect.equal(hits.size(), 1, "nothing else is a find");
            Expect.isTrue(softs.containsKey("/soft1"), "the error page with a 200 is a soft 404");
            Expect.isTrue(softs.containsKey("/soft2"), "and so is the second one");
            Expect.equal(softs.size(), 2, "only the two copies are soft 404s");
            Expect.isFalse(hits.containsKey("/soft1"), "a soft 404 is not counted as found");
        });
    }

    // A tiny server: 404 for /missing*, the error page with a 200 for /soft*, a real page for /admin.
    private static void serve(ServerSocket server) {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                new Thread(() -> handle(s)).start();
            } catch (Exception e) { return; }
        }
    }

    private static void handle(Socket s) {
        try (s) {
            InputStream in = s.getInputStream();
            StringBuilder head = new StringBuilder();
            int b, state = 0;
            while (state < 4 && (b = in.read()) >= 0) {
                head.append((char) b);
                if ((state == 0 || state == 2) && b == 13) state++;
                else if ((state == 1 || state == 3) && b == 10) state++;
                else state = 0;
            }
            String first = head.toString().split("\r\n", 2)[0];
            String path = first.split(" ").length >= 2 ? first.split(" ")[1] : "/";
            String body;
            int status;
            if (path.startsWith("/missing")) {
                status = 404;
                body = NOT_FOUND;                       // digits differ per request in a real target
            } else if (path.startsWith("/soft")) {
                status = 200;
                body = NOT_FOUND.replace("12345", path.equals("/soft1") ? "777" : "888");
            } else {
                status = 200;
                body = "<html><body>Welcome to the admin panel</body></html>";
            }
            String resp = "HTTP/1.1 " + (status == 200 ? "200 OK" : "404 Not Found")
                    + "\r\nContent-Type: text/html\r\nContent-Length: " + body.length()
                    + "\r\nConnection: close\r\n\r\n" + body;
            OutputStream out = s.getOutputStream();
            out.write(resp.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        } catch (Exception ignored) {}
    }
}
