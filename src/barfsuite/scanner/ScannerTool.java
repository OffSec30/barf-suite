package barfsuite.scanner;

import barfsuite.core.Debug;
import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.engine.ZapApi;
import barfsuite.engine.ZapEngine;
import barfsuite.spider.Cdp.JsonValue;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The passive scan-rule tab.
 *
 * <p>Barf Suite no longer runs its own detection; the scan engine is OWASP ZAP.
 * This tab lists ZAP's passive rules and configures them, enable/disable and
 * alert threshold, through ZAP's API, so the changes govern the engine that
 * actually performs the scans. It loads lazily the first time the tab is opened,
 * starting the engine if needed.
 */
public class ScannerTool implements ToolModule {

    private static final String[] THRESHOLDS = {"DEFAULT", "OFF", "LOW", "MEDIUM", "HIGH"};

    private SuiteContext ctx;
    private ZapApi api;
    private RuleTableModel model;
    private JTable table;
    private JTextField filterField;
    private JLabel summary;
    private JLabel status;
    private TableRowSorter<RuleTableModel> sorter;
    private boolean loadStarted;

    @Override public String name() { return "scanner"; }
    @Override public boolean alwaysTabbed() { return true; }

    @Override public void init(SuiteContext ctx) { this.ctx = ctx; }

    @Override public Tab[] tabs() {
        return new Tab[]{
            new Tab(Lang.t("passive", "Passiva"), buildRules()),
            new Tab(Lang.t("active policy", "Política ativa"), new ActiveScanPanel(ctx))
        };
    }

    private JComponent buildRules() {
        model = new RuleTableModel();
        table = new JTable(model);
        Ui.styleTable(table);
        table.setRowHeight(Math.max(table.getRowHeight(), Ui.tall(20)));
        sorter = new barfsuite.ui.NumberSorter<>(model);
        table.setRowSorter(sorter);

        table.getColumnModel().getColumn(0).setCellEditor(new DefaultCellEditor(new JCheckBox()));
        JComboBox<String> thr = new JComboBox<>(THRESHOLDS);
        thr.setFont(Ui.PLAIN);
        table.getColumnModel().getColumn(4).setCellEditor(new DefaultCellEditor(thr));

        // Grey out a rule's row when it is switched off, so state reads at a glance.
        DefaultTableCellRenderer dim = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v,
                    boolean sel, boolean focus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, v, sel, focus, row, col);
                boolean on = model.ruleAt(t.convertRowIndexToModel(row)).enabled;
                if (!sel) c.setForeground(on ? barfsuite.ui.Theme.TEXT : barfsuite.ui.Theme.MUTED);
                return c;
            }
        };
        for (int col : new int[]{1, 2, 3}) table.getColumnModel().getColumn(col).setCellRenderer(dim);
        Ui.distributeWidths(table, 60, 60, 430, 110, 110);

        filterField = Ui.field("");
        filterField.getDocument().addDocumentListener(new SimpleDoc(this::applyFilter));
        summary = Ui.label("");
        status = Ui.label("");

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);
        top.setBorder(Ui.pad(8, 10, 8, 10));
        JPanel left = Ui.row(Ui.label(Lang.t("Filter:", "Filtro:")), filterField,
                Ui.button(Lang.t("Clear", "Limpar"),
                        Lang.t("Clear the filter and show all rules", "Limpa o filtro e mostra todas as regras")));
        ((JButton) left.getComponent(2)).addActionListener(e -> { filterField.setText(""); applyFilter(); });
        top.add(left, BorderLayout.WEST);
        top.add(summary, BorderLayout.EAST);

        JButton enableAll  = Ui.button(Lang.t("Enable all", "Habilitar todas"),
                Lang.t("Enable all rules matching the current filter", "Habilita todas as regras que correspondem ao filtro atual"));
        JButton disableAll = Ui.button(Lang.t("Disable all", "Desabilitar todas"),
                Lang.t("Disable all rules matching the current filter", "Desabilita todas as regras que correspondem ao filtro atual"));
        JButton setLow     = Ui.button(Lang.t("Threshold low", "Limiar baixo"),
                Lang.t("Report on weaker evidence, more false positives", "Reporta sobre evidências mais fracas, mais falsos positivos"));
        JButton setMed     = Ui.button(Lang.t("Threshold medium", "Limiar médio"),
                Lang.t("The balanced setting", "A configuração equilibrada"));
        JButton setHigh    = Ui.button(Lang.t("Threshold high", "Limiar alto"),
                Lang.t("Report only on strong evidence, more false negatives", "Reporta apenas sobre evidências fortes, mais falsos negativos"));
        JButton setDef     = Ui.button(Lang.t("Threshold default", "Limiar padrão"),
                Lang.t("Use each rule's own default", "Usa o padrão de cada regra"));
        JButton refresh    = Ui.button(Lang.t("Refresh", "Atualizar"),
                Lang.t("Reload the rules from the engine", "Recarrega as regras do mecanismo"));

        enableAll.addActionListener(e -> bulkEnabled(true));
        disableAll.addActionListener(e -> bulkEnabled(false));
        setLow.addActionListener(e -> bulkThreshold("LOW"));
        setMed.addActionListener(e -> bulkThreshold("MEDIUM"));
        setHigh.addActionListener(e -> bulkThreshold("HIGH"));
        setDef.addActionListener(e -> bulkThreshold("DEFAULT"));
        refresh.addActionListener(e -> load());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        buttons.setOpaque(false);
        buttons.setBorder(Ui.pad(0, 10, 8, 10));
        buttons.add(enableAll);
        buttons.add(disableAll);
        buttons.add(new JSeparator(SwingConstants.VERTICAL));
        buttons.add(setLow);
        buttons.add(setMed);
        buttons.add(setHigh);
        buttons.add(setDef);
        buttons.add(new JSeparator(SwingConstants.VERTICAL));
        buttons.add(refresh);

        JTextArea note = Ui.note(Lang.t(
            "Passive rules of the scan engine (OWASP ZAP). Disable a rule when it "
            + "is not relevant, or adjust its alert threshold: low reports on weaker evidence and "
            + "finds more at the cost of false positives, high reports only on strong evidence. "
            + "Changes apply to the engine that runs your scans.",
            "Regras passivas do mecanismo de scan (OWASP ZAP). Desabilite uma regra quando ela "
            + "não for relevante ou ajuste o limiar de alerta dela: o limiar baixo reporta sobre "
            + "evidências mais fracas e encontra mais, ao custo de falsos positivos; o alto reporta "
            + "apenas sobre evidências fortes. As mudanças se aplicam ao mecanismo que roda seus scans."));
        note.setBorder(Ui.pad(0, 10, 4, 10));

        JPanel head = new JPanel();
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        head.setOpaque(false);
        head.add(note);
        head.add(top);
        JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 2));
        statusRow.setOpaque(false);
        statusRow.add(status);
        head.add(statusRow);

        JPanel root = new JPanel(new BorderLayout());
        root.add(head, BorderLayout.NORTH);
        // Until the engine answers, the pane says what will be listed here.
        JPanel tableCards = new JPanel(new CardLayout());
        tableCards.add(barfsuite.ui.EmptyState.of(
                Lang.t("No rules loaded yet", "Nenhuma regra carregada ainda"),
                Lang.t("The scan engine's passive rules are listed here once the tab opens and the engine answers.",
                        "As regras passivas do mecanismo de scan aparecem aqui quando a aba é aberta e o mecanismo responde."),
                barfsuite.ui.EmptyState::openDocs), "empty");
        tableCards.add(Ui.scroll(table), "rules");
        Runnable syncRules = () -> ((CardLayout) tableCards.getLayout())
                .show(tableCards, model.getRowCount() == 0 ? "empty" : "rules");
        model.addTableModelListener(e -> syncRules.run());
        syncRules.run();
        root.add(tableCards, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);

        // Load lazily: only when the tab is first shown, so merely launching the
        // app does not spin up the engine.
        root.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0
                    && root.isShowing() && !loadStarted) {
                load();
            }
        });
        return root;
    }

    /** Ensure the engine is up and load its passive rules, off the EDT. */
    private void load() {
        loadStarted = true;
        ZapEngine ze = ZapEngine.shared();
        if (ze == null || !ze.available()) {
            status.setText(Lang.t("Scan engine (ZAP) not installed. Run ./fetch-zap.sh to install it.",
                    "Mecanismo de scan (ZAP) não instalado. Execute ./fetch-zap.sh para instalá-lo."));
            return;
        }
        status.setText(Lang.t("Starting scan engine and loading rules...",
                "Iniciando o mecanismo de scan e carregando as regras..."));
        new Thread(() -> {
            try {
                ze.start();
                api = ze.api();
                List<Rule> rules = new ArrayList<>();
                for (JsonValue s : api.passiveScanners()) {
                    rules.add(new Rule(
                            toInt(ZapApi.str(s, "id")),
                            nz(ZapApi.str(s, "name")),
                            nz(ZapApi.str(s, "quality")),
                            "true".equalsIgnoreCase(ZapApi.str(s, "enabled")),
                            nz(ZapApi.str(s, "alertThreshold"))));
                }
                SwingUtilities.invokeLater(() -> {
                    model.setRules(rules);
                    status.setText("");
                    refreshSummary();
                });
            } catch (Exception ex) {
                Debug.error("passive rules load failed", ex);
                SwingUtilities.invokeLater(() ->
                        status.setText(Lang.t("Could not load the rules from the scan engine.",
                                "Não foi possível carregar as regras do mecanismo de scan.")));
            }
        }, "pscan-rules-load").start();
    }

    private void bulkEnabled(boolean on) {
        if (api == null) return;
        List<Rule> visible = visibleRules();
        new Thread(() -> {
            int failed = 0;
            for (Rule r : visible) {
                try { api.setPassiveEnabled(String.valueOf(r.id), on); r.enabled = on; }
                catch (Exception e) { failed++; Debug.log("passive rule " + r.id + " enable: " + e); }
            }
            reportApplyFailures(Lang.t("enabling or disabling passive rules",
                    "a habilitação ou desabilitação de regras passivas"), failed, visible.size());
            SwingUtilities.invokeLater(() -> { model.fireTableDataChanged(); refreshSummary(); });
        }, "pscan-bulk").start();
    }

    private void bulkThreshold(String t) {
        if (api == null) return;
        List<Rule> visible = visibleRules();
        new Thread(() -> {
            int failed = 0;
            for (Rule r : visible) {
                try { api.setPassiveThreshold(String.valueOf(r.id), t); r.threshold = t; }
                catch (Exception e) { failed++; Debug.log("passive rule " + r.id + " threshold: " + e); }
            }
            reportApplyFailures(Lang.t("setting passive rule thresholds",
                    "a definição dos limiares das regras passivas"), failed, visible.size());
            SwingUtilities.invokeLater(() -> model.fireTableDataChanged());
        }, "pscan-bulk").start();
    }

    /**
     * The table shows what the engine accepted. When part of a change could
     * not be applied, say so once rather than leaving the mismatch between
     * the screen and the engine unexplained.
     */
    private void reportApplyFailures(String what, int failed, int total) {
        if (failed > 0 && ctx != null) {
            ctx.alert("scanner", Lang.t("could not apply " + what + " to " + failed
                    + " of " + total + " rules; the engine may differ from the table",
                    "não foi possível aplicar " + what + " em " + failed
                    + " de " + total + " regras; o mecanismo pode diferir da tabela"));
        }
    }

    /** A single rule edit the engine refused; the table may now show a state
     *  the engine never took, so the failure is surfaced, not swallowed. */
    private void ruleApplyFailed(String rule, String what, Exception e) {
        Debug.log(rule + " " + what + ": " + e);
        if (ctx != null) ctx.alert("scanner", Lang.t("the engine did not accept the "
                + what + " for " + rule + "; it may differ from the table",
                "o mecanismo não aceitou " + what + " para " + rule + "; pode diferir da tabela"));
    }

    private List<Rule> visibleRules() {
        List<Rule> out = new ArrayList<>();
        if (table == null) return out;
        for (int vr = 0; vr < table.getRowCount(); vr++) {
            out.add(model.ruleAt(table.convertRowIndexToModel(vr)));
        }
        return out;
    }

    private void applyFilter() {
        String text = filterField.getText().trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            sorter.setRowFilter(null);
        } else {
            sorter.setRowFilter(new RowFilter<RuleTableModel, Integer>() {
                @Override public boolean include(Entry<? extends RuleTableModel, ? extends Integer> e) {
                    Rule r = model.ruleAt(e.getIdentifier());
                    return r.name.toLowerCase(Locale.ROOT).contains(text)
                            || String.valueOf(r.id).contains(text)
                            || r.quality.toLowerCase(Locale.ROOT).contains(text);
                }
            });
        }
        refreshSummary();
    }

    private void refreshSummary() {
        if (summary == null) return;
        int total = model.getRowCount();
        int enabled = 0;
        for (int i = 0; i < total; i++) if (model.ruleAt(i).enabled) enabled++;
        int shown = table == null ? total : table.getRowCount();
        summary.setText(Lang.t(enabled + " of " + total + " rules enabled"
                        + (shown != total ? ", " + shown + " shown" : ""),
                enabled + " de " + total + " regras habilitadas"
                        + (shown != total ? ", " + shown + " exibidas" : "")));
    }

    private static int toInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return -1; } }
    private static String nz(String s) { return s == null ? "" : s; }

    /** One passive rule's current state on the engine. */
    private static final class Rule {
        final int id;
        final String name;
        final String quality;
        boolean enabled;
        String threshold;   // DEFAULT, OFF, LOW, MEDIUM, HIGH
        Rule(int id, String name, String quality, boolean enabled, String threshold) {
            this.id = id; this.name = name; this.quality = quality;
            this.enabled = enabled; this.threshold = threshold;
        }
    }

    private final class RuleTableModel extends AbstractTableModel {
    public static final long serialVersionUID = -3208131919378708680L;
        private final String[] cols = {Lang.t("Enabled", "Habilitada"), "ID", Lang.t("Rule", "Regra"),
                Lang.t("Quality", "Qualidade"), Lang.t("Threshold", "Limiar")};
        private List<Rule> rules = new ArrayList<>();

        void setRules(List<Rule> r) { this.rules = r; fireTableDataChanged(); }
        Rule ruleAt(int row) { return rules.get(row); }

        @Override public int getRowCount()    { return rules.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }

        @Override public Class<?> getColumnClass(int c) {
            return switch (c) { case 0 -> Boolean.class; case 1 -> Integer.class; default -> String.class; };
        }

        @Override public boolean isCellEditable(int r, int c) {
            return c == 0 || (c == 4 && rules.get(r).enabled);
        }

        @Override public Object getValueAt(int r, int c) {
            Rule m = rules.get(r);
            return switch (c) {
                case 0 -> m.enabled;
                case 1 -> m.id;
                case 2 -> m.name;
                case 3 -> m.quality;
                default -> m.threshold;
            };
        }

        @Override public void setValueAt(Object v, int r, int c) {
            Rule m = rules.get(r);
            if (c == 0 && v instanceof Boolean on) {
                m.enabled = on;
                final int id = m.id;
                new Thread(() -> {
                    try { api.setPassiveEnabled(String.valueOf(id), on); }
                    catch (Exception e) { ruleApplyFailed(Lang.t("passive rule " + id, "regra passiva " + id),
                            Lang.t("enable", "a habilitação"), e); }
                }, "pscan-set").start();
                fireTableRowsUpdated(r, r);
                refreshSummary();
            } else if (c == 4 && v instanceof String t) {
                m.threshold = t;
                final int id = m.id;
                new Thread(() -> {
                    try { api.setPassiveThreshold(String.valueOf(id), t); }
                    catch (Exception e) { ruleApplyFailed(Lang.t("passive rule " + id, "regra passiva " + id),
                            Lang.t("threshold", "o limiar"), e); }
                }, "pscan-set").start();
                fireTableRowsUpdated(r, r);
            }
        }
    }

    private static final class SimpleDoc implements javax.swing.event.DocumentListener {
        private final Runnable action;
        SimpleDoc(Runnable action) { this.action = action; }
        @Override public void insertUpdate(javax.swing.event.DocumentEvent e)  { action.run(); }
        @Override public void removeUpdate(javax.swing.event.DocumentEvent e)  { action.run(); }
        @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { action.run(); }
    }
}
