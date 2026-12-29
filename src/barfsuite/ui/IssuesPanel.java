package barfsuite.ui;

import barfsuite.core.Issue;
import barfsuite.core.SuiteContext;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The "All issues" panel that the status bar link slides open at the bottom
 * of the window: every issue the suite has recorded, with the advisory of
 * the selected one beside it.
 */
public final class IssuesPanel extends JPanel {
    public static final long serialVersionUID = 6343391085472732918L;

    private final SuiteContext ctx;
    private List<Issue> rows = new ArrayList<>();
    private final AbstractTableModel model = new AbstractTableModel() {
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 7; }
        @Override public String getColumnName(int c) {
            return switch (c) {
                case 0 -> Lang.t("Time", "Hora");
                case 1 -> Lang.t("Source", "Origem");
                case 2 -> Lang.t("Issue type", "Tipo de issue");
                case 3 -> "Host";
                case 4 -> Lang.t("Path", "Caminho");
                case 5 -> Lang.t("Severity", "Severidade");
                default -> Lang.t("Confidence", "Confiança");
            };
        }
        @Override public Object getValueAt(int r, int c) {
            Issue i = rows.get(r);
            return switch (c) {
                case 0 -> i.time(); // raw millis - the renderer prints them, the sorter orders them chronologically
                case 1 -> i.source();
                case 2 -> i.title();
                case 3 -> i.service() == null ? "" : i.service().url();
                case 4 -> i.path();
                case 5 -> i.severityLabel();
                default -> i.confidence().label();
            };
        }
    };
    private final java.text.DateFormat timeFmt = new java.text.SimpleDateFormat("HH:mm:ss d MMM yyyy");
    private final JTable table = new JTable(model);
    private final JEditorPane advisory = new JEditorPane();
    private final javax.swing.table.TableRowSorter<AbstractTableModel> sorter;
    private final JButton filter;
    /** Text typed in the search box, if any. */
    private RowFilter<AbstractTableModel, Integer> searchFilter;
    /** The severity picked on the filter button, if any. */
    private Issue.Severity sev;

    public IssuesPanel(SuiteContext ctx) {
        super(new BorderLayout());
        this.ctx = ctx;
        Ui.styleTable(table);
        Ui.distributeWidths(table, 140, 90, 260, 200, 200, 80, 80);
        Ui.severityColumn(table, 5);
        Ui.severityIconColumn(table, 2, 5, 6);
        advisory.setEditable(false);
        advisory.setEditorKit(Theme.htmlKit());
        Advisory.clickable(advisory);
        IssueMenu.install(table, ctx, r -> rows.get(table.convertRowIndexToModel(r)));
        table.getSelectionModel().addListSelectionListener(e -> {
            int r = table.getSelectedRow();
            advisory.setText(r < 0 ? "" : Advisory.render(rows.get(table.convertRowIndexToModel(r))));
            advisory.setCaretPosition(0);
        });
        // The time cell carries the raw epoch millis (so sorting is
        // chronological); this renderer prints them as before.
        table.getColumnModel().getColumn(0).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            @Override protected void setValue(Object v) {
                setText(v instanceof Number n ? timeFmt.format(new java.util.Date(n.longValue())) : "");
            }
        });
        JTextField search = Ui.searchField(16);
        sorter = new barfsuite.ui.NumberSorter<>(model);
        table.setRowSorter(sorter);
        filter = Ui.filterButton();
        filter.setText(Lang.t("Filter: Showing all issues", "Filtro: Mostrando todos os issues"));
        // The funnel opens a severity picker; the text and severity filters
        // apply together. (The button previously did nothing on click.)
        filter.addActionListener(e -> {
            JPopupMenu m = new JPopupMenu();
            javax.swing.JRadioButtonMenuItem all = new javax.swing.JRadioButtonMenuItem(
                    Lang.t("All issues", "Todos os issues"), sev == null);
            all.addActionListener(ev -> { sev = null; applyFilters(); });
            m.add(all);
            m.addSeparator();
            javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
            group.add(all);
            for (Issue.Severity s : Issue.Severity.values()) {
                javax.swing.JRadioButtonMenuItem opt = new javax.swing.JRadioButtonMenuItem(sevLabel(s), sev == s);
                Issue.Severity chosen = s;
                opt.addActionListener(ev -> { sev = chosen; applyFilters(); });
                group.add(opt);
                m.add(opt);
            }
            m.show(filter, 0, filter.getHeight());
        });
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void go() {
                String q = search.getText().strip();
                searchFilter = q.isEmpty() ? null
                        : RowFilter.regexFilter("(?i)" + java.util.regex.Pattern.quote(q));
                applyFilters();
            }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { go(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { go(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { go(); }
        });
        JPanel bar = Ui.filterBar(filter, search, Glyphs.menuButton("Table layout", () -> TableLayoutMenu.build(table)));
        add(bar, BorderLayout.NORTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, Ui.scroll(table), Ui.scroll(advisory));
        split.setDividerSize(1);
        Ui.balance(split, 0.6);
        add(split, BorderLayout.CENTER);
        // A finding at a time would rebuild this whole table once per finding.
        // Through a coalescer a burst costs one rebuild; and while this panel
        // is not on screen it costs nothing at all, because it is built with
        // the window and sits hidden behind the status bar link until asked for.
        ctx.addIssueListener(i -> refresh.request());
        reload();
    }

    /** Collapses a burst of findings into one rebuild. */
    private final Coalescer refresh = new Coalescer(250, this::reloadIfShowing);

    /** Set while hidden, so the panel catches up the moment it is shown. */
    private boolean stale;

    private void reloadIfShowing() {
        if (!isShowing()) { stale = true; return; }
        reload();
    }

    @Override public void addNotify() {
        super.addNotify();
        if (stale) { stale = false; reload(); }
    }

    public void reload() {
        rows = new ArrayList<>(ctx.issues());
        model.fireTableDataChanged();
    }

    /** Re-apply both filters - the search box's text and the severity picker - and say which on the button. */
    private void applyFilters() {
        java.util.List<RowFilter<AbstractTableModel, Integer>> all = new ArrayList<>();
        if (searchFilter != null) all.add(searchFilter);
        if (sev != null) {
            Issue.Severity want = sev;
            all.add(new RowFilter<>() {
                @Override public boolean include(Entry<? extends AbstractTableModel, ? extends Integer> e) {
                    return rows.get(e.getIdentifier()).severity() == want;
                }
            });
        }
        sorter.setRowFilter(all.isEmpty() ? null : RowFilter.andFilter(all));
        filter.setText(sev == null ? Lang.t("Filter: Showing all issues", "Filtro: Mostrando todos os issues")
                : Lang.t("Filter: ", "Filtro: ") + sevLabel(sev));
    }

    private static String sevLabel(Issue.Severity s) {
        return switch (s) {
            case HIGH -> Lang.t("High", "Alta");
            case MEDIUM -> Lang.t("Medium", "Média");
            case LOW -> Lang.t("Low", "Baixa");
            case INFORMATION -> Lang.t("Information", "Informação");
        };
    }
}
