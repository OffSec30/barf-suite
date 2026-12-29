package barfsuite.proxy;

import barfsuite.agent.AgentInterceptBridge;
import barfsuite.core.*;
import barfsuite.ui.*;
import barfsuite.ui.settings.SettingsPage;

import javax.swing.*;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.nio.file.Path;
import java.util.List;

/** The proxy tool: intercept, HTTP history, and options. */
public class ProxyTool implements ToolModule {

    private ProxyServer server;
    private SuiteContext ctx;

    private InterceptPanel interceptPanel;
    private HistoryPanel historyPanel;

    public ProxyTool() {}

    public ProxyServer server() { return server; }

    @Override public String name() { return "proxy"; }
    @Override public boolean alwaysTabbed() { return true; }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        try {
            Path home = Path.of(System.getProperty("user.home"), ".barfsuite");
            this.server = new ProxyServer(ctx, home.resolve("ca"));
        } catch (Exception e) {
            ctx.alert("proxy", "failed to initialise proxy: " + e.getMessage());
            return;
        }
        server.unpackGzip = ctx.settings().getBool("http.unpackGzip", true);
        // Out-of-scope logging is a project setting, so the banner, the settings
        // pane and a restored project all drive the one flag on the server.
        // The flag is a preference as well, so it can arrive from an earlier
        // session; with no scope defined it has nothing to apply to, and would
        // otherwise read as "record nothing", so it is cleared.
        if (ctx.scope().isEmpty() && !ProjectOptions.logOutOfScope(ctx.settings())) {
            ctx.settings().setBool(ProjectOptions.LOG_OUT_OF_SCOPE, true);
        }
        server.logOutOfScope = ProjectOptions.logOutOfScope(ctx.settings());
        ctx.settings().addListener(key -> {
            if (ProjectOptions.LOG_OUT_OF_SCOPE.equals(key)) server.logOutOfScope = ProjectOptions.logOutOfScope(ctx.settings());
        });
        lastIncludeCount = ctx.scope().include().size();
        ctx.addScopeListener(this::scopeEdited);
        server.startAll();
        alertIfCaUnprotected();
        // Publish routing info for the browser crawler.
        try {
            for (ProxyListener l : server.listeners()) if (l.running) { ctx.setProxyPort(l.port); break; }
            ctx.setCaSpki(server.ca().spkiFingerprint());
            ctx.setBrowserBinary(barfsuite.proxy.EmbeddedBrowser.findBinary());
        } catch (Exception e) { Debug.log("could not publish proxy routing info: " + e); }
    }

    @Override public void shutdown() { server.stopAll(); }

    /**
     * Once per CA, not once per minted leaf: when the file system could not
     * close the CA's keystore to everyone but its owner (no POSIX, no ACLs,
     * or a refusal), say so in the event log, where the owner is looking.
     * Re-applying the restriction is harmless, so the check re-asserts it.
     */
    private void alertIfCaUnprotected() {
        if (caProtectionAlerted) return;
        caProtectionAlerted = true;
        try {
            Path store = Path.of(System.getProperty("user.home"), ".barfsuite", "ca", "ca.p12");
            if (!java.nio.file.Files.isRegularFile(store)) return;
            if (!CertificateAuthority.ownerOnly(store))
                ctx.alert("proxy", "the proxy CA's keystore could not be restricted to its owner: "
                        + "its private key may be readable by other local users on this machine");
        } catch (Exception e) {
            Debug.log("could not check the CA keystore's permissions: " + e);
        }
    }

    private volatile int lastIncludeCount;
    /** The keystore-permission warning is said once, not once per tool tab built. */
    private boolean caProtectionAlerted;

    /**
     * When an item is added to the scope while out-of-scope traffic is still
     * being recorded, offer to stop recording it, as the reference does. The
     * answer can be remembered ("always take the same action in future"), and
     * is then applied without asking; the choice lives under Settings >
     * Project. A scope arriving from an opened project never asks.
     */
    private void scopeEdited() {
        int now = ctx.scope().include().size();
        boolean grew = now > lastIncludeCount;
        lastIncludeCount = now;
        // The last include rule gone: there is no scope to restrict logging to.
        if (now == 0 && !ProjectOptions.logOutOfScope(ctx.settings())) {
            ctx.settings().setBool(ProjectOptions.LOG_OUT_OF_SCOPE, true);
        }
        if (!grew || ctx.restoring() || server == null || !server.logOutOfScope) return;
        String choice = ProjectOptions.outOfScopeChoice(ctx.settings());
        if ("keep".equals(choice)) return;
        if ("stop".equals(choice)) { ctx.settings().setBool(ProjectOptions.LOG_OUT_OF_SCOPE, false); return; }
        SwingUtilities.invokeLater(this::askOutOfScope);
    }

    private void askOutOfScope() {
        if (!server.logOutOfScope) return;
        JTextArea text = Ui.note(Lang.t(
                "You have added an item to the target scope. Do you want the Proxy to stop sending "
                + "out-of-scope items to the history and the other tools?\n\n"
                + "Answering \"yes\" avoids accumulating project data for out-of-scope items.",
                "Você adicionou um item ao escopo alvo. Deseja que o Proxy pare de enviar "
                + "itens fora do escopo ao histórico e às outras ferramentas?\n\n"
                + "Responder \"sim\" evita acumular dados de projeto de itens fora do escopo."));
        Ui.sizeNote(text, 440);
        JCheckBox always = Ui.check("Always take the same action in future",
                "Sempre tomar a mesma ação no futuro", false);
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.add(text, BorderLayout.CENTER);
        body.add(always, BorderLayout.SOUTH);
        String yes = Lang.t("Yes", "Sim"), no = Lang.t("No", "Não");
        int r = JOptionPane.showOptionDialog(ctx.frame(), body, Lang.t("Proxy history logging", "Registro do histórico do proxy"),
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new Object[]{yes, no}, yes);
        if (r == JOptionPane.CLOSED_OPTION) return;
        boolean stop = r == JOptionPane.YES_OPTION;
        if (always.isSelected()) ctx.settings().set(ProjectOptions.OUT_OF_SCOPE_CHOICE, stop ? "stop" : "keep");
        if (stop) {
            ctx.settings().setBool(ProjectOptions.LOG_OUT_OF_SCOPE, false);
            ctx.alert("proxy", "no longer recording out-of-scope traffic");
        }
    }

    /** The history filter travels with the project. */
    @Override public java.io.Serializable saveState() {
        return historyPanel == null ? null : historyPanel.filter.copy();
    }

    @Override public void restoreState(java.io.Serializable state) {
        if (historyPanel == null || !(state instanceof HistoryFilter f)) return;
        f.scope = ctx.scope();
        historyPanel.filter.copyFrom(f);
        SwingUtilities.invokeLater(historyPanel::applyFilter);
    }

    @Override public Tab[] tabs() {
        if (server == null) {
            try {
                Path home = Path.of(System.getProperty("user.home"), ".barfsuite");
                server = new ProxyServer(ctx, home.resolve("ca"));
            } catch (Exception e) {
                // init() already reported this once and left the proxy for a
                // retry; if it still fails, degrade to an explanatory tab
                // rather than killing the whole suite at startup.
                ctx.alert("proxy", "failed to initialise proxy: " + e.getMessage());
                final String why = Lang.t("The proxy could not start: ", "O proxy não pôde iniciar: ") + e.getMessage()
                        + Lang.t(". Resolve the problem and restart Barf Suite.",
                                 ". Resolva o problema e reinicie o Barf Suite.");
                // Its settings page says so too, in place of an empty page.
                SettingsDialog.register("Proxy", () -> {
                    JPanel p = new JPanel(new BorderLayout());
                    p.setOpaque(false);
                    p.add(Ui.note(why), BorderLayout.NORTH);
                    return p;
                });
                return new Tab[] { new Tab("proxy", Ui.note(why)) };
            }
        }
        alertIfCaUnprotected();
        interceptPanel = new InterceptPanel(ctx, server);
        historyPanel = new HistoryPanel(ctx, server);
        // The proxy and browser settings live in the suite Settings dialog, so
        // each setting has one home; the tab here opens the dialog at Proxy.
        OptionsPanel options = new OptionsPanel(ctx, server);
        SettingsDialog.register("Proxy", () -> options);
        SettingsDialog.register("Browser", () -> new BrowserSettingsPanel(ctx));
        return new Tab[]{
            new Tab(Lang.t("Intercept", "Interceptação"), interceptPanel),
            new Tab(Lang.t("HTTP history", "Histórico HTTP"), historyPanel),
            new Tab(Lang.t("WebSockets history", "Histórico de WebSockets"), new barfsuite.websocket.WebSocketsPanel(ctx)),
            new Tab(Lang.t("Match and replace", "Corresponder e substituir"), new MatchReplacePanel(server)),
            new Tab(Lang.t("Proxy settings", "Configurações do Proxy"), SettingsDialog.launcher(ctx, "Proxy",
                    Lang.t("Proxy settings", "Configurações do Proxy"),
                    Lang.t("Listeners, interception, response modification and the upstream proxy "
                            + "are configured under Settings > Proxy. The testing browser is configured under "
                            + "Settings > Browser.",
                            "Listeners, interceptação, modificação de respostas e o proxy upstream "
                            + "são configurados em Settings > Proxy. O navegador de teste é configurado em "
                            + "Settings > Browser.")))
        };
    }

    /** Hug a settings page to the top of its tab instead of stretching it to fill. */
    private static JComponent topAligned(JComponent page) {
        JPanel holder = new JPanel(new BorderLayout());
        holder.add(page, BorderLayout.NORTH);
        return Ui.scroll(holder);
    }

    // ---------------- intercept tab ----------------

    /**
     * The Intercept tab, laid out like the reference: a toolbar with the
     * intercept toggle, Forward, Drop and Action on the left and Open browser on
     * the right; below it either a centred idle card (intercept state, what it
     * does, the listener status and an Open browser button) or, while a message
     * is held, the message editor.
     */
    /**
     * Shown over the Intercept tab while no proxy listener is running, which is
     * usually because another program already has the port: a pale band that
     * says so, with a button that starts the listeners again.
     */
    static final class NoListenersBanner extends JPanel {
    public static final long serialVersionUID = -2265434619621395190L;
        private final JLabel text = Ui.label(Lang.t("No proxy listeners are currently running",
                "Não há listeners de proxy em execução"));
        private final JButton enable = Ui.button("Enable", "Ativar",
                "Start the proxy listeners", "Inicia os listeners do proxy");
        private static final Color BAND = Theme.dark ? new Color(0x2F, 0x3A, 0x45) : Theme.ACCENT_FAINT;

        NoListenersBanner(SuiteContext ctx, ProxyServer server) {
            super(null);
            setBackground(Theme.BG);
            enable.setBorder(BorderFactory.createEmptyBorder());
            enable.addActionListener(e -> {
                for (ProxyListener l : new java.util.ArrayList<>(server.listeners())) server.start(l);
                // Still nothing listening: the port is taken, so show where it is chosen.
                if (!server.anyRunning()) barfsuite.ui.SettingsDialog.open(SwingUtilities.getWindowAncestor(this), ctx, "Tools > Proxy");
            });
            add(text);
            add(enable);
            Runnable show = () -> { setVisible(!server.anyRunning()); revalidate(); };
            server.onListenersChanged(show);
            show.run();
        }

        private int pairWidth() {
            return text.getPreferredSize().width + 10 + enable.getPreferredSize().width;
        }

        @Override public Dimension getPreferredSize() { return new Dimension(10, Ui.tall(31)); }

        @Override public void doLayout() {
            // Centre the pair text+button on the band from their real sizes:
            // the fixed offsets buried the PT-BR text under the button at
            // larger fonts.
            Dimension t = text.getPreferredSize();
            Dimension b = enable.getPreferredSize();
            int pair = t.width + 10 + b.width;
            int c = getWidth() / 2;
            int mid = getHeight() / 2;
            text.setBounds(c - pair / 2, mid - t.height / 2, t.width, t.height);
            enable.setBounds(c - pair / 2 + t.width + 10, mid - b.height / 2, b.width, b.height);
        }

        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setColor(BAND);
            int bandH = Ui.tall(26);
            int bandY = (getHeight() - bandH) / 2;
            g2.fillRect(10, bandY, getWidth() - 21, bandH);
            // Our own information mark: a ring with a lower-case i, 19px.
            int x = getWidth() / 2 - pairWidth() / 2 - 30, y = bandY + (bandH - 19) / 2;
            g2.setColor(Theme.TEXT);
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new java.awt.geom.Ellipse2D.Double(x + 0.75, y + 0.75, 17.5, 17.5));
            g2.draw(new java.awt.geom.Line2D.Double(x + 9.5, y + 8.7, x + 9.5, y + 13.4));
            g2.fill(new java.awt.geom.Ellipse2D.Double(x + 8.5, y + 4.8, 2, 2));
            g2.dispose();
        }
    }

    static class InterceptPanel extends JPanel implements InterceptQueue.Presenter {
    public static final long serialVersionUID = -2366235512219669943L;
        /** The idle card's illustration: our own signal head with its lower lamp lit, 109 by 77. */
        private static Icon trafficLights() {
            int w = 109, h = 77;
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            // Soft grey strokes around the head.
            g.setColor(Theme.BORDER_SOFT);
            g.setStroke(new BasicStroke(3.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(2, 6, 24, 22); g.drawLine(84, 6, 107, 22); g.drawLine(2, 62, 24, 50); g.drawLine(84, 62, 107, 50);
            // Pole: the quiet surface tone, a shade darker than the strokes, as before.
            g.setColor(Theme.SURFACE_3);
            g.fillRoundRect(52, 56, 5, 20, 4, 4);
            // Body: a control-blue slab with a lighter face, tilted a little.
            g.rotate(Math.toRadians(-8), 54, 34);
            g.setColor(Theme.CONTROL);
            g.fillRoundRect(37, 2, 34, 60, 12, 12);
            g.setColor(Theme.ACCENT_LIGHT);
            g.fillRoundRect(42, 6, 25, 52, 9, 9);
            // The upper lamp is the switched-off one, the lower lamp is lit:
            // the off-track tone and the success green carry that reading in
            // both palettes.
            g.setColor(Theme.TOGGLE_OFF); g.fillOval(47, 12, 15, 15);
            g.setColor(Theme.OK); g.fillOval(47, 36, 15, 15);
            g.dispose();
            return new ImageIcon(img);
        }

        /** The mark on the intercept button: a small switch, its knob left when off and right when on. */
        private static Icon switchIcon(boolean on) {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(16, 12, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(Theme.TEXT);
            g.setStroke(new BasicStroke(1.3f));
            g.draw(new java.awt.geom.RoundRectangle2D.Double(1, 1.5, 14, 9, 9, 9));
            g.draw(new java.awt.geom.Ellipse2D.Double(on ? 8.6 : 3.4, 3.9, 4.2, 4.2));
            g.dispose();
            return new ImageIcon(img);
        }

        private static Icon globeIcon() {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Theme.ICON);
            g.setStroke(new BasicStroke(1.3f));
            g.drawOval(1, 1, 13, 13); g.drawOval(5, 1, 5, 13); g.drawLine(1, 8, 14, 8);
            g.dispose();
            return new ImageIcon(img);
        }

        /** A button and its dropdown chevron drawn as one control. */
        /**
         * The Forward / Drop pair: one rounded shape carrying a label and a
         * chevron, sized and coloured from the reference frames.
         *
         * <p>The reference draws two styles: Forward as a flat grey slab, and
         * Drop as white with a hairline and a divider before its chevron. The
         * style is fixed per button rather than following enablement. The
         * whole shape is
         * painted here rather than assembled from bordered panels, so there is
         * no second box around the chevron.
         */
        private static JComponent splitButton(JButton main, JButton menu, int width, boolean filled) {
            JPanel p = new JPanel(new BorderLayout(0, 0)) {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int w = getWidth(), h = getHeight(), arc = Theme.RADIUS;
                    g2.setColor(filled ? Theme.BORDER : Theme.CARD);
                    g2.fillRoundRect(0, 0, w - 1, h - 1, arc, arc);
                    if (!filled) {
                        g2.setColor(Theme.BORDER);
                        g2.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
                        int x = w - menu.getPreferredSize().width;
                        g2.drawLine(x, 3, x, h - 4);
                    }
                    g2.dispose();
                }
            };
            p.setOpaque(false);
            for (JButton b : new JButton[]{main, menu}) {
                b.setContentAreaFilled(false);
                b.setBorderPainted(false);
                b.setOpaque(false);
                b.setFocusPainted(false);
            }
            p.add(main, BorderLayout.CENTER);
            p.add(menu, BorderLayout.EAST);
            int bh = Math.max(BUTTON_HEIGHT,
                    Math.max(main.getPreferredSize().height, menu.getPreferredSize().height));
            p.setPreferredSize(new Dimension(width, bh));
            p.setMaximumSize(p.getPreferredSize());
            return p;
        }

        /** Toolbar button height, measured from the reference frames. */
        private static final int BUTTON_HEIGHT = Ui.tall(22);
        /** The three left-hand buttons: 158 wide at the smallest font, 181 at the usual 13px. */
        private static final int BUTTON_WIDTH = 158 + Math.round(11.5f * Ui.fontGrowth());
        private final ProxyServer server;
        private final MessageEditor editor;
        private final JToggleButton toggle;
        private final JButton forward, drop, action;
        private final JLabel status = Ui.label(" ");
        private final CardLayout cards = new CardLayout();
        private final JPanel body = new JPanel(cards);
        private InterceptQueue.Pending current;

        InterceptPanel(SuiteContext ctx, ProxyServer server) {
            super(new BorderLayout());
            this.server = server;
            this.editor = new MessageEditor(ctx, MessageEditor.REQUEST | MessageEditor.RESPONSE, true);

            Runnable launchBrowser = () -> BrowserSetup.open(this, ctx, server);

            // Toolbar.
            toggle = new JToggleButton(Lang.t("Intercept off", "Interceptação desativada"), false);
            toggle.setFont(Ui.BOLD);
            toggle.setIcon(switchIcon(false));
            toggle.setSelectedIcon(switchIcon(true));
            final boolean usual = Ui.fontGrowth() > 0;
            toggle.setIconTextGap(usual ? 10 : 8);
            // At the usual 13px the switch and its words stand 5px left of centre.
            if (usual) toggle.setBorder(Ui.pad(3, 16, 3, 26));
            toggle.setToolTipText(Lang.t("Toggle message interception", "Alterna a interceptação de mensagens"));
            toggle.setPreferredSize(new Dimension(BUTTON_WIDTH, BUTTON_HEIGHT));
            forward = Ui.button("Forward", "Encaminhar",
                    "Forward the displayed message", "Encaminha a mensagem exibida");
            forward.setFont(Ui.BOLD);
            forward.setIcon(barfsuite.ui.Glyphs.arrow(14, Theme.ICON, 0));
            forward.setIconTextGap(usual ? 12 : 8);
            drop = Ui.button("Drop", "Descartar",
                    "Drop the displayed message", "Descarta a mensagem exibida");
            drop.setFont(Ui.BOLD);
            action = Ui.button("Action", "Ação",
                    "Perform additional actions", "Executa ações adicionais");
            forward.setEnabled(false); drop.setEnabled(false); action.setEnabled(false);
            status.setForeground(Theme.MUTED);
            JButton forwardMenu = barfsuite.ui.Glyphs.button(usual ? barfsuite.ui.Glyphs.fold(Theme.MUTED, false, 1.1f) : barfsuite.ui.Glyphs.chevron(14, Theme.MUTED, 1, 1.2f),
                    Lang.t("Forward options", "Opções de encaminhamento"), null);
            forwardMenu.addActionListener(ev -> {
                JPopupMenu m = new JPopupMenu();
                JMenuItem all = new JMenuItem(Lang.t("Forward all", "Encaminhar tudo"));
                all.setFont(Ui.PLAIN);
                all.addActionListener(x -> server.interceptQueue().releaseAll());
                m.add(all);
                m.show(forwardMenu, 0, forwardMenu.getHeight());
            });
            JButton dropMenu = barfsuite.ui.Glyphs.button(usual ? barfsuite.ui.Glyphs.fold(Theme.MUTED, false, 1.1f) : barfsuite.ui.Glyphs.chevron(14, Theme.MUTED, 1, 1.2f),
                    Lang.t("Drop options", "Opções de descarte"), null);
            dropMenu.addActionListener(ev -> {
                JPopupMenu m = new JPopupMenu();
                JMenuItem all = new JMenuItem(Lang.t("Drop all", "Descartar tudo"));
                all.setFont(Ui.PLAIN);
                all.addActionListener(x -> { if (current != null) resolve(InterceptQueue.Action.DROP); });
                m.add(all);
                m.show(dropMenu, 0, dropMenu.getHeight());
            });

            forwardMenu.setPreferredSize(new Dimension(usual ? 30 : 28, BUTTON_HEIGHT));
            dropMenu.setPreferredSize(new Dimension(usual ? 30 : 28, BUTTON_HEIGHT));
            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            left.setOpaque(false);
            left.add(toggle);
            left.add(Box.createHorizontalStrut(10));
            left.add(splitButton(forward, forwardMenu, BUTTON_WIDTH + (usual ? 1 : 0), true));
            left.add(Box.createHorizontalStrut(usual ? 9 : 10));
            left.add(splitButton(drop, dropMenu, BUTTON_WIDTH, false));
            left.add(Box.createHorizontalStrut(10));
            left.add(status);
            JButton openBrowser = Ui.button("Open browser", "Abrir navegador",
                    "Launch a browser routed through the proxy, with the CA already trusted",
                    "Inicia um navegador roteado pelo proxy, com a CA já confiável");
            openBrowser.setFont(Ui.BOLD);
            openBrowser.setIcon(globeIcon());
            openBrowser.setIconTextGap(8);
            openBrowser.setBorder(Ui.pad(3, 11, 3, 21));   // the globe sits nearer the edge than a plain label would
            openBrowser.setPreferredSize(new Dimension(Ui.column(152, openBrowser.getFont(), Lang.t("Open browser", "Abrir navegador")), BUTTON_HEIGHT));
            openBrowser.addActionListener(ev -> launchBrowser.run());
            JButton help = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.help(20, Theme.TEXT), Lang.t("About interception", "Sobre a interceptação"), () -> JOptionPane.showMessageDialog(this,
                    Lang.t("When interception is on, each request and response from the browser is held here until it is forwarded or dropped.\n"
                  + "The rules under Settings > Tools > Proxy determine which messages are held.",
                           "Com a interceptação ativa, cada requisição e resposta do navegador é retida aqui até ser encaminhada ou descartada.\n"
                  + "As regras em Settings > Tools > Proxy determinam quais mensagens são retidas."),
                    Lang.t("Intercept", "Interceptação"), JOptionPane.INFORMATION_MESSAGE));
            help.setPreferredSize(new Dimension(20, BUTTON_HEIGHT));
            JButton more = barfsuite.ui.Glyphs.menuButton(Lang.t("More", "Mais"), () -> {
                JPopupMenu m = current == null ? new JPopupMenu() : editor.buildMenu();
                if (m.getComponentCount() > 0) m.addSeparator();
                JMenuItem settings = new JMenuItem(Lang.t("Proxy settings", "Configurações do Proxy"));
                settings.setFont(Ui.PLAIN);
                settings.addActionListener(ev -> SettingsDialog.open(SwingUtilities.getWindowAncestor(this), ctx, "Proxy"));
                m.add(settings);
                return m;
            });
            more.setPreferredSize(new Dimension(18, BUTTON_HEIGHT));
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            right.setOpaque(false);
            right.add(openBrowser);
            right.add(Box.createHorizontalStrut(19));
            right.add(help);
            right.add(Box.createHorizontalStrut(10));
            right.add(more);
            JPanel bar = new JPanel(new BorderLayout());
            bar.setOpaque(false);
            bar.setBorder(Ui.pad(20, 20, 14, 20));
            bar.add(left, BorderLayout.WEST);
            bar.add(right, BorderLayout.EAST);

            // Idle cards, one for each state of the switch.
            for (boolean on : new boolean[] { false, true }) {
                JButton idleBrowser = Ui.primaryButton("Open browser", "Abrir navegador",
                        "Launch a browser routed through the proxy, with the CA already trusted",
                        "Inicia um navegador roteado pelo proxy, com a CA já confiável");
                idleBrowser.addActionListener(ev -> launchBrowser.run());
                body.add(barfsuite.ui.EmptyState.of(trafficLights(), 34,
                        on ? Lang.t("Intercept is on", "Interceptação ativa") : Lang.t("Intercept is off", "Interceptação desativada"),
                        on ? Lang.t("Waiting for a message. Requests and responses passing through the proxy "
                             + "are held here for you to review, edit, forward or drop.",
                             "Aguardando uma mensagem. Solicitações e respostas que passam pelo proxy "
                             + "são retidas aqui para você revisar, editar, encaminhar ou descartar.")
                           : Lang.t("If you turn Intercept on, messages between Barf Suite's browser and your target servers are held "
                             + "here. This enables you to analyze and modify these messages, before you forward them.",
                             "Se você ativar a interceptação, as mensagens entre o navegador do Barf Suite e os seus servidores alvo são retidas "
                             + "aqui. Isso permite analisar e modificar essas mensagens antes de encaminhá-las."),
                        520, Theme.BG, barfsuite.ui.EmptyState.learnMore(), idleBrowser), on ? "idleOn" : "idleOff");
            }

            body.setOpaque(false);
            body.add(editor, "message");

            add(Ui.vbox(new NoListenersBanner(ctx, server), new OutOfScopeBanner(ctx), bar), BorderLayout.NORTH);
            add(body, BorderLayout.CENTER);

            // "Default Proxy interception state": on from the start when the setting says so.
            if (interceptAtStartup(ctx.settings())) SwingUtilities.invokeLater(() -> { if (!toggle.isSelected()) toggle.doClick(); });
            forward.addActionListener(e -> resolve(InterceptQueue.Action.FORWARD));
            drop.addActionListener(e -> resolve(InterceptQueue.Action.DROP));
            toggle.addActionListener(e -> {
                boolean on = toggle.isSelected();
                toggle.setText(on ? Lang.t("Intercept on", "Interceptação ativa") : Lang.t("Intercept off", "Interceptação desativada"));
                server.interceptingEnabled = on;
                ctx.settings().setBool(INTERCEPT_LAST, on);
                if (!on) server.interceptQueue().releaseAll();
                if (!on || current == null) showIdle();
            });
            // The agent's arm_intercept drives the same proxy flags without a
            // click, so the switch here mirrors it visually; its action must
            // not fire or the toggle's own side effects would run a second
            // time (release all, the settings write). setSelected does not
            // fire action listeners, so this stays a one-way mirror.
            AgentInterceptBridge.setArmListener(on -> {
                toggle.setText(on ? Lang.t("Intercept on", "Interceptação ativa") : Lang.t("Intercept off", "Interceptação desativada"));
                if (toggle.isSelected() != on) toggle.setSelected(on);
                if (!on || current == null) showIdle();
            });
            action.addActionListener(e -> {
                JPopupMenu m = editor.buildMenu();
                if (current != null && current.isRequest) {
                    m.addSeparator();
                    JMenu dont = new JMenu(Lang.t("Don't intercept requests", "Não interceptar solicitações"));
                    dont.setFont(Ui.PLAIN);
                    for (InterceptExclusion.Kind k : InterceptExclusion.Kind.values()) {
                        if (!InterceptExclusion.applies(k, current.message)) continue;
                        JMenuItem mi = new JMenuItem(
                                InterceptExclusion.label(k, current.service, current.message));
                        mi.setFont(Ui.PLAIN);
                        mi.addActionListener(x -> {
                            if (InterceptExclusion.add(server.requestRules, k, current.service, current.message)) {
                                ctx.alert("proxy", "added an interception rule: "
                                        + InterceptExclusion.label(k, current.service, current.message));
                            }
                            resolve(InterceptQueue.Action.FORWARD);
                        });
                        dont.add(mi);
                    }
                    m.add(dont);
                }
                m.show(action, 0, action.getHeight());
            });

            server.interceptQueue().setPresenter(this);
            server.setObserver(new ProxyServer.Observer() {
                public void exchangeLogged(LogEntry entry) {}
                public void statusChanged(String text) {}
            });
            // Keep the port on screen: refresh the idle card whenever a listener
            // starts or stops, unless an intercepted message is being shown.
            server.onListenersChanged(() -> { if (current == null) showIdle(); });
            showIdle();
        }

        private void showIdle() {
            SwingUtilities.invokeLater(() -> {
                current = null;
                boolean on = toggle.isSelected();
                status.setText(" ");
                editor.setMessage(null, new HttpMessage(new byte[0]));
                forward.setEnabled(false); drop.setEnabled(false); action.setEnabled(false);
                cards.show(body, on ? "idleOn" : "idleOff");
            });
        }

        @Override public void present(InterceptQueue.Pending p) {
            SwingUtilities.invokeLater(() -> {
                current = p;
                status.setText((p.isRequest ? Lang.t("Request to ", "Solicitação para ") : Lang.t("Response from ", "Resposta de ")) + p.service.url());
                editor.setMessage(p.service, p.message, p.relatedRequest);
                forward.setEnabled(true); drop.setEnabled(true); action.setEnabled(true);
                cards.show(body, "message");
            });
        }

        @Override public void cleared(InterceptQueue.Pending p) {
            showIdle();
        }

        private void resolve(InterceptQueue.Action a) {
            InterceptQueue.Pending p = current;
            if (p == null) return;
            byte[] edited = a == InterceptQueue.Action.FORWARD ? editor.bytes() : null;
            // Release this message. completed() pumps the next queued item (if any)
            // and drives the button state via cleared()/present(); do not force idle
            // here or it would wipe the next request that was just presented.
            p.resolve(a, edited);
            server.interceptQueue().completed(p);
        }
    }

    // ---------------- history tab ----------------

    static class HistoryPanel extends JPanel {
    public static final long serialVersionUID = 5634639338447911704L;
        private final SuiteContext ctx;
        private final HistoryModel model;
        private final JTable table;
        private final MessageEditor reqView, respView;
    private barfsuite.ui.MessagePair pair;
        final HistoryFilter filter = HistoryFilter.proxyDefaults();
        private final JButton filterButton = Ui.filterButton();

        HistoryPanel(SuiteContext ctx, ProxyServer server) {
            super(new BorderLayout());
            this.ctx = ctx;
            this.model = new HistoryModel("proxy");
            this.filter.scope = ctx.scope();
            // A highlighted row keeps its colour under whatever the cell shows, unless it is the chosen row.
            this.table = new JTable(model) {
                @Override public Component prepareRenderer(javax.swing.table.TableCellRenderer renderer, int row, int column) {
                    Component c = super.prepareRenderer(renderer, row, column);
                    LogEntry e = model.at(convertRowIndexToModel(row));
                    Color hl = barfsuite.ui.RowHighlights.of(e == null ? "" : e.highlight());
                    if (hl != null && !isRowSelected(row)) { c.setBackground(hl); c.setForeground(barfsuite.ui.RowHighlights.INK); }
                    return c;
                }
            };
            this.reqView = new MessageEditor(ctx, MessageEditor.REQUEST, false);
            this.respView = new MessageEditor(ctx, MessageEditor.RESPONSE, false);

            Ui.styleTable(table);
            // Shown in the reference's order: cookies before the time, the listener port before the timer.
            table.moveColumn(15, 14);
            table.moveColumn(17, 16);
            // #, host, method, URL, params, edited, status, length, MIME, ext, title, notes, TLS, IP, cookies, time, port, timer
            Ui.exactWidths(table, 40, 172, 54, 206, 54, 54, 82, 56, 68, 68, 137, 103, 40, 109, 109, 82, 82, 82);
            if (Ui.fontGrowth() > 0) {
                // As measured at the usual 13px on a 1920px screen; other widths keep these proportions.
                int[] at13 = { 49, 204, 66, 246, 66, 68, 98, 66, 82, 82, 164, 122, 49, 131, 131, 98, 98, 100 };
                for (int i = 0; i < at13.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(at13[i]);
            }
            Ui.centerCells(table);
            TableRowSorter<HistoryModel> sorter = new barfsuite.ui.NumberSorter<>(model);
            table.setRowSorter(sorter);
            // Newest first, so the latest request is on the top row without scrolling; a click on
            // the # header reverses it.
            sorter.setSortKeys(java.util.List.of(new RowSorter.SortKey(0, SortOrder.DESCENDING)));

            JPanel top = new JPanel(new BorderLayout());
            top.add(new OutOfScopeBanner(ctx), BorderLayout.NORTH);
            // The filter row is wider than the window at larger fonts; a
            // horizontal scroll keeps every control reachable instead of
            // squeezing the search field to a sliver.
            JScrollPane filterScroll = new JScrollPane(buildFilterBar(),
                    ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            filterScroll.setBorder(null);
            top.add(filterScroll, BorderLayout.CENTER);
            add(top, BorderLayout.NORTH);

            barfsuite.ui.MessagePair detail = new barfsuite.ui.MessagePair(reqView, respView);
        this.pair = detail;
            JScrollPane tableScroll = Ui.scrollPlain(table);
            tableScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER));
            // Until there is something to show the page says so, as the
            // reference does: either no request has passed through the proxy
            // yet, or the current filter hides every one of them.
            JButton open = Ui.primaryButton("Open browser", "Abrir navegador",
                    "Launch a browser routed through the proxy", "Inicia um navegador roteado pelo proxy");
            open.addActionListener(e -> {
                for (Frame f : Frame.getFrames()) if (f instanceof barfsuite.ui.SuiteFrame sf) { sf.launchBrowserPublic(); break; }
            });
            CardLayout historyCards = new CardLayout();
            JPanel tableArea = new JPanel(historyCards);
            tableArea.add(EmptyState.of(EmptyState.art(0.77), 33, Lang.t("No requests to show", "Nenhuma requisição para mostrar"),
                    Lang.t("Requests that pass through the proxy are collected here, newest first. "
                    + "If traffic has already been sent, the current filter may be hiding it.",
                           "Solicitações que passam pelo proxy são coletadas aqui, mais recentes primeiro. "
                    + "Se o tráfego já foi enviado, o filtro atual pode estar o ocultando."),
                    325, Theme.BG, EmptyState.learnMore(), open), "empty");
            tableArea.add(tableScroll, "content");
            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableArea, detail);
            split.setDividerSize(1);
            Ui.balance(split, Ui.fontGrowth() > 0 ? 0.3146 : 0.3125);
            add(split, BorderLayout.CENTER);

            barfsuite.ui.RowSelection.watch(table, model::at, this::showSelected);
            new HistoryContextMenu(ctx, table, model).install();

            server.setObserver(new ProxyServer.Observer() {
                public void exchangeLogged(LogEntry entry) {
                    SwingUtilities.invokeLater(() -> model.add(entry));
                }
                public void statusChanged(String text) {}
            });
            // A restored project replaces the history wholesale: reload the
            // table once from the store rather than leaving it empty.
            ctx.store().addListener(new MessageStore.Listener() {
                @Override public void entryAdded(LogEntry e) {}
                @Override public void entryUpdated(LogEntry e) {}
                @Override public void reloaded(java.util.List<LogEntry> all) {
                    SwingUtilities.invokeLater(() -> model.reload(all));
                }
            });

            ctx.addScopeListener(() -> { filter.scope = ctx.scope(); applyFilter(); });
            applyFilter();

            Runnable syncHistory = () -> historyCards.show(tableArea, model.getRowCount() == 0 ? "empty" : "content");
            model.addTableModelListener(e -> syncHistory.run());
            syncHistory.run();
        }

        private JPanel buildFilterBar() {
            // A clickable filter bar that opens the full filter popup, with the
            // fast URL search beside it, both at one uniform height.
            filterButton.setText(Lang.t("Filter settings: ", "Configurações de filtro: ") + filter.summary());
            filterButton.addActionListener(e -> openFilter());
            JTextField urlSearch = Ui.searchField(22);
            urlSearch.setToolTipText(Lang.t("Quick search of the URL only", "Pesquisa rápida apenas na URL"));
            urlSearch.getDocument().addDocumentListener(new SimpleDoc(() -> {
                filter.urlSearch = urlSearch.getText(); applyFilter();
            }));
            JCheckBox filterOn = Ui.switchBox("Filter on", "Filtro ativo", true);
            filterOn.setToolTipText(Lang.t("Apply the filter settings to the history", "Aplica as configurações de filtro ao histórico"));
            final HistoryFilter saved = filter;
            filterOn.addActionListener(e -> {
                if (filterOn.isSelected()) { model.setFilter(saved::test); }
                else model.setFilter(null);
                filterButton.setText(Lang.t("Filter settings: ", "Configurações de filtro: ")
                        + (filterOn.isSelected() ? filter.summary() : Lang.t("Showing all items", "Mostrando todos os itens")));
            });
            JButton help = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.help(), Lang.t("About the history", "Sobre o histórico"), () -> JOptionPane.showMessageDialog(this,
                    Lang.t("All requests that have passed through the proxy, newest first.\nClick the filter bar to configure which items are shown.",
                           "Todas as solicitações que passaram pelo proxy, mais recentes primeiro.\nClique na barra de filtros para configurar quais itens são mostrados."),
                    Lang.t("HTTP history", "Histórico HTTP"), JOptionPane.INFORMATION_MESSAGE));
            JButton kebab = barfsuite.ui.Glyphs.menuButton(Lang.t("Table layout and custom columns", "Layout da tabela e colunas personalizadas"), () -> barfsuite.ui.TableLayoutMenu.build(table));
            if (Ui.fontGrowth() > 0) {
                // At the usual 13px the bar is as tall as its search field and no taller.
                int h = urlSearch.getPreferredSize().height;
                for (JComponent c : new JComponent[]{ filterOn, help, kebab }) {
                    c.setPreferredSize(new Dimension(c.getPreferredSize().width, Math.min(h, c.getPreferredSize().height)));
                }
            }
            return Ui.filterBar(filterButton, urlSearch, filterOn, help, kebab);
        }

        private void openFilter() {
            Window owner = SwingUtilities.getWindowAncestor(this);
            new FilterDialog(owner, Lang.t("HTTP history filter", "Filtro do histórico HTTP"), filter, false, this::applyFilter).setVisible(true);
        }

        void applyFilter() {
            model.setFilter(filter::test);
            filterButton.setText(Lang.t("Filter settings: ", "Configurações de filtro: ") + filter.summary());
        }

        private void showSelected() {
            int row = table.getSelectedRow();
            pair.show(row < 0 ? null : model.at(table.convertRowIndexToModel(row)));
        }
    }

    // ---------------- options tab ----------------

    static class OptionsPanel extends JPanel {
    public static final long serialVersionUID = -4870355749561782202L;

        /** A tick box kept in the settings under {@code key} and applied to the proxy now and on every change. */
        private static JCheckBox option(barfsuite.core.Settings s, String key, boolean def, String text, java.util.function.Consumer<Boolean> apply) {
            JCheckBox box = SettingsPage.check(s, "proxy.opt." + key, def, text);
            apply.accept(box.isSelected());
            box.addItemListener(e -> apply.accept(box.isSelected()));
            return box;
        }

        /** The reference leaves 5px more under a block that ends in tick boxes below a table. */
        private static JComponent tail() {
            JPanel p = new JPanel(null);
            p.setOpaque(false);
            p.setPreferredSize(new Dimension(1, 0));
            return p;
        }

        OptionsPanel(SuiteContext ctx, ProxyServer server) {
            super(new BorderLayout());
            barfsuite.core.Settings s = ctx.settings();
            SettingsPage page = new SettingsPage();
            page.setMinWidth(969);

            page.block(Lang.t("Proxy listeners", "Listeners do proxy"), SettingsPage.Kind.PROJECT,
                    Lang.t("Barf Suite uses listeners to receive incoming HTTP requests from your browser. You will need to configure your browser "
                    + "to use one of the listeners as its proxy server.",
                           "O Barf Suite usa listeners para receber solicitações HTTP do seu navegador. Você precisará configurar o navegador "
                    + "para usar um dos listeners como servidor proxy."),
                    null, new ListenersPanel(ctx, server));

            // The two chains, each with its own switch, as the reference
            // separates them. The chain itself is evaluated by ProxyRule.
            JCheckBox interceptReq = option(s, "interceptRequests", true, Lang.t("Intercept requests based on the following rules:", "Interceptar solicitações com base nas seguintes regras:"), v -> server.interceptRequests = v);
            page.block(Lang.t("Request interception rules", "Regras de interceptação de solicitações"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to control which requests are stalled for viewing and editing in the Intercept tab.",
                           "Use estas configurações para controlar quais solicitações são retidas para visualização e edição na aba Interceptação."),
                    null,
                    new InterceptRulesPanel(server, false, interceptReq),
                    Sections.gap(5),
                    option(s, "fixNewlines", false, Lang.t("Automatically fix missing or superfluous new lines at end of request", "Corrige automaticamente quebras de linha ausentes ou supérfluas no fim da requisição"), v -> server.fixRequestNewlines = v),
                    option(s, "clRequests", true, Lang.t("Automatically update Content-Length header when the request is edited", "Atualiza automaticamente o header Content-Length quando a requisição é editada"), v -> server.updateContentLengthRequests = v),
                    tail());

            JCheckBox interceptResp = option(s, "interceptResponses", false, Lang.t("Intercept responses based on the following rules:", "Interceptar respostas com base nas seguintes regras:"), v -> server.interceptResponses = v);
            page.block(Lang.t("Response interception rules", "Regras de interceptação de respostas"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to control which responses are stalled for viewing and editing in the Intercept tab.",
                           "Use estas configurações para controlar quais respostas são retidas para visualização e edição na aba Interceptação."),
                    null,
                    new InterceptRulesPanel(server, true, interceptResp),
                    Sections.gap(5),
                    option(s, "clResponses", true, Lang.t("Automatically update Content-Length header when the response is edited", "Atualiza automaticamente o header Content-Length quando a resposta é editada"), v -> server.updateContentLengthResponses = v),
                    tail());

            WebSocketConnection.inScope = host -> {
                for (boolean secure : new boolean[]{ true, false })
                    if (ctx.scope().isInScope(new barfsuite.core.HttpService(host, secure ? 443 : 80, secure), "/")) return true;
                return false;
            };
            page.block(Lang.t("WebSocket interception rules", "Regras de interceptação de WebSocket"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to control which WebSocket messages are stalled for viewing and editing in the Intercept tab.",
                           "Use estas configurações para controlar quais mensagens WebSocket são retidas para visualização e edição na aba Interceptação."),
                    null,
                    option(s, "wsClientToServer", true, Lang.t("Intercept client-to-server messages", "Interceptar mensagens do cliente para o servidor"), v -> WebSocketConnection.interceptClientToServer = v),
                    option(s, "wsServerToClient", true, Lang.t("Intercept server-to-client messages", "Interceptar mensagens do servidor para o cliente"), v -> WebSocketConnection.interceptServerToClient = v),
                    option(s, "wsInScopeOnly", false, Lang.t("Only intercept in-scope messages", "Interceptar apenas mensagens no escopo"), v -> WebSocketConnection.interceptInScopeOnly = v));

            JCheckBox highlight = option(s, "highlightUnhidden", false, Lang.t("Prominently highlight unhidden fields", "Destaca de forma evidente os campos não ocultos"), v -> server.highlightUnhidden = v);
            JCheckBox unhide = option(s, "unhide", false, Lang.t("Unhide hidden form fields", "Exibe campos de formulário ocultos"), v -> { server.unhideHiddenFields = v; highlight.setEnabled(v); });
            highlight.setEnabled(unhide.isSelected());
            JCheckBox stripSec = option(s, "stripSecurityHeaders", false, Lang.t("Strip response security headers (CSP, X-Frame-Options) for a proof of concept",
                    "Remove headers de segurança da resposta (CSP, X-Frame-Options) para uma prova de conceito"),
                    v -> server.stripSecurityHeaders = v);
            stripSec.addActionListener(e -> ctx.alert("proxy", stripSec.isSelected()
                    ? "stripping response security headers for the browser; the scanner still audits the server's original response"
                    : "no longer stripping response security headers"));
            page.block(Lang.t("Response modification rules", "Regras de modificação de respostas"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to control how Barf Suite automatically modifies responses.",
                           "Use estas configurações para controlar como o Barf Suite modifica respostas automaticamente."),
                    null,
                    unhide,
                    OptionsPage.indent(highlight, 19),
                    option(s, "enableDisabled", false, Lang.t("Enable disabled form fields", "Habilita campos de formulário desabilitados"), v -> server.enableDisabledFields = v),
                    option(s, "removeLimits", false, Lang.t("Remove input field length limits", "Remove limites de comprimento dos campos de entrada"), v -> server.removeLengthLimits = v),
                    option(s, "removeJsValidation", false, Lang.t("Remove JavaScript form validation", "Remove a validação JavaScript de formulários"), v -> server.removeJsValidation = v),
                    option(s, "removeAllJs", false, Lang.t("Remove all JavaScript", "Remove todo o JavaScript"), v -> server.removeAllJavaScript = v),
                    option(s, "removeObjects", false, Lang.t("Remove <object> tags", "Remove tags <object>"), v -> server.removeObjectTags = v),
                    option(s, "httpsToHttp", false, Lang.t("Convert HTTPS links to HTTP", "Converte links HTTPS para HTTP"), v -> server.httpsLinksToHttp = v),
                    option(s, "removeSecure", false, Lang.t("Remove secure flag from cookies", "Remove a flag secure dos cookies"), v -> server.removeSecureFlag = v),
                    stripSec,
                    Sections.text(Lang.t("Stripping security headers allows an injected payload to execute in the browser, so that you can build and demonstrate a working "
                            + "proof of concept. Only the response delivered to the browser is affected; the scanner always audits the server's original response.",
                            "Remover headers de segurança permite que um payload injetado execute no navegador, de modo que você possa construir e demonstrar uma "
                            + "prova de conceito funcional. Apenas a resposta entregue ao navegador é afetada; o scanner sempre audita a resposta original do servidor.")));

            page.block(Lang.t("HTTP match and replace rules", "Regras HTTP de corresponder e substituir"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to automatically replace parts of HTTP requests and responses passing through the Proxy.",
                           "Use estas configurações para substituir automaticamente partes de solicitações e respostas HTTP que passam pelo Proxy."),
                    null, MatchReplacePanel.block(server, false));

            page.block(Lang.t("WebSocket match and replace rules", "Regras WebSocket de corresponder e substituir"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to automatically replace parts of WebSocket messages passing through the Proxy.",
                           "Use estas configurações para substituir automaticamente partes de mensagens WebSocket que passam pelo Proxy."),
                    null, MatchReplacePanel.block(server, true));

            page.block(Lang.t("TLS pass through", "Passagem direta de TLS"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to specify destination web servers for which Barf Suite will directly pass through TLS connections. No details "
                  + "about requests or responses made via these connections will be available in the Proxy intercept view or history.",
                           "Use estas configurações para especificar servidores web de destino para os quais o Barf Suite passará conexões TLS diretamente. Nenhum detalhe "
                  + "sobre solicitações ou respostas feitas por essas conexões estará disponível na interceptação ou no histórico do Proxy."),
                    null, new TlsPassThroughPanel(ctx));

            // What happens to out-of-scope history when something is added to the target scope.
            JRadioButton[] onScope = SettingsPage.radios(s, ProjectOptions.OUT_OF_SCOPE_CHOICE, "ask", new String[]{ "stop", "ask", "keep" },
                    Lang.t("Stop logging out-of-scope items", "Parar de registrar itens fora do escopo"),
                    Lang.t("Ask the user what to do", "Perguntar ao usuário o que fazer"), Lang.t("Do nothing", "Não fazer nada"));
            page.block(Lang.t("Proxy history logging", "Registro do histórico do proxy"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use this setting to choose whether Barf Suite automatically stops sending out-of-scope items to the history and other tools "
                  + "when you add a target to the scope.",
                           "Use esta configuração para escolher se o Barf Suite para automaticamente de enviar itens fora do escopo ao histórico e às outras ferramentas "
                  + "quando você adiciona um alvo ao escopo."),
                    () -> { s.set(ProjectOptions.OUT_OF_SCOPE_CHOICE, "ask"); onScope[1].setSelected(true); },
                    onScope[0], onScope[1], onScope[2]);

            JRadioButton[] startup = SettingsPage.radios(s, INTERCEPT_STARTUP, "never", new String[]{ "always", "never", "restore" },
                    Lang.t("Always enable", "Sempre habilitar"), Lang.t("Always disable", "Sempre desabilitar"),
                    Lang.t("Restore setting from when Barf Suite was last closed", "Restaurar a configuração do último fechamento do Barf Suite"));
            page.block(Lang.t("Default Proxy interception state", "Estado padrão da interceptação do Proxy"), SettingsPage.Kind.USER,
                    Lang.t("Use this setting to choose whether interception is enabled by default when you start Barf Suite.",
                           "Use esta configuração para escolher se a interceptação é habilitada por padrão quando você inicia o Barf Suite."),
                    () -> { s.set(INTERCEPT_STARTUP, "never"); startup[1].setSelected(true); },
                    Sections.caption(Lang.t("Enable interception at startup:", "Habilitar a interceptação na inicialização:")),
                    startup[0], startup[1], startup[2]);

            // "Don't send items ... if out of scope" is the one switch the scope prompt also sets.
            JCheckBox notOutOfScope = Ui.check("Don't send items to Proxy history or live tasks, if out of scope",
                    "Não enviar itens ao histórico do Proxy ou às tarefas ao vivo, se fora do escopo", !ProjectOptions.logOutOfScope(s));
            notOutOfScope.addActionListener(e -> s.setBool(ProjectOptions.LOG_OUT_OF_SCOPE, !notOutOfScope.isSelected()));
            s.addListener(key -> {
                if (ProjectOptions.LOG_OUT_OF_SCOPE.equals(key))
                    SwingUtilities.invokeLater(() -> notOutOfScope.setSelected(!ProjectOptions.logOutOfScope(s)));
            });
            JCheckBox unpack = SettingsPage.check(s, "http.unpackGzip", true, Lang.t("Unpack gzip / deflate in responses", "Descomprime gzip / deflate nas respostas"));
            page.block(Lang.t("Miscellaneous", "Diversos"), SettingsPage.Kind.PROJECT,
                    Lang.t("Use these settings to change details of how Barf Suite Proxy behaves.",
                           "Use estas configurações para alterar detalhes do comportamento do Proxy do Barf Suite."),
                    null,
                    option(s, "http10", false, Lang.t("Use HTTP/1.0 in requests to server", "Usa HTTP/1.0 nas solicitações ao servidor"), v -> server.http10 = v),
                    option(s, "http10Responses", false, Lang.t("Use HTTP/1.0 in responses to client", "Usa HTTP/1.0 nas respostas ao cliente"), v -> server.http10Responses = v),
                    option(s, "closeResponses", false, Lang.t("Set response header \"Connection: close\"", "Define o header de resposta \"Connection: close\""), v -> server.closeResponses = v),
                    option(s, "closeRequests", false, Lang.t("Set \"Connection: close\" on incoming requests", "Define \"Connection: close\" nas solicitações recebidas"), v -> server.closeRequests = v),
                    option(s, "stripProxyHeaders", true, Lang.t("Strip Proxy-* headers in incoming requests", "Remove cabeçalhos Proxy-* das solicitações recebidas"), v -> server.stripProxyHeaders = v),
                    option(s, "removeEncodings", true, Lang.t("Remove unsupported encodings from Accept-Encoding headers in incoming requests", "Remove codificações não suportadas dos cabeçalhos Accept-Encoding nas solicitações recebidas"), v -> server.removeUnsupportedEncodings = v),
                    option(s, "stripWsExtensions", true, Lang.t("Strip Sec-WebSocket-Extensions headers in incoming requests", "Remove cabeçalhos Sec-WebSocket-Extensions das solicitações recebidas"), v -> server.stripWsExtensions = v),
                    option(s, "unpackRequests", false, Lang.t("Unpack gzip / deflate in requests", "Descomprime gzip / deflate nas solicitações"), v -> server.unpackRequests = v),
                    unpack,
                    option(s, "disableWebInterface", false, Lang.t("Disable web interface at http://barfsuite", "Desabilita a interface web em http://barfsuite"), v -> server.disableWebInterface = v),
                    option(s, "suppressErrors", false, Lang.t("Suppress Barf Suite error messages in browser", "Suprime mensagens de erro do Barf Suite no navegador"), v -> server.suppressErrors = v),
                    option(s, "dontLog", false, Lang.t("Don't send items to Proxy history or live tasks", "Não envia itens ao histórico do Proxy ou às tarefas ao vivo"), v -> server.dontLog = v),
                    notOutOfScope);

            add(page, BorderLayout.CENTER);
            // Hosted, not owned by the Settings window: this pane is built once
            // and shown again at every open of Settings > Tools > Proxy, so its
            // page's listeners are its own for the life of the pane - nothing
            // is archived from here on, and no window close runs an undo of it.
            page.seal();
        }
    }

    /** Settings > Tools > Proxy > Default Proxy interception state. */
    static final String INTERCEPT_STARTUP = "proxy.intercept.startup", INTERCEPT_LAST = "proxy.intercept.last";

    /** Whether interception starts switched on, by that setting. */
    static boolean interceptAtStartup(barfsuite.core.Settings s) {
        return switch (s.get(INTERCEPT_STARTUP, "never")) {
            case "always" -> true;
            case "restore" -> s.getBool(INTERCEPT_LAST, false);
            default -> false;
        };
    }

    @Override public JMenu[] menus() { return null; }

    // small helper
    static class SimpleDoc implements javax.swing.event.DocumentListener {
        private final Runnable r;
        SimpleDoc(Runnable r) { this.r = r; }
        public void insertUpdate(javax.swing.event.DocumentEvent e)  { r.run(); }
        public void removeUpdate(javax.swing.event.DocumentEvent e)  { r.run(); }
        public void changedUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
    }
}
