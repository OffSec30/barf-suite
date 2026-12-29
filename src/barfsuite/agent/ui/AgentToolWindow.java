package barfsuite.agent.ui;

import barfsuite.agent.AgentEventModel;
import barfsuite.agent.AgentRuntimeSupport;
import barfsuite.agent.AgentSessionConfig;
import barfsuite.agent.AgentSessionHost;
import barfsuite.agent.AgentSessionService;
import barfsuite.agent.SessionMode;
import barfsuite.ai.AiTypes;
import barfsuite.ai.ProviderStore;
import barfsuite.core.Debug;
import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.ui.AppIcon;
import barfsuite.ui.HomeTool;
import barfsuite.ui.Lang;
import barfsuite.ui.TitleBar;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.prefs.Preferences;

/**
 *
 * <p>Layout: a horizontal split with the missions sidebar (persisted width) on
 * the left and, on the right, a status strip above a vertical split of the
 * chat and the composer. No session is opened on first run: the welcome state
 * holds until the operator writes something (which creates the mission) or
 * clicks a row.
 *
 * <p>As the suite's {@link HomeTool}, this component is also the application's
 * home: the shell shows it full-window instead of a tab on the strip.
 */
public class AgentToolWindow implements ToolModule, HomeTool {

    private static final Preferences PREFS = Preferences.userRoot().node("barfsuite.v1");
    private static final String KEY_ACTIVE = "agent.activeSession";
    private static final String KEY_PROVIDER = "agent.provider";
    private static final String KEY_DEFAULT_MODE = "agent.defaultMode";
    private static final String KEY_MAX_ITER = "agent.maxIterations";

    private static final int SIDE_MIN = 240, SIDE_MAX = 480;

    private final SuiteContext ctx;
    private final AgentSessionService sessions;
    private final AgentRuntimeSupport support;
    private final java.nio.file.Path home;

    private final AgentMissionsPanel missions;
    private final AgentChatPanel chat;
    private final AgentComposer composer;
    private final JComponent main;

    private ProviderStore providerStore;
    private final Set<AgentSessionService.ManagerAccess> watched =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<AgentSessionService.ManagerAccess, Runnable> watches =
            new ConcurrentHashMap<>();

    private AgentSessionService.ManagerAccess manager;
    private boolean sideDividerSet;
    private JLabel stripTitle;
    private JComponent stripModeSlot;
    private JLabel stripProvider;
    private JLabel stripStatusDot;
    private JLabel stripStatus;
    private JButton clearBtn;

    /** Engine wiring points the facade does not expose; the host may inject. */
    private java.util.function.Consumer<java.nio.file.Path> ragIngest;
    private Runnable browserClear;

    public AgentToolWindow(barfsuite.core.SuiteContext ctx, AgentSessionService sessions,
                           AgentRuntimeSupport support, java.nio.file.Path home) {
        this.ctx = ctx;
        this.sessions = sessions;
        this.support = support;
        this.home = home;
        this.providerStore = new ProviderStore(home);

        this.missions = new AgentMissionsPanel(sessions, support, new MissionsBridge());
        this.chat = new AgentChatPanel(sessions);
        this.composer = new AgentComposer(new ComposerBridge());

        chat.setHooks(new ChatHooks());
        chat.showEmpty(); // NO first-run session: welcome until the operator acts

        this.main = buildMain();
        applyDefaults();
        updateStrip(null); // strip starts in the "no mission" state
    }

    // ── ToolModule ────────────────────────────────────────────────────────────

    @Override public String name() { return "agente"; }

    @Override public Tab[] tabs() { return new Tab[]{ new Tab("agente", main) }; }

    /** The console doubles as the application's home: the shell shows {@link #main} full-window. */
    @Override public JComponent home() { return main; }

    @Override public void init(SuiteContext c) {
        SwingUtilities.invokeLater(() -> {
            String last = PREFS.get(KEY_ACTIVE, "");
            if (last != null && !last.isBlank()) {
                boolean exists = false;
                try {
                    for (Map<String, Object> row : sessions.list()) {
                        if (last.equals(String.valueOf(row.get("id")))) { exists = true; break; }
                    }
                } catch (RuntimeException ignored) { }
                if (exists) open(last);
            }
            composer.requestInputFocus();
        });
    }

    @Override public void shutdown() {
        watches.values().forEach(Runnable::run);
        watches.clear();
        watched.clear();
        manager = null;
        try { sessions.flush(); } catch (RuntimeException ignore) { }
    }

    /** Wiring point: the engine's RAG document ingest (no facade method in the current contracts). */
    public void setRagIngest(java.util.function.Consumer<java.nio.file.Path> fn) { this.ragIngest = fn; }

    /** Wiring point: the engine's browser data clear (no facade method in the current contracts). */
    public void setBrowserClear(Runnable fn) { this.browserClear = fn; }

    /** Wiring point: share the suite-wide provider store (settings + composer write one file). */
    public void setProviderStore(ProviderStore ps) { if (ps != null) this.providerStore = ps; }

    /**
     * "Send to Agent" from any suite tab: hold the item as the composer's
     * attachment (request or response, whichever the tab sent), bring the
     * console forward and focus the input. Safe from any thread.
     */
    public void attachFromSuite(String caption, barfsuite.core.HttpService svc,
                                barfsuite.core.HttpMessage req, barfsuite.core.HttpMessage resp) {
        Runnable r = () -> {
            StringBuilder origin = new StringBuilder();
            if (caption != null && !caption.isBlank()) origin.append(caption.trim());
            if (req != null && req.isRequest()) {
                if (origin.length() > 0) origin.append(" - ");
                origin.append(req.method()).append(' ').append(req.path());
            } else if (resp != null && !resp.isRequest()) {
                if (origin.length() > 0) origin.append(" - ");
                origin.append(Lang.t("response", "resposta"));
            }
            if (svc != null) {
                if (origin.length() > 0) origin.append(" - ");
                origin.append(svc.url());
            }
            String reqText = req != null && req.isRequest()
                    ? new String(req.raw(), java.nio.charset.StandardCharsets.ISO_8859_1) : "";
            String respText = resp != null && !resp.isRequest()
                    ? new String(resp.raw(), java.nio.charset.StandardCharsets.ISO_8859_1) : "";
            composer.setAttachment(new AgentComposer.Attachment(origin.toString(), reqText, respText));
            if (ctx != null && ctx.frame() instanceof barfsuite.ui.SuiteFrame sf) sf.selectTool("agente");
            composer.requestInputFocus();
        };
        if (SwingUtilities.isEventDispatchThread()) r.run();
        else SwingUtilities.invokeLater(r);
    }

    // ── layout ────────────────────────────────────────────────────────────────

    private JComponent buildMain() {
        JComponent strip = buildStrip();

        JSplitPane vertical = new JSplitPane(JSplitPane.VERTICAL_SPLIT, chat, composer);
        vertical.setContinuousLayout(true);
        vertical.setOneTouchExpandable(false);
        vertical.setBorder(null);
        vertical.setBackground(AgentTheme.BG);
        vertical.setResizeWeight(1.0); // chat stretches, composer keeps its height
        vertical.setDividerSize(6);
        // The split divider (or a tiny window) can squeeze the composer flat:
        // pin its minimum height to its natural one - the chip row, input line
        // and controls are each sized from the UI font metrics, so this tracks
        // the theme instead of a pixel guess.
        composer.setMinimumSize(new Dimension(0, composer.getPreferredSize().height));

        JPanel right = new JPanel(new BorderLayout(0, 0));
        right.setBackground(AgentTheme.BG);
        right.add(strip, BorderLayout.NORTH);
        right.add(vertical, BorderLayout.CENTER);

        JSplitPane horizontal = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, missions, right);
        horizontal.setContinuousLayout(true);
        horizontal.setOneTouchExpandable(false);
        horizontal.setBorder(null);
        horizontal.setBackground(AgentTheme.BG);
        horizontal.setResizeWeight(0.0); // right side absorbs resizes
        horizontal.setDividerSize(6);
        horizontal.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> {
            Object v = e.getNewValue();
            if (v instanceof Integer i && sideDividerSet) {
                AgentMissionsPanel.saveWidth(Math.max(SIDE_MIN, Math.min(SIDE_MAX, i)));
            }
        });
        horizontal.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                if (!sideDividerSet) {
                    sideDividerSet = true;
                    horizontal.setDividerLocation(
                            Math.max(SIDE_MIN, Math.min(SIDE_MAX, AgentMissionsPanel.loadWidth())));
                }
            }
        });
        return horizontal;
    }

    /** Top strip: mission title + mode chip + provider, status on the right. */
    private JComponent buildStrip() {
        JPanel strip = new JPanel(new BorderLayout(12, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                int w = getWidth(), h = getHeight();
                g2.setColor(AgentTheme.PANEL);
                g2.fillRect(0, 0, w, h);
                // The same hairline tones derived from the theme tokens, so a
                // light theme follows along.
                Color accentEdge = barfsuite.ui.Theme.alpha(AgentTheme.ACCENT, 0x38);
                Color violetEdge = barfsuite.ui.Theme.alpha(AgentTheme.USER_BUBBLE, 0x26);
                g2.setPaint(new GradientPaint(0, h - 1, accentEdge, w, h - 1, violetEdge));
                g2.fillRect(0, h - 1, w, 1);
                g2.dispose();
            }

            @Override public Dimension getPreferredSize() {
                // Grows with the interface font; identical height at the 13px reference.
                return new Dimension(super.getPreferredSize().width, barfsuite.ui.Ui.tall(42));
            }
        };
        strip.setOpaque(false);
        strip.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 16));

        Box left = Box.createHorizontalBox();
        // The suite's wordmark leads the strip: the skull logo and the name,
        // then a hairline, before the mission's own title takes over.
        JLabel mark = new JLabel(AppIcon.icon(18));
        mark.setVerticalAlignment(SwingConstants.CENTER);
        left.add(mark);
        left.add(Box.createHorizontalStrut(7));
        String accent = String.format("#%06x", AgentTheme.ACCENT.getRGB() & 0xFFFFFF);
        JLabel wordmark = new JLabel("<html>BARF&nbsp;<span style=\"color:" + accent + "\">SUITE</span></html>");
        wordmark.setFont(AgentTheme.HEADING.deriveFont(
                (float) Math.max(11, barfsuite.ui.Theme.FONT_SIZE - 2)));
        wordmark.setForeground(AgentTheme.TEXT);
        wordmark.setVerticalAlignment(SwingConstants.CENTER);
        left.add(wordmark);
        left.add(Box.createHorizontalStrut(12));
        JComponent separator = new JComponent() {
            {
                setPreferredSize(new Dimension(1, 22));
                setMaximumSize(new Dimension(1, 22));
            }
            @Override protected void paintComponent(Graphics g) {
                g.setColor(AgentTheme.BORDER);
                g.fillRect(getWidth() - 1, 4, 1, getHeight() - 8);
            }
        };
        left.add(separator);
        left.add(Box.createHorizontalStrut(12));
        stripTitle = AgentTheme.bold("");
        stripTitle.setFont(AgentTheme.UI_BOLD.deriveFont(
                (float) Math.max(12, barfsuite.ui.Theme.FONT_SIZE + 1)));
        left.add(stripTitle);
        left.add(Box.createHorizontalStrut(10));
        stripModeSlot = Box.createHorizontalBox();
        left.add(stripModeSlot);
        left.add(Box.createHorizontalStrut(10));
        stripProvider = AgentTheme.monoSmall("");
        stripProvider.setForeground(AgentTheme.MUTED);
        left.add(stripProvider);
        // Strip items hug their content - BoxLayout would otherwise stretch them.
        stripTitle.setMaximumSize(stripTitle.getPreferredSize());
        stripModeSlot.setMaximumSize(stripModeSlot.getPreferredSize());
        strip.add(left, BorderLayout.CENTER);

        Box right = Box.createHorizontalBox();
        stripStatusDot = new JLabel(AgentTheme.dot(AgentTheme.FAINT));
        stripStatus = AgentTheme.muted("");
        stripStatus.setForeground(AgentTheme.FAINT);
        right.add(stripStatusDot);
        right.add(Box.createHorizontalStrut(6));
        right.add(stripStatus);
        right.add(Box.createHorizontalStrut(10));
        // "Clear chat": wipes THIS mission's transcript (engine memory +
        // persisted facts) while keeping the mission - the operator asks, the
        // strip confirms once before the wipe.
        clearBtn = AgentTheme.button("", AgentIcons.broom(16, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
        clearBtn.setToolTipText(Lang.t("Clear chat", "Limpar chat"));
        clearBtn.setEnabled(false);
        clearBtn.addActionListener(e -> confirmClearChat());
        // This box is a BoxLayout: without a max the button stretches to the
        // strip height and clips its rounded fill - hug the icon instead.
        clearBtn.setMaximumSize(clearBtn.getPreferredSize());
        right.add(clearBtn);
        strip.add(right, BorderLayout.EAST);

        return strip;
    }

    /** Defaults read from prefs before anything is opened. */
    private void applyDefaults() {
        composer.setMode(defaultMode());
        List<barfsuite.ai.AiTypes.Provider> enabled = support.enabledProviders() == null
                ? List.of() : support.enabledProviders();
        // The remembered pick only counts while the provider is still enabled:
        // a provider disabled or removed since the last choice falls back to
        // the default, so a new mission never launches on a dead provider.
        String remembered = PREFS.get(KEY_PROVIDER, support.defaultProviderId());
        boolean alive = false;
        for (barfsuite.ai.AiTypes.Provider p : enabled) {
            if (p.id().equals(remembered)) { alive = true; break; }
        }
        composer.setProviders(enabled, alive ? remembered : support.defaultProviderId());
    }

    private SessionMode defaultMode() {
        barfsuite.core.Settings s = settings();
        String raw = s != null ? s.get(KEY_DEFAULT_MODE, SessionMode.SEGURO.name())
                : PREFS.get(KEY_DEFAULT_MODE, SessionMode.SEGURO.name());
        try {
            return SessionMode.valueOf(raw);
        } catch (RuntimeException e) {
            return SessionMode.SEGURO;
        }
    }

    private int defaultMaxIterations() {
        barfsuite.core.Settings s = settings();
        int n = s != null ? s.getInt(KEY_MAX_ITER, 32) : PREFS.getInt(KEY_MAX_ITER, 32);
        return Math.max(30, Math.min(1000, n));
    }

    /** The suite settings; the preferences node directly only when the window
     *  was built without a context (tests) - the same node either way. Every
     *  reader and writer of agent.maxIterations goes through one store, so a
     *  save from one panel is never shadowed by another's cached value. */
    private barfsuite.core.Settings settings() {
        return ctx != null ? ctx.settings() : null;
    }

    // ── session open / close ──────────────────────────────────────────────────

    private void open(String id) {
        try {
            AgentSessionService.ManagerAccess m = sessions.open(id);
            manager = m;
            watch(m);
            chat.showSession(m);
            missions.setActive(id);
            PREFS.put(KEY_ACTIVE, id == null ? "" : id);
            reconcile(m);
        } catch (RuntimeException ex) {
            composer.showHint(Lang.t("Could not open the mission: ", "Não foi possível abrir a missão: ") + message(ex));
        }
    }

    private void closeSession() {
        manager = null;
        chat.showEmpty();
        missions.setActive(null);
        PREFS.put(KEY_ACTIVE, "");
        composer.setTurnActive(false);
        updateStrip(null);
    }

    /** Two-step dark confirm: the popup asks once before the wipe. */
    private void confirmClearChat() {
        if (manager == null) return;
        JPopupMenu pm = new JPopupMenu();
        JMenuItem ask = new JMenuItem(Lang.t("Clear this mission's chat?", "Limpar o chat desta missão?"));
        ask.setEnabled(false);
        pm.add(ask);
        pm.addSeparator();
        JMenuItem ok = new JMenuItem(Lang.t("Yes, clear", "Sim, limpar"));
        ok.addActionListener(e -> {
            pm.setVisible(false);
            doClearChat();
        });
        JMenuItem no = new JMenuItem(Lang.t("Cancel", "Cancelar"));
        no.addActionListener(e -> pm.setVisible(false));
        pm.add(ok);
        pm.add(no);
        pm.show(clearBtn, 0, clearBtn.getHeight() + 4);
    }

    /**
     * "Clear chat" on the open mission: the host wipes the persisted facts
     * and the engine's conversation memory; the panel replays to an empty
     * transcript with a faint marker. The mission itself (id, title, config,
     * sidebar row) survives - the next message starts a fresh conversation.
     */
    private void doClearChat() {
        AgentSessionService.ManagerAccess m = manager;
        if (m == null) return;
        if (m.isBusy()) {
            composer.showHint(Lang.t("A turn is running - stop it before clearing the chat.",
                    "Um turno está em execução - pare-o antes de limpar o chat."));
            return;
        }
        try {
            sessions.clearChat(m.id(), () -> java.awt.EventQueue.invokeLater(() -> {
                chat.showCleared(m);
                updateStrip(m);
            }));
        } catch (RuntimeException ex) {
            composer.showHint(Lang.t("Could not clear the chat: ", "Não foi possível limpar o chat: ") + message(ex));
            return;
        }
        missions.refresh();
        composer.showHint(Lang.t("Chat cleared - the next message starts a fresh conversation in this mission.",
                "Chat limpo - a próxima mensagem começa uma conversa nova nesta missão."));
    }

    /** Sync strip + composer with a just-opened session's live state. */
    private void reconcile(AgentSessionService.ManagerAccess m) {
        try {
            AgentSessionConfig cfg = m.config();
            if (cfg != null) composer.setMode(cfg.mode());
            String live = str(m.snapshot().get("liveStatus"));
            boolean busy = "running".equals(live) || "waiting".equals(live);
            composer.setTurnActive(busy);
        } catch (RuntimeException ignored) { }
        updateStrip(m);
    }

    // ── send / steer / stop ───────────────────────────────────────────────────

    private void submit(String text, boolean turnActive) {
        if (turnActive) {
            if (manager == null) {
                composer.showHint(Lang.t("No mission open to inject into.", "Nenhuma missão aberta para injetar."));
                // Queued after the composer's own clear: the failed steer goes
                // back into the input instead of being lost.
                SwingUtilities.invokeLater(composer::restorePending);
                return;
            }
            try {
                manager.steer(text);
            } catch (RuntimeException ex) {
                composer.showHint(Lang.t("Failed to inject: ", "Falha ao injetar: ") + message(ex));
                SwingUtilities.invokeLater(composer::restorePending);
            }
            return;
        }

        AgentSessionService.ManagerAccess m = ensureSession(text);
        if (m == null) {
            SwingUtilities.invokeLater(() -> {
                composer.setSending(false);
                composer.restorePending(); // no session: the mission stays in the input
            });
            return;
        }
        try {
            Map<String, Object> ack = m.send(text);
            boolean queued = ack != null && "queue".equals(ack.get("admitted"));
            Object refused = ack == null ? null : ack.get("fallbackReasonCode");
            composer.setTurnActive(true);
            updateStrip(m);
            SwingUtilities.invokeLater(() -> {
                composer.setSending(false);
                if (queued) composer.showHint(Lang.t("Queued - enters as soon as the current turn ends.",
                        "Enfileirado - entra assim que o turno atual terminar."));
                else if (refused != null) {
                    composer.showHint(Lang.t("The engine refused the send (", "O motor recusou o envio (") + refused + ").");
                    composer.restorePending(); // refused: the mission is edited and resent, not retyped
                }
            });
        } catch (RuntimeException ex) {
            composer.setTurnActive(false);
            SwingUtilities.invokeLater(() -> {
                composer.setSending(false);
                composer.showHint(Lang.t("Failed to send: ", "Falha ao enviar: ") + message(ex));
                composer.restorePending();
            });
        }
    }

    /**
     * The active manager, or a brand-new mission created from the composer
     * state: provider select, mode pill, the full sovereign tool set
     * (browser, replay, intruder, repeater - every session is an agent),
     * browser tools enabled.
     */
    private AgentSessionService.ManagerAccess ensureSession(String prompt) {
        if (manager != null) return manager;
        AiTypes.Provider p = pickProvider();
        if (p == null) {
            composer.showHint(Lang.t("No provider active - set one up from the sidebar's gear.",
                    "Nenhum provedor ativo - configure um na engrenagem da barra lateral."));
            return null;
        }
        List<String> tools = new ArrayList<>(AgentSessionHost.AGENT_TOOLS);
        AgentSessionConfig cfg = new AgentSessionConfig(
                titleOf(prompt), null, p, p.model(), 0.4, defaultMaxIterations(),
                tools, List.of(), null, List.of(), composer.mode(), true);
        String id = sessions.create(cfg);
        open(id);
        missions.refresh();
        return manager;
    }

    private AiTypes.Provider pickProvider() {
        List<AiTypes.Provider> ps = support.enabledProviders();
        if (ps == null || ps.isEmpty()) return null;
        String want = composer.selectedProviderId();
        if (want != null) {
            for (AiTypes.Provider p : ps) if (want.equals(p.id())) return p;
        }
        String def = support.defaultProviderId();
        if (def != null) {
            for (AiTypes.Provider p : ps) if (def.equals(p.id())) return p;
        }
        return ps.get(0);
    }

    private static String titleOf(String prompt) {
        String t = prompt.replace('\n', ' ').trim();
        if (t.isEmpty()) return Lang.t("New mission", "Nova missão");
        return t.length() > 48 ? t.substring(0, 48).trim() + "..." : t;
    }

    /**
     * Strip titles stay clipped (the strip has one line), but the cut prefers
     * a word boundary; {@link #updateStrip} puts the full title on the tooltip.
     */
    private static String clipTitle(String t) {
        if (t == null || t.length() <= 48) return t;
        String cut = t.substring(0, 48);
        int sp = cut.lastIndexOf(' ');
        if (sp > 24) cut = cut.substring(0, sp);
        return cut.trim() + "...";
    }

    // ── strip state ───────────────────────────────────────────────────────────

    private void updateStrip(AgentSessionService.ManagerAccess m) {
        if (m == null) {
            stripTitle.setText(Lang.t("No mission open", "Sem missão aberta"));
            stripTitle.setToolTipText(null);
            stripTitle.setForeground(AgentTheme.MUTED);
            stripTitle.setMaximumSize(stripTitle.getPreferredSize()); // hug the new text
            stripModeSlot.removeAll();
            stripModeSlot.add(AgentTheme.modeChip(composer.mode()));
            stripModeSlot.setMaximumSize(stripModeSlot.getPreferredSize()); // hug the new chip
            stripModeSlot.revalidate();
            stripModeSlot.repaint();
            stripProvider.setText(providerLabel(composer.selectedProviderId()));
            setStatus("none");
            clearBtn.setEnabled(false);
            return;
        }
        try {
            AgentSessionConfig cfg = m.config();
            String title = cfg == null || cfg.title() == null ? Lang.t("Mission", "Missão") : cfg.title();
            String shown = clipTitle(title);
            stripTitle.setText(shown);
            stripTitle.setToolTipText(title.equals(shown) ? null : title); // full text on hover
            stripTitle.setForeground(AgentTheme.TEXT);
            stripTitle.setMaximumSize(stripTitle.getPreferredSize()); // hug the new text
            SessionMode mode = cfg == null ? composer.mode() : cfg.mode();
            stripModeSlot.removeAll();
            stripModeSlot.add(AgentTheme.modeChip(mode));
            stripModeSlot.setMaximumSize(stripModeSlot.getPreferredSize()); // hug the new chip
            stripModeSlot.revalidate();
            stripModeSlot.repaint();
            String prov = cfg != null && cfg.provider() != null ? cfg.provider().label() : null;
            stripProvider.setText(prov == null || prov.isBlank()
                    ? providerLabel(composer.selectedProviderId()) : Lang.t("provider: ", "prov: ") + prov);
        } catch (RuntimeException ex) {
            stripTitle.setText(Lang.t("Mission", "Missão"));
            stripTitle.setToolTipText(null);
            stripTitle.setForeground(AgentTheme.TEXT);
            stripTitle.setMaximumSize(stripTitle.getPreferredSize()); // hug the new text
        }
        setStatus(str(m.snapshot().get("liveStatus")));
        // Clearing while a turn runs/waits is refused by the engine - the
        // button dims instead of promising.
        try {
            String live = str(m.snapshot().get("liveStatus"));
            clearBtn.setEnabled(!"running".equals(live) && !"waiting".equals(live));
        } catch (RuntimeException ex) {
            clearBtn.setEnabled(false);
        }
    }

    private String providerLabel(String providerId) {
        List<AiTypes.Provider> ps = support.enabledProviders();
        if (ps != null && providerId != null) {
            for (AiTypes.Provider p : ps) {
                if (providerId.equals(p.id())) {
                    return Lang.t("provider: ", "prov: ") + (p.label() == null || p.label().isBlank() ? p.id() : p.label());
                }
            }
        }
        return Lang.t("provider: -", "prov: -");
    }

    private void setStatus(String liveStatus) {
        Color c;
        String txt;
        boolean pulse;
        switch (liveStatus == null ? "idle" : liveStatus) {
            case "running" -> { c = AgentTheme.ACCENT; txt = Lang.t("running turn...", "executando turno..."); pulse = true; }
            case "waiting" -> { c = AgentTheme.WARN; txt = Lang.t("waiting for your approval...", "aguardando sua aprovação..."); pulse = false; }
            case "completed" -> { c = AgentTheme.OK; txt = Lang.t("completed", "concluída"); pulse = false; }
            case "error" -> { c = AgentTheme.ERROR; txt = Lang.t("failed", "falhou"); pulse = false; }
            case "none" -> { c = AgentTheme.FAINT; txt = Lang.t("no mission", "sem missão"); pulse = false; }
            default -> { c = AgentTheme.FAINT; txt = Lang.t("idle", "parada"); pulse = false; }
        }
        stripStatusDot.setIcon(AgentTheme.liveDot(c, pulse));
        stripStatusDot.setToolTipText(txt);
        stripStatus.setText(txt);
        stripStatus.setForeground("none".equals(liveStatus) ? AgentTheme.FAINT : c);
    }

    // ── per-manager event watch (strip, composer busy state, missions dots) ───

    private void watch(AgentSessionService.ManagerAccess m) {
        if (m == null || !watched.add(m)) return;
        Runnable un = m.subscribe(ev -> {
            String kind = ev.kind();
            boolean relevant = AgentEventModel.TURN_STARTED.equals(kind)
                    || AgentEventModel.TURN_TERMINAL.equals(kind)
                    || AgentEventModel.PERMISSION_LIFECYCLE.equals(kind);
            if (!relevant) return;
            SwingUtilities.invokeLater(() -> {
                if (!watched.contains(m)) return;
                // The sidebar must track the turn both ways: it freezes on the
                // last known state ("completed" while a turn runs) if it only
                // refreshes at the end.
                boolean rowRefresh = AgentEventModel.TURN_STARTED.equals(kind)
                        || AgentEventModel.TURN_TERMINAL.equals(kind)
                        || AgentEventModel.PERMISSION_LIFECYCLE.equals(kind);
                if (manager != m) {
                    // The operator moved on; only the sidebar dot still cares.
                    if (rowRefresh) missions.refresh();
                    return;
                }
                String live = str(m.snapshot().get("liveStatus"));
                composer.setTurnActive("running".equals(live) || "waiting".equals(live));
                updateStrip(m);
                if (rowRefresh) missions.refresh();
            });
        });
        watches.put(m, un);
    }

    // ── bridges ───────────────────────────────────────────────────────────────

    private final class MissionsBridge implements AgentMissionsPanel.Delegate {
        @Override public void onOpenSession(String id) {
            if (id == null) closeSession();
            else open(id);
        }

        @Override public void onOpenSettings() { showSettings(); }
    }

    private final class ChatHooks implements AgentChatPanel.Hooks {
        @Override public void onSuggest(String text) {
            composer.setText(text);
            composer.requestInputFocus();
        }

        @Override public void onOpenFlow(String flowId) {
            // No traffic-focus API is reachable from the tool contract; kept as
            // an explicit no-op so finding cards degrade silently.
        }
    }

    private final class ComposerBridge implements AgentComposer.Delegate {
        @Override public void onSubmit(String text, boolean turnActive) { submit(text, turnActive); }

        @Override public void onStop() {
            if (manager != null) {
                try {
                    manager.stop();
                } catch (RuntimeException ex) {
                    composer.showHint(Lang.t("Failed to stop: ", "Falha ao interromper: ") + message(ex));
                }
            }
        }

        @Override public void onModeChange(SessionMode mode) {
            composer.setMode(mode);
            if (manager != null) {
                try {
                    manager.setMode(mode);
                    missions.refresh();
                } catch (RuntimeException ex) {
                    composer.showHint(Lang.t("Failed to change mode: ", "Falha ao trocar o modo: ") + message(ex));
                }
            } else {
                updateStrip(null); // no session: still refresh the strip's mode chip
            }
        }

        @Override public void onProviderChange(String providerId) {
            PREFS.put(KEY_PROVIDER, providerId == null ? "" : providerId);
            if (manager == null) updateStrip(null);
        }
    }

    // ── settings dialog ───────────────────────────────────────────────────────

    private void showSettings() {
        Window owner = ctx != null && ctx.frame() != null ? ctx.frame() : null;
        // Ownerless, like the startup dialog - the one modal, decorated window
        // proven to open on every boot: over the suite's undecorated frame a
        // window manager can leave a modal transient unpainted.
        JDialog d = new JDialog((Window) null, Lang.t("Agent settings", "Configurações do agente"), Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        AgentSettingsPanel panel = new AgentSettingsPanel(new SettingsBridge());
        PaintLatchRoot root = new PaintLatchRoot(panel);
        d.setContentPane(root);
        d.getRootPane().setBorder(BorderFactory.createLineBorder(AgentTheme.BORDER));
        bindSettingsEscape(d.getRootPane(), () -> d.dispose());
        fitAndCenter(d, owner);
        // A modal show() blocks this thread in its secondary loop, so the
        // first-paint watchdog must start BEFORE setVisible: anything queued
        // after it only runs when the dialog closes. It repaints until the
        // content has painted (plus a beat of flush cover), and if nothing
        // ever paints it re-hosts the same content in an undecorated frame.
        // The token field is what an operator comes here to fill: it takes the
        // keyboard the moment the dialog is up, so Ctrl+V and typing work
        // without a click.
        Runnable refresh = () -> {
            composer.setProviders(support.enabledProviders() == null ? List.of() : support.enabledProviders(),
                    PREFS.get(KEY_PROVIDER, support.defaultProviderId()));
            missions.refresh();
        };
        // The providers may have changed while the dialog was open, in either
        // host: refresh when the window is disposed, which both paths reach.
        d.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { refresh.run(); }
        });
        javax.swing.Timer watch = watchFirstPaint(root, panel::focusTokenField,
                () -> { d.dispose(); rehostSettings(owner, root, refresh, panel::focusTokenField); });
        watch.start();
        d.setVisible(true);
        watch.stop();
    }

    /** The settings content under a root that remembers whether it ever painted. */
    private static final class PaintLatchRoot extends JPanel {
        private final java.util.concurrent.atomic.AtomicBoolean painted = new java.util.concurrent.atomic.AtomicBoolean();
        PaintLatchRoot(JComponent content) {
            super(new BorderLayout(0, 0));
            setBackground(AgentTheme.BG);
            add(content, BorderLayout.CENTER);
        }
        boolean paintedOnce() { return painted.get(); }
        @Override protected void paintChildren(Graphics g) {
            painted.set(true);
            super.paintChildren(g);
        }
    }

    /**
     * A few seconds of first-paint cover for a freshly shown window. On a
     * healthy show the latch closes on the first tick and the run ends about a
     * second later, at the cost of a few no-op repaints; if nothing has
     * painted after a second the window's peer never started - the give-up
     * callback moves the same content to another host. {@code onShown} runs on
     * the first tick, once the window is on screen.
     */
    private static javax.swing.Timer watchFirstPaint(PaintLatchRoot root, Runnable onShown, Runnable giveUp) {
        final int[] tick = {0};
        final boolean[] forcedLogged = {false};
        javax.swing.Timer t = new javax.swing.Timer(200, e -> {
            tick[0]++;
            if (tick[0] == 1 && onShown != null) onShown.run();
            boolean painted = root.paintedOnce();
            if (!painted && giveUp != null && tick[0] == 5) {
                Debug.log("agent settings: window never painted; re-hosting the content in a frame");
                ((javax.swing.Timer) e.getSource()).stop();
                giveUp.run();
                return;
            }
            if ((painted && tick[0] >= 4) || tick[0] >= 50) {
                Debug.log("agent settings: first paint watch ended at tick " + tick[0] + (painted ? " (painted)" : " (unpainted)"));
                ((javax.swing.Timer) e.getSource()).stop();
                return;
            }
            if (painted && tick[0] == 1) Debug.log("agent settings: first paint ok");
            if (!painted && !forcedLogged[0]) {
                Debug.log("agent settings: first paint not landing; forcing repaints");
                forcedLogged[0] = true;
            }
            root.paintImmediately(0, 0, Math.max(1, root.getWidth()), Math.max(1, root.getHeight()));
            Toolkit.getDefaultToolkit().sync();
        });
        t.setRepeats(true);
        return t;
    }

    /**
     * The same settings content in an undecorated secondary window: the host
     * whose painting this machine exercises constantly (the main frame's).
     * Disposing the frame alone cannot end the suite - the main frame does not
     * exit on close.
     */
    private void rehostSettings(Window owner, PaintLatchRoot root, Runnable refresh, Runnable onShown) {
        Container parent = root.getParent();
        if (parent != null) parent.remove(root);
        JFrame f = new JFrame(Lang.t("Agent settings", "Configurações do agente"));
        f.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        // The content pane first, then the title bar: install() adds the bar to
        // the default content pane, which setContentPane would replace.
        f.setContentPane(root);
        TitleBar.install(f);
        bindSettingsEscape(f.getRootPane(), () -> f.dispose());
        // The providers may also change while this frame is open.
        f.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { refresh.run(); }
        });
        fitAndCenter(f, owner);
        watchFirstPaint(root, onShown, null).start();
        f.setVisible(true);
    }

    /** ESC closes the window: map the key once on its root pane's action. */
    private static void bindSettingsEscape(JRootPane rp, Runnable close) {
        rp.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.settings.close");
        rp.getActionMap().put("agent.settings.close", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { close.run(); }
        });
    }

    /**
     * The only geometry pass a settings window gets, before it is shown: fit
     * the real content (a fixed size compresses it), cap it at 90% of the
     * reference screen, and centre on the reference window last - nothing may
     * resize it afterwards.
     */
    private static void fitAndCenter(Window w, Window ref) {
        w.pack();
        Dimension pref = w.getSize();
        GraphicsConfiguration gc = ref != null ? ref.getGraphicsConfiguration() : w.getGraphicsConfiguration();
        Rectangle screen = gc.getBounds();
        w.setSize(Math.min(pref.width, (int) (screen.width * 0.9)),
                Math.min(pref.height, (int) (screen.height * 0.9)));
        w.setLocationRelativeTo(ref);
    }

    private final class SettingsBridge implements AgentSettingsPanel.Delegate {
        @Override public List<AiTypes.Provider> loadProviders() {
            return providerStore.all();
        }

        @Override public void saveProviders(List<AiTypes.Provider> all, String defaultId) {
            providerStore.save(all, defaultId);
        }

        @Override public String defaultProviderId() {
            return providerStore.defaultProviderId();
        }

        @Override public SessionMode defaultMode() { return AgentToolWindow.this.defaultMode(); }

        @Override public void saveDefaultMode(SessionMode m) {
            SessionMode mode = m == null ? SessionMode.SEGURO : m;
            barfsuite.core.Settings s = settings();
            if (s == null) PREFS.put(KEY_DEFAULT_MODE, mode.name());
            else s.set(KEY_DEFAULT_MODE, mode.name());
            if (manager == null) composer.setMode(mode);
        }

        @Override public int maxIterations() { return defaultMaxIterations(); }

        @Override public void saveMaxIterations(int max) {
            int clamped = Math.max(30, Math.min(1000, max));
            barfsuite.core.Settings s = settings();
            if (s == null) PREFS.putInt(KEY_MAX_ITER, clamped);
            else s.setInt(KEY_MAX_ITER, clamped);
        }

        @Override public List<Map<String, Object>> memories() {
            try {
                List<Map<String, Object>> out = support.memoryListAll();
                return out == null ? List.of() : out;
            } catch (RuntimeException e) {
                return List.of();
            }
        }

        @Override public boolean deleteMemory(String id) {
            try {
                return support.memoryDelete(id);
            } catch (RuntimeException e) {
                return false;
            }
        }

        @Override public void ingestRag(java.nio.file.Path file) {
            java.util.function.Consumer<java.nio.file.Path> fn = ragIngest;
            if (fn == null) AgentSettingsPanel.message(ctx == null ? null : ctx.frame(),
                    "RAG", Lang.t("No ingest destination was registered by the engine - the file was not indexed.",
                            "Nenhum destino de ingestão foi registrado pelo motor - o arquivo não foi indexado."), true);
            else fn.accept(file);
        }

        @Override public void clearBrowserData() {
            Runnable fn = browserClear;
            if (fn == null) AgentSettingsPanel.message(ctx == null ? null : ctx.frame(),
                    Lang.t("Browser", "Navegador"), Lang.t("No cleanup routine was registered by the engine.",
                            "Nenhuma rotina de limpeza foi registrada pelo motor."), true);
            else fn.run();
        }
    }

    private static String message(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isBlank() ? t.getClass().getSimpleName() : m;
    }

    private static String str(Object v) { return v instanceof String s ? s : null; }
}
