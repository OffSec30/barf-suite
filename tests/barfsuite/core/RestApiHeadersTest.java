package barfsuite.core;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The two guards that keep a web page out of the REST API: the Host header
 * must name this machine (no rebound name answers), and a request that
 * changes state must carry {@code X-Barf-Suite: 1}, which a cross-origin page
 * cannot add without a CORS preflight - which this service never answers.
 */
public final class RestApiHeadersTest {

    private static final String BODY = "{\"urls\":[\"http://a.test/\"]}";

    private static HttpMessage post(String host, String extra) {
        StringBuilder h = new StringBuilder("POST /v0.1/scan HTTP/1.1\r\n");
        if (host != null) h.append("Host: ").append(host).append("\r\n");
        if (extra != null) h.append(extra).append("\r\n");
        return new HttpMessage(Bytes.bytes(h.append("\r\n").toString()));
    }

    private static HttpMessage get(String host) {
        StringBuilder h = new StringBuilder("GET /v0.1/issues HTTP/1.1\r\n");
        if (host != null) h.append("Host: ").append(host).append("\r\n");
        return new HttpMessage(Bytes.bytes(h.append("\r\n").toString()));
    }

    public void run() {
        Harness.suite("rest api request guards");

        Harness.test("a Host header that does not name this machine is refused, before the key is even asked for", () -> {
            SuiteContext ctx = new SuiteContext();
            Settings s = ctx.settings();
            String good = RestApi.newKey();
            try {
                s.set(RestApi.KEYS, "true\tci\t2026-01-01\t" + RestApi.hash(good) + "\n");
                RestApi api = ctx.restApi();
                String[] rebound = api.handle("POST", "/" + good + "/v0.1/scan", BODY, post("localhost.evil.test", "X-Barf-Suite: 1"));
                Expect.isTrue(rebound[0].startsWith("400"), "a rebound name: " + rebound[0]);
                String[] attacker = api.handle("POST", "/" + good + "/v0.1/scan", BODY, post("attacker.test", "X-Barf-Suite: 1"));
                Expect.isTrue(attacker[0].startsWith("400"), "another host: " + attacker[0]);
                String[] missing = api.handle("POST", "/" + good + "/v0.1/scan", BODY, post(null, null));
                Expect.isTrue(missing[0].startsWith("400"), "no Host header at all: " + missing[0]);
                String[] got = api.handle("GET", "/" + good + "/v0.1/issues", "", get("attacker.test"));
                Expect.isTrue(got[0].startsWith("400"), "a GET is held to the same rule: " + got[0]);
            } finally { s.remove(RestApi.KEYS); }
        });

        Harness.test("the loopback names answer, and a mutation needs the suite's own header", () -> {
            SuiteContext ctx = new SuiteContext();
            Settings s = ctx.settings();
            try {
                s.set(RestApi.NO_KEY, "true");
                RestApi api = ctx.restApi();
                String[] noHeader = api.handle("POST", "/v0.1/scan", BODY, post("127.0.0.1:1337", null));
                Expect.isTrue(noHeader[0].startsWith("403"), "POST without the header: " + noHeader[0]);
                String[] wrongValue = api.handle("POST", "/v0.1/scan", BODY, post("localhost:1337", "X-Barf-Suite: yes"));
                Expect.isTrue(wrongValue[0].startsWith("403"), "the header must say 1: " + wrongValue[0]);
                String[] ipv6 = api.handle("POST", "/v0.1/scan", BODY, post("[::1]:1337", "X-Barf-Suite: 1"));
                Expect.isTrue(ipv6[0].startsWith("503"), "[::1] with the header passes the guards: " + ipv6[0]);
                String[] good = api.handle("POST", "/v0.1/scan", BODY, post("127.0.0.1:1337", "X-Barf-Suite: 1"));
                Expect.isTrue(good[0].startsWith("503"), "the loopback with the header passes the guards: " + good[0]);
            } finally { s.remove(RestApi.NO_KEY); }
        });

        Harness.test("the form without headers - the one the endpoint tests use - has no guards of its own", () -> {
            SuiteContext ctx = new SuiteContext();
            Settings s = ctx.settings();
            try {
                s.set(RestApi.NO_KEY, "true");
                RestApi api = ctx.restApi();
                String[] answered = api.handle("POST", "/v0.1/scan", BODY);
                Expect.isTrue(answered[0].startsWith("503"), "it goes straight to the endpoint: " + answered[0]);
            } finally { s.remove(RestApi.NO_KEY); }
        });

        Harness.test("a boot with keys switched off says so once", () -> {
            SuiteContext ctx = new SuiteContext();
            Settings s = ctx.settings();
            try {
                s.set(RestApi.NO_KEY, "true");
                RestApi api = ctx.restApi();
                api.handle("POST", "/v0.1/scan", BODY, post("127.0.0.1:1337", "X-Barf-Suite: 1"));
                Expect.equal(ctx.alerts().size(), 1, "the warning is raised");
                Expect.isTrue(ctx.alerts().get(0).message.contains("without a key"), "it names the mode");
                ctx.clearAlerts();
                api.handle("POST", "/v0.1/scan", BODY, post("127.0.0.1:1337", "X-Barf-Suite: 1"));
                Expect.equal(ctx.alerts().size(), 0, "and only once");
            } finally { s.remove(RestApi.NO_KEY); }
        });
    }
}
