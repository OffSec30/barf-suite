package barfsuite.session;

import barfsuite.core.Bytes;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * A Set-Cookie Domain that does not match the origin host is rejected
 * entirely: one scoped target cannot plant cookies for another.
 */
public final class CookieJarDomainTest {

    private static CookieJar jarFrom(String originHost, String setCookie) {
        CookieJar jar = new CookieJar();
        jar.updateFrom(new HttpService(originHost, 80, false),
                new HttpMessage(Bytes.bytes("HTTP/1.1 200 OK\nSet-Cookie: " + setCookie + "\n")));
        return jar;
    }

    public void run() {
        Harness.suite("cookie jar domain");

        Harness.test("a Domain for another host is rejected entirely", () -> {
            CookieJar jar = jarFrom("target-a.test", "session=x; Domain=target-b.test");
            Expect.equal(jar.size(), 0, "the cross-domain cookie did not enter the jar");
        });

        Harness.test("a Domain parent of the origin is accepted", () -> {
            CookieJar jar = jarFrom("sub.target-a.test", "session=x; Domain=target-a.test");
            Expect.equal(jar.size(), 1, "the parent-domain cookie entered the jar");
            Expect.isTrue(jar.all().get(0).domain.equals("target-a.test"), "the domain is the parent");
        });

        Harness.test("no Domain means host-only", () -> {
            CookieJar jar = jarFrom("target-a.test", "session=x");
            Expect.equal(jar.size(), 1, "the host-only cookie entered the jar");
            Expect.isTrue(jar.all().get(0).domain.equals("target-a.test"), "the domain is the origin host");
        });

        Harness.test("a leading dot in Domain is stripped and still validated", () -> {
            CookieJar jar = jarFrom("sub.target-a.test", "session=x; Domain=.target-a.test");
            Expect.equal(jar.size(), 1, "the dotted parent-domain cookie entered the jar");
            CookieJar other = jarFrom("sub.target-a.test", "session=x; Domain=.other.test");
            Expect.equal(other.size(), 0, "a dotted foreign domain is still rejected");
        });

        Harness.test("an empty Domain is ignored and the cookie stays host-only", () -> {
            CookieJar jar = jarFrom("target-a.test", "session=x; Domain=");
            Expect.equal(jar.size(), 1, "the cookie entered the jar as host-only");
            Expect.isTrue(jar.all().get(0).domain.equals("target-a.test"), "the domain is the origin host");
        });

        Harness.test("a cookie for an IP origin cannot cross to a sibling IP", () -> {
            CookieJar jar = jarFrom("127.0.0.1", "session=x; Domain=0.0.1");
            Expect.equal(jar.size(), 0, "the suffix bleed into a sibling IP is rejected");
            CookieJar same = jarFrom("127.0.0.1", "session=x; Domain=127.0.0.1");
            Expect.equal(same.size(), 1, "the exact IP domain is accepted");
        });

        Harness.test("a Domain that is a public suffix stays host-only", () -> {
            CookieJar jar = jarFrom("shop.co.uk", "session=x; Domain=co.uk");
            Expect.equal(jar.size(), 1, "the cookie entered");
            Expect.isTrue(jar.all().get(0).hostOnly, "the public-suffix Domain was ignored");
            Expect.isTrue(headerFor(jar, "other.co.uk") == null, "nothing reaches the sibling registrable domain");
            Expect.isTrue(headerFor(jar, "shop.co.uk") != null, "the origin host still gets it");
        });

        Harness.test("a wildcard public suffix (ck) makes its children host-only", () -> {
            CookieJar jar = jarFrom("a.foo.ck", "session=x; Domain=foo.ck");
            Expect.equal(jar.size(), 1, "the cookie entered");
            Expect.isTrue(jar.all().get(0).hostOnly, "*.foo.ck style rules: the Domain was ignored");
            Expect.isTrue(headerFor(jar, "b.foo.ck") == null, "nothing reaches a sibling registrable domain");
        });

        Harness.test("a public-suffix Domain of a punycode host is recognized", () -> {
            CookieJar jar = jarFrom("blog.xn--e1afmkfd.xn--p1ai", "session=x; Domain=xn--p1ai");
            Expect.equal(jar.size(), 1, "the cookie entered");
            Expect.isTrue(jar.all().get(0).hostOnly, "the punycode public suffix was recognized");
        });

        Harness.test("github.io buckets do not share a parent-domain cookie", () -> {
            CookieJar jar = jarFrom("my.github.io", "session=x; Domain=github.io");
            Expect.equal(jar.size(), 1, "the cookie entered");
            Expect.isTrue(headerFor(jar, "other.github.io") == null, "one project cannot read another's cookie");
        });

        Harness.test("a host-only cookie (no Domain) stays on its host", () -> {
            CookieJar jar = jarFrom("target-a.test", "session=x");
            Expect.isTrue(headerFor(jar, "sub.target-a.test") == null, "the host-only cookie never reaches a subdomain");
            Expect.isTrue(headerFor(jar, "target-a.test") != null, "the host itself gets it");
        });

        Harness.test("a huge Max-Age saturates instead of wrapping negative", () -> {
            CookieJar jar = jarFrom("target-a.test", "session=x; Max-Age=9223372036854776");
            Expect.equal(jar.size(), 1, "the cookie entered");
            Expect.isTrue(jar.all().get(0).expires > System.currentTimeMillis(), "the expiry is in the future");
        });

        Harness.test("a Set-Cookie with no origin host is not stored", () -> {
            CookieJar jar = jarFrom("", "session=x");
            Expect.equal(jar.size(), 0, "nothing to attach the cookie to");
        });
    }

    private static String headerFor(CookieJar jar, String host) {
        barfsuite.core.HttpService svc = new barfsuite.core.HttpService(host, 80, false);
        barfsuite.core.HttpMessage req = new barfsuite.core.HttpMessage(Bytes.bytes("GET / HTTP/1.1\n"));
        return jar.headerFor(svc, req, null);
    }
}
