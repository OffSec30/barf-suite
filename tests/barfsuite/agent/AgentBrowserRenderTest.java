package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The render view's input guards, checked before the browser is touched:
 * null or blank captured bytes are a caller bug and a response larger than
 * the setDocumentContent cap would drag the whole render down, so both are
 * refused with an IllegalArgumentException instead of a browser mid-render.
 */
public final class AgentBrowserRenderTest {

    public void run() {
        Harness.suite("agent browser render input guards");

        Harness.test("null and blank captured bytes are refused", () -> {
            Expect.isTrue(refused(null), "null");
            Expect.isTrue(refused(""), "empty");
            Expect.isTrue(refused("   \n\t "), "blank");
        });

        Harness.test("a response larger than the cap is refused", () -> {
            Expect.isTrue(refused("x".repeat(6_000_001)), "one byte past the cap");
            Expect.isTrue(refused("x".repeat(9_000_000)), "well past it");
        });

        Harness.test("up to the cap renders, and the html comes back unchanged", () -> {
            String oneMb = "<html>" + "x".repeat(1_000_000) + "</html>";
            Expect.isFalse(refused(oneMb), "1MB is fine");
            Expect.equal(AgentBrowserController.requireRenderable(oneMb), oneMb, "the html is the html");
            String atCap = "x".repeat(6_000_000);
            Expect.isFalse(refused(atCap), "the exact cap is accepted");
        });
    }

    /** Whether requireRenderable refuses the html with the caller-bug exception. */
    private static boolean refused(String html) {
        try {
            AgentBrowserController.requireRenderable(html);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }
}
