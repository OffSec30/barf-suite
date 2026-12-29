package barfsuite.core;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The ReDoS guard behind a scope rule's regexes: the shapes that backtrack
 * catastrophically are refused (the rule then falls back to a literal
 * comparison), ordinary patterns stay compiled, an anchored pattern searches
 * the whole value, and an unanchored one only ever sees the first
 * {@link Scope.Rule#MAX_MATCH_INPUT} characters of it.
 */
public final class ScopeGuardTest {

    public void run() {
        Harness.suite("the scope regex ReDoS guard");

        Harness.test("the guard refuses the shapes that backtrack catastrophically", () -> {
            Expect.isTrue(Scope.Rule.refusedShape("(a?)+"), "a quantified optional nested in a quantifier");
            Expect.isTrue(Scope.Rule.refusedShape("(a|a)*"), "an overlapping alternation in a quantified group");
            Expect.isTrue(Scope.Rule.refusedShape("(a+)+"), "a quantifier nested in a quantified group");
            Expect.isTrue(Scope.Rule.refusedShape(".*.*.*"), "three unbounded repeats standing adjacent");
            Expect.isTrue(Scope.Rule.refusedShape("a{0,2000000000}"),
                    "a bounded repeat asking for more repetitions than MAX_REPEAT allows");
        });

        Harness.test("ordinary patterns stay compiled - regex semantics survive", () -> {
            Expect.isFalse(Scope.Rule.refusedShape("^\\Qexample.com\\E$"), "a quoted literal host pattern");
            Expect.isFalse(Scope.Rule.refusedShape(".*id=.*"), "two adjacent repeats, the common hand-written shape");
            Expect.isFalse(Scope.Rule.refusedShape("logout"), "a plain word");
            // A refused pattern would fall back to a literal contains(), which
            // can never match a path - so matching here proves the regex lived.
            Scope.Rule start = new Scope.Rule("any", "", "", "^/logout");
            Expect.isTrue(start.matches(HttpService.parse("http://example.com/logout.aspx"), "/logout.aspx"),
                    "anchored to the path's start");
            Expect.isFalse(start.matches(HttpService.parse("http://example.com/x/logout"), "/x/logout"),
                    "not at the start");
            Expect.isFalse(start.matches(HttpService.parse("http://example.com/login.aspx"), "/login.aspx"),
                    "another path entirely");
        });

        Harness.test("a pattern over the length cap is refused, not compiled", () -> {
            String over = "a{2}" + "b".repeat(497);   // 501 chars: a regex no path contains literally
            Expect.isTrue(over.length() > Scope.Rule.MAX_PATTERN_LENGTH, "over the cap");
            Scope.Rule refused = new Scope.Rule("any", "", "", over);
            // The regex reading of this pattern matches; the literal fallback
            // (which a refused pattern takes) does not - false here IS the refusal.
            Expect.isFalse(refused.matches(HttpService.parse("http://example.com/aab"),
                    "/aab" + "b".repeat(497)), "a refused pattern matches nothing as a literal");
            String at = "logout" + "x".repeat(Scope.Rule.MAX_PATTERN_LENGTH - 6);   // exactly at the cap
            Scope.Rule kept = new Scope.Rule("any", "", "", at);
            Expect.isTrue(kept.matches(HttpService.parse("http://example.com/" + at), "/" + at),
                    "the longest allowed pattern still works");
        });

        Harness.test("an anchored pattern searches far beyond the unanchored cap", () -> {
            Expect.isFalse(Scope.Rule.refusedShape("\\.pdf$"), "an anchored suffix is not a refused shape");
            // MAX_MATCH_INPUT (512) is the unanchored cap; an anchored pattern
            // runs to MAX_ANCHORED_INPUT (4096) because an end-anchor cannot be
            // truncated away. 2000 characters sit past the first cap, inside
            // the second: the .pdf at the end must still be found.
            String tail = "/d".repeat(1000) + "/report.pdf";   // 2000+ characters
            Scope.Rule pdf = new Scope.Rule("any", "", "", "\\.pdf$");
            Expect.isTrue(pdf.matches(HttpService.parse("http://example.com" + tail), tail),
                    "the .pdf at the end of a 2000-character path");
            Expect.isFalse(pdf.matches(HttpService.parse("http://example.com" + tail),
                    "/d".repeat(1000) + "/report.php"), "a different suffix");
        });

        Harness.test("an unanchored pattern only ever sees the first 512 characters", () -> {
            // MAX_MATCH_INPUT caps what an unanchored pattern is put against: a
            // host or a path has no legitimate tail that long, and the cap
            // bounds the work any surviving pattern can cause. A match beyond
            // the cap is invisible by design - the documented trade.
            String head = "/a".repeat(300);   // 600 characters
            Scope.Rule logout = new Scope.Rule("any", "", "", "logout");
            Expect.isTrue(logout.matches(HttpService.parse("http://example.com/x"), "/logout" + head),
                    "the match sits inside the first 512 characters");
            Expect.isFalse(logout.matches(HttpService.parse("http://example.com/x"), head + "/logout"),
                    "the same match beyond 512 characters is never seen");
        });

        Harness.test("a refused rule keeps working, as a literal comparison", () -> {
            Scope.Rule r = new Scope.Rule("any", "", "", "(a+)+");
            Expect.isTrue(r.matches(HttpService.parse("http://example.com/x"), "/download(a+)+.aspx"),
                    "the rule still matches the raw pattern text, literally");
            Expect.isFalse(r.matches(HttpService.parse("http://example.com/x"), "/aaaaaaaaaaaaaaaa/axis"),
                    "but no longer runs as a regex");
        });
    }
}
