package barfsuite.logger;

import barfsuite.core.*;
import barfsuite.ui.*;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.List;

/**
 * Central logger: every request/response the suite performs, from any tool
 * (proxy, browser, spider, scanner, intruder, repeater), in one combined view.
 * Reads the shared message store, which every tool records to.
 */
public class LoggerTool implements ToolModule {

    /**
     * The setting that caps how many rows the log keeps: past it, the oldest
     * go. The shell has no hand in this one; the tool reads the setting itself
     * and follows changes, as the proxy server does for its own.
     */
    public static final String MAX_ENTRIES = "logger.maxEntries";
    /** The cap when no setting says otherwise. */
    public static final int DEFAULT_MAX_ENTRIES = 5_000;

    private SuiteContext ctx;
    private final Model model = new Model();
    private JTable table;
    private MessageEditor reqView, respView;
    private barfsuite.ui.MessagePair pair;
    private String filter = "";
    /** The view filter: what of the log is shown. Nothing is hidden until the user says so. */
    private final barfsuite.proxy.HistoryFilter viewFilter = barfsuite.proxy.HistoryFilter.everything();

    @Override public String name() { return "logger"; }

    private volatile boolean loggingOn = true;
    private final JLabel viewFilterLabel = Ui.label(Lang.t("View filter: showing all items", "Filtro de visualização: mostrando todos os itens"));

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        // The row cap follows its setting, including one a restored project brings.
        model.setMaxEntries(ctx.settings().getInt(MAX_ENTRIES, DEFAULT_MAX_ENTRIES));
        ctx.settings().addListener(key -> {
            if (MAX_ENTRIES.equals(key))
                SwingUtilities.invokeLater(() -> model.setMaxEntries(ctx.settings().getInt(MAX_ENTRIES, DEFAULT_MAX_ENTRIES)));
        });
        ctx.store().addListener(new MessageStore.Listener() {
            @Override public void entryAdded(LogEntry e) {
                if (loggingOn) SwingUtilities.invokeLater(() -> model.add(e));
            }
            @Override public void entryUpdated(LogEntry e) { SwingUtilities.invokeLater(() -> model.updated(e)); }
            @Override public void entryRemoved(LogEntry e) { SwingUtilities.invokeLater(() -> model.remove(e)); }
            @Override public void reloaded(List<LogEntry> all) { SwingUtilities.invokeLater(() -> model.reload(all)); }
        });
    }

    @Override public Tab[] tabs() {
        table = new JTable(model);
        Ui.styleTable(table);
        // #, time, tool, method, host, path, query, params, status, length, timer, comment
        Ui.proportionalWidths(table, 92, 222, 111, 87, 222, 223, 222, 155, 133, 88, 222, 167);   // the reference's proportions
        Ui.centerCells(table);
        TableRowSorter<Model> sorter = new barfsuite.ui.NumberSorter<>(model);
        table.setRowSorter(sorter);
        // Newest first, so the most recent entry stays at the top of the table.
        sorter.setSortKeys(java.util.List.of(new RowSorter.SortKey(0, SortOrder.DESCENDING)));

        reqView = new MessageEditor(ctx, MessageEditor.REQUEST, false);
        respView = new MessageEditor(ctx, MessageEditor.RESPONSE, false);
        respView.setInspectorOnly();   // the Logger keeps no notes; its side panel is the Inspector alone
        barfsuite.ui.RowSelection.watch(table, model::at, this::showSelected);

        // Two bars, as in the reference: the capture filter with the logging switch,
        // then the view filter with the search box and the table menu.
        int capMb = ctx.settings().getInt(barfsuite.core.ProjectOptions.AUDIT_MEMORY_MB, barfsuite.core.ProjectOptions.DEFAULT_AUDIT_MEMORY_MB);
        JButton capture = Ui.filterButton();
        capture.setText(Lang.t("Capture filter: Logger memory limit set to ", "Filtro de captura: Limite de memória do Logger definido para ") + capMb + Lang.t("MB | Capturing requests up to 1MB; capturing responses up to 1MB", "MB | Capturando solicitações até 1MB; capturando respostas até 1MB"));
        capture.addActionListener(e -> barfsuite.ui.SettingsDialog.open(ctx.frame(), ctx, "Suite > Performance"));
        JCheckBox logging = Ui.switchBox(Lang.t("Logging on", "Registro ativado"), true);
        logging.setToolTipText(Lang.t("Pause or resume logging of new traffic", "Pausa ou retoma o registro do novo tráfego"));
        JButton help = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.help(), Lang.t("About the Logger", "Sobre o Logger"), () -> JOptionPane.showMessageDialog(ctx.frame(),
                Lang.t("All requests made by any tool, in real time. The capture filter limits what is stored; the view filter limits what is shown.",
                   "Todas as solicitações feitas por qualquer ferramenta, em tempo real. O filtro de captura limita o que é armazenado; o filtro de visualização limita o que é mostrado."),
                "Logger", JOptionPane.INFORMATION_MESSAGE));
        // Measured from the reference: the bars are 22px tall, the first 10px under the tab strip.
        logging.setBorder(Ui.pad(0, 2, 0, 6));
        help.setPreferredSize(new Dimension(help.getPreferredSize().width, Ui.tall(22)));
        logging.setPreferredSize(new Dimension(logging.getPreferredSize().width, Ui.tall(22)));
        JPanel captureBar = Ui.filterBar(capture, logging, help);
        captureBar.setBorder(Ui.pad(10, 10, 5, 3));

        viewFilterLabel.setText(Lang.t("View filter: Showing all items", "Filtro de visualização: Mostrando todos os itens"));
        JButton view = Ui.filterButton();
        view.setText(viewFilterLabel.getText());
        viewFilterLabel.addPropertyChangeListener("text", e -> view.setText(viewFilterLabel.getText()));
        view.addActionListener(e -> new barfsuite.proxy.FilterDialog(SwingUtilities.getWindowAncestor(view), Lang.t("Logger view filter", "Filtro de visualização do Logger"),
                viewFilter, false, () -> model.reapply()).setVisible(true));
        JTextField search = Ui.searchField(22);
        search.setToolTipText(Lang.t("Show only entries containing this text", "Mostra apenas entradas contendo este texto"));
        search.getDocument().addDocumentListener(new SimpleDoc(() -> { filter = search.getText(); model.reapply(); }));
        JButton kebab = barfsuite.ui.Glyphs.menuButton(Lang.t("More", "Mais"), () -> {
            JPopupMenu m = barfsuite.ui.TableLayoutMenu.build(table);
            m.addSeparator();
            JMenuItem export = new JMenuItem(Lang.t("Export log", "Exportar log"));
            export.setFont(Ui.PLAIN);
            export.addActionListener(e -> exportTraffic());
            JMenuItem clear = new JMenuItem(Lang.t("Clear log", "Limpar log"));
            clear.setFont(Ui.PLAIN);
            clear.addActionListener(e -> model.clear());
            m.add(export);
            m.add(clear);
            return m;
        });
        kebab.setBorder(Ui.pad(3, 10, 3, 5));
        JPanel viewBar = Ui.filterBar(view, search, kebab);
        viewBar.setBorder(Ui.pad(5, 10, 20, 3));   // the table starts 20px under the view filter
        JPanel bar = Ui.vbox(captureBar, viewBar);

        barfsuite.ui.MessagePair detail = new barfsuite.ui.MessagePair(reqView, respView);
        this.pair = detail;
        JScrollPane tableScroll = Ui.scrollPlain(table);
        tableScroll.setBorder(BorderFactory.createMatteBorder(1, 1, 1, 0, Theme.BORDER));   // a hairline down the left edge as well
        // The table ends on a hairline 2px above the divider, and the panes start 2px under it.
        JPanel tableWrap = new JPanel(new BorderLayout());
        tableWrap.setBackground(Theme.BG);
        tableWrap.setBorder(Ui.pad(0, 0, 2, 0));
        // While there is nothing to show the page says so: either logging is
        // off and new traffic is not recorded, or it is on and nothing has
        // been sent yet. The first card offers the switch itself.
        JButton turnOn = Ui.primaryButton("Turn on logging", "Ativar registro",
                "Resume logging of new traffic", "Retoma o registro do novo tráfego");
        turnOn.addActionListener(e -> logging.setSelected(true));
        CardLayout logCards = new CardLayout();
        JPanel tableArea = new JPanel(logCards);
        tableArea.setBackground(Theme.BG);
        tableArea.add(EmptyState.of(EmptyState.art(0.77), 33, Lang.t("Logging is off", "O registro está desativado"),
                Lang.t("New traffic is not being recorded, so nothing appears here. Turn logging on to record it again.",
                       "O novo tráfego não está sendo registrado, então nada aparece aqui. Ative o registro para registrá-lo novamente."),
                325, Theme.BG, turnOn), "emptyOff");
        tableArea.add(EmptyState.of(EmptyState.art(0.77), 33, Lang.t("The log is empty", "O registro está vazio"),
                Lang.t("All requests made by any tool, in real time. Send traffic and it is collected in this log.",
                       "Todas as solicitações feitas por qualquer ferramenta, em tempo real. Envie tráfego e ele será coletado neste registro."),
                325, Theme.BG, EmptyState.learnMore()), "emptyOn");
        tableArea.add(tableScroll, "content");
        tableWrap.add(tableArea, BorderLayout.CENTER);
        // The divider fitting runs once the split exists; the holder wires it
        // onto this earlier lambda without an order dependency.
        Runnable[] fitLogDivider = { () -> { } };
        Runnable syncLog = () -> {
            logCards.show(tableArea,
                    model.getRowCount() > 0 ? "content" : loggingOn ? "emptyOn" : "emptyOff");
            fitLogDivider[0].run();
        };
        logging.addActionListener(e -> { loggingOn = logging.isSelected(); syncLog.run(); });
        model.addTableModelListener(e -> syncLog.run());
        syncLog.run();
        detail.setBorder(BorderFactory.createMatteBorder(2, 0, 0, 0, Theme.BG));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableWrap, detail);
        split.setDividerSize(1);
        // The table has three tenths of the height, and the pane beneath is plain until a row is chosen.
        Ui.balance(split, 0.3006);
        detail.setBlankBackground(Theme.BG);
        // The empty card stands taller than the table's three-tenths share of
        // the split; raise the divider to fit it, put the share back for the
        // table once traffic arrives.
        fitLogDivider[0] = () -> {
            int pane = split.getHeight();
            if (pane <= 0) return;
            if (model.getRowCount() > 0) { Ui.balance(split, 0.3006); return; }
            int need = 0;
            for (Component c : tableArea.getComponents())
                if (c != tableScroll) need = Math.max(need, c.getPreferredSize().height);
            split.setDividerLocation(Math.max(120, Math.min(need + 8, pane - 40)));
        };
        fitLogDivider[0].run();

        JPanel root = new JPanel(new BorderLayout());
        // The filter rows are wider than the window in PT-BR at larger fonts;
        // the same horizontal-scroll treatment the history bar has.
        JScrollPane barScroll = new JScrollPane(bar,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        barScroll.setBorder(null);
        root.add(barScroll, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        return new Tab[]{ new Tab("logger", root) };
    }

    private void exportTraffic() {
        List<LogEntry> entries = new ArrayList<>(model.shown);
        if (entries.isEmpty()) {
            JOptionPane.showMessageDialog(ctx.frame(), Lang.t("There is no traffic to export.", "Não há tráfego para exportar."),
                    Lang.t("export", "exportar"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Object[] options = {"CSV", "HAR", Lang.t("Cancel", "Cancelar")};
        int choice = JOptionPane.showOptionDialog(ctx.frame(), Lang.t("Export ", "Exportar ") + entries.size()
                        + Lang.t(" logged requests as:", " solicitações registradas como:"), Lang.t("export traffic", "exportar tráfego"), JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice == 0) barfsuite.report.Export.save(ctx.frame(), "barfsuite-traffic.csv", barfsuite.report.Export.trafficCsv(entries));
        else if (choice == 1) barfsuite.report.Export.save(ctx.frame(), "barfsuite-traffic.har", barfsuite.report.Export.trafficHar(entries));
    }

    private void showSelected() {
        int row = table.getSelectedRow();
        pair.show(row < 0 ? null : model.at(table.convertRowIndexToModel(row)));
    }

    private boolean matches(LogEntry e) {
        if (!viewFilter.test(e)) return false;
        if (filter == null || filter.isBlank()) return true;
        String f = filter.toLowerCase();
        return e.url().toLowerCase().contains(f)
            || e.tool().toLowerCase().contains(f)
            || (e.request() != null && e.request().method().toLowerCase().contains(f))
            || String.valueOf(e.status()).contains(f);
    }

    /** Package-private so the tests can drive the cap and the events it fires. */
    final class Model extends AbstractTableModel {
    public static final long serialVersionUID = -1428568743040143574L;
        private final String[] cols = {"#", Lang.t("Time", "Hora"), Lang.t("Tool", "Ferramenta"), Lang.t("Method", "Método"), Lang.t("Host", "Host"), Lang.t("Path", "Caminho"), Lang.t("Query", "Consulta"),
                Lang.t("Param count", "Contagem de parâmetros"), Lang.t("Status code", "Código de status"), Lang.t("Length", "Tamanho"), Lang.t("Start response timer", "Temporizador da resposta"), Lang.t("Comment", "Comentário")};
        private final List<LogEntry> all = new ArrayList<>();
        private final List<LogEntry> shown = new ArrayList<>();
        private final DateFormat fmt = new java.text.SimpleDateFormat("HH:mm:ss d MMM yyyy");
        private volatile int maxEntries = DEFAULT_MAX_ENTRIES;

        /** The most rows the log keeps; the oldest are dropped past it. 0 or less keeps everything. */
        void setMaxEntries(int n) { maxEntries = n <= 0 ? 0 : n; trim(); }
        int maxEntries() { return maxEntries; }

        void add(LogEntry e) {
            all.add(e);
            if (matches(e)) { shown.add(e); fireTableRowsInserted(shown.size() - 1, shown.size() - 1); }
            trim();
            refreshFilterLabel();
        }
        void updated(LogEntry e) {
            int i = shown.indexOf(e);
            if (i >= 0) fireTableRowsUpdated(i, i);
            else if (matches(e) && all.contains(e)) reapply();
        }
        void reapply() {
            shown.clear();
            for (LogEntry e : all) if (matches(e)) shown.add(e);
            fireTableDataChanged();
            refreshFilterLabel();
        }
        void clear() { all.clear(); shown.clear(); fireTableDataChanged(); refreshFilterLabel(); }
        /** An entry the store dropped to stay within the audit traffic cap. */
        void remove(LogEntry e) {
            all.remove(e);
            int i = shown.indexOf(e);
            if (i >= 0) { shown.remove(i); fireTableRowsDeleted(i, i); refreshFilterLabel(); }
        }
        /** Replace the contents from a restored history in one go. */
        void reload(List<LogEntry> entries) {
            all.clear();
            all.addAll(entries);
            // A restored log longer than the cap keeps its newest end; the one
            // data-changed event below already rebuilds the shown rows.
            int[] drop = barfsuite.proxy.HistoryModel.headTrim(all, LoggerTool.this::matches, maxEntries);
            if (drop[0] > 0) all.subList(0, drop[0]).clear();
            reapply();
        }
        /** Drop the oldest rows past the cap, saying which went so the table keeps its place. */
        private void trim() {
            int[] drop = barfsuite.proxy.HistoryModel.headTrim(all, LoggerTool.this::matches, maxEntries);
            if (drop[0] > 0) all.subList(0, drop[0]).clear();
            if (drop[1] > 0) {
                shown.subList(0, drop[1]).clear();
                fireTableRowsDeleted(0, drop[1] - 1);
            }
        }
        private void refreshFilterLabel() {
            viewFilterLabel.setText(filter.isEmpty() && viewFilter.isEverything()
                    ? Lang.t("View filter: Showing all items", "Filtro de visualização: Mostrando todos os itens")
                    : filter.isEmpty() ? Lang.t("View filter: ", "Filtro de visualização: ") + viewFilter.summary()
                    : Lang.t("View filter: Showing ", "Filtro de visualização: Mostrando ") + shown.size() + Lang.t(" of ", " de ") + all.size() + Lang.t(" items", " itens"));
        }
        LogEntry at(int r) { return (r >= 0 && r < shown.size()) ? shown.get(r) : null; }

        @Override public int getRowCount() { return shown.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Integer.class : String.class; }
        @Override public Object getValueAt(int r, int c) {
            LogEntry e = shown.get(r);
            return switch (c) {
                case 0 -> e.number();
                case 1 -> fmt.format(e.time());
                case 2 -> e.tool() == null || e.tool().isEmpty() ? "" : Character.toUpperCase(e.tool().charAt(0)) + e.tool().substring(1);
                case 3 -> e.request() == null ? "" : e.request().method();
                case 4 -> e.service() == null ? "" : e.service().host();
                case 5 -> e.request() == null ? "" : e.request().path();
                case 6 -> e.request() == null ? "" : e.request().query();
                case 7 -> e.request() == null ? "" : String.valueOf(e.request().parameters().size());
                case 8 -> e.status() == 0 ? "" : String.valueOf(e.status());
                case 9 -> e.responseLen() == 0 ? "" : String.valueOf(e.responseLen());
                case 10 -> e.durationMillis() < 0 ? "" : String.valueOf(e.durationMillis());
                case 11 -> e.notes() == null ? "" : e.notes();
                default -> "";
            };
        }
    }

    private static final class SimpleDoc implements javax.swing.event.DocumentListener {
        private final Runnable r;
        SimpleDoc(Runnable r) { this.r = r; }
        public void insertUpdate(javax.swing.event.DocumentEvent e)  { r.run(); }
        public void removeUpdate(javax.swing.event.DocumentEvent e)  { r.run(); }
        public void changedUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
    }
}
