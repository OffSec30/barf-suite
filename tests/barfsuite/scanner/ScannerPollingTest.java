package barfsuite.scanner;

import barfsuite.engine.ZapScanner;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The scanner's incremental polling: each tick of the engine's listing feeds
 * the loop check only what is new, and the badge counts are recounted only
 * when alerts were read since the last count.
 */
public final class ScannerPollingTest {

    public void run() {
        Harness.suite("scanner polling");

        Harness.test("only the urls the cache has not seen are fresh", () -> {
            Set<String> known = new HashSet<>(List.of("http://a/", "http://b/"));
            List<String> tick = List.of("http://a/", "http://b/", "http://c/", "http://d/");
            List<String> fresh = ZapScanner.newUrls(tick, known);
            Expect.equal(fresh.size(), 2, "two new urls");
            Expect.equal(fresh.get(0), "http://c/", "the third is fresh");
            Expect.equal(fresh.get(1), "http://d/", "the fourth is fresh");
        });

        Harness.test("a listing that repeats itself feeds nothing", () -> {
            Set<String> known = new HashSet<>(List.of("http://a/", "http://b/"));
            List<String> fresh = ZapScanner.newUrls(List.of("http://a/", "http://b/"), known);
            Expect.isTrue(fresh.isEmpty(), "nothing new: the loop check is skipped");
        });

        Harness.test("a null entry in the listing never becomes a url", () -> {
            List<String> tick = new ArrayList<>();
            tick.add("http://a/");
            tick.add(null);   // the engine's listing should not hold one, but one must not stop the feed
            tick.add("http://b/");
            List<String> fresh = ZapScanner.newUrls(tick, new HashSet<>());
            Expect.equal(fresh.size(), 2, "only the urls are fed on");
            Expect.isFalse(fresh.contains(null), "no null in what is fed on");
        });

        Harness.test("a missing listing or cache feeds nothing", () -> {
            Expect.isTrue(ZapScanner.newUrls(null, new HashSet<>()).isEmpty(), "no listing, no work");
            Expect.isTrue(ZapScanner.newUrls(List.of("http://a/"), null).isEmpty(), "no cache, no work");
        });

        Harness.test("the counts are recounted only when alerts were read since", () -> {
            ZapScanner.CountMemo memo = new ZapScanner.CountMemo();
            Expect.isTrue(memo.stale(0), "nothing counted yet");
            memo.keep(5, 2, 1, 1, 1);
            Expect.isFalse(memo.stale(5), "the same read count stays fresh");
            Expect.isTrue(memo.stale(6), "a new alert read is stale");
            Expect.isTrue(memo.stale(4), "fewer alerts read counts as a change too");
            Expect.equal(memo.total(), 5, "the total is the four severities together");
            Expect.equal(memo.high(), 2, "high");
            Expect.equal(memo.medium(), 1, "medium");
            Expect.equal(memo.low(), 1, "low");
            Expect.equal(memo.info(), 1, "informational");
        });

        Harness.test("a fresh memo keeps the newest counts", () -> {
            ZapScanner.CountMemo memo = new ZapScanner.CountMemo();
            memo.keep(3, 1, 0, 0, 2);
            memo.keep(7, 0, 4, 0, 0);
            Expect.isFalse(memo.stale(7), "only the last count is kept");
            Expect.equal(memo.total(), 4, "the totals follow the last recount");
            Expect.equal(memo.medium(), 4, "the last recount's medium");
        });
    }
}
