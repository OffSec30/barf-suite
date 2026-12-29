package barfsuite.target;

import barfsuite.core.Bytes;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.Arrays;
import java.util.List;

/**
 * What the background link hunt takes from a response: the HTML ones only,
 * within the size cap, and never more than the body holds. The hunt runs off
 * the event thread, so this part is pure text work.
 */
public final class LinkHuntTest {

    private static HttpService svc() { return HttpService.parse("http://127.0.0.1:3000/"); }

    /** An exchange with a request to the local site and, when given, a response. */
    private static LogEntry entry(String response) {
        LogEntry e = new LogEntry("crawl", svc(),
                new HttpMessage(Bytes.bytes("GET / HTTP/1.1\r\nHost: 127.0.0.1:3000\r\n\r\n")));
        if (response != null) e.setResponse(new HttpMessage(Bytes.bytes(response)));
        return e;
    }

    private static String html(String body) {
        return "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: "
                + body.length() + "\r\n\r\n" + body;
    }

    public void run() {
        Harness.suite("link hunt");

        Harness.test("an HTML response gives its links, in document order", () -> {
            List<String> l = TargetTool.linksIn(entry(html(
                    "<a href=\"/products\">Products</a><img src='/img/logo.png'><a href=\"https://other.example.net/help\"></a>")));
            Expect.equal(l, List.of("http://127.0.0.1:3000/products", "http://127.0.0.1:3000/img/logo.png",
                    "https://other.example.net/help"), "absolute links");
        });

        Harness.test("a response that is not HTML gives none", () -> {
            LogEntry e = entry("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 20\r\n\r\n{\"href\": \"/x\"}");
            Expect.isTrue(TargetTool.linksIn(e).isEmpty(), "json holds no links for the map");
        });

        Harness.test("a body over the size cap gives none", () -> {
            char[] big = new char[LinkFinder.MAX_CHARS + 1];
            Arrays.fill(big, 'x');
            LogEntry e = entry(html(new String(big) + "<a href=\"/after\"></a>"));
            Expect.isTrue(TargetTool.linksIn(e).isEmpty(), "the cost is not worth the links at the end");
        });

        Harness.test("an empty body gives none", () -> {
            LogEntry e = entry("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 0\r\n\r\n");
            Expect.isTrue(TargetTool.linksIn(e).isEmpty(), "nothing to look in");
        });

        Harness.test("an entry with no response gives none", () -> {
            LogEntry e = entry(null);
            Expect.isTrue(TargetTool.linksIn(e).isEmpty(), "no body was received");
        });
    }
}
