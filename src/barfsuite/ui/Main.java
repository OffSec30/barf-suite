package barfsuite.ui;

import barfsuite.core.SuiteContext;
import barfsuite.core.Debug;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.util.Arrays;

public class Main {
    /**
     * The build identifier, a UTC timestamp (YYYYMMDD-HHMMSS) stamped into the jar
     * manifest by build.sh, so every build is uniquely and sortably identified
     * and the running app reports exactly which one it is. A jar assembled by
     * hand has none, and reports "unreleased".
     */
    public static final String VERSION = buildVersion();
    /** The window's name: the product alone - the build reports itself in About and diagnostics. */
    public static final String TITLE = "Barf Suite";

    private static String buildVersion() {
        try {
            var res = Main.class.getClassLoader().getResources("META-INF/MANIFEST.MF");
            while (res.hasMoreElements()) {
                try (var in = res.nextElement().openStream()) {
                    var mf = new java.util.jar.Manifest(in);
                    var at = mf.getMainAttributes();
                    if ("barfsuite.ui.Main".equals(at.getValue("Main-Class"))) {
                        String v = at.getValue("Implementation-Version");
                        if (v != null && !v.isBlank()) return v;
                    }
                } catch (Exception ignore) {}
            }
        } catch (Exception ignore) {}
        return "unreleased";
    }

    public static volatile String[] launchArgs = new String[0];

    /** The instance lock: held for the JVM's whole life, or null on a --multi run. */
    private static java.io.RandomAccessFile lockFile;

    /**
     * One suite per user account: a second instance would fight the first for
     * the window focus, the stores and the preferences, which reads as
     * random brokenness ("my typing goes to nothing"). {@code --multi} opts
     * out knowingly.
     */
    private static boolean acquireInstanceLock(String[] args) {
        if (java.util.Arrays.asList(args).contains("--multi")) return true;
        try {
            java.nio.file.Files.createDirectories(java.nio.file.Path.of(System.getProperty("user.home"), ".barfsuite"));
            lockFile = new java.io.RandomAccessFile(
                    java.nio.file.Path.of(System.getProperty("user.home"), ".barfsuite", "suite.lock").toFile(), "rw");
            // The relaunch for the scale hands the lock over: the parent's
            // exit races the child's start, so a fresh start waits briefly
            // before declaring the suite already running.
            for (int waited = 0; waited < 15000; waited += 500) {
                if (lockFile.getChannel().tryLock() != null) return true;
                Thread.sleep(500);
            }
            String msg = barfsuite.ui.Lang.t("Barf Suite is already running - close that one before opening another.",
                    "A Barf Suite já está aberta - feche ela antes de abrir outra.");
            System.err.println("[barfsuite] " + msg);
            try {
                JOptionPane.showMessageDialog(null, msg, "Barf Suite", JOptionPane.WARNING_MESSAGE);
            } catch (java.awt.HeadlessException h) { /* no display: the terminal line above carries the message */ }
            return false;
        } catch (InterruptedException ie) {
            return true;
        } catch (Exception e) {
            return true;   // no lock is worse than blocking a legitimate start
        }
    }

    /** Drops the instance lock so the relaunched child can take it immediately. */
    public static void releaseInstanceLock() {
        try {
            if (lockFile != null) lockFile.close();
        } catch (Exception ignore) { /* the OS drops the lock at process exit anyway */ }
        lockFile = null;
    }

    public static void main(String[] args) {
        // The JDK reads this once, at the first java.net.http class load: set
        // it before anything else, so header stripping works whichever of the
        // eleven callers initializes first. Setting it inside Http2Client only
        // helped while Http2Client was the one loading earliest.
        System.setProperty("jdk.httpclient.allowRestrictedHeaders",
                "connection,content-length,expect,host,upgrade");
        // The name in the macOS menu bar, before anything starts the toolkit.
        if (barfsuite.core.Os.MAC) System.setProperty("apple.awt.application.name", "Barf Suite");
        // Settings kept under the product's former name come across before anything reads one.
        barfsuite.core.Migration.run();
        // The look before any window can exist, so even the instance-lock
        // dialog shows in the suite's own theme (headless-safe: no windows).
        Theme.install();
        // Headless probe: print the scale this display should use and exit. The
        // AppImage launcher calls this to choose a scale before the real JVM
        // starts, so it never relaunches inside the AppImage (relaunching there
        // would tear down the AppImage mount and kill the app). It runs before
        // the instance lock: the AppImage probe runs beside any open instance.
        for (String a : args) {
            if ("--print-scale".equals(a)) {
                System.out.println(UiScale.desired());
                return;
            }
        }
        if (!acquireInstanceLock(args)) return;

        launchArgs = args;

        // Capture uncaught exceptions on every thread even without --debug, so
        // a failure in a worker thread is labelled and traced rather than a
        // bare stack dump. With --debug it also lands in the log file.
        Debug.installUncaughtHandler();
        Debug.keepErrorsOnDisk();

        for (String a : args) {
            if ("--debug".equals(a)) { Debug.enable(); break; }
        }
        Debug.log("main() starting, args=" + Arrays.toString(args));

        // If a non-default interface scale is saved and this JVM has not had it
        // applied yet, relaunch with Java's real HiDPI scaling so the whole UI
        // scales uniformly (fonts, columns, borders), then exit.
        // The macOS and Windows launchers cannot read Settings > Suite > Performance >
        // Maximum memory usage, so a custom limit is applied by starting again with it.
        int limitMb = barfsuite.core.Launch.memoryFileMb();
        if ((barfsuite.core.Os.MAC || barfsuite.core.Os.WINDOWS) && !UiScale.applied() && limitMb > 0
                && Math.abs(Runtime.getRuntime().maxMemory() / (1024 * 1024) - limitMb) > limitMb / 10
                && UiScale.relaunchWith(UiScale.desired(), args)) {
            Debug.log("relaunched with the memory limit; parent exiting");
            return;
        }
        if (!UiScale.applied() && !barfsuite.core.Os.MAC) {
            double want = UiScale.desired();
            Debug.log("scale not yet applied; desired=" + want);
            if (Math.abs(want - 1.0) > 0.001) {
                Debug.log("relaunching JVM with uiScale=" + want);
                if (UiScale.relaunchWith(want, args)) {
                    Debug.log("relaunched child process; parent exiting");
                    return;
                }
                Debug.log("relaunch did not happen; continuing in this process");
            }
        } else {
            Debug.log("scale already applied; no relaunch needed");
        }

        // Settings > Suite > Temporary files location, before anything makes a temporary file.
        Debug.log("temporary files in " + barfsuite.core.Launch.applyTempDir(new barfsuite.core.Settings()));

        // Settings > Network > TLS > Java TLS settings, which the runtime reads once.
        barfsuite.core.NetworkConfig.applyStartup(new barfsuite.core.Settings());
        // The SOCKS proxy's name and password, when it asks for them.
        java.net.Authenticator.setDefault(new java.net.Authenticator() {
            @Override protected java.net.PasswordAuthentication getPasswordAuthentication() {
                String protocol = getRequestingProtocol();
                if (protocol == null || !protocol.toUpperCase(java.util.Locale.ROOT).startsWith("SOCKS")) return null;
                return barfsuite.core.NetworkConfig.socksLogin(getRequestingHost());
            }
        });

        Theme.install();

        // Scale the whole interface before any window is built. The factor comes
        // from -Dbarfsuite.scale, else the saved preference, else 1.0.
        UiScale.installDefaults();

        Path home = Path.of(System.getProperty("user.home"), ".barfsuite");

        Debug.log("entering EDT to build the UI");
        SwingUtilities.invokeLater(() -> {
          try {
            // Build the whole UI and show the main window FIRST, then ask which
            // project to open. A modal dialog shown as the very first window with
            // no owner fails to map on some Linux/Wayland desktops (it blocks
            // invisibly and the process hangs); giving it a visible parent frame
            // makes it appear reliably.
            Debug.log("creating SuiteContext and SuiteFrame");
            SuiteContext ctx = new SuiteContext();
            // EXPERIMENTAL (issue #37 keystone): keep recorded traffic bodies
            // and WebSocket frame payloads on disk, not in the heap, so a long
            // proxying session stays bounded.
            ctx.store().useDiskStore(home.resolve("traffic"));
            ctx.wsStore().useDiskStore(home.resolve("ws-traffic"));
            SuiteFrame frame = new SuiteFrame(ctx, TITLE);
            ctx.restApi().sync();   // listens only if Settings > Suite > REST API has it running
            // Settings > Suite > Performance: the memory limit goes to the launchers, the log runs while ticked.
            barfsuite.core.Launch.writeMemoryFile(ctx.settings(), home);
            ctx.settings().addListener(key -> {
                if (key == null || key.startsWith("perf.memory.")) barfsuite.core.Launch.writeMemoryFile(ctx.settings(), home);
            });
            barfsuite.core.Launch.startPerformanceLog(ctx);
            AutoBackup.start(ctx);   // Settings > Project > Automatic backup
            // Under --debug, report what the interface was doing whenever it
            // stops answering, so a freeze comes with its reason attached.
            EdtWatchdog.install();
            // On desktops where the toolkit loses the keysym conversion, text
            // fields insert nothing while shortcuts work; this types plain
            // characters directly and stays out of the way on healthy toolkits.
            TypedFallback.install();
            // On KDE Wayland the toolkit's windows claim input=False, so a
            // click raises them without moving the keyboard - typed keys keep
            // going to whatever window had focus before. Rewriting the hint
            // makes click-to-focus deliver the keyboard like everywhere else.
            X11InputFocus.install();
            // Under --debug, trace the keys the app actually receives and what
            // holds the focus when they arrive, so "typing does nothing" on a
            // desktop with unusual input handling leaves evidence behind.
            if (Debug.enabled()) KbdTrace.install();
            if (Debug.enabled()) {
                Runtime.getRuntime().addShutdownHook(new Thread(() ->
                        Debug.log("interface stalls this session:\n" + EdtWatchdog.summary())));
            }
            Debug.log("registering tools");
            barfsuite.extensions.ExtensionLoader extensions = Bootstrap.registerTools(ctx, frame, home);
            Debug.log("building UI (frame.buildUi)");
            frame.buildUi();
            // The extensions listed under Installed load again, each on a thread of its own; their tabs join the strip as each is ready.
            extensions.reloadOnStartup();

            // Size by what the interface actually needs at the chosen font
            // (a fixed size compresses panels and pushes text and buttons
            // outside them on larger fonts), floored at a usable minimum and
            // never larger than the screen's work area, so the window always
            // fits even on a small laptop display.
            Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getMaximumWindowBounds();
            frame.pack();
            int w = Math.min(Math.max(frame.getWidth(), UiScale.px(1120)), screen.width);
            int h = Math.min(Math.max(frame.getHeight(), UiScale.px(760)), screen.height);
            frame.setSize(w, h);
            frame.setLocationRelativeTo(null);
            // Keep the window inside the monitor it actually landed on: the
            // default screen's bounds say nothing about where the window
            // manager placed it in a multi-monitor setup.
            java.awt.Rectangle landed = frame.getGraphicsConfiguration().getBounds();
            if (frame.getX() < landed.x || frame.getX() + frame.getWidth() > landed.x + landed.width
                    || frame.getY() < landed.y || frame.getY() + frame.getHeight() > landed.y + landed.height) {
                frame.setLocation(landed.x + Math.max(0, (landed.width - frame.getWidth()) / 2),
                        landed.y + Math.max(0, (landed.height - frame.getHeight()) / 2));
            }
            // If either dimension fills the screen, start maximised: the work
            // area honours the desktop's own panels.
            if (w >= screen.width - 8 || h >= screen.height - 8) {
                frame.setExtendedState(Frame.MAXIMIZED_BOTH);
            }
            Runnable showMain = () -> {
                Debug.log("showing main window (" + w + "x" + h + ")");
                frame.setVisible(true);
                barfsuite.core.FreezeWatch.start();
                frame.toFront();
                frame.requestFocus();
                // Under KDE Wayland (XWayland with a fractional compositor
                // scale) the first composition of a freshly shown window can
                // validate against the pre-show size, leaving the interface
                // broken until the user resizes it. A one-pixel settle forces
                // a real configure round trip, then a short cover of forced
                // validation realigns the layout without being seen.
                javax.swing.Timer settle = new javax.swing.Timer(150, null);
                final int[] tick = {0};
                final boolean[] maximised = {false};
                settle.addActionListener(e -> {
                    tick[0]++;
                    if (tick[0] == 1 && (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0) {
                        maximised[0] = true;
                        frame.setSize(frame.getWidth(), frame.getHeight() + 1);
                    } else if (tick[0] == 2 && maximised[0]) {
                        frame.setSize(w, h);
                    }
                    frame.getContentPane().revalidate();
                    frame.repaint();
                    Toolkit.getDefaultToolkit().sync();
                    if (tick[0] >= 6) settle.stop();
                });
                settle.start();
                Debug.log("main window is visible");
            };

            // A project path on the command line (as a project file association
            // passes when one is double-clicked) opens or creates that project
            // directly, skipping the startup dialog.
            java.io.File argProject = projectArg(launchArgs);
            if (argProject != null) {
                Debug.log("opening project from the command line: " + argProject);
                showMain.run();
                openProjectFromArg(ctx, frame, argProject);
                return;
            }

            // Otherwise the project is chosen first, in a window of its own, and the main
            // window opens only once it has been: one window at a time, and nothing that
            // can sit locked behind a window the desktop failed to show.
            if (barfsuite.core.Launch.runningAsRoot()) {
                // A sudo launch carries its own profile in /root and the
                // desktop's clipboard and keyboard handling may not reach the
                // app - say so before anything is written there.
                NoticeDialog.Answer a = NoticeDialog.ask(null, NoticeDialog.Kind.ERROR,
                        Lang.t("Running as root", "Rodando como root"),
                        Lang.t(
                                "Barf Suite was started as root (sudo). Settings, API keys and reports would be written to /root - separate from your account - and the desktop's clipboard and keyboard handling may not reach the app.\n\nClose it and start it from your own account (the desktop launcher).",
                                "A Barf Suite foi aberta como root (sudo). Configurações, chaves de API e relatórios iriam para /root - separados da sua conta - e a clipboard e o teclado do desktop podem não chegar ao app.\n\nFeche e abra pelo launcher do seu usuário."),
                        null, null, null, 0,
                        Lang.t("Close the suite", "Fechar o suite"),
                        Lang.t("Continue anyway", "Continuar assim"));
                if (a.dismissed() || a.button() == 0) { System.exit(0); return; }
            }
            Debug.log("showing startup project dialog");
            ProjectStartupDialog startup = new ProjectStartupDialog(null, TITLE);
            startup.applyDefaults(ctx.settings().getBool("startup.pauseTasks", true), ctx.settings().getBool(StateIO.ALWAYS_TRUST, false));
            startup.setVisible(true);
            Debug.log("startup dialog closed: proceeded=" + startup.proceeded()
                    + " mode=" + startup.mode());
            if (!startup.proceeded()) {
                System.exit(0);
                return;
            }
            showMain.run();
            ctx.alert("suite", "Barf Suite " + VERSION + " started");

            // Resolve the chosen project now that the window and its tools
            // (whose listeners repopulate on restore) are live.
            java.io.File projectFile = startup.file();
            switch (startup.mode()) {
                case NEW -> {
                    try {
                        // Create the single-file project and bind the session to it,
                        // so every exchange streams to disk and saves stay cheap.
                        StateIO.bindNew(ctx, projectFile, StateIO.SaveOptions.fromSettings(ctx));
                        ctx.setProjectFile(projectFile);
                        RecentProjects.record(startup.projectName(), projectFile);
                        ctx.alert("suite", "New project: " + projectFile.getName());
                    } catch (Exception e) {
                        JOptionPane.showMessageDialog(frame,
                                Ui.failure("Could not create the project file", "Não foi possível criar o arquivo do projeto", e),
                                Lang.t("New project", "Novo projeto"), JOptionPane.ERROR_MESSAGE);
                    }
                }
                case OPEN -> {
                    // Off the event thread with a progress dialog: a large
                    // project must never freeze the window while it loads.
                    final String projectName = startup.projectName();
                    final boolean pause = startup.pauseTasks();
                    if (startup.trustFile()) StateIO.trustOnce(projectFile);
                    // A restored project's states reach every tool; tabs that
                    // wait for a first click must all exist before that.
                    frame.materializeAllTools();
                    StateIO.restoreTrusted(ctx, frame, projectFile, n -> {
                        // "Pause automated tasks": the reopened project's scans and live tasks wait to be resumed.
                        if (pause) ctx.pauseAllTasks();
                        ctx.setProjectFile(projectFile);
                        RecentProjects.record(projectName, projectFile);
                        ctx.alert("suite", "Opened project " + projectFile.getName() + " (" + n + " items)");
                    });
                }
                default -> { /* temporary in-memory project: nothing to load */ }
            }
          } catch (Throwable t) {
            Debug.error("startup failed while building the UI", t);
            handleStartupFailure(t);
          }
        });
    }

    /** The first non-flag argument that names a project file, or null. */
    private static java.io.File projectArg(String[] args) {
        for (String a : args) {
            if (a == null || a.startsWith("--")) continue;
            if (StateIO.isProjectName(a)) return new java.io.File(a);
        }
        return null;
    }

    /** Open an existing project file, or create one if it does not exist yet. */
    private static void openProjectFromArg(SuiteContext ctx, SuiteFrame frame, java.io.File projectFile) {
        String name = projectFile.getName();
        if (projectFile.exists()) {
            // A restored project's states reach every tool; tabs that wait for
            // a first click must all exist before that.
            frame.materializeAllTools();
            StateIO.restoreTrusted(ctx, frame, projectFile, n -> {
                ctx.setProjectFile(projectFile);
                RecentProjects.record(name, projectFile);
                ctx.alert("suite", "Opened project " + name + " (" + n + " items)");
            });
        } else {
            try {
                StateIO.bindNew(ctx, projectFile, StateIO.SaveOptions.fromSettings(ctx));
                ctx.setProjectFile(projectFile);
                RecentProjects.record(name, projectFile);
                ctx.alert("suite", "New project: " + name);
            } catch (Exception e) {
                Debug.error("could not create the project from the command line", e);
            }
        }
    }

    private static void handleStartupFailure(Throwable t) {
        JOptionPane.showMessageDialog(null,
                Ui.failure("Failed to start", "Falha ao iniciar", t), Lang.t("error", "erro"), JOptionPane.ERROR_MESSAGE);
        System.exit(1);
    }
}
