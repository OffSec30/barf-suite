package barfsuite.core;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The regex guard: every match runs against deadline text, a pattern that
 * stalls is given up on (or, in steady mode, told and retried on the next
 * text), and nothing of the input is left half-matched.
 */
public final class GuardedPatternTest {

    public void run() {
        Harness.suite("regex guard");

        Harness.test("find and matches answer normally for a sound pattern", () -> {
            GuardedPattern g = GuardedPattern.compile("a+b", 0);
            Expect.isTrue(g.find("xxaaabxx"), "found");
            Expect.isFalse(g.find("xxacxbxx"), "not found");
            Expect.isTrue(g.matches("aaab"), "whole");
            Expect.isFalse(g.matches("xaaab"), "not whole");
        });

        Harness.test("first returns groups, or null", () -> {
            GuardedPattern g = GuardedPattern.compile("(k)=(v)", 0);
            java.util.regex.MatchResult r = g.first("x k=v y");
            Expect.isTrue(r != null && "k".equals(r.group(1)) && "v".equals(r.group(2)), "groups 1 and 2");
            Expect.isTrue(g.first("nothing here") == null, "no match");
        });

        Harness.test("replaceAll replaces plainly, no group references", () -> {
            GuardedPattern g = GuardedPattern.compile("a+", 0);
            Expect.equal(g.replaceAll("aa ba", "[$1]"), "[$1] b[$1]", "the replacement stands as it is");
        });

        Harness.test("spans never loops and skips empty matches", () -> {
            GuardedPattern g = GuardedPattern.compile("a*", 0);
            java.util.List<int[]> spans = g.spans("banana");
            Expect.isTrue(!spans.isEmpty(), "found spans");
            for (int[] s : spans) Expect.isTrue(s[1] > s[0], "no empty span");
        });

        Harness.test("a text a slow pattern cannot get through counts as no match, and the next text is tried", () -> {
            // (a+)+$ backtracks exponentially over the whole long text; the deadline cuts it.
            String longText = "a".repeat(200_000);
            GuardedPattern g = GuardedPattern.compile("(a+)+b", 0, 120);
            long t0 = System.nanoTime();
            Expect.isFalse(g.find(longText), "the deadline answers false");
            long tookMs = (System.nanoTime() - t0) / 1_000_000;
            Expect.isTrue(tookMs < 5_000, "the deadline held, took " + tookMs + "ms");
            Expect.isTrue(g.find("aaab"), "the next text is still tried");
        });

        Harness.test("a pattern that gives up stops answering until the retry window passes", () -> {
            String longText = "a".repeat(200_000);
            GuardedPattern g = GuardedPattern.compile("(a+)+b", 0, 60, 400);
            for (int i = 0; i < 3; i++) g.find(longText);   // three strikes
            Expect.isFalse(g.find("aaab"), "given up on: even a sound text answers false");
            try { Thread.sleep(600); } catch (InterruptedException ignored) { }
            Expect.isTrue(g.find("aaab"), "after the retry window the pattern is tried again");
        });

        Harness.test("steady never gives up", () -> {
            String longText = "a".repeat(200_000);
            GuardedPattern g = GuardedPattern.steady("(a+)+b", 0, 60);
            for (int i = 0; i < 5; i++) g.find(longText);
            Expect.isTrue(g.find("aaab"), "steady keeps trying every text");
        });

        Harness.test("matchesOrUnsure answers true when the pattern cannot be applied", () -> {
            String longText = "a".repeat(200_000);
            GuardedPattern g = GuardedPattern.compile("(a+)+b", 0, 60);
            Expect.isTrue(g.matchesOrUnsure(longText), "unsure counts as matching");
        });

        Harness.test("a text under the deadline is searched whole", () -> {
            GuardedPattern g = GuardedPattern.compile("needle", 0);
            Expect.isTrue(g.find("a needle here"), "found in plain text");
        });
    }
}
