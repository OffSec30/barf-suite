package barfsuite.engagement;

import barfsuite.core.HttpClient;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.MessageEditor;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Compare site maps engagement tool, for access-control testing. It takes
 * the recorded URLs at or below the selected node and re-requests each one in
 * two sessions - once with the request's original cookies, once with the
 * cookies stripped (an unauthenticated user) - then shows, per URL, what each
 * session got back and whether the two look alike. A similar, successful
 * response in the stripped session is flagged as a possible access-control
 * failure.
 */
public class CompareSiteMapsWindow extends JFrame {
    public static final long serialVersionUID = -6252220466281325029L;

    private final SuiteContext ctx;
    private final HttpService svc;
    private final String path;
    private final List<LogEntry> targets = new ArrayList<>();
    private final List<SiteMapCompare.Row> rows = new ArrayList<>();

    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{Lang.t("Method", "Método"), "URL", Lang.t("Session 1", "Sessão 1"),
                    Lang.t("Len 1", "Tam 1"), Lang.t("Session 2", "Sessão 2"), Lang.t("Len 2", "Tam 2"),
                    Lang.t("Verdict", "Veredito")}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
        @Override public Class<?> getColumnClass(int c) {
            return (c == 3 || c == 5) ? Integer.class : String.class;
        }
    };
    private final JTable table = new JTable(model);
    private final MessageEditor reqView;
    private final MessageEditor respView;
    private final JLabel status = Ui.label(Lang.t("ready", "pronto"));
    private final JProgressBar progress = new JProgressBar();
    private final JButton stop = Ui.button("Stop", "Parar",
            "Stop the comparison early", "Interrompe a comparação antes do fim");
    private final JButton run = Ui.primaryButton("Compare", "Comparar",
            "Re-request each URL with and without its cookies", "Refaz cada requisição com e sem seus cookies");
    private volatile boolean running;

    public CompareSiteMapsWindow(SuiteContext ctx, HttpService svc, HttpMessage req) {
        super(Lang.t("compare site maps", "comparar mapas do site"));
        this.ctx = ctx;
        this.svc = svc;
        this.path = req == null || req.path() == null || req.path().isEmpty() ? "/" : req.path();
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        reqView = new MessageEditor(ctx, MessageEditor.REQUEST, false);
        respView = new MessageEditor(ctx, MessageEditor.RESPONSE, false);

        gatherTargets();

        Ui.styleTable(table);
        Ui.distributeWidths(table, 60, 360, 70, 55, 70, 55, 130);
        table.setRowSorter(new barfsuite.ui.NumberSorter<>(table.getModel()));
        table.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) showSelected(); });
        table.setDefaultRenderer(Object.class, new ConcernRenderer());

        run.addActionListener(e -> { if (!running) start(); });
        stop.setEnabled(false);
        stop.addActionListener(e -> stop());
        JButton export = Ui.button("Export", "Exportar",
                "Copy the comparison to the clipboard", "Copiar a comparação para a área de transferência");
        export.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                new java.awt.datatransfer.StringSelection(exportText()), null));

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        bar.add(run);
        bar.add(export);
        bar.add(new JLabel("  "));
        bar.add(status);

        JTabbedPane lower = new JTabbedPane();
        lower.setFont(Ui.PLAIN);
        lower.addTab(Lang.t("Request", "Requisição"), reqView);
        lower.addTab(Lang.t("Response", "Resposta"), respView);
        // Until a comparison has run, the results pane says what will be listed here.
        JPanel tableCards = new JPanel(new CardLayout());
        tableCards.add(barfsuite.ui.EmptyState.of(
                Lang.t("No comparison yet", "Nenhuma comparação ainda"),
                Lang.t("Each URL under the chosen path is listed with the answer both sessions got. Press Compare to run it.",
                        "Cada URL abaixo do caminho escolhido é listada com a resposta das duas sessões. Pressione Comparar para executar."),
                barfsuite.ui.EmptyState::openDocs), "empty");
        tableCards.add(Ui.scroll(table), "results");
        Runnable syncResults = () -> ((CardLayout) tableCards.getLayout())
                .show(tableCards, model.getRowCount() == 0 && !running ? "empty" : "results");
        model.addTableModelListener(e -> syncResults.run());
        syncResults.run();
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableCards, lower);
        split.setDividerSize(1);
        Ui.balance(split, 0.45);

        JPanel south = new JPanel(new BorderLayout(10, 0));
        south.setBorder(Ui.pad(3, 6, 3, 6));
        south.add(Ui.note(Lang.t("Re-requests the ", "Refaz as ") + targets.size()
                + Lang.t(" URL(s) under ", " URL(s) abaixo de ") + svc.url() + path
                + Lang.t(" with their cookies and again with the cookies stripped. "
                + "A similar 2xx response with the same body shape in session 2 may be an "
                + "access-control failure (shown in red).",
                " com seus cookies e novamente sem os cookies. "
                + "Uma resposta 2xx similar com o mesmo formato de corpo na sessão 2 pode ser uma "
                + "falha de controle de acesso (mostrada em vermelho).")),
                BorderLayout.CENTER);
        // The Stop sits with the progress it cuts short.
        JPanel halt = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        halt.setOpaque(false);
        halt.add(stop);
        halt.add(progress);
        south.add(halt, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(0, 6));
        root.setBorder(Ui.pad(8, 8, 8, 8));
        root.add(bar, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 1000), screen.width), Math.min(Math.max(getHeight(), 680), screen.height));
        setLocationRelativeTo(ctx.frame());
        // Once the window is gone the comparison must stop asking the target
        // for answers: the loop checks the flag between URLs and quits, so the
        // closed window leaves nothing sending.
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) { running = false; }
        });
    }

    /** The distinct in-scope requests with responses at or below the selected path. */
    private void gatherTargets() {
        Map<String, LogEntry> seen = new LinkedHashMap<>();
        for (LogEntry e : ctx.store().all()) {
            if (e.request() == null) continue;
            if (!e.service().host().equalsIgnoreCase(svc.host()) || e.service().port() != svc.port()) continue;
            if (!FindWindow.under(e.request().path(), path)) continue;
            seen.putIfAbsent(e.request().method() + " " + e.url(), e);
        }
        targets.addAll(seen.values());
    }

    private void start() {
        running = true;
        run.setEnabled(false);
        stop.setEnabled(true);
        rows.clear();
        model.setRowCount(0);
        progress.setMaximum(Math.max(1, targets.size()));
        progress.setValue(0);
        status.setText(Lang.t("comparing...", "comparando..."));

        Thread t = new Thread(() -> {
            List<SiteMapCompare.Item> s1 = new ArrayList<>();
            List<SiteMapCompare.Item> s2 = new ArrayList<>();
            int done = 0;
            for (LogEntry e : targets) {
                if (!running) break;
                SiteMapCompare.Item withCookies = requestItem(e, false);
                SiteMapCompare.Item stripped = requestItem(e, true);
                if (withCookies != null) s1.add(withCookies);
                if (stripped != null) s2.add(stripped);
                int n = ++done;
                SwingUtilities.invokeLater(() -> { progress.setValue(n); status.setText(n + Lang.t(" of ", " de ") + targets.size()); });
            }
            List<SiteMapCompare.Row> result = SiteMapCompare.compare(s1, s2, 0.05);
            SwingUtilities.invokeLater(() -> finish(result));
        }, "compare-site-maps");
        t.setDaemon(true);
        t.start();
    }

    /** Stop early: the loop checks the flag between URLs, so it halts after the pair in flight. */
    private void stop() {
        running = false;
        stop.setEnabled(false);
        status.setText(Lang.t("stopping...", "interrompendo..."));
    }

    /** Re-send one entry's request, optionally with its Cookie header removed. */
    private SiteMapCompare.Item requestItem(LogEntry e, boolean stripCookies) {
        HttpMessage req = new HttpMessage(e.request().raw().clone());
        if (stripCookies) req.removeHeader("Cookie");
        HttpClient.Options o = new HttpClient.Options();
        o.unpackGzip = true;
        o.followRedirects = false;
        HttpClient.Result r = new HttpClient().send(e.service(), req, o);
        if (!r.ok()) return null;
        // The body travels with the item, normalised so numbers, ids and
        // session tokens cannot dress a shared page up as a reach; a body that
        // differs between the sessions keeps the row out of the concerns.
        return new SiteMapCompare.Item(e.request().method(), e.url(),
                r.response.statusCode(), r.response.body().length,
                barfsuite.discovery.Soft404.normalize(r.response.bodyText()));
    }

    private void finish(List<SiteMapCompare.Row> result) {
        rows.addAll(result);
        int concerns = 0;
        for (SiteMapCompare.Row row : result) {
            if (row.accessControlConcern()) concerns++;
            model.addRow(new Object[]{row.method(), row.url(),
                    side(row.first()), row.first().present() ? row.first().length() : null,
                    side(row.second()), row.second().present() ? row.second().length() : null,
                    row.verdict().labelL()});
        }
        running = false;
        run.setEnabled(true);
        stop.setEnabled(false);
        if (model.getRowCount() == 0) model.fireTableDataChanged();   // nothing found: back to the empty state
        status.setText(Lang.t("done - ", "concluído - ") + result.size() + Lang.t(" URL(s), ", " URL(s), ")
                + concerns + Lang.t(" possible access-control concern(s)", " possível(is) preocupação(ões) de controle de acesso"));
    }

    private static String side(SiteMapCompare.Side s) {
        return s.present() ? String.valueOf(s.status()) : "-";
    }

    private void showSelected() {
        int view = table.getSelectedRow();
        if (view < 0) return;
        int m = table.convertRowIndexToModel(view);
        if (m < 0 || m >= targets.size()) return;
        // Map the row back to one of the target entries by method+URL.
        String method = String.valueOf(model.getValueAt(m, 0));
        String url = String.valueOf(model.getValueAt(m, 1));
        for (LogEntry e : targets) {
            if (e.request().method().equals(method) && e.url().equals(url)) {
                reqView.setMessage(e.service(), e.request().copy());
                if (e.response() != null) respView.setMessage(e.service(), e.response().copy(), e.request());
                return;
            }
        }
    }

    private String exportText() {
        StringBuilder sb = new StringBuilder("method\turl\tsession1\tsession2\tverdict\n");
        for (SiteMapCompare.Row r : rows) {
            sb.append(r.method()).append('\t').append(r.url()).append('\t')
              .append(side(r.first())).append('\t').append(side(r.second())).append('\t')
              .append(r.verdict().label).append(r.accessControlConcern() ? "  (CONCERN)" : "").append('\n');
        }
        return sb.toString();
    }

    /** Paints the rows that are a possible access-control failure in the error colour. */
    private class ConcernRenderer extends javax.swing.table.DefaultTableCellRenderer {
    public static final long serialVersionUID = 1490170463015189682L;
        @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel,
                boolean focus, int row, int col) {
            Component c = super.getTableCellRendererComponent(t, v, sel, focus, row, col);
            int m = t.convertRowIndexToModel(row);
            boolean concern = m >= 0 && m < rows.size() && rows.get(m).accessControlConcern();
            if (!sel) c.setForeground(concern ? Ui.ERROR_RED : t.getForeground());
            return c;
        }
    }
}
