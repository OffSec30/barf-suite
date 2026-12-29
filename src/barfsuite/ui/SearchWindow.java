package barfsuite.ui;

import barfsuite.core.*;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Suite-wide search across recorded traffic. */
public class SearchWindow extends JFrame {
    public static final long serialVersionUID = 7923231556901024636L;

    private final SuiteContext ctx;
    private final JTextField term = Ui.field("", 32);
    private final JCheckBox caseSensitive = Ui.check("Case sensitive", "Diferenciar maiúsculas", false);
    private final JCheckBox regex = Ui.check("Regex", "Expressão regular", false);
    private final JCheckBox inScope = Ui.check("In-scope only", "Somente no escopo", false);
    private final JCheckBox negative = Ui.check("Negative search", "Pesquisa negativa", false);
    private final JCheckBox dynamic = Ui.check("Dynamic update", "Atualização dinâmica", false);
    private final JCheckBox reqHeaders = Ui.check("Request headers", "Cabeçalhos da requisição", true);
    private final JCheckBox respHeaders = Ui.check("Response headers", "Cabeçalhos da resposta", true);
    private final JCheckBox reqBody = Ui.check("Request body", "Corpo da requisição", true);
    private final JCheckBox respBody = Ui.check("Response body", "Corpo da resposta", true);
    private final JLabel count = Ui.label(Lang.t("0 results", "0 resultados"));
    private final List<LogEntry> results = new ArrayList<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final MessageEditor reqView;
    private final MessageEditor respView;

    public SearchWindow(SuiteContext ctx) {
        super(Lang.t("Search", "Pesquisar"));
        this.ctx = ctx;
        this.reqView = new MessageEditor(ctx, MessageEditor.REQUEST, false);
        this.respView = new MessageEditor(ctx, MessageEditor.RESPONSE, false);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout(0, 6));
        root.setBorder(Ui.pad(10, 10, 10, 10));

        // Two groups under bold captions, as every other page sets its groups out.
        JButton go = Ui.button(Lang.t("Go", "Ir"));
        JPanel termRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        termRow.setOpaque(false);
        termRow.add(term); termRow.add(Box.createHorizontalStrut(5)); termRow.add(go);
        JPanel optionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        optionRow.setOpaque(false);
        for (JCheckBox c : new JCheckBox[]{ caseSensitive, regex, inScope, negative, dynamic }) { optionRow.add(c); optionRow.add(Box.createHorizontalStrut(12)); }
        JPanel s = Sections.column(0, Sections.caption(Lang.t("Search", "Pesquisar")), termRow, optionRow);
        JPanel locRow = new JPanel(new GridLayout(2, 2, 12, 2));
        locRow.setOpaque(false);
        locRow.add(reqHeaders); locRow.add(respHeaders); locRow.add(reqBody); locRow.add(respBody);
        JPanel loc = Sections.column(0, Sections.caption(Lang.t("Locations", "Locais")), locRow);
        JPanel north = new JPanel(new BorderLayout(30, 0));
        north.setOpaque(false);
        north.add(s, BorderLayout.WEST);
        north.add(loc, BorderLayout.CENTER);
        // "Dynamic update": the search is run again as new items arrive, while the window is open.
        javax.swing.Timer again = new javax.swing.Timer(2000, e -> { if (dynamic.isSelected() && isShowing() && ctx.store().all().size() != searched) run(); });
        again.start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) { again.stop(); }
        });
        root.add(north, BorderLayout.NORTH);

        Ui.styleTable(table);
        Ui.distributeWidths(table, 70, 200, 420, 60, 70);
        Ui.centerCells(table);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                Ui.withEmptyState(Ui.scroll(table), table,
                        "No results yet", "Nenhum resultado ainda",
                        "Run a search over the recorded traffic and the matches land here.",
                        "Faça uma pesquisa sobre o tráfego gravado e os resultados aparecem aqui."),
                detailPane());
        split.setDividerSize(1);
        Ui.balance(split, 0.45);
        root.add(split, BorderLayout.CENTER);
        root.add(count, BorderLayout.SOUTH);

        go.addActionListener(e -> run());
        term.addActionListener(e -> run());
        table.getSelectionModel().addListSelectionListener(e -> showSelected());

        setContentPane(root);
        // Grown by the font, but never past the work area, and never parked
        // off-screen by centering on a frame that sits lower than the middle.
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(screen.width, Ui.em(1000)), Math.min(screen.height, Ui.em(700)));
        setLocationRelativeTo(ctx.frame());
        setLocation(Math.max(screen.x, Math.min(getX(), screen.x + screen.width - getWidth())),
                Math.max(screen.y, Math.min(getY(), screen.y + screen.height - getHeight())));
    }

    private JComponent detailPane() {
        JSplitPane sp = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, reqView, respView);
        sp.setDividerSize(1);
        Ui.balance(sp, 0.5);
        return sp;
    }

    /** The search in flight, if any; the timer and the Go button coalesce onto it. */
    private javax.swing.SwingWorker<List<LogEntry>, Void> searching;

    private void run() {
        // The store can hold thousands of entries, each scanned over four text
        // fields: this runs off the event thread, and a search still running
        // makes a fresh request wait for the next tick instead of piling up.
        if (searching != null && !searching.isDone()) return;
        final String t = term.getText();
        final boolean caseOn = caseSensitive.isSelected(), regexOn = regex.isSelected(),
                scopeOn = inScope.isSelected(), neg = negative.isSelected(),
                rh = reqHeaders.isSelected(), sh = respHeaders.isSelected(),
                rb = reqBody.isSelected(), sb = respBody.isSelected();
        Pattern p = null;
        if (!t.isEmpty() && regexOn) {
            try { p = Pattern.compile(t, caseOn ? 0 : Pattern.CASE_INSENSITIVE); }
            catch (Exception e) {
                JOptionPane.showMessageDialog(this, Lang.t("Invalid regex: ", "Expressão regular inválida: ") + t, Lang.t("Search", "Pesquisar"), JOptionPane.ERROR_MESSAGE);
                return;
            }
        }
        final Pattern rex = p;
        final java.util.List<LogEntry> all = ctx.store().all();
        searched = all.size();
        searching = new javax.swing.SwingWorker<>() {
            @Override protected List<LogEntry> doInBackground() {
                List<LogEntry> found = new ArrayList<>();
                if (!t.isEmpty()) {
                    for (LogEntry e : all) {
                        if (scopeOn && !ctx.scope().isInScope(e)) continue;
                        if (wanted(matches(e, t, rex, caseOn, rh, rb, sh, sb), neg)) found.add(e);
                    }
                }
                return found;
            }
            @Override protected void done() {
                List<LogEntry> found;
                try { found = get(); }
                catch (Exception ex) {
                    barfsuite.core.Debug.error("suite search failed", ex);
                    return;
                }
                results.clear();
                results.addAll(found);
                model.fireTableDataChanged();
                count.setText(found.size() + (found.size() == 1 ? Lang.t(" result", " resultado") : Lang.t(" results", " resultados")));
            }
        };
        searching.execute();
    }

    /** How many items the last search looked through, so a dynamic search knows when there is more. */
    private int searched;

    /** A negative search keeps the items the term is not in. */
    static boolean wanted(boolean found, boolean negative) { return found != negative; }

    private boolean matches(LogEntry e, String t, Pattern p, boolean caseOn, boolean rh, boolean rb, boolean sh, boolean sb) {
        return hit(e.request() == null ? null : e.request().headerText(), rh, caseOn, t, p)
            || hit(e.request() == null ? null : e.request().bodyText(), rb, caseOn, t, p)
            || hit(e.response() == null ? null : e.response().headerText(), sh, caseOn, t, p)
            || hit(e.response() == null ? null : e.response().bodyText(), sb, caseOn, t, p);
    }

    private boolean hit(String hay, boolean enabled, boolean caseOn, String t, Pattern p) {
        if (!enabled || hay == null) return false;
        if (p != null) {
            try {
                return p.matcher(barfsuite.core.DeadlineText.within(hay,
                        barfsuite.core.GuardedPattern.LIMIT_MS)).find();
            } catch (barfsuite.core.DeadlineText.TimeUp up) {
                return false;
            }
        }
        return caseOn ? hay.contains(t) : containsIgnoreCase(hay, t);
    }

    /** Case-insensitive containment without lowering two whole strings per item. */
    static boolean containsIgnoreCase(String hay, String needle) {
        if (needle.isEmpty()) return true;
        int max = hay.length() - needle.length();
        for (int i = 0; i <= max; i++) {
            if (hay.regionMatches(true, i, needle, 0, needle.length())) return true;
        }
        return false;
    }

    private void showSelected() {
        int i = table.getSelectedRow();
        if (i < 0 || i >= results.size()) return;
        LogEntry e = results.get(i);
        reqView.setMessage(e.service(), e.request() == null ? new HttpMessage(new byte[0]) : e.request().copy());
        respView.setMessage(e.service(), e.response() == null ? new HttpMessage(new byte[0]) : e.response().copy(),
                e.request());
    }

    private class Model extends AbstractTableModel {
    public static final long serialVersionUID = 6775000584409302687L;
        private final String[] cols = {"Source", "Host", "URL", "Status", "Length"};
        @Override public int getRowCount() { return results.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) {
            return switch (c) {
                case 0 -> Lang.t("Source", "Origem");
                case 1 -> Lang.t("Host", "Host");
                case 2 -> "URL";
                case 3 -> Lang.t("Status", "Status");
                default -> Lang.t("Length", "Tamanho");
            };
        }
        @Override public Object getValueAt(int r, int c) {
            LogEntry e = results.get(r);
            return switch (c) {
                case 0 -> e.tool();
                case 1 -> e.service().url();
                case 2 -> e.pathAndQuery();
                case 3 -> e.status() == 0 ? "" : String.valueOf(e.status());
                default -> e.responseLen() == 0 ? "" : String.valueOf(e.responseLen());
            };
        }
    }
}
