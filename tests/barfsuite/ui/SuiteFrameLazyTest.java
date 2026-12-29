package barfsuite.ui;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The lazy decision: which tools build their tab only when it is first opened,
 * and the two that must be there from the start.
 */
public final class SuiteFrameLazyTest {

    public void run() {
        Harness.suite("lazy tab decision");

        Harness.test("every built-in tool waits, but two keep their tabs at boot", () -> {
            // The collaborator's listener (registered in init) writes into the
            // model its tabs build; the proxy registers its Settings pages from
            // inside tabs(), so its pages must exist before Settings opens.
            Expect.isFalse(SuiteFrame.lazyTab("collaborator"), "the collaborator is eager");
            Expect.isFalse(SuiteFrame.lazyTab("proxy"), "the proxy is eager");
            for (String tool : new String[] {
                    "home", "target", "logger", "scanner", "intruder", "repeater",
                    "sequencer", "decoder", "comparer", "organizer", "extensions", "discover"})
                Expect.isTrue(SuiteFrame.lazyTab(tool), tool + " waits for its tab to be opened");
        });

        Harness.test("a tool the shell does not know defaults to waiting", () -> {
            // Extensions arrive with their tab built (toolAdded), but the
            // decision itself only ever frees the two eager built-ins.
            Expect.isTrue(SuiteFrame.lazyTab("some extension"), "unknown names wait");
            Expect.isTrue(SuiteFrame.lazyTab(""), "an empty name waits");
        });
    }
}
