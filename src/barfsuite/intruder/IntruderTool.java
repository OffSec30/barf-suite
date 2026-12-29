package barfsuite.intruder;

import barfsuite.core.HttpMode;
import barfsuite.core.HttpService;
import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.ui.Ui;
import barfsuite.ui.ResourcePoolPanel;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The Intruder tool: automated customised attacks. Each numbered tab is one
 * attack configuration with its own target, payload positions, payload sets,
 * resource pool and settings, as in the reference; sending a request to
 * Intruder opens it in a new tab. Starting an attack opens a results window
 * that fills in as responses arrive.
 */
public class IntruderTool implements ToolModule {

    private final SuiteContext ctx;
    private final JTabbedPane tabs = new JTabbedPane();
    private final AtomicInteger tabCounter = new AtomicInteger(0);
    private final AtomicInteger attackCounter = new AtomicInteger(0);

    public IntruderTool(SuiteContext ctx) {
        this.ctx = ctx;
    }

    /** One attack configuration: everything a numbered tab holds. */
    /** Set once "Don't show this again" is chosen on the Payloads introduction. */
    static final String PAYLOADS_INTRO_HIDDEN = "intruder.payloads.introHidden";

    private final class AttackTab extends JPanel {
    public static final long serialVersionUID = -6186661102461094417L;
        final TargetPanel target = new TargetPanel();
        final PositionsPanel positions = new PositionsPanel();
        final PayloadsPanel payloads = new PayloadsPanel();
        final OptionsPanel options = new OptionsPanel();
        final ResourcePoolPanel resourcePool = new ResourcePoolPanel("attack");
        /** The Payloads pane: an introduction until there is a position to fill, then the payloads themselves. */
        final CardLayout payloadCards = new CardLayout();
        final JPanel payloadPane = new JPanel(payloadCards);
        boolean introClosed;

        /** Show the introduction while there are no positions and it has not been closed. */
        void showPayloadPane() {
            boolean hidden = introClosed || positions.positionCount() > 0
                    || (ctx != null && ctx.settings().getBool(PAYLOADS_INTRO_HIDDEN, false));
            payloadCards.show(payloadPane, hidden ? "payloads" : "intro");
        }

        private JPanel payloadsIntro() {
            JButton close = Ui.button(barfsuite.ui.Lang.t("Close", "Fechar"));
            close.addActionListener(e -> { introClosed = true; showPayloadPane(); });
            JButton more = Ui.primaryButton(barfsuite.ui.Lang.t("Learn more", "Saiba mais"), barfsuite.ui.Lang.t("Open the project documentation", "Abre a documentação do projeto"), null, null);
            more.addActionListener(e -> barfsuite.ui.EmptyState.openDocs());
            JLabel never = new JLabel(barfsuite.ui.Lang.t("Don't show this again", "Não mostrar novamente"));
            never.setFont(Ui.PLAIN);
            never.setForeground(barfsuite.ui.Theme.ACCENT);
            never.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            never.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (ctx != null) ctx.settings().setBool(PAYLOADS_INTRO_HIDDEN, true);
                    introClosed = true;
                    showPayloadPane();
                }
            });
            JPanel p = barfsuite.ui.EmptyState.of(barfsuite.ui.EmptyState.art(0.85), 33, "Payloads",
                    barfsuite.ui.Lang.t("To get started, highlight the part of the request or target you want to replace, then click \u0001Add \u00a7\u0002 to set a payload position.",
                       "Para começar, destaque a parte da requisição ou do alvo que você deseja substituir e clique em \u0001Adicionar \u00a7\u0002 para definir uma posição de payload."),
                    239, barfsuite.ui.Theme.BG, close, more);
            return barfsuite.ui.EmptyState.withFooter(p, never, 30);
        }

        AttackTab() {
            super(new BorderLayout());
            payloadPane.setOpaque(false);
            payloadPane.add(payloadsIntro(), "intro");
            payloadPane.add(payloads, "payloads");
            positions.onChange(() -> {
                    payloads.setAttack(positions.attackType(), positions.positionCount());
                    showPayloadPane(); });
            showPayloadPane();
            positions.setStartAction(() -> startAttack(this));
            payloads.setStartAction(() -> startAttack(this));
            payloads.setAttack(positions.attackType(), positions.positionCount());
            if (ctx != null) options.applyDefaults(ctx.settings());
            positions.setAppendPlacement(() -> ctx != null
                    && "append".equals(ctx.settings().get(IntruderSettingsPanel.AUTO_PLACE, "replace")));
            // Where the side panel stands and how it opens come from Settings > Tools > Intruder.
            final boolean[] leftSide = { ctx != null && "left".equals(ctx.settings().get(IntruderSettingsPanel.SIDE_POSITION, "right")) };
            final boolean startCollapsed = ctx != null && "collapsed".equals(ctx.settings().get(IntruderSettingsPanel.SIDE_MODE, "auto"));

            // Single-view layout, as in the reference: the attack header, target row
            // and positions editor on the left; on the right the Payloads, Resource
            // pool and Settings panes, switched by a vertical tab strip on the edge.
            positions.setTargetRow(target);

            JSplitPane split = barfsuite.ui.SideDock.build(positions, java.util.List.of(
                    new barfsuite.ui.SideDock.Item("Payloads", payloadPane, barfsuite.ui.Glyphs.section(18, barfsuite.ui.Theme.TEXT)),
                    new barfsuite.ui.SideDock.Item(barfsuite.ui.Lang.t("Resource pool", "Pool de recursos"), resourcePool, barfsuite.ui.Glyphs.clock(18, barfsuite.ui.Theme.TEXT)),
                    new barfsuite.ui.SideDock.Item(barfsuite.ui.Lang.t("Settings", "Configurações"), options, barfsuite.ui.Glyphs.gear(18, barfsuite.ui.Theme.TEXT))),
                    leftSide[0], startCollapsed, barfsuite.ui.Lang.t("Intruder settings", "Configurações do Intruder"), () -> {
                        if (ctx != null) barfsuite.ui.SettingsDialog.open(SwingUtilities.getWindowAncestor(this), ctx, "Intruder");
                    });
            add(split, BorderLayout.CENTER);
        }

        /** The attack's configuration (type, payloads, resource pool, settings), not its target or request. */
        java.util.Map<String, String> config() { return source().config(); }

        void applyConfig(java.util.Map<String, String> m) {
            try { positions.setAttackType(AttackType.valueOf(m.getOrDefault("attackType", positions.attackType().name()))); }
            catch (IllegalArgumentException ignored) { }
            payloads.setAttack(positions.attackType(), positions.positionCount());
            barfsuite.ui.FormState.apply(payloads, under(m, "payloads/"));
            barfsuite.ui.FormState.apply(resourcePool, under(m, "pool/"));
            barfsuite.ui.FormState.apply(options, under(m, "settings/"));
        }

        private static java.util.Map<String, String> under(java.util.Map<String, String> m, String prefix) {
            java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<String, String> e : m.entrySet()) {
                if (e.getKey().startsWith(prefix)) out.put(e.getKey().substring(prefix.length()), e.getValue());
            }
            return out;
        }

        /** Concurrency from the chosen resource pool. */
        int poolThreads() { return source().threads(); }

        /** Pacing: the pool's delay when it has one. */
        long poolThrottle() { return source().throttle(); }

        AttackSource source() { return new AttackSource(target, positions, payloads, options, resourcePool); }
    }

    /**
     * The panes an attack is started from: those of a tab, or those at the side
     * of an attack's own window when it is repeated.
     */
    record AttackSource(TargetPanel target, PositionsPanel positions, PayloadsPanel payloads, OptionsPanel options,
                        barfsuite.ui.ResourcePoolPanel pool) {
        int threads() { return Math.max(1, pool.selected().effectiveConcurrent()); }

        long throttle() {
            barfsuite.core.ResourcePool p = pool.selected();
            return p.delayOn() ? p.delayMs() : 0;
        }

        java.util.Map<String, String> config() {
            java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
            m.put("attackType", positions.attackType().name());
            for (java.util.Map.Entry<String, String> e : barfsuite.ui.FormState.capture(payloads).entrySet()) m.put("payloads/" + e.getKey(), e.getValue());
            for (java.util.Map.Entry<String, String> e : barfsuite.ui.FormState.capture(pool).entrySet()) m.put("pool/" + e.getKey(), e.getValue());
            for (java.util.Map.Entry<String, String> e : barfsuite.ui.FormState.capture(options).entrySet()) m.put("settings/" + e.getKey(), e.getValue());
            return m;
        }
    }

    @Override public String name() { return "intruder"; }

    @Override public boolean alwaysTabbed() { return false; }

    @Override public void init(SuiteContext ctx) {
        // Settings > Intruder holds the defaults a new attack tab starts with;
        // the per-attack values stay on each tab's Settings pane.
        barfsuite.ui.SettingsDialog.register("Intruder", () -> new IntruderSettingsPanel(ctx.settings()));
        SimpleListGenerator.customLists = () -> {
            if (!"custom".equals(ctx.settings().get(IntruderSettingsPanel.LISTS, "builtin"))) return null;
            String dir = ctx.settings().get(IntruderSettingsPanel.LISTS_DIR, "");
            return dir.isBlank() ? null : new java.io.File(dir);
        };
        ctx.registerSink("intruder", (svc, req, resp, cap) ->
                SwingUtilities.invokeLater(() -> {
                    AttackTab t = newTab(null);
                    t.target.set(svc);
                    t.positions.setRequest(svc, req);
                    t.payloads.setAttack(t.positions.attackType(), t.positions.positionCount());
                    t.showPayloadPane();
                }));
        barfsuite.ui.TabStrip.tabMenu(tabs, this::tabMenu, c -> renameTab(tabs.indexOfComponent(c)));
    }

    /** Open a new attack tab holding the example request, and select it. */
    private AttackTab newTab(String title) {
        List<AttackTab> before = attackTabs();
        AttackTab t = new AttackTab();
        // A new tab may start as a copy of the first or the last tab's configuration.
        String start = ctx == null ? "default" : ctx.settings().get(IntruderSettingsPanel.NEW_TAB, "default");
        if (!before.isEmpty() && !"default".equals(start)) {
            t.applyConfig(("first".equals(start) ? before.get(0) : before.get(before.size() - 1)).config());
        }
        String name = title != null && !title.isBlank() ? title : String.valueOf(tabCounter.incrementAndGet());
        closeIntro();
        tabs.addTab(name, t);
        barfsuite.ui.TabStrip.closable(tabs, tabs.indexOfComponent(t));
        tabs.setSelectedComponent(t);
        return t;
    }

    /** The tab in front, or null when only the "+" tab is showing. */
    private AttackTab current() {
        return tabs.getSelectedComponent() instanceof AttackTab t ? t : null;
    }

    /** Every attack tab, in order (the "+" tab is not one). */
    private List<AttackTab> attackTabs() {
        List<AttackTab> out = new ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (tabs.getComponentAt(i) instanceof AttackTab t) out.add(t);
        }
        return out;
    }

    private void renameTab(int i) {
        if (i < 0) return;
        String name = (String) JOptionPane.showInputDialog(ctx.frame(), barfsuite.ui.Lang.t("Enter the new tab name", "Digite o novo nome da aba"),
                barfsuite.ui.Lang.t("Rename tab", "Renomear aba"), JOptionPane.PLAIN_MESSAGE, null, null, tabs.getTitleAt(i));
        if (name != null && !name.isBlank()) barfsuite.ui.TabStrip.rename(tabs, i, name.trim());
    }

    private void closeTabs(java.util.function.Predicate<AttackTab> which) {
        for (AttackTab t : attackTabs()) {
            if (which.test(t) && barfsuite.ui.TabStrip.count(tabs) > 1) tabs.remove(t);
        }
    }

    /** A copy of a tab: the same target, marked request and payload configuration in a new tab. */
    private void duplicate(AttackTab from) {
        AttackTab t = newTab(null);
        t.target.setText(from.target.text());
        t.target.setUpdateHostHeader(from.target.updateHostHeader());
        t.positions.setMarkedText(from.positions.markedText());
        t.payloads.restoreState(from.payloads.saveState());
        t.showPayloadPane();
    }

    /** The right-click menu of one tab's header, as the reference offers it. */
    private JPopupMenu tabMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        if (!(c instanceof AttackTab tab)) return m;
        int index = tabs.indexOfComponent(tab);
        item(m, barfsuite.ui.Lang.t("Rename tab", "Renomear aba"), () -> renameTab(index));
        item(m, barfsuite.ui.Lang.t("Duplicate tab", "Duplicar aba"), () -> duplicate(tab));
        m.addSeparator();
        JMenuItem close = item(m, barfsuite.ui.Lang.t("Close tab", "Fechar aba"), () -> closeTabs(t -> t == tab));
        JMenuItem others = item(m, barfsuite.ui.Lang.t("Close other tabs", "Fechar outras abas"), () -> closeTabs(t -> t != tab));
        JMenuItem left = item(m, barfsuite.ui.Lang.t("Close tabs to the left", "Fechar abas à esquerda"),
                () -> closeTabs(t -> tabs.indexOfComponent(t) < tabs.indexOfComponent(tab)));
        JMenuItem right = item(m, barfsuite.ui.Lang.t("Close tabs to the right", "Fechar abas à direita"),
                () -> closeTabs(t -> tabs.indexOfComponent(t) > tabs.indexOfComponent(tab)));
        boolean many = barfsuite.ui.TabStrip.count(tabs) > 1;
        close.setEnabled(many);
        others.setEnabled(many);
        left.setEnabled(index > 0);
        right.setEnabled(index < attackTabs().size() - 1);
        return m;
    }

    private static JMenuItem item(JPopupMenu m, String text, Runnable action) {
        JMenuItem mi = new JMenuItem(text);
        mi.setFont(Ui.PLAIN);
        mi.addActionListener(e -> action.run());
        m.add(mi);
        return mi;
    }

    @Override public Tab[] tabs() {
        // Before anything has been sent here the page that says how to begin is in front.
        boolean fresh = tabs.getTabCount() == 0 && ctx != null && !ctx.settings().getBool(INTRO_HIDDEN, false);
        if (tabs.getTabCount() == 0) newTab(null);
        pages.setOpaque(false);
        pages.add(barfsuite.ui.TabStrip.wrap(tabs, () -> newTab(null)), "tabs");
        pages.add(new barfsuite.ui.ToolIntro("Intruder",
                barfsuite.ui.Lang.t("Configure automated attacks that send the same request many times, substituting specific values with "
                        + "predetermined payloads each time.",
                   "Configure ataques automatizados que enviam a mesma requisição muitas vezes, substituindo valores específicos "
                        + "por payloads predeterminados a cada vez."),
                barfsuite.ui.ToolIntro.volley(), 48, 306, this::closeIntro, () -> {
                    ctx.settings().setBool(INTRO_HIDDEN, true);
                    closeIntro();
                }), "intro");
        introShown = fresh;
        pageCards.show(pages, fresh ? "intro" : "tabs");
        return new Tab[]{ new Tab("intruder", pages) };
    }

    /** Set once "Don't show this again" is chosen on the Intruder's first page. */
    static final String INTRO_HIDDEN = "intruder.introHidden";
    private final CardLayout pageCards = new CardLayout();
    private final JPanel pages = new JPanel(pageCards);
    private boolean introShown;

    /** Put the tabs in front; anything that arrives in the Intruder does this too. */
    private void closeIntro() {
        if (!introShown) return;
        introShown = false;
        pageCards.show(pages, "tabs");
    }

    /** One saved tab: its title, target, marked request, the Host-header tick and the payload configuration. */
    private static final int S_TITLE = 0, S_TARGET = 1, S_MARKED = 2, S_HOST = 3;

    @Override public java.io.Serializable saveState() {
        ArrayList<Object> out = new ArrayList<>();
        for (AttackTab t : attackTabs()) {
            List<Object> row = new ArrayList<>();
            row.add(tabs.getTitleAt(tabs.indexOfComponent(t)));
            row.add(t.target.text());
            row.add(t.positions.markedText());
            row.add(String.valueOf(t.target.updateHostHeader()));
            row.add(t.payloads.saveState());
            out.add(row);
        }
        return out.isEmpty() ? null : out;
    }

    @Override public void restoreState(java.io.Serializable state) {
        if (state instanceof String marked) {
            // A project saved before Intruder had tabs holds one marked request.
            AttackTab t = current() != null ? current() : newTab(null);
            t.positions.setMarkedText(marked);
            t.payloads.setAttack(t.positions.attackType(), t.positions.positionCount());
            t.showPayloadPane();
            return;
        }
        if (!(state instanceof List<?> saved) || saved.isEmpty()) return;
        for (AttackTab t : attackTabs()) tabs.remove(t);
        for (Object o : saved) {
            if (o instanceof String[] row && row.length > S_MARKED) {
                // A project saved before tabs carried their payload configuration.
                AttackTab t = newTab(row[S_TITLE]);
                t.target.setText(row[S_TARGET]);
                if (row.length > S_HOST) t.target.setUpdateHostHeader(Boolean.parseBoolean(row[S_HOST]));
                t.positions.setMarkedText(row[S_MARKED]);
                t.payloads.setAttack(t.positions.attackType(), t.positions.positionCount());
                t.showPayloadPane();
                continue;
            }
            if (!(o instanceof List<?> row) || row.size() <= S_MARKED) continue;
            AttackTab t = newTab(String.valueOf(row.get(S_TITLE)));
            t.target.setText(String.valueOf(row.get(S_TARGET)));
            if (row.size() > S_HOST && row.get(S_HOST) instanceof String h) t.target.setUpdateHostHeader(Boolean.parseBoolean(h));
            if (row.get(S_MARKED) instanceof String marked) t.positions.setMarkedText(marked);
            if (row.size() > S_HOST + 1 && row.get(S_HOST + 1) instanceof java.io.Serializable ps) t.payloads.restoreState(ps);
            t.showPayloadPane();
        }
        if (attackTabs().isEmpty()) newTab(null);
        // Keep the tab numbering above any restored numeric title.
        for (int i = 0; i < tabs.getTabCount(); i++) {
            try { tabCounter.accumulateAndGet(Integer.parseInt(tabs.getTitleAt(i).trim()), Math::max); }
            catch (NumberFormatException ignored) { /* a renamed tab */ }
        }
    }

    /** The attack configuration as text, one {@code key=value} to a line, for a file or the configuration library. */
    static String configText(java.util.Map<String, String> config) {
        java.util.Properties p = new java.util.Properties();
        p.putAll(config);
        java.io.StringWriter w = new java.io.StringWriter();
        try { p.store(w, "Barf Suite Intruder attack configuration"); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        return w.toString();
    }

    /** The reverse of {@link #configText}; text that is not a configuration gives an empty map. */
    static java.util.Map<String, String> configFrom(String text) {
        java.util.Properties p = new java.util.Properties();
        try { p.load(new java.io.StringReader(text == null ? "" : text)); } catch (java.io.IOException | IllegalArgumentException e) { return new java.util.LinkedHashMap<>(); }
        java.util.Map<String, String> m = new java.util.TreeMap<>();
        for (String k : p.stringPropertyNames()) m.put(k, p.getProperty(k));
        return m;
    }

    private static final String CONFIG_KIND = "intruder-attack";

    private JMenuItem item(String text, Runnable run) {
        JMenuItem mi = new JMenuItem(text);
        mi.setFont(Ui.PLAIN);
        mi.addActionListener(e -> run.run());
        return mi;
    }

    private JMenu sub(String text) {
        JMenu m = new JMenu(text);
        m.setFont(Ui.PLAIN);
        return m;
    }

    /** A group of radio rows that set one settings key. */
    private void radios(JMenu into, String key, String def, String[] values, String... labels) {
        ButtonGroup g = new ButtonGroup();
        String now = ctx.settings().get(key, def);
        for (int k = 0; k < values.length; k++) {
            final String value = values[k];
            JRadioButtonMenuItem r = new JRadioButtonMenuItem(labels[k], value.equals(now));
            r.setFont(Ui.PLAIN);
            r.addActionListener(e -> ctx.settings().set(key, value));
            g.add(r);
            into.add(r);
        }
    }

    private void saveConfigToFile() {
        AttackTab t = current();
        if (t == null) return;
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setSelectedFile(new java.io.File("intruder-attack-config.properties"));
        if (fc.showSaveDialog(ctx.frame()) != JFileChooser.APPROVE_OPTION) return;
        try { java.nio.file.Files.writeString(fc.getSelectedFile().toPath(), configText(t.config())); }
        catch (java.io.IOException e) { JOptionPane.showMessageDialog(ctx.frame(), barfsuite.ui.Lang.t("Could not save: ", "Não foi possível salvar: ") + e.getMessage(), barfsuite.ui.Lang.t("Save attack config", "Salvar configuração de ataque"), JOptionPane.ERROR_MESSAGE); }
    }

    private void loadConfigFromFile() {
        AttackTab t = current();
        if (t == null) return;
        JFileChooser fc = new barfsuite.ui.FileChooser();
        if (fc.showOpenDialog(ctx.frame()) != JFileChooser.APPROVE_OPTION) return;
        try {
            java.util.Map<String, String> m = configFrom(java.nio.file.Files.readString(fc.getSelectedFile().toPath()));
            if (m.isEmpty()) { JOptionPane.showMessageDialog(ctx.frame(), barfsuite.ui.Lang.t("The file does not contain an attack configuration.", "O arquivo não contém uma configuração de ataque."), barfsuite.ui.Lang.t("Load attack config", "Carregar configuração de ataque"), JOptionPane.WARNING_MESSAGE); return; }
            t.applyConfig(m);
        } catch (java.io.IOException e) {
            JOptionPane.showMessageDialog(ctx.frame(), barfsuite.ui.Lang.t("Could not read: ", "Não foi possível ler: ") + e.getMessage(), barfsuite.ui.Lang.t("Load attack config", "Carregar configuração de ataque"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveConfigToLibrary() {
        AttackTab t = current();
        if (t == null) return;
        String name = JOptionPane.showInputDialog(ctx.frame(), barfsuite.ui.Lang.t("Name for this attack configuration", "Nome para esta configuração de ataque"), barfsuite.ui.Lang.t("Save attack config", "Salvar configuração de ataque"), JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) return;
        barfsuite.ui.LibraryDialog.write(CONFIG_KIND, name.trim(), configText(t.config()));
    }

    private void loadConfigFromLibrary() {
        AttackTab t = current();
        if (t == null) return;
        String name = barfsuite.ui.LibraryDialog.pick(ctx.frame(), CONFIG_KIND, barfsuite.ui.Lang.t("Load attack config", "Carregar configuração de ataque"));
        if (name == null) return;
        java.util.Map<String, String> m = configFrom(barfsuite.ui.LibraryDialog.read(CONFIG_KIND, name));
        if (!m.isEmpty()) t.applyConfig(m);
    }

    private void sendToRepeater() {
        AttackTab t = current();
        if (t == null) return;
        // The request as it stands with the position markers taken out.
        String plain = t.positions.markedText().replace("\u00a7", "");
        byte[] raw = plain.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        ctx.sendTo("repeater", t.target.service(), new barfsuite.core.HttpMessage(raw), null, null);
    }

    private void choosePayloadLists() {
        barfsuite.core.Settings s = ctx.settings();
        Object[] options = { barfsuite.ui.Lang.t("Use the built-in lists", "Usar as listas integradas"), barfsuite.ui.Lang.t("Choose a directory...", "Escolher um diretório..."), barfsuite.ui.Lang.t("Cancel", "Cancelar") };
        String dir = s.get(IntruderSettingsPanel.LISTS_DIR, "");
        boolean custom = "custom".equals(s.get(IntruderSettingsPanel.LISTS, "builtin")) && !dir.isBlank();
        int pick = JOptionPane.showOptionDialog(ctx.frame(),
                barfsuite.ui.Lang.t("Predefined payload lists are loaded from ", "As listas de payloads predefinidas são carregadas de ") + (custom ? dir : barfsuite.ui.Lang.t("the built-in lists", "as listas integradas")) + ".\n"
              + barfsuite.ui.Lang.t("Each text file in a custom directory is offered as a list, one payload per line.",
                   "Cada arquivo de texto em um diretório personalizado é oferecido como uma lista, um payload por linha."),
                barfsuite.ui.Lang.t("Configure predefined payload lists", "Configurar listas de payloads predefinidas"), JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[2]);
        if (pick == 0) { s.set(IntruderSettingsPanel.LISTS, "builtin"); return; }
        if (pick != 1) return;
        JFileChooser fc = new barfsuite.ui.FileChooser(dir.isBlank() ? null : new java.io.File(dir));
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(ctx.frame()) != JFileChooser.APPROVE_OPTION) return;
        s.set(IntruderSettingsPanel.LISTS_DIR, fc.getSelectedFile().getAbsolutePath());
        s.set(IntruderSettingsPanel.LISTS, "custom");
    }

    /** The reference's Intruder menu; built afresh each time it opens, so its ticks and tab list are current. */
    @Override public JMenu[] menus() {
        JMenu menu = new JMenu("intruder");
        menu.addMenuListener(new javax.swing.event.MenuListener() {
            @Override public void menuSelected(javax.swing.event.MenuEvent e) { fillMenu(menu); }
            @Override public void menuDeselected(javax.swing.event.MenuEvent e) { }
            @Override public void menuCanceled(javax.swing.event.MenuEvent e) { }
        });
        fillMenu(menu);
        return new JMenu[]{ menu };
    }

    private void fillMenu(JMenu menu) {
        menu.removeAll();
        AttackTab cur = current();
        menu.add(item(barfsuite.ui.Lang.t("Start attack", "Iniciar ataque"), () -> { if (current() != null) startAttack(current()); }));
        menu.add(item(barfsuite.ui.Lang.t("Open saved attack", "Abrir ataque salvo"), () -> ResultsWindow.openSaved(ctx, ctx.frame())));
        menu.add(item(barfsuite.ui.Lang.t("Send to Repeater", "Enviar para o Repeater"), this::sendToRepeater));
        menu.addSeparator();
        JMenu save = sub(barfsuite.ui.Lang.t("Save attack config", "Salvar configuração de ataque"));
        save.add(item(barfsuite.ui.Lang.t("To file", "Para arquivo"), this::saveConfigToFile));
        save.add(item(barfsuite.ui.Lang.t("To configuration library", "Para a biblioteca de configurações"), this::saveConfigToLibrary));
        menu.add(save);
        JMenu load = sub(barfsuite.ui.Lang.t("Load attack config", "Carregar configuração de ataque"));
        load.add(item(barfsuite.ui.Lang.t("From file", "De arquivo"), this::loadConfigFromFile));
        load.add(item(barfsuite.ui.Lang.t("From configuration library", "Da biblioteca de configurações"), this::loadConfigFromLibrary));
        menu.add(load);
        JMenu copy = sub(barfsuite.ui.Lang.t("Copy attack config", "Copiar configuração de ataque"));
        for (AttackTab t : attackTabs()) {
            if (t == cur) continue;
            copy.add(item(barfsuite.ui.Lang.t("To tab ", "Para a aba ") + tabs.getTitleAt(tabs.indexOfComponent(t)), () -> { if (current() != null) t.applyConfig(current().config()); }));
        }
        if (copy.getItemCount() > 0) copy.addSeparator();
        copy.add(item(barfsuite.ui.Lang.t("To a new tab", "Para uma nova aba"), () -> {
            AttackTab from = current();
            if (from == null) return;
            java.util.Map<String, String> config = from.config();
            newTab(null).applyConfig(config);
        }));
        menu.add(copy);
        menu.addSeparator();
        JMenu tab = sub(barfsuite.ui.Lang.t("New tab behaviour", "Comportamento de nova aba"));
        radios(tab, IntruderSettingsPanel.NEW_TAB, "default", new String[]{ "default", "first", "last" },
                barfsuite.ui.Lang.t("Use default attack config", "Usar a config. de ataque padrão"), barfsuite.ui.Lang.t("Copy config from first tab", "Copiar config. da primeira aba"), barfsuite.ui.Lang.t("Copy config from last tab", "Copiar config. da última aba"));
        menu.add(tab);
        JMenu auto = sub(barfsuite.ui.Lang.t("Automatic payload positions", "Posições de payload automáticas"));
        radios(auto, IntruderSettingsPanel.AUTO_PLACE, "replace", new String[]{ "replace", "append" },
                barfsuite.ui.Lang.t("Replace base parameter value", "Substituir o valor do parâmetro base"), barfsuite.ui.Lang.t("Append to base parameter value", "Anexar ao valor do parâmetro base"));
        menu.add(auto);
        menu.addSeparator();
        menu.add(item(barfsuite.ui.Lang.t("Configure predefined payload lists", "Configurar listas de payloads predefinidas"), this::choosePayloadLists));
        menu.add(item(barfsuite.ui.Lang.t("Close attack results preferences", "Preferências de fechamento dos resultados de ataque"), () -> barfsuite.ui.SettingsDialog.open(
                ctx.frame() instanceof Window w ? w : null, ctx, "Intruder")));
        for (int k = 0; k < menu.getItemCount(); k++) {
            JMenuItem mi = menu.getItem(k);
            if (mi != null && cur == null && k != 1 && k < 7) mi.setEnabled(false);
        }
    }

    private void startAttack(AttackTab tab) { startAttack(tab.source()); }

    /** Start an attack from a tab's panes, or from those of an attack window being repeated. */
    private void startAttack(AttackSource tab) {
        final TargetPanel target = tab.target();
        final PositionsPanel positions = tab.positions();
        final PayloadsPanel payloads = tab.payloads();
        final OptionsPanel options = tab.options();
        final int positionCount = positions.positionCount();
        // Everything wrong with the configuration is gathered and shown at once,
        // with the choice of going back to put it right or starting regardless.
        List<String> errors = new ArrayList<>();
        if (positionCount == 0) errors.add(barfsuite.ui.Lang.t("No payload positions defined.", "Nenhuma posição de payload definida."));

        List<PayloadSet> sets = payloads.activeSets();
        // Feed the marked positions' original values to transforming payload
        // types (character and case substitution) so they have base items.
        List<String> base = originalValues(positions.markedText());
        for (PayloadSet s : sets) s.setBase(base);
        final List<List<String>> materialised = new ArrayList<>();
        final List<java.util.Map<String, String>> originalsPerSet = new ArrayList<>();
        for (int k = 0; k < sets.size(); k++) {
            try {
                PayloadSet.Materialised m = sets.get(k).materialise();
                materialised.add(m.payloads());
                originalsPerSet.add(m.originals());
                if (m.payloads().isEmpty()) errors.add(barfsuite.ui.Lang.t("Payload position ", "Posição de payload ") + (k + 1) + barfsuite.ui.Lang.t(": The payload list is empty.", ": A lista de payloads está vazia."));
            } catch (RuntimeException e) {
                // A payload source that cannot be read (a missing file, say) is a
                // configuration error like any other, shown with the rest.
                errors.add(barfsuite.ui.Lang.t("Payload position ", "Posição de payload ") + (k + 1) + ": " + e.getMessage());
                materialised.add(new ArrayList<>());
                originalsPerSet.add(java.util.Map.of());
            }
        }

        final HttpService svc = target.service();
        if (svc.host().isEmpty()) errors.add(barfsuite.ui.Lang.t("No target host is set.", "Nenhum host alvo definido."));
        if (!errors.isEmpty()) {
            if (!AttackConfigDialog.ignore(ctx.frame(), errors)) return;
            if (svc.host().isEmpty()) return;   // there is nowhere to send it
        }

        final ResponseGrep grep = options.responseGrep();
        // What each payload was before it was URL-encoded, for "Match against pre-URL-encoded payloads".
        java.util.Map<String, String> originals = new java.util.HashMap<>();
        for (java.util.Map<String, String> m : originalsPerSet) originals.putAll(m);
        grep.setOriginals(originals);
        String text = positions.markedText();
        final String marked = target.updateHostHeader() ? withHost(text, svc) : text;
        final AttackEngine.Options engineOptions = options.engineOptions();
        final boolean follow = options.followRedirects();
        final int threads = tab.threads();
        final long throttle = tab.throttle();
        final AttackType type = positions.attackType();
        final java.util.Map<String, String> config = tab.config();
        final boolean updateHost = target.updateHostHeader();
        java.util.function.Consumer<HttpMode> launch = mode -> {
            ResultsWindow window = new ResultsWindow(ctx, attackCounter.incrementAndGet(), grep, svc);
            window.setAttack(type, svc, marked, updateHost, config, this::startAttack);
            AttackEngine engine = new AttackEngine(ctx, svc, marked, type, positionCount, materialised, grep,
                    threads, follow, throttle, mode, window, engineOptions);
            window.setSaveToProject(engineOptions.saveToProject);
            window.setOnClose(engine::stop);
            window.setPauseControl(engine::setPaused);
            window.setVisible(true);
            engine.start();
        };
        // HTTP/2 is used where it is preferred and the server speaks it. Finding
        // that out means asking the server, which is not done on the event thread.
        if (!svc.secure() || !options.prefersHttp2(ctx.settings())) { launch.accept(HttpMode.HTTP_1); return; }
        Thread ask = new Thread(() -> {
            HttpMode mode = barfsuite.core.NetworkConfig.speaksHttp2(svc) ? HttpMode.HTTP_2 : HttpMode.HTTP_1;
            SwingUtilities.invokeLater(() -> launch.accept(mode));
        }, "intruder-http2-default");
        ask.setDaemon(true);
        ask.start();
    }

    /**
     * Rewrite the request's Host header so it names the target, which is what
     * "Update Host header to match target" asks for. A request with no Host
     * header gains one after the start line.
     */
    static String withHost(String marked, HttpService svc) {
        String host = svc.host() + (svc.defaultPort() ? "" : ":" + svc.port());
        String[] lines = marked.split("\r?\n", -1);
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isEmpty()) break;                     // end of the headers
            if (lines[i].regionMatches(true, 0, "Host:", 0, 5)) {
                lines[i] = "Host: " + host;
                return String.join("\r\n", lines);
            }
        }
        if (lines.length < 2) return marked;
        StringBuilder sb = new StringBuilder(lines[0]).append("\r\nHost: ").append(host);
        for (int i = 1; i < lines.length; i++) sb.append("\r\n").append(lines[i]);
        return sb.toString();
    }

    /** The original text between each marker pair, for transforming payloads. */
    private static List<String> originalValues(String markedText) {
        List<String> out = new ArrayList<>();
        String[] parts = markedText.split(String.valueOf(PositionsPanel.MARK), -1);
        for (int i = 1; i < parts.length; i += 2) out.add(parts[i]);
        return out;
    }

    // ── Agent bridge: the agent reads and drives attack tabs (EDT-safe) ──

    /** One attack tab as the agent sees it. */
    public record AgentAttack(int index, String title, String target, String attackType,
                              int positionCount, String markedRequest, List<Integer> payloadCounts,
                              List<String> config) {}

    /** The outcome of an agent-driven change. */
    public record AgentOp(boolean ok, String message) {}

    private static String clip(String s, int max) {
        if (s == null || s.length() <= max) return s;
        return s.substring(0, max) + "...[" + s.length() + " chars]";
    }

    /** Every attack tab, in order, with its request and payload summary (agent bridge). */
    public List<AgentAttack> agentAttacks() {
        return Ui.edtCall(() -> {
            List<AgentAttack> out = new ArrayList<>();
            List<AttackTab> ts = attackTabs();
            for (int i = 0; i < ts.size(); i++) {
                AttackTab t = ts.get(i);
                List<Integer> counts = new ArrayList<>();
                for (PayloadSet s : t.payloads.activeSets()) counts.add(s.count());
                List<String> cfg = new ArrayList<>();
                for (java.util.Map.Entry<String, String> e : t.config().entrySet())
                    cfg.add(e.getKey() + "=" + clip(e.getValue(), 200));
                out.add(new AgentAttack(i, tabs.getTitleAt(tabs.indexOfComponent(t)), t.target.text(),
                        t.positions.attackType().name(), t.positions.positionCount(),
                        clip(t.positions.markedText(), 16000), counts, cfg));
            }
            return out;
        });
    }

    /**
     * Configure an attack tab from the agent (EDT): marked request with § markers,
     * attack type and payload lists. {@code index} -1 opens a new tab. Payload
     * lists fill the active sets in position order as simple lists.
     */
    public AgentOp agentConfigureAttack(int index, String markedRequest, String attackType,
                                        List<List<String>> payloads) {
        return Ui.edtCall(() -> {
            AttackTab t;
            if (index < 0) {
                t = newTab(null);
            } else {
                List<AttackTab> ts = attackTabs();
                if (index >= ts.size()) return new AgentOp(false, "no attack tab " + index + " (there are " + ts.size() + ")");
                t = ts.get(index);
            }
            if (attackType != null && !attackType.isBlank()) {
                try { t.positions.setAttackType(AttackType.valueOf(attackType.trim().toUpperCase().replace(' ', '_').replace('-', '_'))); }
                catch (IllegalArgumentException e) {
                    return new AgentOp(false, "unknown attack type '" + attackType + "'; valid: "
                            + String.join(", ", java.util.Arrays.stream(AttackType.values())
                                    .map(a -> a.name().toLowerCase()).toList()));
                }
            }
            if (markedRequest != null) t.positions.setMarkedText(markedRequest);
            if (payloads != null) t.payloads.setSimplePayloads(payloads);
            t.payloads.setAttack(t.positions.attackType(), t.positions.positionCount());
            t.showPayloadPane();
            tabs.setSelectedComponent(t);
            List<Integer> counts = new ArrayList<>();
            for (PayloadSet s : t.payloads.activeSets()) counts.add(s.count());
            return new AgentOp(true, "attack tab '" + tabs.getTitleAt(tabs.indexOfComponent(t)) + "' configured: "
                    + t.positions.attackType().name().toLowerCase().replace('_', ' ') + ", "
                    + t.positions.positionCount() + " position(s), payload counts " + counts);
        });
    }

    /**
     * Launch the attack configured on a tab (agent bridge, EDT). The same checks
     * the manual start makes, but reported instead of shown as a dialog; the
     * results window that opens fills in as responses arrive.
     */
    public AgentOp agentStartAttack(int index) {
        return Ui.edtCall(() -> {
            List<AttackTab> ts = attackTabs();
            if (index < 0 || index >= ts.size()) return new AgentOp(false, "no attack tab " + index + " (there are " + ts.size() + ")");
            AttackTab t = ts.get(index);
            List<String> errors = new ArrayList<>();
            if (t.positions.positionCount() == 0) errors.add("No payload positions defined.");
            if (t.target.service().host().isEmpty()) errors.add("No target host is set.");
            int k = 1;
            for (PayloadSet s : t.payloads.activeSets()) {
                if (s.count() == 0) errors.add("Payload position " + k + ": The payload list is empty.");
                k++;
            }
            if (!errors.isEmpty()) return new AgentOp(false, String.join(" ", errors));
            tabs.setSelectedComponent(t);
            startAttack(t);
            return new AgentOp(true, "attack launched from tab '" + tabs.getTitleAt(tabs.indexOfComponent(t))
                    + "'; a results window opened - follow it with list_intruder_results");
        });
    }
}
