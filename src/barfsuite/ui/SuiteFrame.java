package barfsuite.ui;

import barfsuite.core.*;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * The suite shell. It knows nothing about any individual tool: it asks each
 * registered module for a name, its tabs and its menus, and renders those.
 */
public class SuiteFrame extends JFrame implements ToolHost {
    public static final long serialVersionUID = 3403844752613851423L;

    private final SuiteContext ctx;
    /** Width reserved at the right of the tab row for the tool icons. */
    private static final int TAB_ROW_RESERVE = 124;

    /**
     * The main tab strip. The right end of its tab row is kept clear for the
     * top-right tool icons (browser, console, search, settings), as in the
     * reference. The reserve is an empty right border, which is what the
     * scrolling tab layout sizes its tab viewport and scroll buttons from; the
     * content area is widened back by the same amount so pages still fill the
     * window. Re-applied on updateUI so it survives a theme switch.
     */
    private final JTabbedPane tabs = new JTabbedPane() {
        @Override public void doLayout() {
            super.doLayout();
            // The scrollable tab layout positions the arrows without honouring
            // the right reserve where the gear lives, so the buttons end up
            // under it and the tabs beyond the cut stay unreachable. Shift the
            // arrows left by the reserve; runs on every layout pass, so resize,
            // tab add and title changes all stay covered.
            for (java.awt.Component c : getComponents()) {
                if (c instanceof javax.swing.plaf.basic.BasicArrowButton b && b.isVisible()) {
                    b.setLocation(b.getX() - TAB_ROW_RESERVE, b.getY());
                }
            }
        }
        @Override public void updateUI() {
            setUI(new barfsuite.ui.theme.FlatTabbedPaneUI() {
                @Override protected void installDefaults() {
                    super.installDefaults();
                    // The top-level row is white; the selected tab takes the page
                    // colour. Set here because a layout-policy change reinstalls
                    // the defaults and would otherwise put the page colour back.
                    tabPane.setBackground(Theme.CONTENT);
                    contentBorderInsets = new Insets(contentBorderInsets.top, contentBorderInsets.left,
                            contentBorderInsets.bottom, -TAB_ROW_RESERVE);
                }
            });
            setBorder(BorderFactory.createEmptyBorder(0, 0, 0, TAB_ROW_RESERVE));
        }
    };
    private final JMenuBar menuBar = new JMenuBar();
    private final List<ToolModule> modules = new ArrayList<>();
    /** Set once {@link #buildUi()} has run, after which tools come and go through {@link #toolAdded} and {@link #toolRemoved}. */
    private boolean built;
    /**
     * Tools whose tab is still the stand-in put up at install time, by tool:
     * the tab is built the first time it is opened (or when the whole suite is
     * needed at once, before a restore or the Settings or the palette), and
     * the stand-in goes in the bin.
     */
    private final java.util.LinkedHashMap<ToolModule, JComponent> standIns = new java.util.LinkedHashMap<>();
    /** True while the addNotify settle timer walks the selection: that walk must not build tabs. */
    private boolean settlingSelection;
    private final JLabel statusLabel = new JLabel(" ");
    private final JLabel memoryLabel = new JLabel();
    private final MemoryMeter memoryMeter = new MemoryMeter();
    private final JLabel memoryInfo = new JLabel(ToolIcons.info());
    private final JButton eventLogLabel = new JButton(Lang.t("Event log", "Log de eventos"));
    private final JButton issuesLabel = new JButton(Lang.t("All issues", "Todos os issues"));
    private AlertsPanel alertsPanel;
    private IssuesPanel issuesPanel;
    private final JSplitPane centreSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
    private final JPanel bottomDock = new JPanel(new BorderLayout());
    private String bottomShowing;
    private barfsuite.session.SessionPanel sessionPanel;   // Settings > Sessions, built on first use
    private ConfigLibraryPanel configLibrary;             // Settings > Configuration library

    /** The project's name for the title bar: its file name without the ending, or the temporary project. */
    static String projectLabel(java.io.File f) {
        if (f == null) return Lang.t("Temporary Project", "Projeto temporário");
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    public SuiteFrame(SuiteContext ctx, String title) {
        super(title + " - " + projectLabel(ctx.projectFile()));
        this.ctx = ctx;
        ctx.setFrame(this);
        // Patterns too slow to run are told here, so a filter or a rule that
        // stopped matching says so among the alerts instead of in silence.
        barfsuite.core.GuardedPattern.setNotice(msg -> ctx.alert("regex", msg));
        // The title names the project in use, as the first screen named it.
        ctx.onProjectFile(() -> javax.swing.SwingUtilities.invokeLater(
                () -> setTitle(title + " - " + projectLabel(ctx.projectFile()))));
        // Suite-level settings panes. Tools register their own in init().
        SettingsDialog.register("Sessions", () -> {
            if (sessionPanel == null) sessionPanel = new barfsuite.session.SessionPanel(ctx);
            sessionPanel.refreshAll();
            return sessionPanel;
        });
        SettingsDialog.register("Configuration library", () -> {
            if (configLibrary == null) configLibrary = new ConfigLibraryPanel();
            configLibrary.reload();
            return configLibrary;
        });
        // The audit traffic and WebSocket frame caps follow their settings,
        // including ones restored from a project. So does the cap on the rows
        // the proxy history and the logger keep, which the models read here.
        ctx.store().setAuditCapBytes(barfsuite.core.ProjectOptions.auditMemoryBytes(ctx.settings()));
        ctx.wsStore().setCapBytes(barfsuite.core.ProjectOptions.wsMemoryBytes(ctx.settings()));
        barfsuite.proxy.HistoryModel.setDefaultMaxEntries(ctx.settings().getInt(
                barfsuite.proxy.HistoryModel.MAX_ENTRIES, barfsuite.proxy.HistoryModel.DEFAULT_MAX_ENTRIES));
        Advisory.bind(ctx.settings());
        // "Prompt for credentials on platform authentication failure": asked once per host, kept for the session.
        barfsuite.core.PlatformAuth.setPrompter((host, schemes) -> {
            barfsuite.core.PlatformAuth.Login[] typed = new barfsuite.core.PlatformAuth.Login[1];
            Runnable ask = () -> {
                JTextField user = Ui.field("", 20), domain = Ui.field("", 20);
                JPasswordField password = Ui.passwordField("");
                password.setFont(Ui.PLAIN);
                JPanel form = Ui.vbox(Ui.label(host + Lang.t(" requires credentials (", " requer credenciais (") + schemes + ")."),
                        Box.createVerticalStrut(8),
                        Ui.form(Lang.t("Username:", "Usuário:"), user, Lang.t("Password:", "Senha:"), password,
                                Lang.t("Domain (NTLM only):", "Domínio (apenas NTLM):"), domain));
                form.setBorder(Ui.pad(10, 10, 10, 10));
                if (JOptionPane.showConfirmDialog(this, form, Lang.t("Platform authentication", "Autenticação de plataforma"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION
                        && !user.getText().isBlank())
                    typed[0] = new barfsuite.core.PlatformAuth.Login("", user.getText().strip(), new String(password.getPassword()), domain.getText().strip(), "");
            };
            try {
                if (SwingUtilities.isEventDispatchThread()) ask.run(); else SwingUtilities.invokeAndWait(ask);
            } catch (Exception e) { return null; }
            return typed[0];
        });

        // New connections take their timeouts from the Timeouts setting.
        Runnable timeouts = () -> barfsuite.core.HttpClient.setDefaultTimeouts(
                ctx.settings().getInt("timeout.connect", 120), ctx.settings().getInt("timeout.read", 120));
        timeouts.run();
        ctx.settings().addListener(key -> {
            if (key.startsWith("timeout.")) timeouts.run();
            if (barfsuite.core.ProjectOptions.AUDIT_MEMORY_MB.equals(key))
                ctx.store().setAuditCapBytes(barfsuite.core.ProjectOptions.auditMemoryBytes(ctx.settings()));
            if (barfsuite.core.ProjectOptions.WS_MEMORY_MB.equals(key))
                ctx.wsStore().setCapBytes(barfsuite.core.ProjectOptions.wsMemoryBytes(ctx.settings()));
            if (barfsuite.proxy.HistoryModel.MAX_ENTRIES.equals(key))
                barfsuite.proxy.HistoryModel.setDefaultMaxEntries(ctx.settings().getInt(
                        barfsuite.proxy.HistoryModel.MAX_ENTRIES, barfsuite.proxy.HistoryModel.DEFAULT_MAX_ENTRIES));
        });
        setIconImages(AppIcon.images());
        // The Dock shows no window icon, only the application's.
        if (Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_IMAGE))
            Taskbar.getTaskbar().setIconImage(AppIcon.images().stream().max(java.util.Comparator.comparingInt(java.awt.image.BufferedImage::getWidth)).orElseThrow());
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        tabs.setFont(Ui.PLAIN);
        // One compact row, as in the reference: tabs keep their natural width and
        // never wrap onto a second row (which would stretch them to fill the
        // width). On a narrow window the row scrolls instead.
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        setLayout(new BorderLayout());
        centreSplit.setTopComponent(buildCenter());
        bottomDock.setOpaque(false);
        bottomDock.setVisible(false);
        centreSplit.setBottomComponent(bottomDock);
        centreSplit.setDividerSize(0);
        centreSplit.setBorder(null);
        centreSplit.setResizeWeight(1.0);
        add(centreSplit, BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);
        // The menu merges into the window's own title bar unless Settings >
        // Display says otherwise; then the desktop draws the title bar and the
        // menu sits in a strip of its own.
        if (ctx.settings().getBool("ui.mergeTitleBar", !barfsuite.core.Os.MAC)) TitleBar.install(this, menuBar);
        else setJMenuBar(menuBar);

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { confirmExit(); }
        });
        // The macOS application menu: Quit (Cmd+Q) would otherwise end the
        // process at once, without the save and the question a close gets.
        if (Desktop.isDesktopSupported()) {
            Desktop d = Desktop.getDesktop();
            if (d.isSupported(Desktop.Action.APP_QUIT_HANDLER)) d.setQuitHandler((e, r) -> { r.cancelQuit(); confirmExit(); });
            if (d.isSupported(Desktop.Action.APP_ABOUT)) d.setAboutHandler(e -> AboutDialog.show(this));
            if (d.isSupported(Desktop.Action.APP_PREFERENCES)) d.setPreferencesHandler(e -> { materializeAllTools(); SettingsDialog.open(this, ctx); });
        }

        // A session bound to a project file is written back every 30 seconds
        // when something changed (in the background, atomically), so a crash
        // costs half a minute at most. Writing on every request is not an
        // option: each save rewrites the whole file.
        Timer autosave = new Timer(30_000, e -> StateIO.autosave(ctx, size -> setStatus(
                Lang.t("Project saved at ", "Projeto salvo às ") + java.time.LocalTime.now().withNano(0) + ", "
                + ProjectSizeDialog.human(size) + Lang.t(" on disk", " em disco"))));
        autosave.setRepeats(true);
        autosave.start();

        Timer t = new Timer(2000, e -> updateMemory());
        t.start();
        updateMemory();
    }

    private JPanel buildStatusBar() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.CHROME);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER), Ui.pad(0, 13, 0, 14)));
        // 40px in all, as the reference: a hairline, the strip, and the
        // window's own 1px edge beneath it when the title bar is merged.
        p.setPreferredSize(new Dimension(10, ctx.settings().getBool("ui.mergeTitleBar", !barfsuite.core.Os.MAC) ? Ui.tall(39) : Ui.tall(40)));
        statusLabel.setFont(Ui.PLAIN);
        memoryLabel.setFont(Ui.PLAIN);
        memoryLabel.setForeground(Theme.TEXT);

        linkify(eventLogLabel, () -> toggleBottom(Lang.t("Event log", "Log de eventos"), alertsPanel));
        linkify(issuesLabel, () -> toggleBottom(Lang.t("All issues", "Todos os issues"), issuesPanel));

        JPanel west = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        west.setOpaque(false);
        west.add(eventLogLabel);
        west.add(Box.createHorizontalStrut(26));
        west.add(issuesLabel);
        p.add(centred(west), BorderLayout.WEST);

        // The right-hand side carries the project/save detail and the memory
        // readout together: the project saved note and disk size, the numeric
        // memory in use, then the help glyph and the live meter.
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        east.setOpaque(false);
        JLabel info = memoryInfo;
        east.add(statusLabel);
        east.add(Box.createHorizontalStrut(16));
        east.add(info);
        east.add(Box.createHorizontalStrut(9));
        east.add(memoryLabel);
        east.add(Box.createHorizontalStrut(15));
        east.add(memoryMeter);
        p.add(centred(east), BorderLayout.EAST);

        // Live counters for the status bar.
        ctx.addAlertListener(a -> SwingUtilities.invokeLater(() ->
                eventLogLabel.setToolTipText(ctx.alerts().size() + Lang.t(" events", " eventos"))));
        ctx.addIssueListener(i -> SwingUtilities.invokeLater(() ->
                issuesLabel.setToolTipText(ctx.issues().size() + Lang.t(" issues", " problemas"))));
        return p;
    }

    /** Open, switch or close the bottom panel the status bar links control. */
    private void toggleBottom(String name, JComponent panel) {
        if (name.equals(bottomShowing)) {
            bottomDock.setVisible(false);
            centreSplit.setDividerSize(0);
            bottomShowing = null;
        } else {
            bottomDock.removeAll();
            JPanel head = new JPanel(new BorderLayout());
            head.setOpaque(false);
            head.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, Ui.GRID), Ui.pad(4, 10, 4, 6)));
            head.add(Ui.bold(name), BorderLayout.WEST);
            head.add(Glyphs.button(Glyphs.cross(14, Theme.ICON), Lang.t("Close", "Fechar"), () -> toggleBottom(name, panel)), BorderLayout.EAST);
            bottomDock.add(head, BorderLayout.NORTH);
            bottomDock.add(panel, BorderLayout.CENTER);
            bottomDock.setVisible(true);
            centreSplit.setDividerSize(1);
            centreSplit.setDividerLocation(Math.max(200, centreSplit.getHeight() - 320));
            bottomShowing = name;
        }
        bottomDock.revalidate();
        centreSplit.revalidate();
        repaint();
    }

    /** Make a button read as a flat clickable link in the status bar. */
    private void linkify(JButton b, Runnable action) {
        b.setFont(Ui.PLAIN);
        b.setBorder(BorderFactory.createEmptyBorder(1, 2, 1, 2));
        b.setContentAreaFilled(false);
        b.setFocusable(false);
        b.setForeground(Theme.TEXT);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e -> action.run());
    }

    /**
     * The memory readout: everything Barf Suite is using, out of the machine's
     * memory, with the parts on hover. Where the system cannot say what the
     * programs Barf Suite started are using, it is the application's own
     * memory out of its limit, and the hover says so.
     */
    private void updateMemory() {
        barfsuite.core.MemoryUse.Reading m = barfsuite.core.MemoryUse.latest();
        String tip;
        if (m.whole() && m.machine() > 0) {
            memoryLabel.setText(Lang.t("Memory: ", "Memória: ") + memory(m.total()) + Lang.t(" of ", " de ") + memory(m.machine()));
            memoryMeter.setFraction((double) m.total() / m.machine());
            tip = "<html>" + Lang.t("Memory in use by Barf Suite and everything it runs: ", "Memória em uso pelo Barf Suite e por tudo que ele executa: ")
                    + memory(m.total())
                    + "<br>" + Lang.t("Barf Suite: ", "Barf Suite: ") + memory(m.app())
                    + "<br>" + Lang.t("Scan engine: ", "Motor de scan: ") + memory(m.engine())
                    + "<br>" + Lang.t("Browsers and other programs it started: ", "Navegadores e outros programas que ele iniciou: ") + memory(m.others())
                    + (m.data() > 0 ? "<br>" + Lang.t("Scan data held in memory: ", "Dados de scan mantidos em memória: ") + memory(m.data()) : "")
                    + "<br><br>" + Lang.t("This computer: ", "Este computador: ") + memory(m.machine()) + ", " + memory(m.available()) + Lang.t(" available", " disponível") + "</html>";
        } else {
            long max = Runtime.getRuntime().maxMemory();
            memoryLabel.setText(Lang.t("Memory: ", "Memória: ") + memory(m.total()) + Lang.t(" of ", " de ") + memory(max));
            memoryMeter.setFraction(max <= 0 ? 0 : (double) m.total() / max);
            tip = Lang.t("Memory in use by Barf Suite itself. The scan engine and browsers it starts are not counted on this system.",
                    "Memória em uso pelo próprio Barf Suite. O motor de scan e os navegadores que ele inicia não são contabilizados neste sistema.");
        }
        memoryLabel.setToolTipText(tip);
        memoryMeter.setToolTipText(tip);
        memoryInfo.setToolTipText(tip);
    }

    /** A byte count as the reference writes it: "149.8MB" below a gigabyte, "15.61GB" above. */
    static String memory(long bytes) {
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024) return String.format(java.util.Locale.ROOT, "%.2fGB", mb / 1024.0);
        return String.format(java.util.Locale.ROOT, "%.1fMB", mb);
    }

    /** Hold a row at its own height, centred in the bar. */
    private static JComponent centred(JComponent row) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        p.add(row);
        return p;
    }

    /** A small rounded usage meter shown beside the memory readout. */
    private static final class MemoryMeter extends JComponent {
    public static final long serialVersionUID = 8633172837685327983L;
        private double fraction;
        MemoryMeter() {
            Dimension d = new Dimension(45, 8);
            setPreferredSize(d); setMinimumSize(d); setMaximumSize(d);
        }
        void setFraction(double f) {
            this.fraction = Math.max(0, Math.min(1, f));
            repaint();
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g2.setColor(Theme.SURFACE);
            g2.fillRoundRect(0, 0, w, h, h, h);
            int fill = (int) Math.round(fraction * (w - 1));
            if (fill > 0) {
                g2.setColor(Theme.ACCENT);
                g2.fillRoundRect(0, 0, Math.max(h, fill), h - 1, h, h);
            }

            g2.dispose();
        }
    }

    public void setStatus(String s) {
        SwingUtilities.invokeLater(() -> statusLabel.setText(s == null ? " " : s));
    }

    /**
     * The scroller only knows the strip's real geometry once the pane has been
     * laid out - which happens on the first paint, after this peer exists - so
     * the selection made during {@link #buildUi()} reaches it with empty tab
     * rects and the opening tab ends up just off the left edge on a narrow
     * window. Once the pane has a size, re-affirm the selection to run the same
     * selection change through the UI again, now with rects, and the viewport
     * starts on the tab the window is about.
     */
    @Override public void addNotify() {
        super.addNotify();
        Timer settle = new Timer(50, null);
        settle.addActionListener(e -> {
            if (!isShowing() || tabs.getWidth() <= 0) return;
            settle.stop();
            if (!built) return;
            int sel = tabs.getSelectedIndex();
            if (sel < 0 || tabs.getTabCount() < 2) return;
            settlingSelection = true;
            try {
                tabs.setSelectedIndex(sel == 0 ? 1 : 0);
                tabs.setSelectedIndex(sel);
            } finally { settlingSelection = false; }
        });
        settle.setRepeats(true);
        settle.start();
    }

    /** Register a tool. Call before {@link #buildUi()}; after it, {@link #toolAdded}. */
    public void register(ToolModule m) {
        modules.add(m);
        ctx.registerTool(m);
    }

    /** Build the tab strip and menu bar from everything registered. */
    public void buildUi() {
        for (ToolModule m : modules) m.init(ctx);

        for (ToolModule m : modules) installTab(m);
        // A tab chosen while its tool's UI did not exist yet builds the UI
        // now, in the stand-in's place, so the first click shows the tool.
        tabs.addChangeListener(e -> materializeSelected());
        // The console is inserted first after the adds, which leave the
        // selection on the tab that was index 0 during them; open on the
        // console instead - it is the view the window is about.
        tabs.setSelectedIndex(0);

        // The event log and the issue list slide open at the bottom of the window
        // from the status bar links, as in the reference; neither is a tab.
        alertsPanel = new AlertsPanel(ctx);
        issuesPanel = new IssuesPanel(ctx);

        buildMenus();

        // Unread dots: sent-to tools get a dot until they are shown.
        ctx.addSendListener(tool -> SwingUtilities.invokeLater(() -> badgeTool(tool)));
        tabs.addChangeListener(e -> clearBadge(tabs.getSelectedIndex()));
        // A count of what has not been looked at yet, as in "Collaborator (3)": it stays, on
        // whichever tab the user is, until each item has been looked at.
        ctx.addCountListener((tool, n) -> SwingUtilities.invokeLater(() -> countTool(tool, n)));
        built = true;
    }

    /**
     * A tool that arrives after the window is built: the shell enters it among
     * the modules, so it is saved, restored and shut down with the others,
     * and gives it its tab and menus as a built-in tool does. Rebuilding the
     * menus also lists it under View. Must be called on the event thread.
     */
    @Override public void toolAdded(ToolModule m) {
        requireBuiltOnEventThread("toolAdded");
        modules.add(m);
        ctx.registerTool(m);
        // A tool that arrives after the build gets its tab at once: its saved
        // state may be applied as soon as it registers, so it is not a tool
        // to wait for a first click on.
        installTab(m, false);
        buildMenus();
        menuBar.revalidate();
        menuBar.repaint();
    }

    /** A tool that leaves before the window closes: its tab and menus go, and it is neither saved, restored nor shut down any more. */
    @Override public void toolRemoved(ToolModule m) {
        requireBuiltOnEventThread("toolRemoved");
        int i = indexOfTool(m.name());
        if (i >= 0) tabs.remove(i);
        standIns.remove(m);   // a tab still waiting to be built goes with the tool
        modules.remove(m);
        ctx.unregisterTool(m);
        buildMenus();
        menuBar.revalidate();
        menuBar.repaint();
    }

    private void requireBuiltOnEventThread(String call) {
        if (!built) throw new IllegalStateException(call + " before buildUi(); use register while the window is still being built");
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException(call + " must be called on the event thread");
    }

    /**
     * Give one tool its tab: the console leads the strip, the scanner's go
     * under Settings, one tab alone needs no inner tab bar, and the rest get
     * one. All tools but the eager ones build their tabs only when their tab
     * is first opened; until then the strip holds a stand-in.
     */
    private void installTab(ToolModule m) { installTab(m, true); }

    private void installTab(ToolModule m, boolean lazy) {
        if ("scanner".equals(m.name())) {
            // Scan checks live under Settings in the reference layout, not on
            // the tab strip; the page is built when the Settings window first
            // asks for it.
            SettingsDialog.register("Scanner", () -> {
                ToolModule.Tab[] st = m.tabs();
                JTabbedPane inner = new JTabbedPane();
                inner.setFont(Ui.PLAIN);
                for (ToolModule.Tab t : st) inner.addTab(capitalise(t.title()), t.component());
                SettingsDialog.wireLaunchers(inner);
                return inner;
            });
            return;
        }
        if (lazy && lazyTab(m.name())) {
            // The tab is built the first time it is opened: the strip keeps a
            // stand-in in its place, with the same title, icon and position.
            JComponent standIn = new JPanel();
            standIn.setOpaque(false);
            standIns.put(m, standIn);
            if (m instanceof barfsuite.ui.HomeTool) {
                tabs.insertTab(m.name(), TabGlyphs.glyph(m.name(), 20), standIn, null, 0);
                return;
            }
            tabs.addTab(m.name(), TabGlyphs.glyph(m.name(), 20), standIn, null);
            return;
        }
        materializeTab(m);
    }

    /**
     * Whether a tool's tab waits for the tab to be first opened. All built-in
     * tools do, but two: the collaborator's listener, registered in init,
     * writes into the model its tabs build, so its tabs must exist from the
     * start; and the proxy registers its Settings pages from inside tabs(), so
     * those pages must be there at boot (its server starts in init either way).
     */
    static boolean lazyTab(String tool) {
        return !"collaborator".equals(tool) && !"proxy".equals(tool);
    }

    /** Build a tool's tabs now and put them on the strip where its stand-in is. */
    private void materializeTab(ToolModule m) {
        JComponent standIn = standIns.remove(m);
        ToolModule.Tab[] mt = m.tabs();
        JComponent comp;
        if (mt.length == 1 && !m.alwaysTabbed()) {
            comp = mt[0].component();
        } else {
            JTabbedPane inner = new JTabbedPane();
            inner.setFont(Ui.PLAIN);
            inner.setFocusable(false);
            for (ToolModule.Tab t : mt) inner.addTab(t.title(), t.component());
            // A settings sub-tab opens the Settings window rather than
            // showing a page with a button on it.
            SettingsDialog.wireLaunchers(inner);
            comp = inner;
        }
        if (standIn != null) {
            int i = tabs.indexOfComponent(standIn);
            if (i >= 0) { tabs.setComponentAt(i, comp); return; }
        }
        // No stand-in: the tool came in with its tabs built (the eager ones,
        // an extension), so it takes a new place on the strip.
        if (m instanceof barfsuite.ui.HomeTool) {
            // The console registers last (its bridges need the proxy), but its
            // tab leads the strip: it is the view the window opens on.
            tabs.insertTab(m.name(), TabGlyphs.glyph(m.name(), 20), comp, null, 0);
            return;
        }
        tabs.addTab(m.name(), TabGlyphs.glyph(m.name(), 20), comp, null);
    }

    /** Build the tab under the selection if it is still a stand-in. */
    private void materializeSelected() {
        if (settlingSelection) return;
        int i = tabs.getSelectedIndex();
        if (i < 0) return;
        Component c = tabs.getComponentAt(i);
        for (java.util.Map.Entry<ToolModule, JComponent> p : standIns.entrySet())
            if (p.getValue() == c) { materializeTab(p.getKey()); return; }
    }

    /**
     * Build every tool's tabs now. For the paths that may reach a tab that was
     * never opened: a project's saved states are applied per tool (Restore
     * state, project file), the Settings window answers a tool's page from its
     * tabs, and the command palette lists the sub-tabs.
     */
    public void materializeAllTools() {
        if (standIns.isEmpty()) return;
        for (ToolModule m : new java.util.ArrayList<>(standIns.keySet())) materializeTab(m);
    }

    private void buildMenus() {
        menuBar.removeAll();

        // The reference's entries in the reference's order; what only Barf Suite has comes after them.
        JMenu suite = new JMenu("Barf Suite");
        suite.setFont(Ui.PLAIN);
        addItem(suite, Lang.t("Search", "Pesquisar"), e -> new SearchWindow(ctx).setVisible(true));
        suite.addSeparator();
        addItem(suite, Lang.t("Settings", "Configurações"), e -> { materializeAllTools(); SettingsDialog.open(this, ctx); });
        addItem(suite, Lang.t("Configuration library", "Biblioteca de configurações"), e -> { materializeAllTools(); SettingsDialog.open(this, ctx, "Configuration library"); });
        suite.add(SettingsDialog.userSettingsMenu(this, ctx));
        suite.addSeparator();
        addItem(suite, Lang.t("Clickjacking proof of concept", "Prova de conceito de clickjacking"), e -> new barfsuite.clickjack.ClickjackWindow(ctx, null, null).setVisible(true));
        addItem(suite, Lang.t("Collaborator client", "Cliente Collaborator"), e -> selectTool("collaborator"));
        suite.addSeparator();
        addItem(suite, Lang.t("Save state", "Salvar estado"), e -> saveStateAsync());
        addItem(suite, Lang.t("Restore state", "Restaurar estado"), e -> { materializeAllTools(); StateIO.restoreDialog(ctx, this); });
        suite.addSeparator();
        addItem(suite, Lang.t("Exit", "Sair"), e -> confirmExit());
        menuBar.add(suite);

        JMenu project = new JMenu(Lang.t("Project", "Projeto"));
        project.setFont(Ui.PLAIN);
        project.add(SettingsDialog.projectSettingsMenu(this, ctx));
        addItem(project, Lang.t("Rename", "Renomear"), e -> renameProject());
        addItem(project, Lang.t("Save copy", "Salvar cópia"), e -> saveProjectCopy());
        addItem(project, Lang.t("Import project file", "Importar arquivo de projeto"), e -> { materializeAllTools(); StateIO.restoreDialog(ctx, this); });
        project.addSeparator();
        addItem(project, Lang.t("Project size", "Tamanho do projeto"), e -> ProjectSizeDialog.show(this, ctx));
        menuBar.add(project);

        for (ToolModule m : modules) {
            JMenu[] ms = m.menus();
            if (ms == null) continue;
            for (JMenu x : ms) { x.setFont(Ui.PLAIN); x.setText(capitalise(x.getText())); menuBar.add(x); }
        }

        JMenu view = new JMenu(Lang.t("View", "Exibir"));
        view.setFont(Ui.PLAIN);
        addItem(view, Lang.t("Restore default tab layout", "Restaurar layout de abas padrão"), e -> { if (bottomShowing != null) toggleBottom(bottomShowing, null); tabs.setSelectedIndex(0); });
        view.addSeparator();
        // The tools by name, alphabetically, as the reference lists them.
        java.util.TreeMap<String, Integer> byName = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < tabs.getTabCount(); i++) byName.put(Lang.toolLabel(plainTitle(tabs.getTitleAt(i))), i);
        for (java.util.Map.Entry<String, Integer> t : byName.entrySet()) {
            final int idx = t.getValue();
            addItem(view, t.getKey(), e -> tabs.setSelectedIndex(idx));
        }
        view.addSeparator();
        // Changing scale relaunches the JVM; the session is written to its
        // project file on the way past, exactly as on exit.
        JMenu size = new JMenu(Lang.t("Text size", "Tamanho do texto"));
        size.setFont(Ui.PLAIN);
        int shortcut = java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuItem bigger = new JMenuItem(Lang.t("Increase text size", "Aumentar o tamanho do texto"));
        bigger.setAccelerator(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_EQUALS, shortcut));
        bigger.addActionListener(e -> relaunchScaled(currentScale() + 0.25));
        JMenuItem smaller = new JMenuItem(Lang.t("Decrease text size", "Diminuir o tamanho do texto"));
        smaller.setAccelerator(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_MINUS, shortcut));
        smaller.addActionListener(e -> relaunchScaled(currentScale() - 0.25));
        JMenuItem reset = new JMenuItem(Lang.t("Reset text size", "Redefinir o tamanho do texto"));
        reset.setAccelerator(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_0, shortcut));
        reset.addActionListener(e -> relaunchScaled(1.0));
        for (JMenuItem mi : new JMenuItem[]{ bigger, smaller, reset }) { mi.setFont(Ui.PLAIN); size.add(mi); }
        size.addSeparator();
        for (double f : new double[]{1.0, 1.25, 1.5, 2.0}) {
            final double ff = f;
            JMenuItem mi = new JMenuItem((int) (f * 100) + "%");
            mi.setFont(Ui.PLAIN);
            mi.addActionListener(e -> relaunchScaled(ff));
            size.add(mi);
        }
        view.add(size);
        menuBar.add(view);

        JMenu help = new JMenu(Lang.t("Help", "Ajuda"));
        help.setFont(Ui.PLAIN);
        addItem(help, Lang.t("Barf Suite documentation", "Documentação do Barf Suite"), e -> AboutDialog.open(Unbuilt.PROJECT_URL + "#readme"));
        addItem(help, Lang.t("Getting started", "Primeiros passos"), e -> showProxyHelp());
        addItem(help, Lang.t("Using Barf Suite", "Usando o Barf Suite"), e -> selectTool("discover"));
        help.addSeparator();
        addItem(help, Lang.t("Support Centre", "Central de suporte"), e -> AboutDialog.open(Unbuilt.PROJECT_URL + "/issues"));
        addItem(help, Lang.t("Release notes", "Notas de versão"), e -> AboutDialog.open(Unbuilt.PROJECT_URL + "/releases"));
        addItem(help, Lang.t("Report bug", "Reportar bug"), e -> AboutDialog.open(Unbuilt.PROJECT_URL + "/issues/new"));
        addItem(help, Lang.t("Diagnostics", "Diagnósticos"), e -> HelpActions.showDiagnostics(this));
        addItem(help, Lang.t("Health check for Barf Suite's browser", "Verificação de saúde do navegador do Barf Suite"), e -> {
            barfsuite.proxy.ProxyServer server = null;
            for (ToolModule m : modules) if (m instanceof barfsuite.proxy.ProxyTool p) { server = p.server(); break; }
            HelpActions.showBrowserHealth(this, server != null && server.anyRunning(), server != null && server.ca() != null);
        });
        help.addSeparator();
        addItem(help, Lang.t("About", "Sobre"), e -> AboutDialog.show(this));
        addItem(help, Lang.t("Check for updates", "Verificar atualizações"), e -> AboutDialog.open(Unbuilt.PROJECT_URL + "/releases/latest"));
        addItem(help, Lang.t("Clean Barf Suite from computer", "Limpar o Barf Suite do computador"), e -> HelpActions.cleanFromComputer(this, ctx));
        menuBar.add(help);
    }

    /** Whether a state save is in flight; one at a time, as the old EDT-blocking save implied. */
    private volatile boolean savingState;

    /**
     * Save state, off the event thread. The file dialog runs here; the write
     * goes to a background thread with a modeless progress note. A full save
     * can detach the disk stores - which wait for their writers to drain, up
     * to half a minute on a slow disk - and copy the whole history, none of
     * which belongs on the event thread. Same flow as StateIO.saveDialog, with
     * the dialog pattern of its restoreAsync.
     */
    private void saveStateAsync() {
        if (savingState) return;
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setDialogTitle(Lang.t("Save state", "Salvar estado"));
        // Reuse the project file this session is bound to; otherwise pre-fill a
        // timestamped name, so a temporary session never needs a name typed out.
        if (ctx.projectFile() != null) fc.setSelectedFile(ctx.projectFile());
        else fc.setSelectedFile(new java.io.File(StateIO.defaultProjectFileName()));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.io.File chosen = fc.getSelectedFile();
        if (!StateIO.isProjectName(chosen.getName())) chosen = new java.io.File(chosen.getParentFile(), chosen.getName() + StateIO.EXT);
        final java.io.File f = chosen;
        if (f.exists() && JOptionPane.showConfirmDialog(this,
                Lang.t("This file already exists. Overwrite it?", "Este arquivo já existe. Sobrescrevê-lo?"),
                Lang.t("confirm", "confirmar"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;

        savingState = true;
        JDialog progress = new JDialog(this, Lang.t("Saving project", "Salvando projeto"), JDialog.ModalityType.MODELESS);
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        JLabel label = Ui.label(Lang.t("Writing ", "Escrevendo ") + f.getName() + "...");
        JPanel body = new JPanel(new BorderLayout(0, 8));
        body.setBorder(Ui.pad(16, 20, 16, 20));
        body.add(label, BorderLayout.NORTH);
        body.add(bar, BorderLayout.CENTER);
        progress.setContentPane(body);
        progress.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        progress.pack();
        progress.setSize(Math.max(380, progress.getWidth()), progress.getHeight());
        progress.setLocationRelativeTo(this);
        progress.setVisible(true);

        Thread t = new Thread(() -> {
            Exception failure = null;
            try { StateIO.saveOrBind(ctx, f, StateIO.SaveOptions.fromSettings(ctx)); }
            catch (Exception e) { failure = e; }
            final Exception err = failure;
            SwingUtilities.invokeLater(() -> {
                savingState = false;
                progress.dispose();
                if (err != null) {
                    JOptionPane.showMessageDialog(this, Ui.failure("Could not save the project", "Não foi possível salvar o projeto", err),
                            Lang.t("error", "erro"), JOptionPane.ERROR_MESSAGE);
                    return;
                }
                ctx.setProjectFile(f);   // bind the session, so later saves reuse it
                ctx.alert("suite", Lang.t("state saved to ", "estado salvo em ") + f.getName());
            });
        }, "project-save");
        t.setDaemon(true);
        t.start();
    }

    /** Rename the project file this session is bound to, keeping its contents. */
    private void renameProject() {
        java.io.File current = ctx.projectFile();
        if (current == null) {
            JOptionPane.showMessageDialog(this,
                    Lang.t("This session has not been saved as a project. Use Barf Suite > Save state "
                    + "to save it to a file, then rename it.",
                           "Esta sessão não foi salva como um projeto. Use Barf Suite > salvar estado "
                    + "para salvá-la em um arquivo e depois renomeá-lo."), Lang.t("Rename project", "Renomear projeto"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String name = JOptionPane.showInputDialog(this, Lang.t("New project name:", "Novo nome do projeto:"), RecentProjects.baseName(current));
        if (name == null || name.isBlank()) return;
        name = name.trim();
        if (!StateIO.isProjectName(name)) name += StateIO.EXT;
        java.io.File target = new java.io.File(current.getParentFile(), name);
        if (target.equals(current)) return;
        if (target.exists()) {
            JOptionPane.showMessageDialog(this, Lang.t("A project called ", "Já existe um projeto chamado ") + target.getName() + ".",
                    Lang.t("Rename project", "Renomear projeto"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        try {
            if (current.exists()) java.nio.file.Files.move(current.toPath(), target.toPath());
            ctx.setProjectFile(target);
            RecentProjects.record(RecentProjects.baseName(target), target);
            ctx.alert("suite", Lang.t("Project renamed to ", "Projeto renomeado para ") + target.getName());
        } catch (java.io.IOException e) {
            JOptionPane.showMessageDialog(this, Ui.failure("Could not rename the project", "Não foi possível renomear o projeto", e),
                    Lang.t("Rename project", "Renomear projeto"), JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Write the current state to another file without rebinding the session to
     * it. First a small dialog chooses what the copy keeps: in-scope items only,
     * which tools' history, the scan cards and the audit bodies; it is also the
     * way to shrink a project, since a copy drops what the filters leave out.
     */
    private void saveProjectCopy() {
        StateIO.SaveOptions opts = StateIO.SaveOptions.fromSettings(ctx);
        JCheckBox inScope = Ui.check("Save in-scope items only", "Salvar apenas itens no escopo", false);
        JCheckBox tasks = Ui.check("Include the scans on the dashboard", "Incluir os scans do dashboard", true);
        JCheckBox audit = Ui.check("Keep full audit responses", "Manter respostas completas de auditoria", opts.keepAuditBodies);
        java.util.LinkedHashMap<String, JCheckBox> tools = new java.util.LinkedHashMap<>();
        for (barfsuite.core.LogEntry e : ctx.store().all()) {
            tools.computeIfAbsent(e.tool(), t -> Ui.check(t, true));
        }
        JPanel toolBox = new JPanel();
        toolBox.setLayout(new BoxLayout(toolBox, BoxLayout.Y_AXIS));
        toolBox.setOpaque(false);
        for (JCheckBox b : tools.values()) { b.setAlignmentX(Component.LEFT_ALIGNMENT); toolBox.add(b); }
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(Ui.pad(4, 4, 4, 4));
        JLabel lead = Ui.label(Lang.t("Select the contents of the copy.", "Escolha o conteúdo da cópia."));
        lead.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(lead);
        body.add(Box.createVerticalStrut(10));
        inScope.setAlignmentX(Component.LEFT_ALIGNMENT); body.add(inScope);
        tasks.setAlignmentX(Component.LEFT_ALIGNMENT); body.add(tasks);
        audit.setAlignmentX(Component.LEFT_ALIGNMENT); body.add(audit);
        if (!tools.isEmpty()) {
            body.add(Box.createVerticalStrut(10));
            JLabel th = Ui.label(Lang.t("History from these tools:", "Histórico destas ferramentas:"));
            th.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(th);
            toolBox.setBorder(Ui.pad(2, 16, 0, 0));
            toolBox.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(toolBox);
        }
        int r = JOptionPane.showOptionDialog(this, body, Lang.t("Save copy", "Salvar cópia"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, new Object[]{Lang.t("Choose file...", "Escolher arquivo..."), Lang.t("Cancel", "Cancelar")}, Lang.t("Choose file...", "Escolher arquivo..."));
        if (r != 0) return;
        opts.inScopeOnly = inScope.isSelected();
        opts.includeTasks = tasks.isSelected();
        opts.keepAuditBodies = audit.isSelected();
        if (!tools.isEmpty()) {
            opts.tools = new java.util.HashSet<>();
            for (var en : tools.entrySet()) if (en.getValue().isSelected()) opts.tools.add(en.getKey());
        }

        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setDialogTitle(Lang.t("Save copy", "Salvar cópia"));
        java.io.File current = ctx.projectFile();
        fc.setSelectedFile(current != null
                ? new java.io.File(current.getParentFile(), RecentProjects.baseName(current) + "-copy" + StateIO.EXT)
                : new java.io.File(StateIO.defaultProjectFileName()));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.io.File f = fc.getSelectedFile();
        if (!StateIO.isProjectName(f.getName())) f = new java.io.File(f.getParentFile(), f.getName() + StateIO.EXT);
        if (f.exists() && JOptionPane.showConfirmDialog(this, Lang.t("This file already exists. Overwrite it?", "Este arquivo já existe. Sobrescrevê-lo?"),
                Lang.t("Save copy", "Salvar cópia"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        try {
            StateIO.save(ctx, f, opts);
            ctx.alert("suite", Lang.t("Copy saved to ", "Cópia salva em ") + f.getName() + ", " + ProjectSizeDialog.human(f.length()));
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, Ui.failure("Could not save the copy", "Não foi possível salvar a cópia", e),
                    Lang.t("save copy", "salvar cópia"), JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * The tab strip with the top-right tool icons on its tab row, as in the
     * reference: a globe (browser), a console, a magnifier (search) and a gear
     * (settings). The tab UI reserves the right end of the row for them, so the
     * tabs wrap before that point and never sit under the icons. The globe
     * opens the browser, the console the command palette, the magnifier the
     * search window and the gear Settings.
     */
    private JComponent buildCenter() {
        final JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        tools.setOpaque(false);
        // The order honours Settings > User interface > Display > Title bar actions; the gear is always last.
        java.util.Map<String, JButton> actions = new java.util.LinkedHashMap<>();
        actions.put("Open browser", iconButton(ToolIcons.browser(), Lang.t("Open browser", "Abrir navegador"), this::launchBrowser));
        JButton palette = iconButton(ToolIcons.console(), Lang.t("Command palette", "Paleta de comandos") + " (" + (Os.MAC ? "Cmd" : "Ctrl") + "+K)", null);
        palette.addActionListener(e -> openPalette(palette));
        actions.put("Open command palette", palette);
        actions.put("Open search window", iconButton(ToolIcons.search(), Lang.t("Search", "Pesquisar"), () -> new SearchWindow(ctx).setVisible(true)));
        String order = ctx.settings().get("ui.titleActions", "");
        java.util.List<String> names = order.isEmpty() ? java.util.List.of("Open browser", "Open command palette") : java.util.Arrays.asList(order.split("\\|"));
        for (String n : names) if (actions.containsKey(n)) tools.add(actions.get(n));
        tools.add(iconButton(ToolIcons.gear(), Lang.t("Settings", "Configurações"), () -> { materializeAllTools(); SettingsDialog.open(this, ctx); }));
        Hotkeys.install(ctx.settings(), this);
        // Ctrl+K (Cmd+K on a Mac) opens the palette from anywhere in the window.
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_K, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "barfsuite.palette");
        getRootPane().getActionMap().put("barfsuite.palette", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { openPalette(palette); }
        });

        final JLayeredPane layer = new JLayeredPane() {
            @Override public Dimension getPreferredSize() {
                // The absolute layout reports 1x1 on its own, which made every
                // pack() collapse the frame to its floor no matter what the
                // tabs actually need (text and buttons clipped at larger
                // fonts). The tabs' own preferred size is the honest answer.
                return tabs.getPreferredSize();
            }
        };
        layer.setLayout(null);
        layer.add(tabs, JLayeredPane.DEFAULT_LAYER);
        layer.add(tools, JLayeredPane.PALETTE_LAYER);
        layer.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                int w = layer.getWidth(), h = layer.getHeight();
                tabs.setBounds(0, 0, w, h);
                tabs.doLayout();
                Dimension ts = tools.getPreferredSize();
                int rowH = tabs.getTabCount() > 0
                        ? tabs.getUI().getTabBounds(tabs, 0).height : ts.height;
                tools.setBounds(w - ts.width - 11, Math.max(0, (rowH - ts.height) / 2), ts.width, ts.height);
            }
        });
        return layer;
    }

    /**
     * Launch the bundled browser routed through the proxy, with the CA already
     * trusted: the same action as Open browser on the Proxy tab, reachable from
     * the globe in the top bar.
     */
    /** Open the suite browser; for dialogs that need to record a login. */
    public void launchBrowserPublic() { launchBrowser(); }

    private void launchBrowser() {
        barfsuite.proxy.ProxyServer server = null;
        for (ToolModule m : modules) {
            if (m instanceof barfsuite.proxy.ProxyTool p) { server = p.server(); break; }
        }
        if (server == null) {
            JOptionPane.showMessageDialog(this, Lang.t("The proxy is not running, so the browser cannot be launched.",
                    "O proxy não está em execução, então o navegador não pode ser iniciado."),
                    Lang.t("Open browser", "Abrir navegador"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        barfsuite.proxy.BrowserSetup.open(this, ctx, server);
    }

    /** A flat, icon-only button for the top-right tool strip. */
    private JButton iconButton(Icon icon, String tip, Runnable action) {
        JButton b = new JButton(icon);
        b.setToolTipText(Ui.tip(tip));
        b.setFocusable(false);
        b.setContentAreaFilled(false);
        b.setBorder(BorderFactory.createEmptyBorder(2, 5, 2, 4));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (action != null) b.addActionListener(e -> action.run());
        return b;
    }

    /** The command palette: every tool, sub-tab and settings page, searchable. */
    private void openPalette(Component anchor) {
        materializeAllTools();   // the palette lists every tool's sub-tabs, so they must all be built
        java.util.Map<String, java.util.List<String>> tools = new java.util.LinkedHashMap<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            java.util.List<String> subs = new java.util.ArrayList<>();
            if (tabs.getComponentAt(i) instanceof JTabbedPane inner)
                for (int j = 0; j < inner.getTabCount(); j++) subs.add(inner.getTitleAt(j));
            tools.put(plainTitle(tabs.getTitleAt(i)), subs);
        }
        CommandPalette.show(anchor, ctx, tools, (tool, sub) -> {
            selectTool(tool);
            if (sub != null) {
                int i = indexOfTool(tool);
                if (i >= 0 && tabs.getComponentAt(i) instanceof JTabbedPane inner)
                    for (int j = 0; j < inner.getTabCount(); j++) if (inner.getTitleAt(j).equals(sub)) inner.setSelectedIndex(j);
            }
        });
    }

    // ---- unread badges: a dot after a tool's name when something was sent to it while it was not showing ----

    private static final String DOT = " \u2022";
    private static final java.util.regex.Pattern COUNT = java.util.regex.Pattern.compile(" \\(\\d+\\)$");
    /** A tab's title without its dot or its count: the tool's name. */
    static String plainTitle(String t) {
        if (t.endsWith(DOT)) t = t.substring(0, t.length() - DOT.length());
        return COUNT.matcher(t).replaceFirst("");
    }
    private final java.util.Map<String, Integer> toolCounts = new java.util.HashMap<>();
    /** A tool's title with its count of things not yet looked at, when it has one. */
    private String countedTitle(String name) {
        int n = toolCounts.getOrDefault(name, 0);
        return n > 0 ? name + " (" + n + ")" : name;
    }
    /** Show on a tool's tab how many things in it have not been looked at. */
    public void countTool(String name, int count) {
        int i = indexOfTool(name);
        if (i < 0) return;
        if (count > 0) toolCounts.put(name, count); else toolCounts.remove(name);
        boolean dot = tabs.getTitleAt(i).endsWith(DOT);
        String title = countedTitle(name) + (dot ? DOT : "");
        if (!title.equals(tabs.getTitleAt(i))) tabs.setTitleAt(i, title);
    }
    private int indexOfTool(String name) {
        for (int i = 0; i < tabs.getTabCount(); i++) if (plainTitle(tabs.getTitleAt(i)).equals(name)) return i;
        return -1;
    }
    /** Mark a tool as having unread content, unless it is the one on screen. */
    public void badgeTool(String name) {
        int i = indexOfTool(name);
        if (i < 0 || i == tabs.getSelectedIndex() || tabs.getTitleAt(i).endsWith(DOT)) return;
        tabs.setTitleAt(i, tabs.getTitleAt(i) + DOT);
    }
    private void clearBadge(int i) {
        if (i >= 0 && i < tabs.getTabCount() && tabs.getTitleAt(i).endsWith(DOT)) tabs.setTitleAt(i, countedTitle(plainTitle(tabs.getTitleAt(i))));
    }

    private void showProxyHelp() {
        JOptionPane.showMessageDialog(this,
            Lang.t("1. Set your browser's HTTP and HTTPS proxy to 127.0.0.1 port ", "1. Defina o proxy HTTP e HTTPS do seu navegador para 127.0.0.1 porta ") + barfsuite.proxy.ProxyListener.DEFAULT_PORT + ".\n" +
            Lang.t("2. Browse to http://barfsuite/ and install the CA certificate.\n",
                   "2. Acesse http://barfsuite/ e instale o certificado CA.\n") +
            Lang.t("3. Trust it for identifying websites, then reload your target.\n\n",
                   "3. Confie nele para identificar sites e recarregue seu alvo.\n\n") +
            Lang.t("Traffic appears on the proxy history tab and builds the target site map.",
                   "O tráfego aparece na aba de histórico do proxy e constrói o mapa do site alvo."),
            Lang.t("proxy setup", "configuração do proxy"), JOptionPane.INFORMATION_MESSAGE);
    }

    /** Menu titles read as headings, like the tab strip: a leading capital. */
    private static String capitalise(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private void addItem(JMenu menu, String label, java.awt.event.ActionListener l) {
        JMenuItem mi = new JMenuItem(Ui.sentence(label));
        mi.setFont(Ui.PLAIN);
        mi.addActionListener(l);
        menu.add(mi);
    }

    public SuiteContext context() { return ctx; }

    /** The name of the tool whose tab is open, in small letters ("proxy"), or empty. */
    public String selectedTool() {
        int i = tabs.getSelectedIndex();
        return i < 0 ? "" : plainTitle(tabs.getTitleAt(i));
    }

    public void selectTool(String name) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (plainTitle(tabs.getTitleAt(i)).equals(name)) { tabs.setSelectedIndex(i); return; }
        }
    }

    public void flashTool(String name) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (plainTitle(tabs.getTitleAt(i)).equals(name)) {
                final int idx = i;
                tabs.setBackgroundAt(idx, Theme.CONTROL_TINT);
                Timer t = new Timer(900, e -> tabs.setBackgroundAt(idx, null));
                t.setRepeats(false);
                t.start();
                return;
            }
        }
    }

    private double currentScale() {
        String s = System.getProperty("barfsuite.scaled");
        if (s != null) try { return Double.parseDouble(s); } catch (Exception ignored) {}
        return UiScale.desired();
    }

    /** Apply a new scale: save the project first, then relaunch to apply it. */
    private void relaunchScaled(double scale) {
        StateIO.saveBeforeRestart(ctx);
        UiScale.changeTo(scale, Main.launchArgs);
    }

    /** A frame without the desktop's title bar must be told not to cover the desktop's panels. */
    @Override public synchronized void setExtendedState(int state) {
        if ((state & MAXIMIZED_BOTH) == MAXIMIZED_BOTH && isUndecorated()) {
            setMaximizedBounds(GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds());
        }
        super.setExtendedState(state);
    }

    /** Kept for call-site compatibility; the JVM now handles scaling. */
    public void refitAfterScale() {
        if (getExtendedState() == Frame.MAXIMIZED_BOTH) { validate(); repaint(); return; }
        Rectangle screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        int w = Math.min(getWidth(), screen.width);
        int h = Math.min(getHeight(), screen.height);
        setSize(w, h);
        validate();
        repaint();
    }

    /**
     * Close the application: at once when nothing would be lost, and after a
     * question when a scan is running or the project is in no file. The
     * question is drawn inside this window ({@link ExitPrompt}), never as a
     * window of its own, which a desktop may keep hidden underneath.
     */
    private void confirmExit() {
        boolean scanning = false;
        for (barfsuite.core.ScanTask t : ctx.tasks())
            // A scan has sites of its own; the two live tasks, which never finish, have none.
            if (t.sites().size() > 0 && t.state() != barfsuite.core.ScanTask.State.FINISHED) scanning = true;
        boolean unsaved = ctx.projectFile() == null && (!ctx.store().all().isEmpty() || !ctx.issues().isEmpty());
        String risk = ExitPrompt.risk(scanning, unsaved);
        if (risk.isEmpty() || ctx.settings().getBool("suite.noConfirmClose", false)) { exitNow(); return; }
        ExitPrompt.ask(this, risk, this::exitNow);
    }

    private void exitNow() {
        {
            // A session bound to a project file is written to it on the way out,
            // so nothing done since the last autosave is lost.
            java.io.File project = ctx.projectFile();
            if (project != null) {
                setStatus(Lang.t("Saving project ", "Salvando projeto ") + project.getName() + "...");
                try {
                    StateIO.save(ctx, project);
                } catch (Exception e) {
                    int again = JOptionPane.showConfirmDialog(this,
                            Lang.t("Could not save the project to ", "Não foi possível salvar o projeto em ") + project.getName() + ": "
                            + Ui.failureReason(e)
                            + Lang.t("\n\nExit anyway and discard unsaved work?",
                                    "\n\nSair mesmo assim e descartar o trabalho não salvo?"),
                            Lang.t("Save project", "Salvar projeto"), JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                    if (again != JOptionPane.YES_OPTION) { setStatus(" "); return; }
                }
            }
            for (ToolModule m : modules) {
                try { m.shutdown(); }
                catch (Throwable e) {
                    // Exit continues regardless, but a tool that failed to shut
                    // down (a listener still bound, a socket left open, or an
                    // Error out of its own code) is worth a trace rather than
                    // silence, and must not keep the tools after it from
                    // shutting down or hold the window open.
                    Debug.error("tool '" + m.name() + "' failed to shut down", e);
                }
            }
            AutoBackup.onCleanExit(ctx);
            dispose();
            System.exit(0);
        }
    }
}
