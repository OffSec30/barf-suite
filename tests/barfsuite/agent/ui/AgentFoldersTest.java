package barfsuite.agent.ui;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * Folder names ride a comma-joined prefs value ("agent.folders"), so the
 * sanitizer is the whole persistence contract: commas must become spaces
 * BEFORE the value lands in the store, or "Recon, scans" saves as two folders
 * and reloads as three. Everything else is cosmetic hygiene.
 */
public final class AgentFoldersTest {

    public void run() {
        Harness.suite("agent mission folders");

        Harness.test("a comma inside the name cannot split the prefs list", () -> {
            Expect.equal(AgentMissionsPanel.sanitizeFolderName("Recon, scans"), "Recon scans",
                    "commas become spaces before saving");
        });

        Harness.test("whitespace collapses and trims", () -> {
            Expect.equal(AgentMissionsPanel.sanitizeFolderName("  WEB   app  "), "WEB app", "tidy name");
        });

        Harness.test("long names are capped", () -> {
            String longName = "a".repeat(55);
            Expect.isTrue(AgentMissionsPanel.sanitizeFolderName(longName).length() <= 40, "name capped");
        });

        Harness.test("blank names never become folders", () -> {
            Expect.equal(AgentMissionsPanel.sanitizeFolderName(null), "", "null is empty");
            Expect.equal(AgentMissionsPanel.sanitizeFolderName("   "), "", "blank is empty");
            Expect.equal(AgentMissionsPanel.sanitizeFolderName(" , , "), "", "a comma-only name is empty");
        });
    }
}
