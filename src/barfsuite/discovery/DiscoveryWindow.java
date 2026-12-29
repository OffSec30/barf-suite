package barfsuite.discovery;

import barfsuite.core.*;
import barfsuite.ui.*;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The content-discovery (forced browse) engagement tool: a popup window opened
 * from the right-click "send to content discovery" action, seeded with the
 * chosen host. Finds unlinked paths and files; crawling remains ZAP's job.
 */
public class DiscoveryWindow extends JFrame {
    public static final long serialVersionUID = 2995548382911902259L;

    private final SuiteContext ctx;
    private final ContentDiscovery engine;

    private final JTextField target = Ui.field("http://");
    private final JTextField extensions = Ui.field("php,bak,txt,zip,old");
    private final JTextField threads = Ui.shortField("10");
    private final JTextField throttle = Ui.shortField("0");
    private final JTextArea words = new JTextArea(String.join("\n", Wordlist.DEFAULT));
    private final ResultModel results = new ResultModel();
    private final JProgressBar progress = new JProgressBar();
    private final JLabel status = Ui.label(Lang.t("ready", "pronto"));
    private JButton start, stop;

    public DiscoveryWindow(SuiteContext ctx, HttpService svc) {
        super(Lang.t("content discovery", "descoberta de conteúdo"));
        this.ctx = ctx;
        this.engine = new ContentDiscovery(ctx);
        if (svc != null) target.setText(svc.url());

        words.setFont(Ui.MONO);
        JButton load = Ui.button("load wordlist...", "carregar wordlist...",
                "Replace the wordlist from a file", "Trocar a wordlist a partir de um arquivo");
        load.addActionListener(e -> loadWordlist());
        start = Ui.primaryButton("start", "iniciar",
                "Begin content discovery", "Iniciar a descoberta de conteúdo");
        stop = Ui.button(Lang.t("stop", "parar"));
        stop.setEnabled(false);
        start.addActionListener(e -> start());
        stop.addActionListener(e -> stop());

        JPanel top = Ui.form(
                Lang.t("target", "alvo"), target,
                Lang.t("extensions (comma-separated)", "extensões (separadas por vírgula)"), extensions,
                Lang.t("threads", "threads"), threads,
                Lang.t("throttle (ms)", "throttle (ms)"), throttle);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        controls.add(start); controls.add(stop); controls.add(load); controls.add(status);

        JPanel left = new JPanel(new BorderLayout());
        left.add(top, BorderLayout.NORTH);
        left.add(controls, BorderLayout.CENTER);
        JPanel wordPanel = new JPanel(new BorderLayout());
        wordPanel.add(Ui.bold(" wordlist"), BorderLayout.NORTH);
        wordPanel.add(Ui.scroll(words), BorderLayout.CENTER);

        JTable table = new JTable(results);
        Ui.styleTable(table);
        Ui.distributeWidths(table, 320, 70, 90);

        JSplitPane leftSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, left, wordPanel);
        leftSplit.setDividerSize(1);
        Ui.balance(leftSplit, 0.35);
        JPanel resultsPanel = new JPanel(new BorderLayout());
        resultsPanel.add(Ui.bold(" " + Lang.t("discovered content", "conteúdo descoberto")), BorderLayout.NORTH);
        // Until a request finds something, the results pane says so.
        JPanel resultCards = new JPanel(new CardLayout());
        resultCards.add(barfsuite.ui.EmptyState.of(
                Lang.t("No content discovered yet", "Nenhum conteúdo descoberto ainda"),
                Lang.t("Paths and files the target serves are listed here. Press start to probe the target with the wordlist.",
                        "Caminhos e arquivos que o alvo serve aparecerão aqui. Pressione iniciar para sondar o alvo com a wordlist."),
                barfsuite.ui.EmptyState::openDocs), "empty");
        resultCards.add(Ui.scroll(table), "results");
        Runnable syncResults = () -> ((CardLayout) resultCards.getLayout())
                .show(resultCards, results.getRowCount() == 0 ? "empty" : "results");
        results.addTableModelListener(e -> syncResults.run());
        syncResults.run();
        resultsPanel.add(resultCards, BorderLayout.CENTER);
        resultsPanel.add(progress, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftSplit, resultsPanel);
        split.setDividerSize(1);
        Ui.balance(split, 0.42);

        setLayout(new BorderLayout());
        add(split, BorderLayout.CENTER);
        // Dispose on close so the window and its engine are released; the
        // stop() below still runs first, as windowClosing precedes disposal.
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 900), screen.width), Math.min(Math.max(getHeight(), 560), screen.height));
        setLocationRelativeTo(ctx.frame());
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) { engine.stop(); }
        });
    }

    private void loadWordlist() {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try { words.setText(java.nio.file.Files.readString(fc.getSelectedFile().toPath())); }
        catch (Exception ex) {
            Debug.error("wordlist load failed", ex);
            JOptionPane.showMessageDialog(this, Lang.t("The wordlist file could not be read.", "Não foi possível ler o arquivo de wordlist."),
                    Lang.t("Content discovery", "Descoberta de conteúdo"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void start() {
        HttpService base;
        try {
            String url = target.getText().trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://" + url;
            base = HttpService.parse(url);
            if (base == null || base.host().isEmpty()) throw new IllegalArgumentException("bad target");
        } catch (Exception e) {
            status.setText(Lang.t("enter a valid target, e.g. http://host", "insira um alvo válido, ex.: http://host"));
            return;
        }
        List<String> ext = new ArrayList<>();
        for (String s : extensions.getText().split(",")) if (!s.isBlank()) ext.add(s.trim());
        List<String> lines = new ArrayList<>();
        for (String s : words.getText().split("\n")) lines.add(s);
        List<String> paths = Wordlist.candidates(lines, ext);

        int th; long thr;
        try { th = Math.max(1, Integer.parseInt(threads.getText().trim())); } catch (Exception e) { th = 10; }
        try { thr = Math.max(0, Long.parseLong(throttle.getText().trim())); } catch (Exception e) { thr = 0; }

        results.clear();
        progress.setMaximum(Math.max(1, paths.size()));
        progress.setValue(0);
        status.setText(Lang.t("running ", "executando ") + paths.size() + Lang.t(" requests...", " requisições..."));
        start.setEnabled(false);
        stop.setEnabled(true);

        engine.start(base, paths, th, thr, new ContentDiscovery.Listener() {
            @Override public void hit(String path, int statusCode, int length) {
                SwingUtilities.invokeLater(() -> results.add(path, statusCode, length));
            }
            @Override public void soft404(String path, int statusCode, int length) {
                SwingUtilities.invokeLater(() -> results.soft(path, length));
            }
            @Override public void progress(int done, int total) {
                SwingUtilities.invokeLater(() -> {
                    progress.setValue(done);
                    status.setText(done + " / " + total + " (" + counts() + ")");
                });
            }
            @Override public void finished() {
                SwingUtilities.invokeLater(() -> {
                    status.setText(Lang.t("finished - ", "concluído - ") + counts());
                    start.setEnabled(true);
                    stop.setEnabled(false);
                });
            }
            /** Soft 404s are shown but never counted as found. */
            private String counts() {
                int soft = results.softCount();
                return results.hits() + Lang.t(" found", " encontrados")
                        + (soft == 0 ? "" : Lang.t(", " + soft + " soft 404", ", " + soft + " soft 404"));
            }
        });
    }

    private void stop() {
        engine.stop();
        status.setText(Lang.t("stopped", "parado"));
        start.setEnabled(true);
        stop.setEnabled(false);
    }

    private static final class ResultModel extends AbstractTableModel {
    public static final long serialVersionUID = 7321915995880706224L;
        private final String[] cols = {Lang.t("path", "caminho"), Lang.t("status", "status"), Lang.t("length", "tamanho")};
        private final List<Object[]> rows = new ArrayList<>();
        private int hits, soft;
        /** A real find. */
        void add(String path, int status, int length) {
            hits++;
            rows.add(new Object[]{path, status, length});
            fireTableRowsInserted(rows.size() - 1, rows.size() - 1);
        }
        /** A custom not-found page served with a 200: listed for inspection, but not a find. */
        void soft(String path, int length) {
            soft++;
            rows.add(new Object[]{path, Lang.t("soft 404", "soft 404"), length});
            fireTableRowsInserted(rows.size() - 1, rows.size() - 1);
        }
        int hits() { return hits; }
        int softCount() { return soft; }
        void clear() { hits = 0; soft = 0; rows.clear(); fireTableDataChanged(); }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? String.class : Object.class; }
        @Override public Object getValueAt(int r, int c) { return rows.get(r)[c]; }
    }
}
