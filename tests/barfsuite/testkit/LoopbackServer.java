package barfsuite.testkit;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A loopback HTTP server a test can hold conversations with: an ephemeral port
 * on 127.0.0.1, one lambda answering every request, and every request captured
 * for the assertions.
 *
 * <p>Built for tests of the proxy and any other client-facing piece; nothing
 * in the current suite needs it yet, so it is delivered ready for the next
 * test that does. Connections are accepted on daemon threads, so a test that
 * forgets to {@link #close()} cannot hold the run open.
 *
 * <pre>{@code
 * try (LoopbackServer server = new LoopbackServer(req -> new LoopbackServer.Response(200, "ok " + req.path()))) {
 *     int port = server.port();
 *     // ... point the code under test at http://127.0.0.1:port/ ...
 *     LoopbackServer.Request seen = server.requests().get(0);
 * }</pre>
 */
public final class LoopbackServer implements AutoCloseable {

    /** One request the server received, its body decoded by its Content-Length. */
    public record Request(String method, String path, Map<String, String> headers, byte[] body) {
        /** The body as text, for the usual text-shaped test traffic. */
        public String bodyText() { return new String(body, StandardCharsets.UTF_8); }
    }

    /** What the answering lambda sends back: a status line and a body. */
    public record Response(int status, String body) {
        public static Response ok(String body) { return new Response(200, body); }
    }

    private final ServerSocket socket;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Function<Request, Response> answer;
    private final List<Thread> workers = new ArrayList<>();

    /** Serves 127.0.0.1 on an ephemeral port until closed; every request is answered by {@code answer}. */
    public LoopbackServer(Function<Request, Response> answer) throws IOException {
        this.answer = answer;
        this.socket = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        Thread acceptor = new Thread(this::acceptLoop, "loopback-server-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    /** The port to point the code under test at. */
    public int port() {
        return socket.getLocalPort();
    }

    /** Every request received so far, in the order they arrived. */
    public List<Request> requests() {
        return requests;
    }

    private void acceptLoop() {
        while (!socket.isClosed()) {
            try {
                Socket conn = socket.accept();
                Thread w = new Thread(() -> serve(conn), "loopback-server-conn");
                w.setDaemon(true);
                workers.add(w);
                w.start();
            } catch (IOException e) {
                return;   // closed, or the socket gave out: either ends the server
            }
        }
    }

    /** One request in, one answer out; a client that hangs up mid-request is simply dropped. */
    private void serve(Socket conn) {
        try (conn; Socket c = conn) {
            conn.setSoTimeout(10_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.US_ASCII));
            String line = in.readLine();
            if (line == null || line.isBlank()) return;
            String[] head = line.trim().split(" ");
            Map<String, String> headers = new LinkedHashMap<>();
            int contentLength = 0;
            for (String h; (h = in.readLine()) != null && !h.isBlank(); ) {
                int colon = h.indexOf(':');
                if (colon <= 0) continue;
                String name = h.substring(0, colon).trim();
                String value = h.substring(colon + 1).trim();
                headers.put(name.toLowerCase(java.util.Locale.ROOT), value);
                if (name.equalsIgnoreCase("Content-Length")) {
                    try { contentLength = Integer.parseInt(value); } catch (NumberFormatException ignore) { }
                }
            }
            byte[] body = new byte[Math.max(0, contentLength)];
            for (int read = 0; read < body.length; ) {
                int b = in.read();   // the same stream the headers came from: the reader may hold body bytes in its buffer
                if (b < 0) break;
                body[read++] = (byte) b;
            }
            String method = head.length > 0 ? head[0] : "";
            String path = head.length > 1 ? head[1] : "/";
            requests.add(new Request(method, path, headers, body));
            Response out = answer.apply(new Request(method, path, headers, body));
            byte[] payload = (out == null ? "" : out.body()).getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            os.write(("HTTP/1.1 " + (out == null ? 200 : out.status()) + " Answer\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + payload.length + "\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            os.write(payload);
            os.flush();
        } catch (IOException e) {
            // a dropped or timed-out client is not the server's problem
        }
    }

    /** Stops accepting and closes the listening socket; the workers are daemons and die with the run. */
    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignore) { }
    }
}
