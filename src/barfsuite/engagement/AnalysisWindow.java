package barfsuite.engagement;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The Analyse target engagement tool: a summary of how much there is to test
 * at or below the selected URL, with the dynamic URLs, the static URLs and the
 * parameters each listed on its own tab.
 */
public class AnalysisWindow extends JFrame {
    public static final long serialVersionUID = 9168743714682081761L;

    public AnalysisWindow(SuiteContext ctx, HttpService svc, HttpMessage req) {
        super(Lang.t("target analyser", "analisador de alvo"));
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        String path = req == null || req.path() == null || req.path().isEmpty() ? "/" : req.path();

        List<LogEntry> in = new ArrayList<>();
        for (LogEntry e : ctx.store().all()) {
            if (e.request() == null) continue;
            if (!e.service().host().equalsIgnoreCase(svc.host()) || e.service().port() != svc.port()) continue;
            if (FindWindow.under(e.request().path(), path)) in.add(e);
        }
        TargetAnalysis a = TargetAnalysis.of(in);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Ui.PLAIN);
        tabs.addTab(Lang.t("Summary", "Resumo"), summary(a, svc.url() + path));

        DefaultTableModel dyn = model(Lang.t("Method", "Método"), "URL", Lang.t("Parameters", "Parâmetros"), Lang.t("Names", "Nomes"));
        for (TargetAnalysis.Url u : a.dynamicUrls()) {
            dyn.addRow(new Object[]{u.method, u.url, u.parameters.size(), String.join(", ", u.parameters)});
        }
        tabs.addTab(Lang.t("Dynamic URLs", "URLs dinâmicas"), table(dyn,
                Lang.t("No dynamic URLs", "Nenhuma URL dinâmica"),
                Lang.t("URLs that take parameters, at or below the chosen path, are listed here.",
                        "URLs que levam parâmetros, abaixo do caminho escolhido, aparecem aqui."),
                70, 420, 90, 320));

        DefaultTableModel stat = model(Lang.t("Method", "Método"), "URL");
        for (TargetAnalysis.Url u : a.staticUrls()) stat.addRow(new Object[]{u.method, u.url});
        tabs.addTab(Lang.t("Static URLs", "URLs estáticas"), table(stat,
                Lang.t("No static URLs", "Nenhuma URL estática"),
                Lang.t("URLs without parameters, at or below the chosen path, are listed here.",
                        "URLs sem parâmetros, abaixo do caminho escolhido, aparecem aqui."),
                70, 830));

        DefaultTableModel par = model(Lang.t("Name", "Nome"), Lang.t("Type", "Tipo"), "URLs", Lang.t("Seen on", "Visto em"));
        for (TargetAnalysis.Parameter p : a.parameters()) {
            par.addRow(new Object[]{p.name, String.join(", ", p.types), p.urls.size(), String.join("  ", p.urls)});
        }
        tabs.addTab(Lang.t("Parameters", "Parâmetros"), table(par,
                Lang.t("No parameters seen", "Nenhum parâmetro visto"),
                Lang.t("Parameter names observed in the requests are listed here.",
                        "Nomes de parâmetros observados nas requisições aparecem aqui."),
                160, 110, 70, 560));

        JPanel root = new JPanel(new BorderLayout());
        root.setBorder(Ui.pad(10, 10, 10, 10));
        root.add(tabs, BorderLayout.CENTER);
        setContentPane(root);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 960), screen.width), Math.min(Math.max(getHeight(), 620), screen.height));
        setLocationRelativeTo(ctx.frame());
    }

    private static DefaultTableModel model(String... cols) {
        return new DefaultTableModel(cols, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
            @Override public Class<?> getColumnClass(int c) {
                return getRowCount() > 0 && getValueAt(0, c) instanceof Integer ? Integer.class : String.class;
            }
        };
    }

    /** A table in its tab, or, when there is nothing to list, a friendly empty state saying what belongs there. */
    private static JComponent table(DefaultTableModel m, String emptyTitle, String emptyText, int... widths) {
        JTable t = new JTable(m);
        Ui.styleTable(t);
        Ui.distributeWidths(t, widths);
        t.setRowSorter(new barfsuite.ui.NumberSorter<>(t.getModel()));
        if (m.getRowCount() > 0) return Ui.scroll(t);
        JPanel cards = new JPanel(new CardLayout());
        cards.add(barfsuite.ui.EmptyState.of(emptyTitle, emptyText, null), "empty");
        cards.add(Ui.scroll(t), "table");
        ((CardLayout) cards.getLayout()).show(cards, "empty");
        return cards;
    }

    private static JComponent summary(TargetAnalysis a, String scope) {
        JPanel form = Ui.form(
                Lang.t("Analysed:", "Analisado:"), Ui.label(scope),
                Lang.t("Number of dynamic URLs:", "Número de URLs dinâmicas:"), Ui.bold(String.valueOf(a.dynamicUrls().size())),
                Lang.t("Number of static URLs:", "Número de URLs estáticas:"), Ui.bold(String.valueOf(a.staticUrls().size())),
                Lang.t("Number of parameters:", "Número de parâmetros:"), Ui.bold(String.valueOf(a.parameterInstances())),
                Lang.t("Number of unique parameter names:", "Número de nomes de parâmetros únicos:"), Ui.bold(String.valueOf(a.parameters().size())));
        JPanel p = Ui.vbox(
                Ui.heading("Summary", "Resumo"),
                Ui.note(Lang.t("Dynamic URLs take parameters; static URLs do not. The number of "
                        + "parameters is an approximate indicator of the effort required to test "
                        + "this part of the application thoroughly.",
                        "URLs dinâmicas levam parâmetros; URLs estáticas não. O número de "
                        + "parâmetros é um indicador aproximado do esforço necessário para testar "
                        + "esta parte da aplicação a fundo.")),
                form);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setBorder(Ui.pad(12, 12, 12, 12));
        wrap.add(p, BorderLayout.NORTH);
        return wrap;
    }
}
