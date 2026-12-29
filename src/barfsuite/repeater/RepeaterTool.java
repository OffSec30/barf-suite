package barfsuite.repeater;

import barfsuite.core.*;
import barfsuite.ui.*;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Manual request editing and reissue, one numbered tab per request. */
public class RepeaterTool implements ToolModule {

    private SuiteContext ctx;
    private final JTabbedPane tabs = new JTabbedPane();
    private final AtomicInteger counter = new AtomicInteger(0);

    public RepeaterTool() {}

    @Override public String name() { return "repeater"; }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        ctx.registerSink("repeater", (svc, req, resp, cap) ->
            SwingUtilities.invokeLater(() -> newTab(svc, req, cap)));
        SettingsDialog.register("Repeater", () -> new RepeaterSettingsPanel(ctx.settings()));
        barfsuite.ui.TabStrip.tabMenu(tabs, this::tabMenu, c -> renameTab(tabs.indexOfComponent(c)));
        // Remember a closed tab's request so it can be reopened.
        tabs.addContainerListener(new java.awt.event.ContainerAdapter() {
            @Override public void componentRemoved(java.awt.event.ContainerEvent e) {
                if (restoring || !(e.getChild() instanceof RepeaterTab t)) return;
                closed.push(new Closed(t.service(), t.reqEditor.bytes()));
                while (closed.size() > 20) closed.removeLast();
            }
        });
    }

    /** A closed tab's target and request, kept so the tab can be reopened. */
    private record Closed(HttpService svc, byte[] request) {}
    private final java.util.ArrayDeque<Closed> closed = new java.util.ArrayDeque<>();
    private boolean restoring;

    private void renameTab(int i) {
        if (i < 0) return;
        String name = (String) JOptionPane.showInputDialog(ctx.frame(), Lang.t("Enter the new tab name", "Digite o novo nome da aba"),
                Lang.t("Rename tab", "Renomear aba"), JOptionPane.PLAIN_MESSAGE, null, null, tabs.getTitleAt(i));
        if (name != null && !name.isBlank()) barfsuite.ui.TabStrip.rename(tabs, i, name.trim());
    }

    private void reopenClosed() {
        Closed c = closed.poll();
        if (c != null) newTab(c.svc(), new HttpMessage(c.request()), null);
    }

    /** Every request tab, in order (the "+" tab is not one). */
    private java.util.List<RepeaterTab> requestTabs() {
        java.util.List<RepeaterTab> out = new java.util.ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (tabs.getComponentAt(i) instanceof RepeaterTab t) out.add(t);
        }
        return out;
    }

    private void closeTabs(java.util.function.Predicate<RepeaterTab> which) {
        for (RepeaterTab t : requestTabs()) {
            if (which.test(t) && barfsuite.ui.TabStrip.count(tabs) > 1) tabs.remove(t);
        }
    }

    /**
     * Send every tab's request one after another, each on its own connection,
     * waiting for a response before the next is sent. This is what a multi-step
     * process (log in, then act) needs.
     */
    private void sendAllInSequence() {
        java.util.List<RepeaterTab> all = requestTabs();
        Thread t = new Thread(() -> {
            for (RepeaterTab tab : all) {
                Thread[] w = new Thread[1];
                try {
                    // send() hands back the worker it just started; the tab's
                    // worker field could name a stale thread from an earlier send.
                    SwingUtilities.invokeAndWait(() -> w[0] = tab.send());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    Debug.log("repeater sequence: " + e);
                    continue;
                }
                if (w[0] == null) continue;   // the tab did not send (no target, bad port)
                try { w[0].join(120_000); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                // A request that outlives the wait does not hold the rest hostage:
                // Cancel on its tab closes the socket and finishes it.
                if (w[0].isAlive()) Debug.log("repeater sequence: a tab is still sending after the wait; moving on");
            }
        }, "repeater-sequence");
        t.setDaemon(true);
        t.start();
    }

    /** Send every tab's request at the same moment, each on its own connection. */
    private void sendAllInParallel() {
        for (RepeaterTab tab : requestTabs()) tab.send();
    }

    /** The right-click menu of one tab's header. */
    private JPopupMenu tabMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        if (!(c instanceof RepeaterTab tab)) return m;
        int index = tabs.indexOfComponent(tab);
        add(m, Lang.t("Rename tab", "Renomear aba"), () -> renameTab(index));
        add(m, Lang.t("Duplicate tab", "Duplicar aba"), () -> newTab(tab.service(), new HttpMessage(tab.reqEditor.bytes()), null));
        m.addSeparator();
        add(m, Lang.t("Send all tabs in sequence (separate connections)", "Enviar todas as abas em sequência (conexões separadas)"), this::sendAllInSequence);
        add(m, Lang.t("Send all tabs in parallel", "Enviar todas as abas em paralelo"), this::sendAllInParallel);
        m.addSeparator();
        JMenuItem close = add(m, Lang.t("Close tab", "Fechar aba"), () -> closeTabs(t -> t == tab));
        JMenuItem others = add(m, Lang.t("Close other tabs", "Fechar outras abas"), () -> closeTabs(t -> t != tab));
        JMenuItem left = add(m, Lang.t("Close tabs to the left", "Fechar abas à esquerda"),
                () -> closeTabs(t -> tabs.indexOfComponent(t) < tabs.indexOfComponent(tab)));
        JMenuItem right = add(m, Lang.t("Close tabs to the right", "Fechar abas à direita"),
                () -> closeTabs(t -> tabs.indexOfComponent(t) > tabs.indexOfComponent(tab)));
        JMenuItem reopen = add(m, Lang.t("Reopen closed tab", "Reabrir aba fechada"), this::reopenClosed);
        boolean many = barfsuite.ui.TabStrip.count(tabs) > 1;
        close.setEnabled(many);
        others.setEnabled(many);
        left.setEnabled(index > 0);
        right.setEnabled(index < requestTabs().size() - 1);
        reopen.setEnabled(!closed.isEmpty());
        return m;
    }

    private static JMenuItem add(JPopupMenu m, String text, Runnable action) {
        JMenuItem mi = new JMenuItem(text);
        mi.setFont(Ui.PLAIN);
        mi.addActionListener(e -> action.run());
        m.add(mi);
        return mi;
    }

    @Override public Tab[] tabs() {
        tabs.setFont(Ui.PLAIN);
        // Before anything has been sent here the page that says how to begin is in front.
        boolean fresh = tabs.getTabCount() == 0 && ctx != null && !ctx.settings().getBool(INTRO_HIDDEN, false);
        if (tabs.getTabCount() == 0) newBlankTab();
        pages.setOpaque(false);
        pages.add(barfsuite.ui.TabStrip.wrap(tabs, () -> newBlankTab()), "tabs");
        pages.add(new barfsuite.ui.ToolIntro("Repeater",
                Lang.t("Modify and resend individual requests to test how the server's response changes based on your input.",
                       "Modifique e reenvie solicitações individuais para testar como a resposta do servidor muda de acordo com a sua entrada."),
                barfsuite.ui.ToolIntro.arrows(), 51, 268, this::closeIntro, () -> {
            ctx.settings().setBool(INTRO_HIDDEN, true);
            closeIntro();
        }), "intro");
        introShown = fresh;
        pageCards.show(pages, fresh ? "intro" : "tabs");
        return new Tab[]{ new Tab("repeater", pages) };
    }

    /** Set once "Don't show this again" is chosen on the Repeater's first page. */
    static final String INTRO_HIDDEN = "repeater.introHidden";
    private final CardLayout pageCards = new CardLayout();
    private final JPanel pages = new JPanel(pageCards);
    private boolean introShown;

    /** Put the tabs in front; anything that arrives in the Repeater does this too. */
    private void closeIntro() {
        if (!introShown) return;
        introShown = false;
        pageCards.show(pages, "tabs");
    }

    @Override public java.io.Serializable saveState() {
        java.util.ArrayList<TabState> out = new java.util.ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (tabs.getComponentAt(i) instanceof RepeaterTab rt) {
                TabState s = new TabState();
                s.title = tabs.getTitleAt(i);
                s.host = rt.hostField.getText();
                try { s.port = Integer.parseInt(rt.portField.getText().trim()); } catch (Exception e) { s.port = 80; }
                s.secure = rt.sslBox.isSelected();
                s.req = rt.reqEditor.message().raw();
                s.resp = rt.respEditor.message().raw();
                out.add(s);
            }
        }
        return out.isEmpty() ? null : out;
    }

    @Override public void restoreState(java.io.Serializable state) {
        if (!(state instanceof java.util.List<?> list) || list.isEmpty()) return;
        restoring = true;
        try { tabs.removeAll(); } finally { restoring = false; }
        for (Object o : list) {
            if (!(o instanceof TabState s)) continue;
            HttpService svc = new HttpService(s.host == null ? "127.0.0.1" : s.host, s.port, s.secure);
            newTab(svc, new HttpMessage(s.req == null ? new byte[0] : s.req), s.title);
            if (tabs.getComponentAt(tabs.getTabCount() - 1) instanceof RepeaterTab rt
                    && s.resp != null && s.resp.length > 0) {
                rt.respEditor.setMessage(svc, new HttpMessage(s.resp), rt.reqEditor.message());
            }
        }
    }

    private static final class TabState implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        String title; String host; int port; boolean secure; byte[] req; byte[] resp;
    }

    @Override public boolean alwaysTabbed() { return false; }

    /** The reference's Repeater menu: the front tab's settings, then its request's actions. Filled each time it opens. */
    @Override public JMenu[] menus() {
        JMenu menu = new JMenu("repeater");
        menu.addMenuListener(new javax.swing.event.MenuListener() {
            @Override public void menuSelected(javax.swing.event.MenuEvent e) { fillMenu(menu); }
            @Override public void menuDeselected(javax.swing.event.MenuEvent e) { }
            @Override public void menuCanceled(javax.swing.event.MenuEvent e) { }
        });
        fillMenu(menu);
        return new JMenu[]{ menu };
    }

    /** Move a popup's rows into a menu, from the row at {@code from}. */
    private static void move(JPopupMenu from, int first, JMenu into) {
        java.awt.Component[] rows = from.getComponents();
        for (int k = first; k < rows.length; k++) {
            if (rows[k] instanceof JMenuItem mi) { mi.setFont(Ui.PLAIN); into.add(mi); }
            else if (rows[k] instanceof JSeparator) into.addSeparator();
        }
    }

    private void fillMenu(JMenu menu) {
        menu.removeAll();
        if (tabs.getSelectedComponent() instanceof RepeaterTab t) {
            // The first two rows of the tab's own menu are its heading; the last is the HTTP version, which the tab shows as a chip.
            JPopupMenu settings = t.tabSettingsMenu();
            java.awt.Component[] rows = settings.getComponents();
            for (int k = 2; k < rows.length - 1; k++) if (rows[k] instanceof JMenuItem mi) menu.add(mi);
            menu.addSeparator();
            JMenu action = new JMenu(Lang.t("Action", "Ação"));
            action.setFont(Ui.PLAIN);
            move(t.reqEditor.buildMenu(), 0, action);
            menu.add(action);
            menu.addSeparator();
        }
        JMenuItem seq = new JMenuItem(Lang.t("Send all tabs in sequence (separate connections)", "Enviar todas as abas em sequência (conexões separadas)"));
        seq.addActionListener(e -> sendAllInSequence());
        JMenuItem par = new JMenuItem(Lang.t("Send all tabs in parallel", "Enviar todas as abas em paralelo"));
        par.addActionListener(e -> sendAllInParallel());
        JMenuItem reopen = new JMenuItem(Lang.t("Reopen closed tab", "Reabrir aba fechada"));
        reopen.addActionListener(e -> reopenClosed());
        for (JMenuItem m : new JMenuItem[]{ seq, par, reopen }) { m.setFont(Ui.PLAIN); menu.add(m); }
    }

    /** Settings > Repeater: how a reissued request is prepared and followed. */
    /** A tab as the "+" makes it: no request yet and no target, to be filled in or pasted into. */
    private void newBlankTab() {
        newTab(new HttpService("", 80, false), new HttpMessage(new byte[0]), null);
    }

    private void newTab(HttpService svc, HttpMessage req, String caption) {
        if (svc == null) svc = new HttpService("127.0.0.1", 80, false);
        if (req == null) req = new HttpMessage(Bytes.bytes("GET / HTTP/1.1\r\nHost: " + svc.host() + "\r\n\r\n"));
        RepeaterTab tab = new RepeaterTab(svc, req);
        String title = caption != null && !caption.isBlank() ? caption : String.valueOf(counter.incrementAndGet());
        closeIntro();
        tabs.addTab(title, tab);
        barfsuite.ui.TabStrip.closable(tabs, tabs.indexOfComponent(tab));
        tabs.setSelectedComponent(tab);
    }

    private class RepeaterTab extends JPanel {
    public static final long serialVersionUID = 4551411689211627398L;
        private final MessageEditor reqEditor;
        private final MessageEditor respEditor;
        private final JTextField hostField;
        private final JTextField portField;
        private final JCheckBox sslBox;
        private final JComboBox<HttpMode> modeCombo = Ui.combo(HttpMode.values());
        private final JLabel status = Ui.label(Lang.t("ready", "pronto"));
        private final JLabel lengthLabel = Ui.label("");
        private final JButton go = Ui.primaryButton("Send", "Enviar", "Send the request", "Envia a requisição");
        private final JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        private final barfsuite.ui.SplitButton prev = new barfsuite.ui.SplitButton(false, Lang.t("Previous request and response in this tab", "Requisição e resposta anteriores nesta aba"));
        private final barfsuite.ui.SplitButton next = new barfsuite.ui.SplitButton(true, Lang.t("Next request and response in this tab", "Próxima requisição e resposta nesta aba"));
        private final JLabel histLabel = Ui.label("");
        private JLabel targetLabel;
        private final JLabel versionChip = new JLabel("HTTP/1");
        /** The hairline before the protocol and the gaps round it; all hidden until the tab has a target. */
        private final JComponent versionBar = new JComponent() {
            @Override public Dimension getPreferredSize() { return new Dimension(1, Ui.tall(23)); }
            @Override protected void paintComponent(Graphics g) { g.setColor(Theme.BORDER); g.fillRect(0, 0, 1, getHeight()); }
        };
        private final Component versionGap = Box.createHorizontalStrut(11), versionGap2 = Box.createHorizontalStrut(10),
                tailGap = Box.createHorizontalStrut(1);
        private boolean overrideSni;
        private volatile Thread worker;
        /** The socket of the request in flight, so Cancel can close it and cut the read short. */
        private final java.util.concurrent.atomic.AtomicReference<java.net.Socket> inFlight =
                new java.util.concurrent.atomic.AtomicReference<>();
        /** Set when Cancel was pressed, so the tab reports the abort rather than a raw error. */
        private volatile boolean canceled;

        /** Show the protocol the tab is set to send with; a response over HTTP/2 corrects it. */
        private void refreshVersion() {
            Object m = modeCombo.getSelectedItem();
            versionChip.setText(m == HttpMode.HTTP_2 || m == HttpMode.HTTP_2_IGNORE_ALPN ? "HTTP/2" : "HTTP/1");
        }

        private void refreshTarget() {
            String host = hostField.getText().trim();
            String port = portField.getText().trim();
            boolean tls = sslBox.isSelected();
            boolean defPort = (tls && "443".equals(port)) || (!tls && "80".equals(port));
            boolean known = !host.isEmpty();
            targetLabel.setText(known ? Lang.t("Target: ", "Alvo: ") + (tls ? "https://" : "http://") + host + (defPort ? "" : ":" + port)
                    : Lang.t("Target: Not specified", "Alvo: Não especificado"));
            versionChip.setVisible(known);
            versionBar.setVisible(known);
            versionGap.setVisible(known);
            versionGap2.setVisible(known);
            tailGap.setVisible(!known);
        }

        /** "Configure target details": host, SNI override, port, HTTPS. */
        private void configureTarget() {
            // With no target yet, offer the request's own Host header.
            String known = hostField.getText().trim();
            if (known.isEmpty()) {
                String h = new HttpMessage(reqEditor.bytes()).header("Host");
                if (h != null) known = h.trim().replaceFirst(":\\d+$", "");
            }
            JTextField host = Ui.field(known);
            host.addAncestorListener(new javax.swing.event.AncestorListener() {
                @Override public void ancestorAdded(javax.swing.event.AncestorEvent e) {
                    SwingUtilities.invokeLater(() -> { host.requestFocusInWindow(); host.selectAll(); });
                }
                @Override public void ancestorRemoved(javax.swing.event.AncestorEvent e) {}
                @Override public void ancestorMoved(javax.swing.event.AncestorEvent e) {}
            });
            JCheckBox sni = Ui.check("Override SNI", "Sobrescrever SNI", overrideSni);
            JTextField port = Ui.shortField(portField.getText());
            JCheckBox https = Ui.check("Use HTTPS", "Usar HTTPS", sslBox.isSelected());
            https.addActionListener(e -> {
                String p = port.getText().trim();
                if (p.equals("80") && https.isSelected()) port.setText("443");
                else if (p.equals("443") && !https.isSelected()) port.setText("80");
            });
            JTextArea about = Ui.note(Lang.t("Specify the details of the server to which the request will be sent.",
                    "Especifique os detalhes do servidor para o qual a requisição será enviada."));
            Ui.sizeNote(about, 420);
            JPanel form = Ui.vbox(about,
                    Ui.form("Host:", host), sni, Ui.form(Lang.t("Port:", "Porta:"), port), https);
            form.setBorder(Ui.pad(10, 10, 10, 10));
            int ok = JOptionPane.showConfirmDialog(this, form, Lang.t("Configure target details", "Configurar detalhes do alvo"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) return;
            hostField.setText(host.getText().trim());
            portField.setText(port.getText().trim());
            sslBox.setSelected(https.isSelected());
            overrideSni = sni.isSelected();
            refreshTarget();
        }

        /** This tab's value of a Repeater setting: its own override, else the project's, else the default. */
        private String setting(String key) {
            String mine = overrides.get(key);
            return mine != null ? mine : ctx.settings().get(key, RepeaterSettingsPanel.defaultOf(key));
        }
        private boolean on(String key) { return "true".equals(setting(key)); }

        private JCheckBoxMenuItem toggle(String text, String key) {
            JCheckBoxMenuItem it = new JCheckBoxMenuItem(text, on(key));
            it.addActionListener(e -> overrides.put(key, String.valueOf(it.isSelected())));
            return it;
        }

        /** The per-tab settings menu: the project defaults can be overridden here for this tab only. */
        private JPopupMenu tabSettingsMenu() {
            JPopupMenu m = new JPopupMenu();
            JPanel head = new JPanel(new BorderLayout(10, 0));
            head.setOpaque(false);
            head.setBorder(Ui.pad(4, 10, 4, 10));
            head.add(Ui.bold(Lang.t("Repeater settings for this tab", "Configurações do Repeater nesta aba")), BorderLayout.WEST);
            JButton restore = Ui.button(Lang.t("Restore global defaults", "Restaurar padrões globais"));
            restore.addActionListener(e -> { overrides.clear(); m.setVisible(false); });
            head.add(restore, BorderLayout.EAST);
            m.add(head);
            m.addSeparator();
            JMenu follow = new JMenu(Lang.t("Follow redirections", "Seguir redirecionamentos"));
            ButtonGroup fg = new ButtonGroup();
            for (int i = 0; i < RepeaterSettingsPanel.FOLLOW_VALUES.length; i++) {
                String value = RepeaterSettingsPanel.FOLLOW_VALUES[i];
                JRadioButtonMenuItem r = new JRadioButtonMenuItem(RepeaterSettingsPanel.FOLLOW_LABELS[i],
                        value.equals(setting(RepeaterSettingsPanel.FOLLOW)));
                r.addActionListener(e -> overrides.put(RepeaterSettingsPanel.FOLLOW, value));
                fg.add(r); follow.add(r);
            }
            JMenu timeout = new JMenu(Lang.t("Streaming response timeout", "Tempo limite da resposta em streaming"));
            ButtonGroup tg = new ButtonGroup();
            String current = setting(RepeaterSettingsPanel.STREAM_TIMEOUT);
            String[] names = { Lang.t("30 seconds", "30 segundos"), Lang.t("1 minute", "1 minuto"), Lang.t("5 minutes", "5 minutos"), Lang.t("10 minutes", "10 minutos"), Lang.t("Never", "Nunca") };
            String[] seconds = { "30", "60", "300", "600", "0" };
            boolean listed = false;
            for (int i = 0; i < names.length; i++) {
                String value = seconds[i];
                JRadioButtonMenuItem r = new JRadioButtonMenuItem(names[i], value.equals(current));
                listed |= value.equals(current);
                r.addActionListener(e -> overrides.put(RepeaterSettingsPanel.STREAM_TIMEOUT, value));
                tg.add(r); timeout.add(r);
            }
            JRadioButtonMenuItem custom = new JRadioButtonMenuItem(listed ? Lang.t("Custom...", "Personalizado...") : Lang.t("Custom (", "Personalizado (") + current + Lang.t(" seconds)...", " segundos)..."), !listed);
            custom.addActionListener(e -> {
                String typed = (String) JOptionPane.showInputDialog(ctx.frame(), Lang.t("Streaming response timeout in seconds (0 for never)", "Tempo limite da resposta em streaming em segundos (0 para nunca)"),
                        Lang.t("Streaming response timeout", "Tempo limite da resposta em streaming"), JOptionPane.PLAIN_MESSAGE, null, null, current);
                if (typed == null) return;
                try { overrides.put(RepeaterSettingsPanel.STREAM_TIMEOUT, String.valueOf(Math.max(0, Integer.parseInt(typed.trim())))); }
                catch (NumberFormatException ex) { status.setText(Lang.t("Invalid number of seconds: ", "Número de segundos inválido: ") + typed.trim()); }
            });
            tg.add(custom); timeout.add(custom);
            JMenu version = new JMenu(Lang.t("HTTP version", "Versão do HTTP"));
            ButtonGroup vg = new ButtonGroup();
            for (HttpMode mode : HttpMode.values()) {
                JRadioButtonMenuItem r = new JRadioButtonMenuItem(String.valueOf(mode), mode == modeCombo.getSelectedItem());
                r.addActionListener(e -> modeCombo.setSelectedItem(mode));
                vg.add(r); version.add(r);
            }
            for (JMenuItem it : new JMenuItem[] {
                    toggle(Lang.t("Update Content-Length", "Atualizar Content-Length"), RepeaterSettingsPanel.UPDATE_LENGTH),
                    toggle(Lang.t("Unpack compressed responses", "Descompactar respostas comprimidas"), RepeaterSettingsPanel.UNPACK),
                    follow,
                    toggle(Lang.t("Process cookies in redirections", "Processar cookies em redirecionamentos"), RepeaterSettingsPanel.REDIRECT_COOKIES),
                    toggle(Lang.t("Enforce protocol choice on cross-domain redirections", "Impor a escolha de protocolo em redirecionamentos entre domínios"), RepeaterSettingsPanel.REDIRECT_PROTOCOL),
                    toggle(Lang.t("Normalize HTTP/1 line endings", "Normalizar finais de linha do HTTP/1"), RepeaterSettingsPanel.NORMALISE),
                    toggle(Lang.t("Enable HTTP/1 connection reuse", "Habilitar reutilização de conexão HTTP/1"), RepeaterSettingsPanel.H1_REUSE),
                    toggle(Lang.t("Enable HTTP/2 connection reuse", "Habilitar reutilização de conexão HTTP/2"), RepeaterSettingsPanel.H2_REUSE),
                    toggle(Lang.t("Strip Connection header over HTTP/2", "Remover o header Connection sobre HTTP/2"), RepeaterSettingsPanel.STRIP_CONNECTION),
                    toggle(Lang.t("Allow HTTP/2 ALPN override", "Permitir sobrescrever o ALPN do HTTP/2"), RepeaterSettingsPanel.ALPN_OVERRIDE),
                    timeout, version }) { it.setFont(Ui.PLAIN); m.add(it); }
            return m;
        }

        /** A dropdown of this tab's history around the current position. */
        private void historyMenu(Component anchor, int dir) {
            JPopupMenu m = new JPopupMenu();
            int from = dir < 0 ? historyPos - 1 : historyPos + 1;
            for (int i = from; i >= 0 && i < history.size(); i += dir) {
                final int idx = i;
                Snapshot sn = history.get(i);
                String first = new String(sn.request(), java.nio.charset.StandardCharsets.ISO_8859_1).split("\\r?\\n", 2)[0];
                JMenuItem mi = new JMenuItem((i + 1) + ". " + Ui.truncate(first, 60));
                mi.setFont(Ui.PLAIN);
                mi.addActionListener(e -> navigate(idx - historyPos));
                m.add(mi);
            }
            if (m.getComponentCount() == 0) { JMenuItem none = new JMenuItem(dir < 0 ? Lang.t("No earlier requests", "Sem solicitações anteriores") : Lang.t("No later requests", "Sem solicitações posteriores")); none.setEnabled(false); m.add(none); }
            m.show(anchor, 0, anchor.getHeight());
        }

        /** Repeater settings this tab has changed for itself, by key. */
        private final java.util.Map<String, String> overrides = new java.util.concurrent.ConcurrentHashMap<>();

        // Per-tab history of sends, with a browser-style position for back/forward.
        private record Snapshot(HttpService svc, byte[] request, HttpMessage response, String status, String size) {}
        private final java.util.List<Snapshot> history = new java.util.ArrayList<>();
        private int historyPos = -1;

        RepeaterTab(HttpService svc, HttpMessage req) {
            super(new BorderLayout());
            reqEditor = new MessageEditor(ctx, MessageEditor.REQUEST, true);
            respEditor = new MessageEditor(ctx, MessageEditor.RESPONSE, false);
            reqEditor.setMessage(svc, req);
            // "Default to HTTP/2 if the server supports it": asked off the event thread, and
            // only applied while the tab is still on the protocol it opened with.
            if (svc != null && svc.secure() && ctx.settings().getBool(NetworkConfig.HTTP2_DEFAULT, true)) {
                Thread ask = new Thread(() -> {
                    HttpMode mode = NetworkConfig.defaultMode(svc);
                    if (mode != HttpMode.HTTP_1) SwingUtilities.invokeLater(() -> {
                        if (modeCombo.getSelectedItem() == HttpMode.HTTP_1 && history.isEmpty()) modeCombo.setSelectedItem(mode);
                    });
                }, "repeater-http2-default");
                ask.setDaemon(true);
                ask.start();
            }

            // Layout, as in the reference: Send, gear, Cancel, back / forward with
            // history menus and the AI-free toolbar on the left; the target with
            // its edit pencil, the HTTP version chip and help on the right.
            cancel.setEnabled(false);
            hostField = Ui.field(svc.host());
            portField = Ui.shortField(String.valueOf(svc.port()));
            sslBox = Ui.check("SSL", svc.secure());
            prev.setEnabled(false);
            next.setEnabled(false);
            prev.onAction(() -> navigate(-1));
            next.onAction(() -> navigate(1));
            prev.onMenu(() -> historyMenu(prev, -1));
            next.onMenu(() -> historyMenu(next, 1));
            // The gear sits in its own grey 23px square.
            JButton gear = new JButton(barfsuite.ui.Glyphs.gear(17, Theme.TEXT));
            gear.setToolTipText(Lang.t("Repeater settings for this tab", "Configurações do Repeater nesta aba"));
            gear.setFocusable(false);
            gear.setMargin(new Insets(0, 0, 0, 0));
            gear.setBorder(Ui.pad(0, 0, 0, 0));
            gear.setPreferredSize(new Dimension(Ui.tall(23), Ui.tall(23)));
            gear.addActionListener(e -> tabSettingsMenu().show(gear, 0, gear.getHeight()));
            modeCombo.setToolTipText(Lang.t("HTTP/1 is raw and byte-exact; HTTP/2 and auto use the JDK transport", "HTTP/1 é bruto e exato byte a byte; HTTP/2 e auto usam o transporte do JDK"));
            go.setBorder(Ui.pad(0, 0, 0, 0));
            cancel.setBorder(Ui.pad(0, 0, 0, 0));
            go.setPreferredSize(new Dimension(Ui.column(61, go.getFont(), Lang.t("Send", "Enviar")), Ui.tall(23)));
            cancel.setPreferredSize(new Dimension(Ui.column(79, cancel.getFont(), Lang.t("Cancel", "Cancelar")), Ui.tall(23)));

            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            left.setOpaque(false);
            left.add(go);
            left.add(Box.createHorizontalStrut(5));
            left.add(gear);
            left.add(Box.createHorizontalStrut(5));
            left.add(cancel);
            left.add(Box.createHorizontalStrut(5));
            left.add(prev);
            left.add(Box.createHorizontalStrut(5));
            left.add(next);
            left.add(Box.createHorizontalStrut(10));
            histLabel.setPreferredSize(new Dimension(60, Ui.tall(23)));
            left.add(histLabel);

            targetLabel = Ui.bold("");
            refreshTarget();
            JButton help = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.help(), Lang.t("About Repeater", "Sobre o Repeater"), () -> JOptionPane.showMessageDialog(this,
                    Lang.t("Edit the request in the left pane and click Send. The response is shown in the right pane.\n"
                  + "Use the arrows to navigate this tab's history and the pencil to edit the target.",
                         "Edite a requisição no painel esquerdo e clique em Enviar. A resposta é mostrada no painel direito.\n"
                  + "Use as setas para navegar pelo histórico desta aba e o lápis para editar o alvo."), "Repeater", JOptionPane.INFORMATION_MESSAGE));
            JButton pencil = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.trimmed(barfsuite.ui.Glyphs.pencil(25, Theme.TEXT)), Lang.t("Configure target details", "Configurar detalhes do alvo"), this::configureTarget);
            pencil.setBorder(null);
            help.setIcon(barfsuite.ui.Glyphs.help(21 + Ui.fontGrowth() / 2, Theme.TEXT));
            help.setBorder(null);
            // The protocol the tab sends with, parted from the target by a hairline;
            // clicking it chooses another.
            versionChip.setFont(Ui.PLAIN);
            versionChip.setForeground(Theme.TEXT);
            versionChip.setToolTipText(Lang.t("HTTP version used by this tab; click to change", "Versão do HTTP usada por esta aba; clique para mudar"));
            versionChip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            versionChip.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mousePressed(java.awt.event.MouseEvent e) {
                    JPopupMenu m = new JPopupMenu();
                    for (HttpMode mode : HttpMode.values()) {
                        JRadioButtonMenuItem r = new JRadioButtonMenuItem(String.valueOf(mode), mode == modeCombo.getSelectedItem());
                        r.setFont(Ui.PLAIN);
                        r.addActionListener(a -> modeCombo.setSelectedItem(mode));
                        m.add(r);
                    }
                    m.show(versionChip, 0, versionChip.getHeight());
                }
            });
            modeCombo.addActionListener(e -> refreshVersion());
            refreshVersion();
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            right.setOpaque(false);
            right.add(targetLabel);
            right.add(Box.createHorizontalStrut(10));
            right.add(pencil);
            right.add(versionGap);
            right.add(versionBar);
            right.add(versionGap2);
            right.add(versionChip);
            right.add(Box.createHorizontalStrut(10));
            right.add(tailGap);
            right.add(help);
            // Keeps the row 23px tall when the protocol and its hairline are hidden.
            right.add(Box.createRigidArea(new Dimension(0, Ui.tall(23))));

            // 42px of page colour over a hairline, the buttons 10px down.
            JPanel north = new JPanel(new BorderLayout());
            north.setBackground(Theme.BG);
            north.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER), Ui.pad(10, 10, 9, 10)));
            north.add(left, BorderLayout.WEST);
            north.add(right, BorderLayout.EAST);
            add(north, BorderLayout.NORTH);

            // Request and response side by side, with the layout switch on the
            // response's heading and the side dock beside both.
            barfsuite.ui.MessagePair pair = new barfsuite.ui.MessagePair(reqEditor, respEditor);
            pair.setBlank(false);
            // Until a response arrives its pane is only a heading; an empty
            // request opens on the raw text, ready to type or paste into.
            respEditor.setHideWhenEmpty(true);
            if (req.raw().length == 0) reqEditor.selectView("Raw");
            respEditor.setCustomActionsVisible(true);
            add(pair, BorderLayout.CENTER);

            JPanel south = new JPanel(new BorderLayout());
            // A 26px line under a hairline, across the whole tab.
            south.setBackground(Theme.BG);
            south.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER), Ui.pad(0, 5, 0, 5)));
            south.setPreferredSize(new Dimension(10, 27));
            status.setText(Lang.t("Ready", "Pronto"));
            south.add(status, BorderLayout.CENTER);
            south.add(lengthLabel, BorderLayout.EAST);
            add(south, BorderLayout.SOUTH);

            go.addActionListener(e -> send());
            cancel.addActionListener(e -> {
                canceled = true;
                if (worker != null) worker.interrupt();
                // The interrupt alone does not reach a blocking socket read:
                // closing the socket is what actually stops the request.
                java.net.Socket s = inFlight.getAndSet(null);
                if (s != null) try { s.close(); } catch (java.io.IOException ignored) { }
            });
        }

        private JLabel bold(String s) {
            JLabel l = Ui.bold(s);
            l.setBorder(Ui.pad(3, 2, 3, 2));
            return l;
        }

        /** The target as the tab currently has it; a bad port falls back to the scheme's default. */
        HttpService service() {
            int port;
            try { port = Integer.parseInt(portField.getText().trim()); }
            catch (NumberFormatException e) { port = sslBox.isSelected() ? 443 : 80; }
            return new HttpService(hostField.getText().trim(), port, sslBox.isSelected());
        }

        /** Sends this tab's request; returns the worker thread so a caller can wait for
         *  it, or null when nothing was sent (no target yet, or a bad port). */
        private Thread send() {
            // No target yet: ask for one, as the reference does, and send once it is given.
            if (hostField.getText().trim().isEmpty()) {
                configureTarget();
                if (hostField.getText().trim().isEmpty()) return null;
            }
            HttpService svc;
            try {
                svc = new HttpService(hostField.getText().trim(),
                        Integer.parseInt(portField.getText().trim()), sslBox.isSelected());
            } catch (NumberFormatException ex) {
                status.setText(Lang.t("Invalid port number", "Número de porta inválido"));
                return null;
            }
            HttpMode chosen = (HttpMode) modeCombo.getSelectedItem();
            byte[] typed = reqEditor.bytes();
            if (chosen == HttpMode.HTTP_1 && on(RepeaterSettingsPanel.NORMALISE)) typed = HttpClient.normaliseLineEndings(typed);
            HttpMessage req = new HttpMessage(typed);
            boolean updateLength = on(RepeaterSettingsPanel.UPDATE_LENGTH);
            if (updateLength && req.body().length > 0) req.updateContentLength();
            // The settings are read here, on the event thread, as they stand when Send is pressed.
            HttpClient.Options opt = sendOptions(chosen, updateLength);
            // The socket of each exchange is handed to the tab, so Cancel can close it.
            opt.socketHook = inFlight::set;

            canceled = false;
            status.setText(Lang.t("Waiting", "Aguardando"));
            lengthLabel.setText("");
            go.setEnabled(false);
            cancel.setEnabled(true);

            worker = new Thread(() -> {
                try {
                    long t0 = System.currentTimeMillis();
                    HttpClient.Result r = new HttpClient().send(svc, req, opt);
                    long ms = System.currentTimeMillis() - t0;
                    SwingUtilities.invokeLater(() -> {
                        go.setEnabled(true);
                        cancel.setEnabled(false);
                        inFlight.set(null);
                        if (!r.ok()) {
                            status.setText(canceled ? Lang.t("Cancelled", "Cancelado") : r.error);
                            return;
                        }
                        respEditor.setMessage(svc, r.response, req);
                        versionChip.setText(r.response.startLine().startsWith("HTTP/2") ? "HTTP/2" : "HTTP/1");
                        int redirs = r.redirectsFollowed;
                        String statusText = Lang.t("Done", "Concluído") + (redirs > 0 ? Lang.t(" (followed ", " (seguiu ") + redirs + Lang.t(" redirect", " redirecionamento")
                                + (redirs == 1 ? "" : "s") + ")" : "");
                        String size = String.format(java.util.Locale.ROOT, Lang.t("%,d bytes | %,d ms", "%,d bytes | %,d ms"), r.response.length(), ms);
                        status.setText(statusText);
                        lengthLabel.setText(size);
                        pushHistory(new Snapshot(svc, req.raw().clone(), r.response, statusText, size));

                        LogEntry entry = new LogEntry("repeater", svc, req);
                        entry.setResponse(r.response);
                        entry.setRemoteIp(r.remoteIp);
                        entry.setDurationMillis(ms);
                        ctx.store().add(entry);
                        ctx.siteMapChanged(entry);
                    });
                } catch (Exception e) {
                    // Without this the Go button stays disabled and the tab
                    // reads "waiting" forever; nothing else would report it.
                    Debug.error("repeater request failed", e);
                    SwingUtilities.invokeLater(() -> {
                        go.setEnabled(true);
                        cancel.setEnabled(false);
                        inFlight.set(null);
                        status.setText(canceled ? Lang.t("Cancelled", "Cancelado")
                                : Lang.t("Failed: ", "Falha: ")
                                + Lang.t("the request could not be sent. The details are in the debug log.",
                                         "a requisição não pôde ser enviada. Os detalhes estão no log de depuração."));
                    });
                }
            }, "repeater-send");
            worker.setDaemon(true);
            worker.start();
            return worker;
        }

        /** The HttpClient options for this tab's settings as they stand right now
         *  (read on the event thread). Shared by the manual Send and the agent bridge. */
        private HttpClient.Options sendOptions(HttpMode chosen, boolean updateLength) {
            String follow = setting(RepeaterSettingsPanel.FOLLOW);
            HttpClient.Options opt = new HttpClient.Options();
            opt.updateContentLength = updateLength;
            opt.unpackGzip = on(RepeaterSettingsPanel.UNPACK);
            opt.followRedirects = !"never".equals(follow);
            if ("onsite".equals(follow)) {
                opt.redirectFilter = (from, to) -> from.host().equalsIgnoreCase(to.host()) && from.port() == to.port();
            } else if ("inscope".equals(follow)) {
                opt.redirectFilter = (from, to) -> ctx.scope().isInScope(to, "/");
            }
            opt.cookiesInRedirects = on(RepeaterSettingsPanel.REDIRECT_COOKIES);
            opt.modeAcrossHosts = on(RepeaterSettingsPanel.REDIRECT_PROTOCOL);
            opt.keepAlive = on(RepeaterSettingsPanel.H1_REUSE);
            opt.h2Reuse = on(RepeaterSettingsPanel.H2_REUSE);
            opt.h2StripConnection = on(RepeaterSettingsPanel.STRIP_CONNECTION);
            int seconds;
            try { seconds = Integer.parseInt(setting(RepeaterSettingsPanel.STREAM_TIMEOUT).trim()); }
            catch (NumberFormatException ex) { seconds = 600; }
            opt.streamTimeoutMs = (int) Math.min(Integer.MAX_VALUE, Math.max(0, seconds) * 1000L);
            opt.session = ctx.sessions();
            opt.sessionTool = "repeater";
            opt.mode = chosen == HttpMode.HTTP_2 && on(RepeaterSettingsPanel.ALPN_OVERRIDE) ? HttpMode.HTTP_2_IGNORE_ALPN : chosen;
            return opt;
        }

        /** Append a send to this tab's history, truncating any forward entries. */
        private void pushHistory(Snapshot s) {
            while (history.size() > historyPos + 1) history.remove(history.size() - 1);
            history.add(s);
            historyPos = history.size() - 1;
            updateNav();
        }

        private void navigate(int delta) {
            int target = historyPos + delta;
            if (target < 0 || target >= history.size()) return;
            historyPos = target;
            Snapshot s = history.get(historyPos);
            hostField.setText(s.svc().host());
            portField.setText(String.valueOf(s.svc().port()));
            sslBox.setSelected(s.svc().secure());
            refreshTarget();
            reqEditor.setMessage(s.svc(), new HttpMessage(s.request().clone()));
            if (s.response() != null) {
                respEditor.setMessage(s.svc(), s.response(), new HttpMessage(s.request().clone()));
                lengthLabel.setText(s.size());
            } else {
                respEditor.setMessage(s.svc(), new HttpMessage(new byte[0]));
            }
            status.setText(s.status());
            updateNav();
        }

        private void updateNav() {
            prev.setEnabled(historyPos > 0);
            next.setEnabled(historyPos >= 0 && historyPos < history.size() - 1);
            histLabel.setText(history.isEmpty() ? "" : (historyPos + 1) + "/" + history.size());
        }

        // ── Agent bridge paths (called on the EDT from RepeaterTool's bridge) ──
        private int agentEntryNumber = -1;
        private String agentSendError;

        /** Bridge completion of a send: the same UI, history and log entry as a manual Send. */
        private void agentSendDone(HttpService svc, HttpMessage req, HttpClient.Result r, long ms) {
            go.setEnabled(true);
            cancel.setEnabled(false);
            agentEntryNumber = -1;
            agentSendError = null;
            if (!r.ok()) {
                agentSendError = r.error;
                status.setText(r.error);
                return;
            }
            respEditor.setMessage(svc, r.response, req);
            versionChip.setText(r.response.startLine().startsWith("HTTP/2") ? "HTTP/2" : "HTTP/1");
            int redirs = r.redirectsFollowed;
            String statusText = Lang.t("Done", "Concluído") + (redirs > 0 ? Lang.t(" (followed ", " (seguiu ") + redirs + Lang.t(" redirect", " redirecionamento")
                    + (redirs == 1 ? "" : "s") + ")" : "");
            String size = String.format(java.util.Locale.ROOT, Lang.t("%,d bytes | %,d ms", "%,d bytes | %,d ms"), r.response.length(), ms);
            status.setText(statusText);
            lengthLabel.setText(size);
            pushHistory(new Snapshot(svc, req.raw().clone(), r.response, statusText, size));
            LogEntry entry = new LogEntry("repeater", svc, req);
            entry.setResponse(r.response);
            entry.setRemoteIp(r.remoteIp);
            entry.setDurationMillis(ms);
            ctx.store().add(entry);
            ctx.siteMapChanged(entry);
            agentEntryNumber = entry.number();
        }

        /** Bridge failure of a send: release the buttons and show the error, as the manual path does. */
        private void agentSendFailed(String message) {
            go.setEnabled(true);
            cancel.setEnabled(false);
            agentEntryNumber = -1;
            agentSendError = message;
            status.setText(Lang.t("Failed: ", "Falha: ") + message);
        }

        /** Summary of the response now shown in the tab (EDT), for the agent's observation. */
        private TabSendOut agentResponseSummary() {
            HttpMessage resp = respEditor.message();
            if (agentSendError != null)
                return new TabSendOut(agentEntryNumber, null, 0, null, false, agentSendError);
            if (resp == null || resp.isRequest() || resp.raw().length == 0)
                return new TabSendOut(agentEntryNumber, null, 0, null, false, "the tab has no recorded response");
            byte[] body = resp.body();
            boolean binary = looksBinary(body);
            String preview = binary ? "(binary body - " + body.length + " bytes)"
                    : clip(new String(body, java.nio.charset.StandardCharsets.ISO_8859_1), 4000);
            return new TabSendOut(agentEntryNumber, resp.startLine(), body.length, preview, binary, null);
        }
    }

    // ── Agent bridge: the AI agent reads and drives tabs from tool-executor
    //    threads, so every Swing touch below runs on the EDT via Ui.edtCall. ──

    /** One open request tab, as the agent sees it. */
    public record AgentTab(int index, String title, String target, String method, String path) {}

    /** One tab's full read: the raw request and a summary of the current response. */
    public record AgentTabRead(String title, String target, String request, String responseStatus,
                               int responseLength, String responseMime, String responsePreview,
                               boolean responseBase64) {}

    /** The outcome of a bridge send: the recorded history entry plus a response summary. */
    public record TabSendOut(int entryNumber, String statusLine, int length, String preview,
                             boolean base64, String error) {}

    private record SendPlan(RepeaterTab tab, HttpService svc, HttpMessage req, HttpClient.Options opt) {}

    /** Every open request tab in order. */
    public java.util.List<AgentTab> agentTabs() {
        return Ui.edtCall(() -> {
            java.util.List<AgentTab> out = new java.util.ArrayList<>();
            int i = 0;
            for (RepeaterTab t : requestTabs()) {
                HttpService s = t.service();
                HttpMessage m = new HttpMessage(t.reqEditor.bytes());
                out.add(new AgentTab(i++, tabs.getTitleAt(tabs.indexOfComponent(t)),
                        (s.secure() ? "https://" : "http://") + s.host() + ":" + s.port(),
                        m.isRequest() ? m.method() : "?", m.isRequest() ? m.path() : "?"));
            }
            return out;
        });
    }

    /** Read one tab: title, target, raw request, response summary. {@code null} past the end. */
    public AgentTabRead agentReadTab(int index) {
        return Ui.edtCall(() -> {
            java.util.List<RepeaterTab> all = requestTabs();
            if (index < 0 || index >= all.size()) return null;
            RepeaterTab t = all.get(index);
            HttpService s = t.service();
            HttpMessage req = t.reqEditor.message();
            HttpMessage resp = t.respEditor.message();
            String target = (s.secure() ? "https://" : "http://") + s.host() + ":" + s.port();
            String reqText = req == null ? "" : clip(new String(req.raw(), java.nio.charset.StandardCharsets.ISO_8859_1), 16000);
            String status = resp == null || resp.isRequest() || resp.raw().length == 0
                    ? "(no response yet)" : resp.startLine();
            String mime = resp == null ? "" : resp.mimeType();
            int len = resp == null ? 0 : resp.body().length;
            boolean binary = resp == null || looksBinary(resp.body());
            String preview = resp == null || resp.isRequest() || resp.raw().length == 0 ? null
                    : binary ? "(binary body - " + len + " bytes)"
                      : clip(new String(resp.body(), java.nio.charset.StandardCharsets.ISO_8859_1), 4000);
            return new AgentTabRead(tabs.getTitleAt(tabs.indexOfComponent(t)), target, reqText, status, len, mime, preview, binary);
        });
    }

    /**
     * Send one tab's request, optionally replacing its raw request first, and wait
     * for the response. The tab's UI moves exactly as when the operator presses Send.
     * {@code rawRequest == null} sends what the tab already holds.
     */
    public TabSendOut agentSendTab(int index, byte[] rawRequest, int timeoutSeconds) {
        SendPlan plan = Ui.edtCall(() -> {
            java.util.List<RepeaterTab> all = requestTabs();
            if (index < 0 || index >= all.size()) return null;
            RepeaterTab t = all.get(index);
            if (rawRequest != null && rawRequest.length > 0) {
                // A pasted request carries its own target in Host, as a "send to" does.
                HttpMessage pasted = new HttpMessage(rawRequest);
                String host = pasted.header("Host");
                if (host != null && !host.isBlank()) {
                    String h = host.trim().replaceFirst(":\\d+$", "");
                    String p = host.trim().contains(":") ? host.trim().replaceFirst("^.*:(\\d+)$", "$1") : "";
                    if (!h.isBlank()) t.hostField.setText(h);
                    if (p.matches("\\d+")) t.portField.setText(p);
                    t.refreshTarget();
                }
                t.reqEditor.setMessage(t.service(), new HttpMessage(rawRequest.clone()));
            }
            tabs.setSelectedComponent(t);
            HttpService svc = t.service();
            HttpMode chosen = (HttpMode) t.modeCombo.getSelectedItem();
            byte[] typed = t.reqEditor.bytes();
            if (chosen == HttpMode.HTTP_1 && t.on(RepeaterSettingsPanel.NORMALISE)) typed = HttpClient.normaliseLineEndings(typed);
            HttpMessage req = new HttpMessage(typed);
            boolean updateLength = t.on(RepeaterSettingsPanel.UPDATE_LENGTH);
            if (updateLength && req.body().length > 0) req.updateContentLength();
            HttpClient.Options opt = t.sendOptions(chosen, updateLength);
            // The agent never waits forever: cap the stream timeout at the caller's budget.
            int cap = Math.max(1, timeoutSeconds) * 1000;
            if (opt.streamTimeoutMs <= 0 || opt.streamTimeoutMs > cap) opt.streamTimeoutMs = cap;
            t.status.setText(Lang.t("Waiting (agent)", "Aguardando (agente)"));
            t.lengthLabel.setText("");
            t.go.setEnabled(false);
            t.cancel.setEnabled(true);
            return new SendPlan(t, svc, req, opt);
        });
        if (plan == null) {
            int n = agentTabs().size();
            return new TabSendOut(-1, null, 0, null, false, "tab " + index + " does not exist (0.." + (n - 1) + ")");
        }
        java.util.concurrent.CompletableFuture<HttpClient.Result> fut = new java.util.concurrent.CompletableFuture<>();
        Thread send = new Thread(() -> {
            try { fut.complete(new HttpClient().send(plan.svc(), plan.req(), plan.opt())); }
            catch (Throwable ex) { fut.completeExceptionally(ex); }
        }, "repeater-agent-send");
        send.setDaemon(true);
        send.start();
        long t0 = System.currentTimeMillis();
        HttpClient.Result r;
        try {
            r = fut.get(Math.max(1, timeoutSeconds), java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException te) {
            send.interrupt();
            Ui.edtCall(() -> { plan.tab().agentSendFailed(Lang.t("The request exceeded ", "A requisição excedeu ") + timeoutSeconds + Lang.t("s (agent)", "s (agente)")); return null; });
            return new TabSendOut(-1, null, 0, null, false, "timeout after " + timeoutSeconds + "s - the response may still arrive in the tab");
        } catch (Exception ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            String msg = String.valueOf(cause);
            Debug.log("repeater agent send failed: " + msg);
            Ui.edtCall(() -> { plan.tab().agentSendFailed(Lang.t("the request could not be sent. The details are in the debug log.",
                    "a requisição não pôde ser enviada. Os detalhes estão no log de depuração.")); return null; });
            return new TabSendOut(-1, null, 0, null, false, msg);
        }
        long ms = System.currentTimeMillis() - t0;
        return Ui.edtCall(() -> {
            plan.tab().agentSendDone(plan.svc(), plan.req(), r, ms);
            return plan.tab().agentResponseSummary();
        });
    }

    /** Any byte outside text, tab, CR or LF means the body is not safe to show as text. */
    private static boolean looksBinary(byte[] body) {
        if (body == null) return false;
        int checked = Math.min(body.length, 4096);
        for (int i = 0; i < checked; i++) {
            int v = body[i] & 0xFF;
            if (v >= 0x20 || v == '\t' || v == '\r' || v == '\n') continue;
            return true;
        }
        return false;
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max) + "\n... (truncated - " + s.length() + " chars)";
    }
}
