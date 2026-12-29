package barfsuite.scanner;

import barfsuite.core.Debug;
import barfsuite.core.SuiteContext;
import barfsuite.engine.ZapApi;
import barfsuite.engine.ZapEngine;
import barfsuite.spider.Cdp.JsonValue;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The active scan-rule policy tab: lists ZAP's active rules and lets the tester
 * enable/disable them and set each rule's attack strength and alert threshold,
 * through ZAP's API, so the policy governs the audits the dashboard runs. Loads
 * lazily the first time it is shown.
 */
public class ActiveScanPanel extends JPanel {
    public static final long serialVersionUID = 5507460044124444134L;

    private static final String[] STRENGTHS  = {"DEFAULT", "LOW", "MEDIUM", "HIGH", "INSANE"};
    private static final String[] THRESHOLDS = {"DEFAULT", "OFF", "LOW", "MEDIUM", "HIGH"};

    private final Model model = new Model();
    private JTable table;
    private final JLabel status = Ui.label("");
    private final JLabel summary = Ui.label("");
    private ZapApi api;
    private boolean loadStarted;
    private final SuiteContext ctx;

    public ActiveScanPanel(SuiteContext ctx) {
        super(new BorderLayout());
        this.ctx = ctx;
        table = new JTable(model);
        Ui.styleTable(table);
        JComboBox<String> strengthEd = new JComboBox<>(STRENGTHS);
        strengthEd.setFont(Ui.PLAIN);
        JComboBox<String> thrEd = new JComboBox<>(THRESHOLDS);
        thrEd.setFont(Ui.PLAIN);
        table.getColumnModel().getColumn(0).setCellEditor(new DefaultCellEditor(new JCheckBox()));
        table.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(strengthEd));
        table.getColumnModel().getColumn(4).setCellEditor(new DefaultCellEditor(thrEd));
        Ui.distributeWidths(table, 60, 60, 420, 110, 110);

        JButton enableAll = Ui.button(Lang.t("Enable all", "Habilitar todas"));
        JButton disableAll = Ui.button(Lang.t("Disable all", "Desabilitar todas"));
        JButton refresh = Ui.button(Lang.t("Refresh", "Atualizar"));
        enableAll.addActionListener(e -> bulkEnabled(true));
        disableAll.addActionListener(e -> bulkEnabled(false));
        refresh.addActionListener(e -> load());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        buttons.add(enableAll); buttons.add(disableAll);
        buttons.add(new JSeparator(SwingConstants.VERTICAL));
        buttons.add(refresh); buttons.add(status);

        JTextArea note = Ui.note(Lang.t(
            "Active (attack) rules of the scan engine (OWASP ZAP). Enable the "
            + "checks an audit should run, and set each rule's attack strength (how intensively it "
            + "probes) and alert threshold. The policy applies to scans launched from the "
            + "dashboard.",
            "Regras ativas (de ataque) do mecanismo de scan (OWASP ZAP). Habilite as "
            + "verificações que um audit deve rodar e defina a intensidade de ataque de cada regra "
            + "(com quanta intensidade ela investiga) e o limiar de alerta. A política se aplica aos "
            + "scans iniciados pelo dashboard."));
        note.setBorder(Ui.pad(8, 10, 4, 10));

        JPanel head = new JPanel(new BorderLayout());
        head.add(note, BorderLayout.CENTER);
        head.add(summary, BorderLayout.EAST);

        add(head, BorderLayout.NORTH);
        // Until the engine answers, the pane says what will be listed here.
        JPanel tableCards = new JPanel(new CardLayout());
        tableCards.add(barfsuite.ui.EmptyState.of(
                Lang.t("No rules loaded yet", "Nenhuma regra carregada ainda"),
                Lang.t("The scan engine's active (attack) rules are listed here once the tab opens and the engine answers.",
                        "As regras ativas (de ataque) do mecanismo de scan aparecem aqui quando a aba é aberta e o mecanismo responde."),
                barfsuite.ui.EmptyState::openDocs), "empty");
        tableCards.add(Ui.scroll(table), "rules");
        Runnable syncRules = () -> ((CardLayout) tableCards.getLayout())
                .show(tableCards, model.getRowCount() == 0 ? "empty" : "rules");
        model.addTableModelListener(e -> syncRules.run());
        syncRules.run();
        add(tableCards, BorderLayout.CENTER);
        add(buttons, BorderLayout.SOUTH);

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0
                    && isShowing() && !loadStarted) load();
        });
    }

    private void load() {
        loadStarted = true;
        ZapEngine ze = ZapEngine.shared();
        if (ze == null || !ze.available()) {
            status.setText(Lang.t("Scan engine (ZAP) not installed. Run ./fetch-zap.sh to install it.",
                    "Mecanismo de scan (ZAP) não instalado. Execute ./fetch-zap.sh para instalá-lo."));
            return;
        }
        status.setText(Lang.t("Starting scan engine and loading active rules...",
                "Iniciando o mecanismo de scan e carregando as regras ativas..."));
        new Thread(() -> {
            try {
                ze.start();
                api = ze.api();
                List<Rule> rules = new ArrayList<>();
                for (JsonValue s : api.activeScanners()) {
                    rules.add(new Rule(
                            nz(ZapApi.str(s, "id")),
                            nz(ZapApi.str(s, "name")),
                            "true".equalsIgnoreCase(ZapApi.str(s, "enabled")),
                            nz(ZapApi.str(s, "attackStrength")),
                            nz(ZapApi.str(s, "alertThreshold"))));
                }
                SwingUtilities.invokeLater(() -> { model.setRules(rules); status.setText(""); refreshSummary(); });
            } catch (Exception ex) {
                Debug.error("active rules load failed", ex);
                SwingUtilities.invokeLater(() -> status.setText(Lang.t("Could not load the active rules from the scan engine.",
                        "Não foi possível carregar as regras ativas do mecanismo de scan.")));
            }
        }, "ascan-rules-load").start();
    }

    private void bulkEnabled(boolean on) {
        if (api == null) return;
        List<Rule> all = model.rules;
        new Thread(() -> {
            int failed = 0;
            for (Rule r : all) {
                try { api.setActiveEnabled(r.id, on); r.enabled = on; }
                catch (Exception e) { failed++; Debug.log("active rule " + r.id + " enable: " + e); }
            }
            if (failed > 0) ctx.alert("scanner", Lang.t("could not enable or disable "
                    + failed + " of " + all.size()
                    + " active rules; the engine may differ from the table",
                    "não foi possível habilitar ou desabilitar "
                    + failed + " de " + all.size()
                    + " regras ativas; o mecanismo pode diferir da tabela"));
            SwingUtilities.invokeLater(() -> { model.fireTableDataChanged(); refreshSummary(); });
        }, "ascan-bulk").start();
    }

    private void refreshSummary() {
        int total = model.getRowCount(), enabled = 0;
        for (Rule r : model.rules) if (r.enabled) enabled++;
        summary.setText(Lang.t(enabled + " of " + total + " active rules enabled   ",
                enabled + " de " + total + " regras ativas habilitadas   "));
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static final class Rule {
        final String id, name;
        boolean enabled;
        String strength, threshold;
        Rule(String id, String name, boolean enabled, String strength, String threshold) {
            this.id = id; this.name = name; this.enabled = enabled; this.strength = strength; this.threshold = threshold;
        }
    }

    private final class Model extends AbstractTableModel {
    public static final long serialVersionUID = 7589428100930306950L;
        private final String[] cols = {Lang.t("Enabled", "Habilitada"), "ID", Lang.t("Rule", "Regra"),
                Lang.t("Strength", "Intensidade"), Lang.t("Threshold", "Limiar")};
        private List<Rule> rules = new ArrayList<>();
        void setRules(List<Rule> r) { rules = r; fireTableDataChanged(); }

        @Override public int getRowCount() { return rules.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int r, int c) {
            return c == 0 || ((c == 3 || c == 4) && rules.get(r).enabled);
        }
        @Override public Object getValueAt(int r, int c) {
            Rule m = rules.get(r);
            return switch (c) { case 0 -> m.enabled; case 1 -> m.id; case 2 -> m.name; case 3 -> m.strength; default -> m.threshold; };
        }
        @Override public void setValueAt(Object v, int r, int c) {
            Rule m = rules.get(r);
            if (c == 0 && v instanceof Boolean on) {
                m.enabled = on;
                run(() -> api.setActiveEnabled(m.id, on));
                fireTableRowsUpdated(r, r); refreshSummary();
            } else if (c == 3 && v instanceof String s) {
                m.strength = s; run(() -> api.setActiveStrength(m.id, s)); fireTableRowsUpdated(r, r);
            } else if (c == 4 && v instanceof String t) {
                m.threshold = t; run(() -> api.setActiveThreshold(m.id, t)); fireTableRowsUpdated(r, r);
            }
        }
        private void run(ThrowingRunnable action) {
            if (api == null) return;
            new Thread(() -> {
                try { action.run(); }
                catch (Exception e) {
                    // The table already shows the edit; if the engine refused
                    // it, say so rather than leaving the screen asserting a
                    // state the engine never took.
                    Debug.log("active rule setting: " + e);
                    ctx.alert("scanner", Lang.t("the engine did not accept a rule "
                            + "setting; it may differ from the table",
                            "o mecanismo não aceitou uma configuração de regra; pode diferir da tabela"));
                }
            }, "ascan-set").start();
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }
}
