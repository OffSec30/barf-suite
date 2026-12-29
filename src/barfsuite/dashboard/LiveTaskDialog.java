package barfsuite.dashboard;

import barfsuite.core.ScanTask;
import barfsuite.core.SuiteContext;
import barfsuite.ui.CustomScopePanel;
import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.ResourcePoolPanel;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;

/**
 * "New live task" and "Edit live audit task": a three-step dialog (Scan
 * details, Scan configuration, Resource pool) with a left icon rail. A live
 * task watches traffic from the chosen tools and either audits it (live
 * audit) or adds what it sees to the site map (live passive crawl), within
 * Everything, the suite scope or a custom scope.
 */
public final class LiveTaskDialog extends JDialog {
    public static final long serialVersionUID = -2246598399485615576L;

    /** What the dialog collected. */
    public record Result(boolean passiveCrawl, boolean proxy, boolean repeater, boolean intruder,
                         String scopeMode, barfsuite.core.Scope customScope, boolean dedupe,
                         barfsuite.engine.ScanConfig config, String configName, String passiveSummary,
                         barfsuite.core.ResourcePool pool) {
        public String title() {
            String tools = (proxy ? "Proxy" : "") + (repeater ? (proxy ? ", " : "") + "Repeater" : "")
                    + (intruder ? ((proxy || repeater) ? ", " : "") + "Intruder" : "");
            if (tools.isEmpty()) tools = Lang.t("no tools", "nenhuma ferramenta");
            String where = switch (scopeMode) {
                case "suite" -> Lang.t("in-scope traffic", "tráfego no escopo");
                case "custom" -> Lang.t("custom scope", "escopo personalizado");
                default -> Lang.t("all traffic", "todo o tráfego");
            };
            return (passiveCrawl ? Lang.t("Live passive crawl from ", "Crawl passivo ao vivo de ")
                                 : Lang.t("Live audit from ", "Audit ao vivo de "))
                    + tools + " (" + where + ")";
        }
        public String configuration() {
            if (passiveCrawl) return Lang.t("Live passive crawl", "Crawl passivo ao vivo");
            // Preset names are keys ("Custom" comparisons); only "custom" reads as a word.
            String checks = Lang.t("Audit checks", "Verificações de audit");
            String name = configName.equals("Custom") ? Lang.t("custom", "custom") : configName.toLowerCase();
            return checks + " - " + name;
        }
    }

    private static final String[] STEPS = {"Scan details", "Scan configuration", "Resource pool"};
    /** The step names as the rail shows them (STEPS stay the card keys). */
    private static final String[] STEP_TITLES = {Lang.t("Scan details", "Detalhes do scan"),
            Lang.t("Scan configuration", "Configuração do scan"), Lang.t("Resource pool", "Pool de recursos")};
    private static final String[] ICONS = {"details", "config", "pool"};

    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final JToggleButton[] rail = new JToggleButton[STEPS.length];
    private int step;
    private boolean saved;

    /** Predefined shortcuts: the English entry is the key, the pair is what the combo shows. */
    private static final String[][] PREDEFINED = {
            {"Choose predefined task...", "Escolher tarefa predefinida..."},
            {"Live audit from Proxy (all traffic)", "Audit ao vivo do Proxy (todo o tráfego)"},
            {"Live audit from Proxy (in-scope)", "Audit ao vivo do Proxy (no escopo)"},
            {"Live passive crawl from Proxy (all traffic)", "Crawl passivo ao vivo do Proxy (todo o tráfego)"},
            {"Live passive crawl from Proxy (in-scope)", "Crawl passivo ao vivo do Proxy (no escopo)"}};
    private final JRadioButton typeAudit = Ui.radio("Live audit", "Audit ao vivo", true);
    private final JRadioButton typeCrawl = Ui.radio("Live passive crawl", "Crawl passivo ao vivo", false);
    private final JComboBox<String> predefined = Ui.combo(java.util.Arrays.stream(PREDEFINED)
            .map(p -> Lang.t(p[0], p[1])).toArray(String[]::new));
    private final JCheckBox toolProxy = Ui.check("Proxy", false);
    private final JCheckBox toolRepeater = Ui.check("Repeater", false);
    private final JCheckBox toolIntruder = Ui.check("Intruder", false);
    private final JRadioButton scopeEverything = Ui.radio("Everything", "Tudo", true);
    private final JRadioButton scopeSuite = Ui.radio("Suite scope", "Escopo da suíte", false);
    private final JRadioButton scopeCustom = Ui.radio("Custom scope", "Escopo personalizado", false);
    private final JCheckBox dedupe = Ui.check("Ignore duplicate items based on URL and parameter names",
            "Ignorar itens duplicados com base na URL e nos nomes de parâmetros", false);
    private final ScanConfigPanel auditConfig = new ScanConfigPanel(ScanConfigPanel.Mode.AUDIT);
    private final ScanConfigPanel crawlConfig = new ScanConfigPanel(ScanConfigPanel.Mode.PASSIVE_CRAWL);
    private final CardLayout configCards = new CardLayout();
    private final JPanel configBody = new JPanel(configCards);
    private final ResourcePoolPanel pool = new ResourcePoolPanel();
    private final CustomScopePanel customScope;
    private JButton prevButton, nextButton;

    /**
     * @param editing an existing task to edit, or null for a new one
     * @param previous the configuration the task already runs with (what the
     *        dashboard stored when the task was created or last edited), or
     *        null for a new task or a default task never edited
     */
    public LiveTaskDialog(SuiteContext ctx, Frame owner, ScanTask editing, Result previous) {
        super(owner, editing == null ? Lang.t("New live task", "Nova tarefa ao vivo")
                : (editing.type() == ScanTask.Type.LIVE_PASSIVE ? Lang.t("Edit live audit task", "Editar tarefa de audit ao vivo")
                        : Lang.t("Edit live task", "Editar tarefa ao vivo")), true);

        // A custom scope being edited comes back with its saved include AND
        // exclude prefixes. Advanced rules are the one thing with no way back
        // into the panel (they would need a rule-table prefill), so they are
        // not restored (the scope keeps matching while the task runs, only a
        // re-edit starts without them).
        customScope = new CustomScopePanel(previousPrefixes(previous));
        customScope.excludePrefill(previousExcludePrefixes(previous));

        content.add(buildDetails(editing), STEPS[0]);
        content.add(buildConfig(), STEPS[1]);
        // A new live audit starts with no configuration chosen, as a new scan does: none is assumed.
        if (editing == null) auditConfig.requireChoice();
        content.add(stepPanel(Lang.t("Resource pool", "Pool de recursos"),
                Lang.t("Specify the resources the task may use.", "Especifique os recursos que a tarefa pode usar."), pool), STEPS[2]);

        setLayout(new BorderLayout());
        add(buildRail(), BorderLayout.WEST);
        add(content, BorderLayout.CENTER);
        add(buildButtons(editing), BorderLayout.SOUTH);
        selectStep(0);
        // Width and height follow the interface font, as the scan wizard's do.
        setSize(980 + 70 * Ui.fontGrowth(), 700 + 40 * Ui.fontGrowth());
addWindowListener(new java.awt.event.WindowAdapter() {
    @Override public void windowOpened(java.awt.event.WindowEvent e) {
        Ui.clampToWorkArea(e.getWindow());
    }
});
        setLocationRelativeTo(owner);

        if (editing != null) {
            // An existing task's type cannot change. Select the radio the task's
            // type names BEFORE disabling them: the audit radio starts selected,
            // so leaving it alone would silently turn a saved passive crawl into
            // a live audit on the next save. New scan wizard mapping: a crawl
            // task is LIVE_ACTIVE, a live audit is LIVE_PASSIVE.
            (editing.type() == ScanTask.Type.LIVE_ACTIVE ? typeCrawl : typeAudit).setSelected(true);
            syncType();
            typeAudit.setEnabled(false); typeCrawl.setEnabled(false);
            // Everything else pre-loads from the stored configuration, never
            // from the title: a renamed task keeps its tools, scope and dedupe
            // through an edit. A task never edited (a default live task) starts
            // from what it actually runs with: the Proxy, all traffic, dedupe on.
            if (previous != null) {
                toolProxy.setSelected(previous.proxy());
                toolRepeater.setSelected(previous.repeater());
                toolIntruder.setSelected(previous.intruder());
                switch (previous.scopeMode()) {
                    case "suite" -> scopeSuite.setSelected(true);
                    case "custom" -> scopeCustom.setSelected(true);
                    default -> scopeEverything.setSelected(true);
                }
                dedupe.setSelected(previous.dedupe());
                // The audit setup travels with the task: an edit without this
                // would silently discard the configuration (and a "Custom"
                // one could never come back). The preset name reads back as
                // "Custom" when the panel cannot match it - the values survive.
                if (previous.config() != null) auditConfig.apply(previous.config());
            } else {
                toolProxy.setSelected(true);
                dedupe.setSelected(true);
            }
        }
    }

    /** The stored custom scope's include prefixes as prefill lines for the panel. */
    private static String previousPrefixes(Result previous) {
        if (previous == null || previous.customScope() == null) return "";
        StringBuilder b = new StringBuilder();
        for (barfsuite.core.Scope.Rule r : previous.customScope().include())
            if (r.isPrefix() && r.enabled && r.prefix != null) b.append(r.prefix).append('\n');
        return b.toString().strip();
    }

    /** The stored custom scope's exclude prefixes, the same way, for the excludes tab. */
    private static String previousExcludePrefixes(Result previous) {
        if (previous == null || previous.customScope() == null) return "";
        StringBuilder b = new StringBuilder();
        for (barfsuite.core.Scope.Rule r : previous.customScope().exclude())
            if (r.isPrefix() && r.enabled && r.prefix != null) b.append(r.prefix).append('\n');
        return b.toString().strip();
    }

    public boolean saved() { return saved; }

    public Result result() {
        return new Result(typeCrawl.isSelected(), toolProxy.isSelected(), toolRepeater.isSelected(), toolIntruder.isSelected(),
                scopeEverything.isSelected() ? "everything" : scopeSuite.isSelected() ? "suite" : "custom",
                scopeCustom.isSelected() ? customScope.scope() : null, dedupe.isSelected(),
                auditConfig.config(), auditConfig.presetName(), crawlConfig.passiveCrawlSummary(), pool.selected());
    }

    private JComponent buildDetails(ScanTask editing) {
        ButtonGroup types = new ButtonGroup();
        types.add(typeAudit); types.add(typeCrawl);
        ButtonGroup scopes = new ButtonGroup();
        scopes.add(scopeEverything); scopes.add(scopeSuite); scopes.add(scopeCustom);

        predefined.addActionListener(e -> {
            // The shortcut is told by its key, not by the translated text shown.
            int i = predefined.getSelectedIndex();
            if (i <= 0) return;
            String p = PREDEFINED[i][0];
            boolean crawl = p.startsWith("Live passive crawl");
            typeCrawl.setSelected(crawl);
            typeAudit.setSelected(!crawl);
            toolProxy.setSelected(true);
            (p.endsWith("(in-scope)") ? scopeSuite : scopeEverything).setSelected(true);
            syncType();
        });
        typeAudit.addItemListener(e -> syncType());

        JPanel typeRow = new JPanel(new BorderLayout());
        typeRow.setOpaque(false);
        typeRow.add(Ui.row(typeAudit, Box.createHorizontalStrut(18), typeCrawl), BorderLayout.WEST);
        typeRow.add(predefined, BorderLayout.EAST);

        customScope.setVisible(false);
        scopeCustom.addItemListener(e -> { customScope.setVisible(scopeCustom.isSelected()); content.revalidate(); });

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        left(body, Ui.bold("Task type", "Tipo de tarefa"));
        left(body, typeRow);
        body.add(Box.createVerticalStrut(14));
        left(body, Ui.bold("Tools scope", "Escopo de ferramentas"));
        left(body, Ui.note(Lang.t("Monitor traffic from these tools.", "Monitore o tráfego destas ferramentas.")));
        left(body, Ui.row(toolProxy, toolRepeater, toolIntruder));
        body.add(Box.createVerticalStrut(14));
        left(body, Ui.bold("URL scope", "Escopo de URLs"));
        left(body, Ui.row(scopeEverything, scopeSuite, scopeCustom));
        left(body, customScope);
        body.add(Box.createVerticalStrut(14));
        left(body, Ui.bold("Deduplication", "Deduplicação"));
        left(body, dedupe);
        return stepPanel(Lang.t("Scan details", "Detalhes do scan"),
                Lang.t("Select the tools and URL scope the live task monitors.",
                        "Selecione as ferramentas e o escopo de URLs que a tarefa ao vivo monitora."), Ui.scroll(body));
    }

    private void syncType() {
        configCards.show(configBody, typeCrawl.isSelected() ? "crawl" : "audit");
    }

    private JComponent buildConfig() {
        configBody.setOpaque(false);
        configBody.add(auditConfig, "audit");
        configBody.add(crawlConfig, "crawl");
        return stepPanel(Lang.t("Scan configuration", "Configuração do scan"),
                Lang.t("Select the configuration the live task runs with.",
                        "Selecione a configuração com que a tarefa ao vivo roda."), configBody);
    }

    private static void left(JPanel body, JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (c instanceof JTextArea ta) Ui.sizeNote(ta, 600);
        body.add(c);
    }

    private JComponent stepPanel(String title, String subtitle, JComponent body) {
        JPanel p = new JPanel(new BorderLayout(0, 10));
        p.setBackground(Theme.BG);
        p.setBorder(Ui.pad(16, 20, 16, 20));
        JPanel titles = new JPanel(new BorderLayout());
        titles.setOpaque(false);
        titles.add(Ui.heading(title), BorderLayout.NORTH);
        titles.add(Ui.note(subtitle), BorderLayout.CENTER);
        p.add(titles, BorderLayout.NORTH);
        p.add(body, BorderLayout.CENTER);
        return p;
    }

    private JComponent buildRail() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Theme.SURFACE);
        p.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Ui.GRID));
        ButtonGroup g = new ButtonGroup();
        for (int i = 0; i < STEPS.length; i++) {
            final int idx = i;
            JToggleButton b = new JToggleButton("<html><div style='text-align:center'>" + STEP_TITLES[i].replace(" ", "<br>") + "</div></html>");
            b.setFont(Ui.PLAIN); b.setFocusable(false); b.setContentAreaFilled(false); b.setOpaque(true);
            b.setBackground(Theme.SURFACE);
            b.setHorizontalTextPosition(SwingConstants.CENTER); b.setVerticalTextPosition(SwingConstants.BOTTOM);
            b.setBorder(Ui.pad(12, 14, 12, 14));
            b.setAlignmentX(Component.CENTER_ALIGNMENT);
            b.setMaximumSize(new Dimension(150, Math.max(80, b.getPreferredSize().height)));
            b.addActionListener(e -> selectStep(idx));
            g.add(b);
            rail[i] = b;
            p.add(b);
        }
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.add(p, BorderLayout.NORTH);
        wrap.setBackground(Theme.SURFACE);
        wrap.setPreferredSize(new Dimension(152 + 8 * Ui.fontGrowth(), 10));
        return wrap;
    }

    private void selectStep(int i) {
        step = Math.max(0, Math.min(STEPS.length - 1, i));
        for (int k = 0; k < rail.length; k++) {
            boolean on = k == step;
            rail[k].setSelected(on);
            rail[k].setBackground(on ? Ui.ACCENT : Theme.SURFACE);
            rail[k].setForeground(on ? Color.WHITE : Theme.TEXT);
            rail[k].setIcon(NewScanWizard.railIcon(ICONS[k], on ? Color.WHITE : Theme.MUTED));
        }
        cards.show(content, STEPS[step]);
        prevButton.setEnabled(step > 0);
        nextButton.setEnabled(step < STEPS.length - 1);
    }

    private JComponent buildButtons(ScanTask editing) {
        JButton help = Glyphs.button(Glyphs.help(), Lang.t("About live tasks", "Sobre tarefas ao vivo"), () -> JOptionPane.showMessageDialog(this,
                Lang.t("A live task monitors traffic from the selected tools in real time.\nA live audit runs checks on that traffic; "
              + "a live passive crawl adds discovered items to the site map.",
                            "Uma tarefa ao vivo monitora em tempo real o tráfego das ferramentas selecionadas.\n"
                            + "Um audit ao vivo roda verificações nesse tráfego; um crawl passivo ao vivo adiciona "
                            + "os itens descobertos ao mapa de sites."),
                Lang.t("Live task", "Tarefa ao vivo"), JOptionPane.INFORMATION_MESSAGE));
        JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        prevButton = Ui.button(Lang.t("← Previous", "← Anterior"));
        nextButton = Ui.button(Lang.t("Next →", "Avançar →"));
        JButton save = Ui.primaryButton(Lang.t("Save", "Salvar"),
                Lang.t(editing == null ? "Create the live task" : "Save the changes",
                        editing == null ? "Cria a tarefa ao vivo" : "Salva as alterações"));
        cancel.addActionListener(e -> { saved = false; dispose(); });
        // Escape abandons the task without saving, as Cancel does.
        getRootPane().registerKeyboardAction(e -> { saved = false; dispose(); },
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        prevButton.addActionListener(e -> selectStep(step - 1));
        nextButton.addActionListener(e -> selectStep(step + 1));
        save.addActionListener(e -> {
            if (!toolProxy.isSelected() && !toolRepeater.isSelected() && !toolIntruder.isSelected()) {
                selectStep(0);
                JOptionPane.showMessageDialog(this, Lang.t("Select at least one tool to monitor.",
                        "Selecione ao menos uma ferramenta para monitorar."), getTitle(), JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (scopeCustom.isSelected() && customScope.isEmpty()) {
                selectStep(0);
                JOptionPane.showMessageDialog(this, Lang.t("Add at least one URL prefix to the custom scope.",
                        "Adicione ao menos um prefixo de URL ao escopo personalizado."), getTitle(), JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (!typeCrawl.isSelected() && !auditConfig.chosen()) {
                selectStep(1);
                JOptionPane.showMessageDialog(this, Lang.t("Select a scan configuration.",
                        "Selecione uma configuração de scan."), getTitle(), JOptionPane.WARNING_MESSAGE);
                return;
            }
            saved = true;
            dispose();
        });
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Ui.GRID));
        JPanel l = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); l.add(help);
        JPanel r = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6)); r.add(cancel); r.add(prevButton); r.add(nextButton); r.add(save);
        bar.add(l, BorderLayout.WEST); bar.add(r, BorderLayout.EAST);
        // Enter means Save: it validates (tools, scope, configuration) and
        // walks the operator to whatever step it needs; ESC stays Cancel.
        getRootPane().setDefaultButton(save);
        return bar;
    }
}
