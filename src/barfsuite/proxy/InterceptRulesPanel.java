package barfsuite.proxy;

import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.List;

/**
 * One interception rule chain, laid out as the reference draws it: the
 * "intercept based on these rules" switch with a note when master interception
 * is off, an Add / Edit / Remove / Up / Down column at the left of the table,
 * and the chain itself across it.
 */
final class InterceptRulesPanel extends JPanel {
    public static final long serialVersionUID = 8066625668068417660L;

    private final List<ProxyRule> rules;
    private final boolean response;
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JLabel masterNote = new JLabel();

    InterceptRulesPanel(ProxyServer server, boolean response, JCheckBox on) {
        super();
        this.rules = response ? server.responseRules : server.requestRules;
        this.response = response;
        setLayout(new BorderLayout());
        setOpaque(false);

        masterNote.setFont(Ui.PLAIN.deriveFont(Font.ITALIC));
        masterNote.setForeground(Ui.ERROR_RED);
        refreshMasterNote(server);
        server.onListenersChanged(() -> refreshMasterNote(server));
        // The note is set when the settings page is built and the flag can move
        // afterwards (the Intercept tab's switch, the agent's arm), so the panel
        // re-reads it whenever it comes into view, the same reread
        // MatchReplacePanel gives its own copy of shared state.
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                refreshMasterNote(server);
            }
        });

        on.setBorder(Ui.pad(0, 2, 0, 0));
        JPanel switchRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        switchRow.setOpaque(false);
        switchRow.add(on);
        switchRow.add(Box.createHorizontalStrut(7));
        switchRow.add(masterNote);
        switchRow.setBorder(Ui.pad(2, 0, 0, 0));
        Ui.sized(switchRow, 700);

        Ui.styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        Ui.exactWidths(table, 60, 60, 96, 119, 179);
        JButton add = Ui.button("Add", "Adicionar", "Add a rule to the chain", "Adiciona uma regra à cadeia");
        JButton edit = Ui.button("Edit", "Editar", "Edit the selected rule", "Edita a regra selecionada");
        JButton remove = Ui.button("Remove", "Remover", "Delete the selected rule", "Exclui a regra selecionada");
        JButton up = Ui.button("Up", "Acima", "Evaluate the selected rule earlier", "Avalia a regra selecionada antes");
        JButton down = Ui.button("Down", "Abaixo", "Evaluate the selected rule later", "Avalia a regra selecionada depois");
        add.addActionListener(e -> {
            ProxyRule r = InterceptRuleDialog.show(this, null, response, rules.isEmpty());
            if (r != null) { rules.add(r); model.fireTableDataChanged(); }
        });
        edit.addActionListener(e -> {
            int i = table.getSelectedRow();
            if (i < 0) return;
            ProxyRule r = InterceptRuleDialog.show(this, rules.get(i), response, i == 0);
            if (r != null) { rules.set(i, r); model.fireTableRowsUpdated(i, i); }
        });
        remove.addActionListener(e -> {
            int i = table.getSelectedRow();
            if (i >= 0) { rules.remove(i); model.fireTableDataChanged(); }
        });
        up.addActionListener(e -> move(-1));
        down.addActionListener(e -> move(1));
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && table.columnAtPoint(e.getPoint()) != 0) edit.doClick();
            }
        });

        Ui.sizedAlike(87, add, edit, remove, up, down);
        add(barfsuite.ui.Sections.column(0, switchRow, barfsuite.ui.Sections.gap(8),
                barfsuite.ui.Sections.besideTable(Ui.buttonColumn(add, edit, remove, up, down),
                        barfsuite.ui.Sections.withArrow(Ui.scroll(table), 516, 150))), BorderLayout.CENTER);
    }

    /** The reference says so in red beside the switch when nothing is being held. */
    private void refreshMasterNote(ProxyServer server) {
        masterNote.setText(server.interceptingEnabled ? "" : Lang.t("Master interception is turned off", "A interceptação principal está desativada"));
    }

    private void move(int delta) {
        int i = table.getSelectedRow();
        int to = i + delta;
        if (i < 0 || to < 0 || to >= rules.size()) return;
        rules.add(to, rules.remove(i));
        model.fireTableDataChanged();
        table.setRowSelectionInterval(to, to);
    }

    private class Model extends AbstractTableModel {
    public static final long serialVersionUID = -3912836506923275377L;
        private final String[] cols = {Lang.t("Enabled", "Habilitada"), Lang.t("Operator", "Operador"), Lang.t("Match type", "Tipo de correspondência"),
                Lang.t("Relationship", "Relação"), Lang.t("Condition", "Condição")};
        @Override public int getRowCount() { return rules.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int r, int c) { return c == 0; }
        @Override public Object getValueAt(int r, int c) {
            ProxyRule rule = rules.get(r);
            return switch (c) {
                case 0 -> rule.enabled;
                // The first rule starts the chain, so it has no operator.
                case 1 -> r == 0 ? "" : Ui.sentence(rule.booleanOp);
                case 2 -> Ui.sentence(rule.matchItem);
                case 3 -> Ui.sentence(rule.relationship);
                default -> rule.condition;
            };
        }
        @Override public void setValueAt(Object v, int r, int c) {
            if (c == 0) { rules.get(r).enabled = Boolean.TRUE.equals(v); fireTableRowsUpdated(r, r); }
        }
    }
}
