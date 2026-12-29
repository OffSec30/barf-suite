package barfsuite.proxy;

import barfsuite.core.*;
import barfsuite.ui.Lang;

import javax.swing.table.AbstractTableModel;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.List;

/** Table model over the proxy history, with filtering. */
public class HistoryModel extends AbstractTableModel {
    public static final long serialVersionUID = 8979434288114662923L;

    /**
     * The setting that caps how many entries the history table keeps: past it,
     * the oldest go. Like the audit and WebSocket memory caps, the shell reads
     * it and follows changes, so a restored project's value applies at once.
     */
    public static final String MAX_ENTRIES = "proxy.historyMaxEntries";
    /** The cap when no setting says otherwise: enough for weeks of manual browsing. */
    public static final int DEFAULT_MAX_ENTRIES = 20_000;
    /** The cap a newly built model starts with. A cap of 0 or less keeps everything. */
    private static volatile int defaultMaxEntries = DEFAULT_MAX_ENTRIES;

    /** Set the cap models are born with; the shell reads the setting and follows it. */
    public static void setDefaultMaxEntries(int n) { defaultMaxEntries = n <= 0 ? 0 : n; }
    public static int defaultMaxEntries() { return defaultMaxEntries; }

    private static final String[] COLS = {
        Lang.t("#", "#"), Lang.t("Host", "Host"), Lang.t("Method", "Método"), Lang.t("URL", "URL"),
        Lang.t("Params", "Parâmetros"), Lang.t("Edited", "Editado"), Lang.t("Status code", "Código de status"),
        Lang.t("Length", "Comprimento"), Lang.t("MIME type", "Tipo MIME"), Lang.t("Extension", "Extensão"),
        Lang.t("Title", "Título"), Lang.t("Notes", "Notas"), Lang.t("TLS", "TLS"), Lang.t("IP", "IP"),
        Lang.t("Time", "Hora"), Lang.t("Cookies", "Cookies"),
        Lang.t("Start response timer", "Tempo de resposta"), Lang.t("Listener port", "Porta do listener")
    };

    private final List<LogEntry> all = new ArrayList<>();
    private final List<LogEntry> shown = new ArrayList<>();
    private final DateFormat fmt = new java.text.SimpleDateFormat("HH:mm:ss d MMM yyyy");
    private java.util.function.Predicate<LogEntry> filter = e -> true;
    private String toolFilter;
    private volatile int maxEntries = defaultMaxEntries;

    public HistoryModel(String toolFilter) { this.toolFilter = toolFilter; }

    /**
     * The most entries the history keeps; the oldest are dropped past it.
     * 0 or less keeps everything.
     */
    public synchronized void setMaxEntries(int n) {
        maxEntries = n <= 0 ? 0 : n;
        trim();
    }

    public synchronized int maxEntries() { return maxEntries; }

    /**
     * How many of the oldest entries a cap removes, as {@code [0]} of the whole
     * list and {@code [1]} of the rows it shows. The shown list mirrors the
     * whole one in order, so what the cap drops of the one is exactly the head
     * the view keeps of the other. A cap of 0 or less removes nothing.
     */
    public static int[] headTrim(List<LogEntry> all, java.util.function.Predicate<LogEntry> view, int cap) {
        if (cap <= 0 || all.size() <= cap) return new int[] { 0, 0 };
        int drop = all.size() - cap, shownDrop = 0;
        for (int i = 0; i < drop; i++) if (view.test(all.get(i))) shownDrop++;
        return new int[] { drop, shownDrop };
    }

    /** Drop the oldest entries past the cap, saying which rows went so the table keeps its place. */
    private void trim() {
        int[] drop = headTrim(all, filter, maxEntries);
        if (drop[0] > 0) all.subList(0, drop[0]).clear();
        if (drop[1] > 0) {
            shown.subList(0, drop[1]).clear();
            fireTableRowsDeleted(0, drop[1] - 1);
        }
    }

    public void setFilter(java.util.function.Predicate<LogEntry> f) {
        this.filter = f == null ? e -> true : f;
        reapply();
    }

    public synchronized void add(LogEntry e) {
        if (toolFilter != null && !toolFilter.equals(e.tool())) return;
        all.add(e);
        if (filter.test(e)) {
            shown.add(e);
            fireTableRowsInserted(shown.size() - 1, shown.size() - 1);
        }
        trim();
    }

    public synchronized void updated(LogEntry e) {
        int i = shown.indexOf(e);
        if (i >= 0) fireTableRowsUpdated(i, i);
        else if (filter.test(e) && all.contains(e)) reapply();
    }

    public synchronized void reapply() {
        shown.clear();
        for (LogEntry e : all) if (filter.test(e)) shown.add(e);
        fireTableDataChanged();
    }

    /** Replace the contents from a restored history in one go (one table event). */
    public synchronized void reload(java.util.List<LogEntry> entries) {
        all.clear();
        for (LogEntry e : entries) {
            if (toolFilter == null || toolFilter.equals(e.tool())) all.add(e);
        }
        // A restored history longer than the cap keeps its newest end; the
        // one data-changed event below already rebuilds the shown rows.
        int[] drop = headTrim(all, filter, maxEntries);
        if (drop[0] > 0) all.subList(0, drop[0]).clear();
        reapply();
    }

    public synchronized void clear() { all.clear(); shown.clear(); fireTableDataChanged(); }

    public synchronized LogEntry at(int row) {
        return (row >= 0 && row < shown.size()) ? shown.get(row) : null;
    }

    public synchronized void remove(LogEntry e) { all.remove(e); reapply(); }

    @Override public int getRowCount() { return shown.size(); }
    @Override public int getColumnCount() { return COLS.length; }
    @Override public String getColumnName(int c) { return COLS[c]; }

    @Override public Class<?> getColumnClass(int c) {
        if (c == 4 || c == 5 || c == 12) return Boolean.class;
        if (c == 0) return Integer.class;
        if (c == 16) return Long.class;              // Duration, sorted numerically
        return String.class;
    }

    @Override public synchronized Object getValueAt(int row, int col) {
        LogEntry e = shown.get(row);
        return switch (col) {
            case 0 -> e.number();
            case 1 -> e.service().url();
            case 2 -> e.method();
            case 3 -> e.pathAndQuery();
            case 4 -> e.hasParameters();
            case 5 -> e.edited();
            case 6 -> e.status() == 0 ? "" : String.valueOf(e.status());
            case 7 -> e.responseLen() == 0 ? "" : String.valueOf(e.responseLen());
            case 8 -> e.mimeType();
            case 9 -> e.fileExtension();
            case 10 -> e.title();
            case 11 -> e.notes() == null ? "" : e.notes();
            case 12 -> e.service().secure();
            case 13 -> e.remoteIp();
            case 14 -> fmt.format(e.time());
            case 15 -> e.cookies() == null ? "" : e.cookies();
            case 16 -> e.durationMillis() <= 0 ? null : e.durationMillis();
            case 17 -> e.listenerPort() == 0 ? "" : String.valueOf(e.listenerPort());
            default -> "";
        };
    }
}
