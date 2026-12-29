package barfsuite.engine;

import barfsuite.gate.GateRules;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.Map;
import java.util.function.Predicate;

/**
 * variable Barf Suite has written is looked at, one that has run out is
 * passed over, a hold naming no scan holds every scan of the site, and a hold
 * naming scans holds only those - "S3" crawl 3, "A5" audit 5, "J" the browser
 * crawl. Sites match without regard to case, as hostnames do. The engine's
 * own way of telling which scan is sending a request is passed in as a
 * predicate, so everything here is decided apart from the engine.
 */
public final class GateHoldTest {

    /** A hold Barf Suite has written: the variable name and its "untilMillis token token ..." value. */
    private static Map.Entry<String, String> hold(String value) {
        return Map.entry(GateRules.HOLD_PREFIX + "1", value);
    }

    /** The gate's decision for a site, with the scan named by {@code scan} sending the request. */
    private static boolean held(Map.Entry<String, String> v, String site, long now, String scan) {
        Predicate<String> isScan = named -> named.equals(scan);
        return GateRules.held(site, Map.ofEntries(v), now, isScan);
    }

    public void run() {
        Harness.suite("scan hold variables");

        Harness.test("a hold in force keeps the site's scans waiting", () -> {
            Expect.isTrue(held(hold("1700000000000 app.test:443"), "app.test:443", 1600000000000L, "A5"),
                    "the site is held, whoever is scanning it");
            Expect.isTrue(held(hold("1700000000000 127.0.0.1:3000"), "127.0.0.1:3000", 1699999999999L, "S3"),
                    "up to its last moment");
        });

        Harness.test("a hold whose time has passed holds nothing", () -> {
            Expect.isFalse(held(hold("1700000000000 app.test:443"), "app.test:443", 1700000000000L, "A5"),
                    "at its own time it is over");
            Expect.isFalse(held(hold("1700000000000 app.test:443"), "app.test:443", 1800000000000L, "J"),
                    "and after it");
            Expect.isFalse(held(hold("not-a-time app.test:443"), "app.test:443", 1000L, "A5"),
                    "a value that cannot be read holds nobody");
        });

        Harness.test("sites match without regard to case", () -> {
            Expect.isTrue(held(hold("1700000000000 App.Test:443"), "app.test:443", 1600000000000L, "A5"),
                    "the variable's case");
            Expect.isTrue(held(hold("1700000000000 app.test:443"), "APP.TEST:443", 1600000000000L, "A5"),
                    "the request's case");
        });

        Harness.test("a hold naming scans holds only those", () -> {
            String value = "1700000000000 app.test:443 S3 A2 J";
            Expect.isTrue(held(hold(value), "app.test:443", 1600000000000L, "S3"), "crawl 3");
            Expect.isTrue(held(hold(value), "app.test:443", 1600000000000L, "A2"), "audit 2");
            Expect.isTrue(held(hold(value), "app.test:443", 1600000000000L, "J"), "the browser crawl");
            Expect.isFalse(held(hold(value), "app.test:443", 1600000000000L, "A9"), "audit 9 is another scan");
            Expect.isFalse(held(hold(value), "app.test:443", 1600000000000L, "S4"), "and crawl 4");
            Expect.isFalse(held(hold(value), "other.test:80", 1600000000000L, "S3"), "and another site is not touched");
        });

        Harness.test("a variable that is not a hold, or an empty hold, is passed over", () -> {
            var notHold = Map.entry("barfsuite.sess.1", "1700000000000 app.test:443");
            Expect.isFalse(GateRules.held("app.test:443", Map.ofEntries(notHold), 1600000000000L, s -> true),
                    "a session variable is not a hold");
            Map<String, String> withNull = new java.util.HashMap<>();
            withNull.put(GateRules.HOLD_PREFIX + "2", null);
            Expect.isFalse(GateRules.held("app.test:443", withNull, 1600000000000L, s -> true),
                    "a hold with no value holds nobody");
            var blank = Map.entry(GateRules.HOLD_PREFIX + "3", "   ");
            Expect.isFalse(GateRules.held("app.test:443", Map.ofEntries(blank), 1600000000000L, s -> true),
                    "a blank value names nothing");
        });

        Harness.test("one holding variable among many is enough, and any of them can hold the scan", () -> {
            Map<String, String> vars = Map.of(
                    "other.key", "1700000000000 app.test:443",
                    GateRules.HOLD_PREFIX + "a", "1000 app.test:443 A5",   // run out
                    GateRules.HOLD_PREFIX + "b", "9999999999999 app.test:443 J");
            Expect.isTrue(GateRules.held("app.test:443", vars, 2000L, s -> s.equals("J")),
                    "the live hold names this browser crawl");
            Expect.isFalse(GateRules.held("app.test:443", vars, 2000L, s -> s.equals("A5")),
                    "and the run-out one does not hold this audit");
        });
    }
}
