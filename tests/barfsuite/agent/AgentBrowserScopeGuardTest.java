package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.function.Predicate;

/**
 * The agent browser's scope guard, the decision one paused request goes
 * through: with no navigation session going everything passes; browser-internal
 * schemes (about/chrome/devtools/blob/data) pass because failing them could
 * wedge the browser itself and they never carry target data; anything else
 * passes only when the navigation scope check takes it - which is how a
 * redirect out of scope is stopped, since the guard sees the request after
 * Chromium followed the redirect.
 */
public final class AgentBrowserScopeGuardTest {

    /** A mission scope that takes only the target's own host. */
    private static final Predicate<String> TARGET_ONLY = u -> u.contains("target.local");

    public void run() {
        Harness.suite("agent browser scope guard");

        Harness.test("no guard: everything passes", () -> {
            Expect.isTrue(AgentBrowserController.guardAllows("http://169.254.169.254/latest/meta-data", null),
                    "no session going, no check");
            Expect.isTrue(AgentBrowserController.guardAllows("about:blank", null), "internal schemes too");
        });

        Harness.test("browser-internal schemes pass, they carry no target data", () -> {
            Expect.isTrue(AgentBrowserController.guardAllows("about:blank", TARGET_ONLY), "about");
            Expect.isTrue(AgentBrowserController.guardAllows("chrome://newtab/", TARGET_ONLY), "chrome");
            Expect.isTrue(AgentBrowserController.guardAllows("devtools://devtools/bundle/inspector.js", TARGET_ONLY), "devtools");
            Expect.isTrue(AgentBrowserController.guardAllows("blob:https://target.local/9a3c", TARGET_ONLY), "blob");
            Expect.isTrue(AgentBrowserController.guardAllows("data:text/html,x", TARGET_ONLY), "data");
        });

        Harness.test("in-scope traffic passes", () -> {
            Expect.isTrue(AgentBrowserController.guardAllows("http://target.local/login", TARGET_ONLY), "the target's own page");
            Expect.isTrue(AgentBrowserController.guardAllows("https://target.local:8443/api?q=1", TARGET_ONLY), "with port and query");
        });

        Harness.test("anything else fails the check: the redirect out of scope is stopped", () -> {
            Expect.isFalse(AgentBrowserController.guardAllows("http://169.254.169.254/latest/meta-data", TARGET_ONLY),
                    "cloud metadata, reached by a redirect");
            Expect.isFalse(AgentBrowserController.guardAllows("http://attacker.example/collect?leak=1", TARGET_ONLY),
                    "a third host");
            Expect.isFalse(AgentBrowserController.guardAllows(null, TARGET_ONLY), "nothing to check, nothing to pass");
        });

        Harness.test("a scope that takes everything passes everything", () -> {
            Predicate<String> open = u -> true;
            Expect.isTrue(AgentBrowserController.guardAllows("http://anything.example/", open), "no host refused");
        });
    }
}
