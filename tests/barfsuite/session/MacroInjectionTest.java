package barfsuite.session;

import barfsuite.core.Bytes;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Tests that values a macro extracts are injected into its later requests: the
 * {name} placeholder substitution as a pure function, and a live three-request
 * macro against a local server that echoes what actually arrived - including
 * the body, so a stale Content-Length would fail the test.
 */
public final class MacroInjectionTest {

    private static final String TOKEN = "Zk9x2Lm8";

    private static HttpMessage req(String raw) { return new HttpMessage(Bytes.bytes(raw)); }

    public void run() {
        Harness.suite("macro extraction injection");

        Harness.test("substitute replaces {name} and {{name}} with extracted values", () -> {
            Map<String, String> vals = Map.of("token", "T1");
            Expect.equal(Macro.substitute("X-Token: {token}", vals), "X-Token: T1", "single brace");
            Expect.equal(Macro.substitute("X-Token: {{token}}", vals), "X-Token: T1", "double brace");
            Expect.equal(Macro.substitute("no values here", vals), "no values here", "text without placeholders");
        });

        Harness.test("substitute leaves unknown, unclosed and overlapping names alone", () -> {
            Map<String, String> vals = Map.of("token", "T1", "token2", "T2");
            Expect.equal(Macro.substitute("{absent}", vals), "{absent}", "unknown name kept");
            Expect.equal(Macro.substitute("{token2}", vals), "T2", "the full name is matched, not a prefix");
            Expect.equal(Macro.substitute("{token", vals), "{token", "unclosed brace kept");
            Expect.equal(Macro.substitute("a { lone brace", vals), "a { lone brace", "a lone brace is text");
        });

        Harness.test("a substituted value is never rescanned for more placeholders", () -> {
            Map<String, String> vals = Map.of("a", "{b}", "b", "gone");
            Expect.equal(Macro.substitute("{a}", vals), "{b}", "value kept as it was extracted");
        });

        Harness.test("substitute is a no-op without values or text", () -> {
            Expect.equal(Macro.substitute("{a}", Map.of()), "{a}", "empty map");
            Expect.isNull(Macro.substitute(null, Map.of("a", "b")), "null text");
            Expect.equal(Macro.substitute("text", null), "text", "null map");
        });

        Harness.test("a live macro extracts a token and injects it into the next request", () -> {
            try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
                Thread t = new Thread(() -> serve(server), "macro-fake");
                t.setDaemon(true);
                t.start();
                HttpService svc = new HttpService("127.0.0.1", server.getLocalPort(), false);
                String host = "Host: 127.0.0.1:" + server.getLocalPort() + "\r\n";

                Macro m = new Macro("login");
                m.extractions.add(new Extraction("token", Extraction.From.REGEX, "csrf=([A-Za-z0-9]+)"));
                m.items.add(new Macro.Item(svc, req(
                        "POST /login HTTP/1.1\r\n" + host + "Content-Length: 0\r\nConnection: close\r\n\r\n")));
                m.items.add(new Macro.Item(svc, req(
                        "POST /api?t={token} HTTP/1.1\r\n" + host + "X-Token: {token}\r\n"
                      + "Content-Type: application/json\r\nContent-Length: 15\r\nConnection: close\r\n\r\n"
                      + "{\"t\":\"{token}\"}")));
                // A name no extraction fills: the placeholder must reach the server as it was recorded.
                m.items.add(new Macro.Item(svc, req(
                        "GET /plain HTTP/1.1\r\n" + host + "X-Token: {absent}\r\nConnection: close\r\n\r\n")));

                Map<String, String> vals = m.run(new CookieJar(), null);
                Expect.equal(vals.get("token"), TOKEN, "the extraction returned the token");
                String api = echoFor("/api", 2000), plain = echoFor("/plain", 2000);

                // The server saw the token in the target, the header and the body, and the
                // corrected Content-Length let it read the whole body.
                Expect.isTrue(api != null && api.contains("line=POST /api?t=" + TOKEN + " HTTP/1.1"), "target injected");
                Expect.isTrue(api != null && api.contains("x-token=" + TOKEN), "header injected");
                Expect.isTrue(api != null && api.contains("body={\"t\":\"" + TOKEN + "\"}"), "body injected in full");
                Expect.isTrue(plain != null && plain.contains("x-token={absent}"), "a name with no value stays as recorded");

                // The stored requests keep their placeholders, so the macro replays the same way.
                Expect.isTrue(Bytes.str(m.items.get(1).request().raw()).contains("{token}"), "stored request unchanged");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
    }

    // ---- a tiny echo server: one request per connection ----

    /** What each path's request looked like on the server, keyed by path. */
    private static final java.util.concurrent.ConcurrentHashMap<String, String> ECHOES = new java.util.concurrent.ConcurrentHashMap<>();

    /** The echo for a path, waiting up to {@code ms} for it to arrive. */
    private static String echoFor(String path, long ms) {
        long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until) {
            String e = ECHOES.get(path);
            if (e != null) return e;
            try { Thread.sleep(20); } catch (InterruptedException ignored) {}
        }
        return ECHOES.get(path);
    }

    private static void serve(ServerSocket server) {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                handle(s);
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
            String[] lines = head.toString().split("\r\n");
            String line = lines[0];
            int contentLength = 0, tokenAt = -1;
            for (int i = 1; i < lines.length; i++) {
                String l = lines[i].toLowerCase(Locale.ROOT);
                if (l.startsWith("content-length:")) contentLength = Integer.parseInt(l.substring(15).trim());
                if (l.startsWith("x-token:")) tokenAt = i;
            }
            // Read exactly Content-Length bytes: an uncorrected length after an
            // injection cuts the body, and the echo below fails the test.
            byte[] sent = new byte[contentLength];
            for (int read = 0; read < contentLength; read++) {
                int v = in.read();
                if (v < 0) break;
                sent[read] = (byte) v;
            }
            String body;
            if (pathOf(line).equals("/login")) {
                // The login form: the response the macro's extraction reads the token from.
                body = "<html><form method=\"post\" action=\"/api?csrf=" + TOKEN
                        + "\"><input name=\"user\"></form></html>";
            } else {
                String echo = "line=" + line + "\n"
                        + (tokenAt < 0 ? "x-token=\n" : "x-token=" + lines[tokenAt].substring(8).trim() + "\n")
                        + "body=" + new String(sent, StandardCharsets.ISO_8859_1);
                // Remembered before the response is written, so the caller that
                // received the response never reads a stale echo.
                ECHOES.put(pathOf(line), echo);
                body = echo;
            }
            String resp = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: "
                    + body.length() + "\r\nConnection: close\r\n\r\n" + body;
            OutputStream out = s.getOutputStream();
            out.write(resp.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        } catch (Exception ignored) {}
    }

    /** The path part of a request line, without any query. */
    private static String pathOf(String line) {
        String[] parts = line.split(" ");
        String target = parts.length >= 2 ? parts[1] : "/";
        int q = target.indexOf('?');
        return q < 0 ? target : target.substring(0, q);
    }
}
