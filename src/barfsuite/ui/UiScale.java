package barfsuite.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * Interface scaling via Java's real HiDPI mechanism (sun.java2d.uiScale).
 *
 * That property scales the entire Swing rendering uniformly: fonts, column
 * widths, borders and all coordinates, and it stays crisp. It can only be set
 * at JVM startup, so changing scale relaunches the app. This is why scaling
 * "just works" here instead of leaving fixed pixel sizes behind.
 */
public final class UiScale {
    private UiScale() {}

    private static final String PREF_NODE = "barfsuite.v1";
    private static final String PREF_KEY = "ui.scale";
    public static final double MIN = 0.75, MAX = 3.0;

    /**
     * The scale to use: the launch flag, else the saved preference, else a
     * default detected from the screen.
     */
    public static double desired() {
        String flag = System.getProperty("barfsuite.scale");
        if (flag != null) {
            try { return clamp(Double.parseDouble(flag.trim())); } catch (Exception ignored) {}
        }
        try {
            String saved = Preferences.userRoot().node(PREF_NODE).get(PREF_KEY, null);
            if (saved != null) return platformScales() ? 1.0 : clamp(Double.parseDouble(saved));
        } catch (Exception ignored) {}
        return detect();
    }

    /**
     * Whether the platform already scales the app for the display (a desktop
     * compositor scaling X11 apps, macOS Retina). Java's own scale would then
     * multiply with it, so the answer is 1.0 however the scale was chosen -
     * the same guard {@link #detect()} applies to its own guess.
     */
    private static boolean platformScales() {
        try {
            java.awt.GraphicsConfiguration gc = java.awt.GraphicsEnvironment
                    .getLocalGraphicsEnvironment().getDefaultScreenDevice()
                    .getDefaultConfiguration();
            return gc.getDefaultTransform().getScaleX() >= 1.5;
        } catch (Exception e) {
            return false;   // headless or an unusual display: do not guess
        }
    }

    /**
     * A sensible scale for this display, used on first run.
     *
     * <p>Defaulting to 1.0 made the interface unusably small on a high-density
     * screen, which is the common case now. Java cannot be relied on to tell us
     * the display is high-density: on a 4K panel under X11 it frequently reports
     * 96 DPI and a transform scale of 1.0, so there is nothing to key off except
     * the pixel dimensions themselves.
     *
     * <p>Only the three scales the view menu offers are returned, so the menu
     * always shows the current state accurately. A saved preference always
     * overrides this, so choosing a scale once makes the choice stick.
     */
    public static double detect() {
        // macOS scales for the display itself (Retina), and takes no fractional scale from Java.
        if (barfsuite.core.Os.MAC) return 1.0;
        try {
            java.awt.GraphicsConfiguration gc = java.awt.GraphicsEnvironment
                    .getLocalGraphicsEnvironment().getDefaultScreenDevice()
                    .getDefaultConfiguration();
            // When the platform already scales for us, do not scale twice.
            if (gc.getDefaultTransform().getScaleX() >= 1.5) return 1.0;

            java.awt.Rectangle b = gc.getBounds();
            int w = b.width, h = b.height;
            if (w >= 3200 || h >= 1800) return 2.0;    // 4K and above
            if (w >= 2400 || h >= 1350) return 1.5;    // 2.5K class
            return 1.0;
        } catch (Exception e) {
            return 1.0;   // headless or an unusual display: do not guess
        }
    }

    /** Whether the JVM is already running with the scale applied. */
    public static boolean applied() {
        return System.getProperty("barfsuite.scaled") != null
            || System.getProperty("sun.java2d.uiScale") != null;
    }

    static double clamp(double v) { return Math.max(MIN, Math.min(MAX, v)); }

    /** Whether a scale has been chosen by hand, rather than left to the display. */
    public static boolean hasSaved() {
        try { return Preferences.userRoot().node(PREF_NODE).get(PREF_KEY, null) != null; } catch (Exception e) { return false; }
    }

    /** Forget a scale chosen by hand, so the next start fits the display again. */
    public static void clearSaved() {
        try { Preferences p = Preferences.userRoot().node(PREF_NODE); p.remove(PREF_KEY); p.flush(); } catch (Exception ignored) {}
    }

    private static void save(double v) {
        try { Preferences.userRoot().node(PREF_NODE).put(PREF_KEY, String.valueOf(v)); }
        catch (Exception ignored) {}
    }

    /**
     * Relaunch this application in a fresh JVM with the given scale applied,
     * then exit the current one. Called at startup (when a non-default scale is
     * saved) and whenever the user changes scale from the UI.
     *
     * @return true if a relaunch was started (caller should return/stop).
     */
    public static boolean relaunchWith(double scale, String[] args) {
        double s = clamp(scale);
        // Re-exec the exact command that launched this process, whether that was
        // "java -jar ...", a jpackage launcher, or an AppImage, and inject the
        // scale through JAVA_TOOL_OPTIONS, which every JVM reads at start-up no
        // matter how it was launched. Reconstructing a "java -cp ..." line (the
        // old approach) only worked from a plain jar; inside a self-contained app
        // it failed silently and the UI came up unscaled.
        try {
            ProcessHandle.Info info = ProcessHandle.current().info();
            List<String> cmd = relaunchCommand(
                    info.command().orElse(null),
                    info.arguments().orElse(new String[0]),
                    args,
                    barfsuite.core.Os.WINDOWS);
            ProcessBuilder pb = new ProcessBuilder(cmd).inheritIO();
            int mb = barfsuite.core.Launch.memoryFileMb();
            String prior = pb.environment().get("JAVA_TOOL_OPTIONS");
            pb.environment().put("JAVA_TOOL_OPTIONS", javaToolOptions(s, mb, barfsuite.core.Os.MAC, prior));
            // Hand the instance lock over once the child is on its way: it
            // reaches the lock while this process is still alive, and without
            // the hand-off the relaunched suite reads "already running" and
            // dies. Released after start so a failed launch keeps the lock.
            pb.start();
            barfsuite.ui.Main.releaseInstanceLock();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The launcher program's bare name, lowercased, or "" when there is none. */
    private static String launcherName(String command) {
        if (command == null) return "";
        // The command is a path of the platform that launched it, which here is
        // only a string: a Windows launcher says \ whether this machine says / or not.
        int cut = Math.max(command.lastIndexOf('/'), command.lastIndexOf('\\'));
        return command.substring(cut + 1).toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * The command the relaunch runs, package-visible so its two shapes can be
     * tested: the launcher as the process was started (program + arguments),
     * or - Windows tells a process its program but not its arguments, which is
     * all a packaged launcher needs - a plain {@code java} started by hand has
     * its invocation rebuilt from the running class path as
     * {@code java -cp ... barfsuite.ui.Main}. The packaged Windows launcher is
     * handed the project it was opened with again.
     */
    static List<String> relaunchCommand(String command, String[] launchedArgs, String[] args, boolean windows) {
        List<String> cmd = new ArrayList<>();
        boolean bareJava = (launchedArgs == null || launchedArgs.length == 0)
                && (launcherName(command).equals("java") || launcherName(command).equals("java.exe")
                    || launcherName(command).equals("javaw.exe"));
        if (command != null && !bareJava) {
            cmd.add(command);
            if (launchedArgs != null) java.util.Collections.addAll(cmd, launchedArgs);
        } else {
            // Fallback for platforms that hide the command line: rebuild a
            // java invocation from the classpath.
            cmd.add(System.getProperty("java.home") + java.io.File.separator
                    + "bin" + java.io.File.separator + "java");
            cmd.add("-cp");
            cmd.add(System.getProperty("java.class.path"));
            cmd.add("barfsuite.ui.Main");
            if (args != null) java.util.Collections.addAll(cmd, args);
        }
        // The packaged Windows launcher is handed the project it was opened with again.
        if (windows && (launchedArgs == null || launchedArgs.length == 0) && !bareJava && args != null) {
            java.util.Collections.addAll(cmd, args);
        }
        return cmd;
    }

    /**
     * The JAVA_TOOL_OPTIONS value the relaunch is started with, package-visible
     * for the same reason: the scale as {@code -Dsun.java2d.uiScale} (omitted on
     * a Mac, where the scale is applied to the font size instead) and
     * {@code -Dbarfsuite.scaled} either way, the memory limit for a launcher
     * that cannot read it itself (the macOS app), all after any options the
     * environment the process was started with already had.
     */
    static String javaToolOptions(double scale, long memoryMb, boolean mac, String prior) {
        // Module opens cannot ride in JAVA_TOOL_OPTIONS (the JVM rejects them
        // there), so the trace reads the XKB fields only in a launcher that
        // passes the --add-opens itself; elsewhere the banner says so.
        String opts = (Math.abs(scale - 1.0) > 0.001 && !mac ? "-Dsun.java2d.uiScale=" + scale + " " : "")
                + "-Dbarfsuite.scaled=" + scale;
        if (memoryMb > 0) opts += " -Xmx" + memoryMb + "m";
        return (prior == null || prior.isBlank() ? "" : prior + " ") + opts;
    }

    /** Save a new scale and relaunch to apply it. */
    public static void changeTo(double scale, String[] args) {
        double s = clamp(scale);
        save(s);
        if (relaunchWith(s, args)) System.exit(0);
    }

    // Kept for call-site compatibility; the JVM now does all scaling, so these
    // are no-ops and fonts stay at their base sizes.
    public static void installDefaults() {}
    public static void rescaleFonts() {}
    public static double factor() { return 1.0; }
    public static int px(int base) { return base; }
    public static java.awt.Font font(String family, int style, int baseSize) {
        return new java.awt.Font(family, style, baseSize);
    }
}
