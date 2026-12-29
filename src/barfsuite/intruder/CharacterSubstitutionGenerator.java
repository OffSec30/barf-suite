package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Generates leet-style variants of each base item by substituting single
 * characters according to a table of from &gt; to rules.
 */
class CharacterSubstitutionGenerator extends AbstractGenerator {

    private static final String[][] DEFAULTS = {
            {"a", "4"}, {"b", "8"}, {"e", "3"}, {"g", "6"},
            {"i", "1"}, {"o", "0"}, {"s", "5"}, {"t", "7"}, {"z", "2"}
    };

    private final DefaultTableModel model = new DefaultTableModel(new Object[]{barfsuite.ui.Lang.t("from", "de"), barfsuite.ui.Lang.t("to", "para")}, 0);
    private final JTable table = new JTable(model);
    private final JPanel panel;

    CharacterSubstitutionGenerator() {
        for (String[] d : DEFAULTS) model.addRow(d);
        Ui.styleTable(table);
        Ui.setWidths(table, 120, 120);
        model.addTableModelListener(e -> fire());

        JScrollPane sp = Ui.scroll(table);
        sp.setPreferredSize(new Dimension(260, 150));

        JButton add    = Ui.button(barfsuite.ui.Lang.t("add", "adicionar"));
        JButton delete = Ui.button(barfsuite.ui.Lang.t("delete", "excluir"));
        JButton clear  = Ui.button(barfsuite.ui.Lang.t("clear", "limpar"));
        add.addActionListener(e -> { model.addRow(new Object[]{"", ""}); });
        delete.addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            for (int i = rows.length - 1; i >= 0; i--) model.removeRow(rows[i]);
            fire();
        });
        clear.addActionListener(e -> { model.setRowCount(0); fire(); });

        panel = new JPanel(new BorderLayout(8, 4));
        panel.setOpaque(false);
        panel.add(sp, BorderLayout.CENTER);
        panel.add(Ui.buttonColumn(add, delete, clear), BorderLayout.EAST);
    }

    private Map<Character, Character> rules() {
        Map<Character, Character> m = new HashMap<>();
        for (int i = 0; i < model.getRowCount(); i++) {
            String f = str(model.getValueAt(i, 0));
            String t = str(model.getValueAt(i, 1));
            if (!f.isEmpty() && !t.isEmpty()) m.put(f.charAt(0), t.charAt(0));
        }
        return m;
    }

    private static String str(Object o) { return o == null ? "" : o.toString(); }

    @Override public String label() { return barfsuite.ui.Lang.t(" character substitution", " substituição de caracteres"); }
    @Override public JComponent config() { return panel; }

    /** The variants the attack will actually send: every base item, global dedupe, capped. */
    private List<String> build() {
        Map<Character, Character> rules = rules();
        Set<String> out = new LinkedHashSet<>();
        for (String item : base) {
            variants(item, rules, out);
            if (out.size() >= CAP) break;
        }
        return new ArrayList<>(out);
    }

    /** count() runs the exact pipeline generate() runs - per-item variants, global
     *  dedupe and the cap included - so the label never promises payloads the set
     *  will not produce. The enumeration is bounded by the same cap, so it stays
     *  cheap enough for a live label. */
    @Override public int count() { return build().size(); }

    @Override public List<String> generate() { return build(); }

    /** All combinations of applying or not applying each substitutable char. */
    private void variants(String item, Map<Character, Character> rules, Set<String> out) {
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < item.length(); i++) if (rules.containsKey(item.charAt(i))) positions.add(i);
        int k = Math.min(positions.size(), 20);
        for (long mask = 0; mask < (1L << k) && out.size() < CAP; mask++) {
            char[] c = item.toCharArray();
            for (int b = 0; b < k; b++) {
                if ((mask & (1L << b)) != 0) {
                    int p = positions.get(b);
                    c[p] = rules.get(c[p]);
                }
            }
            out.add(new String(c));
        }
    }

    /** The substitution table, for tab duplication and project save. */
    @Override public java.io.Serializable saveState() {
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < model.getRowCount(); i++) {
            out.add(new String[]{ str(model.getValueAt(i, 0)), str(model.getValueAt(i, 1)) });
        }
        return (java.io.Serializable) out;
    }

    /** Replace the table with a snapshot from {@link #saveState()}. */
    @Override public void restoreState(java.io.Serializable s) {
        if (!(s instanceof List<?> rows)) return;
        model.setRowCount(0);
        for (Object o : rows) {
            if (o instanceof String[] pair && pair.length >= 2) model.addRow(new Object[]{ pair[0], pair[1] });
        }
        if (rows.isEmpty()) fire();     // the table-model listener only fires when rows change size
    }
}
