package barfsuite.ui;

import javax.swing.*;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import java.util.ArrayList;
import java.util.List;

/**
 * The menu every table's kebab opens: "Table layout" with one check item per
 * column to show or hide it, "Restore default layout", and "Add custom
 * column". Hidden columns are kept (removed from the column model, remembered
 * on the table) so they can be restored; the default layout is whatever the
 * table had the first time the menu saw it.
 *
 * <p>Custom columns are not built yet: their entry names the feature and opens
 * the shared "not yet implemented" dialog ({@link Unbuilt#TBL_CUSTOMCOLUMN}).
 */
public final class TableLayoutMenu {
    private TableLayoutMenu() {}

    private static final String HIDDEN = "barfsuite.table.hidden";
    private static final String DEFAULT = "barfsuite.table.default";
    private static final String CUSTOM = "barfsuite.table.customColumns";

    /** Build the menu for this table. */
    public static JPopupMenu build(JTable table) {
        JPopupMenu m = new JPopupMenu();
        JMenu layout = new JMenu(Lang.t("Table layout", "Layout da tabela"));
        layout.setFont(Ui.PLAIN);
        layout.setIcon(Glyphs.copy(14, Theme.MUTED));
        rememberDefault(table);
        List<TableColumn> hidden = hidden(table);
        // Every column the model knows, in the table's current order then the hidden ones.
        List<TableColumn> all = new ArrayList<>();
        TableColumnModel cm = table.getColumnModel();
        for (int i = 0; i < cm.getColumnCount(); i++) all.add(cm.getColumn(i));
        all.addAll(hidden);
        for (TableColumn col : all) {
            String name = String.valueOf(col.getHeaderValue());
            if (name.isBlank()) name = Lang.t("(column ", "(coluna ") + (col.getModelIndex() + 1) + ")";
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(name, !hidden.contains(col));
            item.setFont(Ui.PLAIN);
            item.addActionListener(e -> {
                if (item.isSelected()) { hidden.remove(col); cm.addColumn(col); }
                else if (cm.getColumnCount() > 1) { hidden.add(col); cm.removeColumn(col); }
            });
            layout.add(item);
        }
        layout.addSeparator();
        JMenuItem restore = new JMenuItem(Lang.t("Restore default layout", "Restaurar layout padrão"));
        restore.setFont(Ui.PLAIN);
        restore.addActionListener(e -> restoreDefault(table));
        layout.add(restore);
        m.add(layout);

        JMenuItem custom = new JMenuItem(Lang.t("Add custom column", "Adicionar coluna personalizada"));
        custom.setFont(Ui.PLAIN);
        custom.setIcon(Glyphs.plus(14, Theme.MUTED));
        // Custom columns are not built yet: the entry opens the shared "not yet
        // implemented" dialog, as every unbuilt control in the suite does.
        Unbuilt.TBL_CUSTOMCOLUMN.attach(custom);
        m.add(custom);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static List<TableColumn> hidden(JTable t) {
        Object o = t.getClientProperty(HIDDEN);
        if (o instanceof List<?> l) return (List<TableColumn>) l;
        List<TableColumn> l = new ArrayList<>();
        t.putClientProperty(HIDDEN, l);
        return l;
    }

    private static void rememberDefault(JTable t) {
        if (t.getClientProperty(DEFAULT) != null) return;
        List<TableColumn> cols = new ArrayList<>();
        TableColumnModel cm = t.getColumnModel();
        for (int i = 0; i < cm.getColumnCount(); i++) cols.add(cm.getColumn(i));
        t.putClientProperty(DEFAULT, cols);
    }

    @SuppressWarnings("unchecked")
    private static void restoreDefault(JTable t) {
        Object o = t.getClientProperty(DEFAULT);
        if (!(o instanceof List<?> def)) return;
        TableColumnModel cm = t.getColumnModel();
        while (cm.getColumnCount() > 0) cm.removeColumn(cm.getColumn(0));
        for (TableColumn c : (List<TableColumn>) def) cm.addColumn(c);
        hidden(t).clear();
    }
}
