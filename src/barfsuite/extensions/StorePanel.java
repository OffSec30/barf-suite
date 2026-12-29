package barfsuite.extensions;

import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Extensions > Store: a searchable list of the engine's marketplace add-ons on
 * the left and the selected add-on's detail card on the right: name and authors,
 * rating, popularity, version and update date (when known), description,
 * features, usage, source and estimated system impact, with Install at the top.
 */
public final class StorePanel extends JPanel {
    public static final long serialVersionUID = 6145008072543730033L;

    private final List<Catalogue.Entry> all = Catalogue.load();
    private final List<Catalogue.Entry> shown = new ArrayList<>(all);
    private final java.util.Set<String> installed = new java.util.HashSet<>();
    private final ListModel model = new ListModel();
    private final JTable list = new JTable(model);
    private final JPanel detail = new JPanel(new BorderLayout());

    // While the search shows nothing the list gives way to a friendly hint.
    private final CardLayout listCards = new CardLayout();
    private final JPanel listPane = new JPanel(listCards);
    private final JPanel listEmpty = barfsuite.ui.EmptyState.of(barfsuite.ui.EmptyState.art(0.6), 8,
            Lang.t("No add-ons found", "Nenhum complemento encontrado"),
            Lang.t("Try a different search, or add entries to the catalogue.",
                    "Tente outra pesquisa ou adicione entradas ao catálogo."),
            200, barfsuite.ui.Theme.CONTENT);

    public StorePanel() {
        super(new BorderLayout());
        setOpaque(false);
        // What is marked as installed is what the engine really carries.
        try {
            barfsuite.engine.ZapEngine engine = barfsuite.engine.ZapEngine.shared();
            if (engine != null) installed.addAll(engine.addons());
        } catch (RuntimeException ignore) { /* no engine: nothing is installed */ }

        // ---- left: search + name list ----
        JTextField search = Ui.field("");
        search.putClientProperty("JTextField.placeholderText", Lang.t("Search", "Pesquisar"));
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filter(search.getText()); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filter(search.getText()); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filter(search.getText()); }
        });
        Ui.styleTable(list);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setShowGrid(false);
        list.getColumnModel().getColumn(0).setMaxWidth(24);
        list.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean f, int r, int c) {
                super.getTableCellRendererComponent(t, "", sel, f, r, c);
                setIcon(Boolean.TRUE.equals(v) ? Glyphs.bookmark(14, Ui.ACCENT, true) : null);
                setHorizontalAlignment(CENTER);
                return this;
            }
        });
        list.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) showSelected();
        });
        JPanel left = new JPanel(new BorderLayout(0, 6));
        left.setOpaque(false);
        left.setBorder(Ui.pad(10, 10, 10, 6));
        JPanel searchRow = new JPanel(new BorderLayout());
        searchRow.setOpaque(false);
        searchRow.add(search, BorderLayout.CENTER);
        left.add(searchRow, BorderLayout.NORTH);
        JScrollPane sp = Ui.scroll(list);
        sp.setPreferredSize(new Dimension(Ui.em(260), 10));
        listPane.setOpaque(false);
        listPane.add(sp, "list");
        listPane.add(listEmpty, "empty");
        left.add(listPane, BorderLayout.CENTER);

        // ---- right: detail card ----
        detail.setOpaque(false);
        detail.setBorder(Ui.pad(10, 12, 10, 12));
        showEmpty();

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, detail);
        split.setDividerSize(1);
        split.setBorder(null);
        split.setDividerLocation(Ui.em(290));
        add(split, BorderLayout.CENTER);
        if (!shown.isEmpty()) list.setRowSelectionInterval(0, 0);
        flipList();
    }

    private void filter(String q) {
        String needle = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Catalogue.Entry x : all) {
            if (needle.isEmpty() || x.name().toLowerCase(Locale.ROOT).contains(needle)
                    || x.description().toLowerCase(Locale.ROOT).contains(needle)
                    || x.id().toLowerCase(Locale.ROOT).contains(needle)) shown.add(x);
        }
        model.fireTableDataChanged();
        if (!shown.isEmpty()) list.setRowSelectionInterval(0, 0); else showEmpty();
        flipList();
    }

    /** Swap the left list for the friendly hint while the search shows nothing. */
    private void flipList() {
        listCards.show(listPane, shown.isEmpty() ? "empty" : "list");
    }

    private Catalogue.Entry selected() {
        int r = list.getSelectedRow();
        return r < 0 || r >= shown.size() ? null : shown.get(r);
    }

    private void showEmpty() {
        detail.removeAll();
        detail.add(barfsuite.ui.EmptyState.of(Lang.t("Nothing to show", "Nada a mostrar"),
                all.isEmpty()
                ? Lang.t("The catalogue is empty. Add entries to ", "O catálogo está vazio. Adicione entradas em ") + Catalogue.userFile()
                : Lang.t("Select an extension to see its details.", "Selecione uma extensão para ver os detalhes dela."),
                null), BorderLayout.CENTER);
        detail.revalidate();
        detail.repaint();
    }

    private void showSelected() {
        Catalogue.Entry x = selected();
        if (x == null) { showEmpty(); return; }
        detail.removeAll();
        detail.add(Ui.scroll(card(x)), BorderLayout.CENTER);
        detail.revalidate();
        detail.repaint();
    }

    /** The detail card, laid out top to bottom like the reference store. */
    private JComponent card(Catalogue.Entry x) {
        JPanel col = new JPanel();
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        col.setOpaque(false);
        col.setBorder(Ui.pad(4, 6, 20, 6));

        // Title row: icon + name, Submit rating + Install on the right.
        JPanel title = new JPanel(new BorderLayout(10, 0));
        title.setOpaque(false);
        JLabel name = new JLabel(x.name(), Glyphs.bolt(18, Ui.ACCENT), SwingConstants.LEADING);
        name.setFont(Ui.BOLD.deriveFont((float) Ui.em(17)));
        name.setIconTextGap(10);
        title.add(name, BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton rate = Glyphs.button(Glyphs.star(14, Theme.MUTED, false), Lang.t("Rate this extension", "Avaliar esta extensão"), null);
        rate.setText(Lang.t("Submit rating", "Enviar avaliação"));
        rate.setFont(Ui.PLAIN);
        rate.setForeground(Theme.MUTED);
        rate.addActionListener(e -> JOptionPane.showMessageDialog(this,
                Lang.t("Ratings are collected on the add-on's marketplace page.", "As avaliações são coletadas na página do complemento no marketplace."),
                Lang.t("Submit rating", "Enviar avaliação"), JOptionPane.INFORMATION_MESSAGE));
        boolean isInstalled = installed.contains(x.id());
        JButton install = Ui.primaryButton(isInstalled ? Lang.t("Installed", "Instalada") : Lang.t("Install", "Instalar"),
                isInstalled ? Lang.t("This add-on is included with the engine", "Este complemento já vem com o motor")
                            : Lang.t("Open the add-on's page; installation from within the suite is not yet supported",
                                     "Abre a página do complemento; a instalação de dentro da suíte ainda não é suportada"));
        install.setEnabled(!isInstalled);
        install.addActionListener(e -> install(x, install));
        actions.add(rate);
        actions.add(install);
        title.add(actions, BorderLayout.EAST);
        add(col, title);

        // Authors line.
        if (!x.authors().isBlank()) {
            JLabel by = Ui.label(x.authors());
            by.setForeground(Theme.MUTED);
            by.setBorder(Ui.pad(2, 28, 0, 0));
            add(col, by);
        }
        add(col, Box.createVerticalStrut(10));

        // Stats row: rating | popularity | version | updated. Only facts we have.
        JPanel stats = new JPanel(new GridLayout(1, 0, 20, 0));
        stats.setOpaque(false);
        if (x.rating() > 0) stats.add(stat(Lang.t("Rating:", "Avaliação:"), stars(x.rating())));
        if (x.popularity() > 0) stats.add(stat(Lang.t("Popularity:", "Popularidade:"), meter(x.popularity())));
        if (!x.version().isBlank()) stats.add(stat(Lang.t("Version:", "Versão:"), Ui.label(x.version())));
        if (!x.updated().isBlank()) stats.add(stat(Lang.t("Updated:", "Atualizado:"), Ui.label(x.updated())));
        if (stats.getComponentCount() > 0) {
            add(col, stats);
            add(col, rule());
        }

        // Description, note.
        if (!x.description().isBlank()) add(col, para(x.description()));
        if (!x.note().isBlank()) {
            JTextArea n = para(Lang.t("Note: ", "Nota: ") + x.note());
            n.setForeground(Ui.ERROR_RED);
            add(col, n);
        }

        if (!x.features().isEmpty()) {
            add(col, Box.createVerticalStrut(8));
            add(col, Ui.bold(Lang.t("Features", "Funcionalidades")));
            for (String f : x.features()) add(col, bullet("•  " + f));
        }
        if (!x.usage().isEmpty()) {
            add(col, Box.createVerticalStrut(8));
            add(col, Ui.bold(Lang.t("Usage", "Uso")));
            int i = 1;
            for (String u : x.usage()) add(col, bullet((i++) + ".  " + u));
        }

        if (!x.source().isBlank() && x.source().startsWith("http")) {
            add(col, rule());
            JPanel src = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            src.setOpaque(false);
            src.add(Ui.bold(Lang.t("Source:", "Fonte:")));
            src.add(link(x.source(), x.source()));
            add(col, src);
        }
        if (x.page().startsWith("http")) {
            JPanel page = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            page.setOpaque(false);
            page.add(Ui.bold(Lang.t("Marketplace page:", "Página no marketplace:")));
            page.add(link(x.page(), x.page()));
            add(col, page);
        }

        add(col, Box.createVerticalStrut(12));
        JPanel impactHead = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        impactHead.setOpaque(false);
        impactHead.add(new JLabel(Glyphs.help(16, Theme.MUTED)));
        impactHead.add(Ui.bold(Lang.t("Estimated system impact", "Impacto estimado no sistema")));
        add(col, impactHead);
        JPanel impact = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        impact.setOpaque(false);
        impact.add(Ui.label(Lang.t("Overall:", "Geral:")));
        impact.add(Ui.bold(x.impact().isBlank() ? Lang.t("Not measured", "Não medido") : x.impact()));
        add(col, impact);
        return col;
    }

    private void install(Catalogue.Entry x, JButton button) {
        // Nothing was installed, so nothing is marked as installed: the add-on's
        // page is opened, and the feature says of itself that it is not built yet.
        barfsuite.ui.Unbuilt.EXT_STORE.showDialog(this);
    }

    // ---- small layout helpers ----

    private static void add(JPanel col, Component c) {
        if (c instanceof JComponent jc) {
            jc.setAlignmentX(Component.LEFT_ALIGNMENT);
            Dimension p = jc.getPreferredSize();
            jc.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.height));
        }
        col.add(c);
    }

    private static JPanel stat(String label, Component value) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        p.setOpaque(false);
        p.add(Ui.bold(label));
        p.add(value);
        return p;
    }

    private static JComponent stars(double rating) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 1, 0));
        p.setOpaque(false);
        for (int i = 1; i <= 5; i++) p.add(new JLabel(Glyphs.star(14, Ui.ACCENT, i <= Math.round(rating))));
        return p;
    }

    private static JComponent meter(int pct) {
        JProgressBar bar = new JProgressBar(0, 100);
        bar.setValue(Math.max(0, Math.min(100, pct)));
        bar.setPreferredSize(new Dimension(110, 6));
        bar.setBorderPainted(false);
        bar.setForeground(Ui.ACCENT);
        return bar;
    }

    private static JComponent rule() {
        JSeparator s = new JSeparator();
        s.setBorder(Ui.pad(10, 0, 10, 0));
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(Ui.pad(10, 0, 10, 0));
        wrap.add(s, BorderLayout.CENTER);
        return wrap;
    }

    private static JTextArea para(String text) {
        JTextArea a = Ui.note(text);
        Ui.sizeNote(a, 760);
        return a;
    }

    private static JTextArea bullet(String text) {
        JTextArea a = Ui.note(text);
        a.setBorder(Ui.pad(0, 14, 0, 0));
        Ui.sizeNote(a, 740);
        return a;
    }

    private static JComponent link(String text, String url) {
        JLabel l = new JLabel("<html><u>" + text + "</u></html>");
        l.setFont(Ui.PLAIN);
        l.setForeground(Theme.ACCENT);   // the same link tone the HTML panes use, in either theme
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (!barfsuite.ui.AboutDialog.open(url)) {
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                            .setContents(new java.awt.datatransfer.StringSelection(url), null);
                    JOptionPane.showMessageDialog(e.getComponent(),
                            Lang.t("Could not open a browser.\nThe link has been copied to the clipboard:\n",
                                    "Não foi possível abrir um navegador.\nO link foi copiado para a área de transferência:\n") + url,
                            Lang.t("Open link", "Abrir link"), JOptionPane.INFORMATION_MESSAGE);
                }
            }
        });
        return l;
    }

    private final class ListModel extends AbstractTableModel {
    public static final long serialVersionUID = -215119342988772605L;
        @Override public int getRowCount() { return shown.size(); }
        @Override public int getColumnCount() { return 2; }
        @Override public String getColumnName(int c) { return c == 0 ? "" : Lang.t("Name", "Nome"); }
        @Override public Object getValueAt(int r, int c) {
            Catalogue.Entry x = shown.get(r);
            return c == 0 ? installed.contains(x.id()) : x.name();
        }
    }
}
