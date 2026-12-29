package barfsuite.ui;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.List;

/**
 * The command a scale change relaunches with: the launcher that started this
 * process is re-executed as it was (a jpackage launcher, an AppImage), a plain
 * {@code java} whose command line the platform hid is rebuilt from the running
 * class path, the packaged Windows launcher is handed the project it was
 * opened with again, and the scale and memory limit ride in JAVA_TOOL_OPTIONS,
 * which every JVM reads at start-up no matter how it was launched - the scale
 * as -Dsun.java2d.uiScale (a Mac applies the scale to the font size instead)
 * and -Dbarfsuite.scaled either way.
 */
public final class UiScaleRelaunchTest {

    public void run() {
        Harness.suite("relaunch for a new scale");

        Harness.test("a packaged launcher is re-executed with its arguments", () -> {
            List<String> cmd = UiScale.relaunchCommand(
                    "/opt/barfsuite/bin/barfsuite", new String[]{"work.bsuite"}, null, false);
            Expect.equal(cmd, List.of("/opt/barfsuite/bin/barfsuite", "work.bsuite"), "the launcher, unchanged");
        });

        Harness.test("a bare java whose command line was hidden is rebuilt from the class path", () -> {
            List<String> cmd = UiScale.relaunchCommand(null, new String[0], null, false);
            Expect.equal(cmd.get(cmd.size() - 1), "barfsuite.ui.Main", "the main class");
            Expect.equal(cmd.get(cmd.size() - 2), System.getProperty("java.class.path"), "the running class path");
            Expect.equal(cmd.get(cmd.size() - 3), "-cp", "on the class path");
            Expect.isTrue(cmd.get(0).endsWith("java"), "a java executable: " + cmd.get(0));
        });

        Harness.test("the rebuilt java carries the project arguments the process had", () -> {
            List<String> cmd = UiScale.relaunchCommand(null, new String[0], new String[]{"work.bsuite"}, false);
            Expect.equal(cmd.get(cmd.size() - 1), "work.bsuite", "the project, opened again");
        });

        Harness.test("the packaged Windows launcher is handed the project again", () -> {
            List<String> cmd = UiScale.relaunchCommand(
                    "C:\\Barf Suite\\BarfSuite.exe", new String[0], new String[]{"work.bsuite"}, true);
            Expect.equal(cmd.get(0), "C:\\Barf Suite\\BarfSuite.exe", "the launcher itself");
            Expect.equal(cmd.get(cmd.size() - 1), "work.bsuite", "its project appended again");
        });

        Harness.test("a bare java on Windows is rebuilt, not handed the launcher's arguments twice", () -> {
            List<String> cmd = UiScale.relaunchCommand("C:\\jdk\\bin\\java.exe", new String[0], new String[]{"work.bsuite"}, true);
            Expect.equal(cmd.get(cmd.size() - 1), "work.bsuite", "the project once");
            Expect.isTrue(cmd.contains("barfsuite.ui.Main"), "the main class was rebuilt");
        });

        Harness.test("the scale rides in JAVA_TOOL_OPTIONS", () -> {
            Expect.equal(UiScale.javaToolOptions(1.5, 0, false, null),
                    "-Dsun.java2d.uiScale=1.5 -Dbarfsuite.scaled=1.5", "the scale, twice: for the JVM and for the suite");
            Expect.equal(UiScale.javaToolOptions(1.0, 0, false, null),
                    "-Dbarfsuite.scaled=1.0", "1.0 needs no uiScale: it is the JVM's own");
        });

        Harness.test("a Mac applies the scale to the font size instead, so no uiScale", () -> {
            Expect.equal(UiScale.javaToolOptions(1.5, 0, true, null),
                    "-Dbarfsuite.scaled=1.5", "only the suite's own mark");
        });

        Harness.test("the memory limit rides along for a launcher that cannot read it itself", () -> {
            Expect.equal(UiScale.javaToolOptions(1.5, 512, false, null),
                    "-Dsun.java2d.uiScale=1.5 -Dbarfsuite.scaled=1.5 -Xmx512m", "after the scale");
            Expect.equal(UiScale.javaToolOptions(1.0, 0, false, null),
                    "-Dbarfsuite.scaled=1.0", "and not at all when there is none");
        });

        Harness.test("options the environment already had are kept in front", () -> {
            Expect.equal(UiScale.javaToolOptions(1.5, 0, false, "-Xverify:none"),
                    "-Xverify:none -Dsun.java2d.uiScale=1.5 -Dbarfsuite.scaled=1.5", "the prior options, first");
            Expect.equal(UiScale.javaToolOptions(1.5, 0, false, "   "), "-Dsun.java2d.uiScale=1.5 -Dbarfsuite.scaled=1.5",
                    "a blank prior is none");
        });
    }
}
