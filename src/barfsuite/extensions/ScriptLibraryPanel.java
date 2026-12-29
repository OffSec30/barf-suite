package barfsuite.extensions;

import barfsuite.core.Debug;
import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * A library of small scripts that tools across the suite run: filters,
 * custom actions and custom scan checks. One screen manages them all: a table
 * (name, function, location, modified) with New / Import and edit, duplicate,
 * export and delete, and a script editor on the right. Scripts are files under
 * {@code ~/.barfsuite/scripts/<function>/<name>.java}, so they survive restarts
 * and can be shared.
 *
 * <p>Built for two homes: the Extensions tab's library (every function) and
 * the Custom scan checks tab (one function), by passing the function filter.
 */
public final class ScriptLibraryPanel extends JPanel {
    public static final long serialVersionUID = -7564797007416713790L;

    /** What a script does; each function has its own signature. */
    public enum Function {
        FILTER("Filter", "Filtro", "boolean matches(HttpRequestResponse requestResponse, Utilities utilities)"),
        CUSTOM_ACTION("Custom action", "Ação personalizada", "void action(HttpRequestResponse requestResponse, Utilities utilities)"),
        SCAN_CHECK("Custom scan check", "Verificação de scan personalizada", "List<Issue> check(HttpRequestResponse base, Utilities utilities)"),
        TABLE_COLUMN("Custom column", "Coluna personalizada", "Object column(HttpRequestResponse requestResponse, Utilities utilities)");
        public final String label, signature;
        private final String labelPt;
        Function(String label, String labelPt, String signature) { this.label = label; this.labelPt = labelPt; this.signature = signature; }
        public static Function of(String label) {
            for (Function f : values()) if (f.label.equalsIgnoreCase(label) || f.name().equalsIgnoreCase(label)) return f;
            return FILTER;
        }
        /** The function's name in the chosen language, for display only. */
        public String labelL() { return Lang.t(label, labelPt); }
        String dir() { return name().toLowerCase().replace('_', '-'); }
    }

    public record Script(String name, Function function, Path file, long modified) {}

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss dd MMM yyyy").withZone(ZoneId.systemDefault());

    private final Function only;              // null = every function
    private final List<Script> scripts = new ArrayList<>();
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{Lang.t("Name", "Nome"), Lang.t("Function", "Função"), Lang.t("Location", "Localização"),
                    Lang.t("Date last modified", "Data da última modificação")}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable table = new JTable(model);
    private final JPanel right = new JPanel(new BorderLayout());
    private final JTextArea editor = Ui.undoable(new JTextArea());
    private final JTextField nameField = Ui.field("");
    private final JComboBox<String> functionBox;
    private Script editing;
    private final JButton edit, duplicate, export, delete;

    // While the library holds no matching script the list gives way to a
    // friendly hint.
    private final CardLayout listCards = new CardLayout();
    private final JPanel listPane = new JPanel(listCards);
    private final JPanel listEmpty = barfsuite.ui.EmptyState.of(barfsuite.ui.EmptyState.art(0.6), 8,
            Lang.t("No scripts found", "Nenhum script encontrado"),
            Lang.t("Create one with New, or import a script file.", "Crie um com Novo ou importe um arquivo de script."),
            240, barfsuite.ui.Theme.CONTENT);

    public static Path root() { return Path.of(System.getProperty("user.home", "."), ".barfsuite", "scripts"); }

    /**
     * @param only       restrict to one function (the Custom scan checks tab), or null for all
     * @param title      the heading
     * @param blurb      the one-paragraph description under it
     * @param emptyTitle the empty-state headline on the right
     */
    public ScriptLibraryPanel(Function only, String title, String blurb, String emptyTitle, String emptyText) {
        super(new BorderLayout(0, 8));
        this.only = only;
        setOpaque(false);
        setBorder(Ui.pad(10, 12, 10, 12));

        String[] fnames = new String[Function.values().length];
        for (int i = 0; i < fnames.length; i++) fnames[i] = Function.values()[i].label;
        functionBox = Ui.combo(fnames);

        // Header: heading + blurb; GitHub + help on the right.
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Ui.vbox(Ui.heading(title), Ui.note(blurb)), BorderLayout.CENTER);
        JPanel hr = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        hr.setOpaque(false);
        hr.add(Glyphs.button(Glyphs.github(18, Theme.ICON), Lang.t("Ready-to-use scripts on GitHub", "Scripts prontos no GitHub"), () -> barfsuite.ui.Unbuilt.openProject(this)));
        hr.add(Glyphs.button(Glyphs.help(), Lang.t("About scripts", "Sobre scripts"), () -> JOptionPane.showMessageDialog(this,
                Lang.t("Scripts are small Java methods that tools run at a defined point.\n"
              + "Each function has a fixed signature, which is shown in the editor.\n"
              + "Files are stored under ", "Scripts são pequenos métodos Java que as ferramentas executam em um ponto definido.\n"
              + "Cada função tem uma assinatura fixa, mostrada no editor.\n"
              + "Os arquivos ficam em ") + root() + ".", Lang.t("Script library", "Biblioteca de scripts"), JOptionPane.INFORMATION_MESSAGE)));
        head.add(hr, BorderLayout.EAST);
        add(head, BorderLayout.NORTH);

        // Left column: toolbar, filter bar, table.
        JButton neu = Ui.primaryButton("New", "Novo", "create a script", "criar um script");
        neu.setIcon(Glyphs.plusRing(14, Theme.ON_ACCENT));
        JButton importB = Ui.button("Import", "Importar", "Import a script file", "Importar um arquivo de script");
        edit = Glyphs.button(Glyphs.pencil(), Lang.t("Edit", "Editar"), this::editSelected);
        duplicate = Glyphs.button(Glyphs.copy(), Lang.t("Duplicate", "Duplicar"), this::duplicateSelected);
        export = Glyphs.button(Glyphs.export(), Lang.t("Export", "Exportar"), this::exportSelected);
        delete = Glyphs.button(Glyphs.trash(), Lang.t("Delete", "Excluir"), this::deleteSelected);
        neu.addActionListener(e -> newScript());
        importB.addActionListener(e -> importScript());
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        tools.setOpaque(false);
        tools.add(neu); tools.add(importB);
        tools.add(Box.createHorizontalStrut(6));
        tools.add(edit); tools.add(duplicate); tools.add(export); tools.add(delete);

        JButton filter = Ui.filterButton();
        filter.setText(Lang.t("Filter settings: Showing all items", "Filtro: mostrando todos os itens"));
        JTextField search = Ui.field("");
        search.putClientProperty("JTextField.placeholderText", Lang.t("Search", "Pesquisar"));
        JButton kebab = Glyphs.menuButton(Lang.t("More", "Mais"), () -> {
            JPopupMenu m = new JPopupMenu();
            JMenuItem open = new JMenuItem(Lang.t("Open scripts folder", "Abrir pasta de scripts"));
            open.setFont(Ui.PLAIN);
            open.addActionListener(e -> { try { Desktop.getDesktop().open(root().toFile()); } catch (Exception ignore) { } });
            m.add(open);
            return m;
        });
        JPanel fbar = Ui.filterBar(filter, search, kebab);
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { reload(search.getText()); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { reload(search.getText()); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { reload(search.getText()); }
        });

        Ui.styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        Ui.distributeWidths(table, 160, 110, 160, 140);
        table.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) onSelect(); });
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { if (e.getClickCount() == 2) editSelected(); }
        });

        JPanel left = new JPanel(new BorderLayout(0, 6));
        left.setOpaque(false);
        left.add(Ui.vbox(tools, Box.createVerticalStrut(4), fbar), BorderLayout.NORTH);
        JScrollPane sp = Ui.scroll(table);
        sp.setPreferredSize(new Dimension(Ui.em(600), 10));
        listPane.setOpaque(false);
        listPane.add(sp, "list");
        listPane.add(listEmpty, "empty");
        left.add(listPane, BorderLayout.CENTER);

        // Right: empty state or editor.
        right.setOpaque(false);
        emptyTitleText = emptyTitle;
        emptyBody = emptyText;
        showEmpty();

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setDividerSize(1);
        split.setBorder(null);
        split.setDividerLocation(Ui.em(610));
        add(split, BorderLayout.CENTER);
        reload("");
    }

    private final String emptyTitleText, emptyBody;

    private void showEmpty() {
        right.removeAll();
        JPanel col = new JPanel();
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        col.setOpaque(false);
        JLabel icon = new JLabel(Glyphs.bolt(64, Ui.ACCENT));
        icon.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel h = new JLabel(emptyTitleText);
        h.setFont(Ui.BOLD.deriveFont((float) Ui.em(18)));
        h.setAlignmentX(Component.CENTER_ALIGNMENT);
        JTextArea t = Ui.note(emptyBody);
        Ui.sizeNote(t, 420);
        t.setAlignmentX(Component.CENTER_ALIGNMENT);
        JButton learn = Ui.button(Lang.t("Learn more", "Saiba mais"));
        learn.addActionListener(e -> barfsuite.ui.Unbuilt.openProject(this));
        JButton neu = Ui.primaryButton("New script", "Novo script", "create a script", "criar um script");
        neu.setIcon(Glyphs.plusRing(14, Theme.ON_ACCENT));
        neu.addActionListener(e -> newScript());
        JPanel btns = Ui.row(learn, neu);
        btns.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel gh = new JLabel("<html><u>" + Lang.t("View GitHub repository", "Ver repositório no GitHub") + "</u></html>");
        gh.setFont(Ui.PLAIN);
        gh.setForeground(Theme.ACCENT);
        gh.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        gh.setAlignmentX(Component.CENTER_ALIGNMENT);
        gh.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { barfsuite.ui.Unbuilt.openProject(ScriptLibraryPanel.this); }
        });
        col.add(Box.createVerticalGlue());
        col.add(icon); col.add(Box.createVerticalStrut(18));
        col.add(h); col.add(Box.createVerticalStrut(14));
        col.add(t); col.add(Box.createVerticalStrut(16));
        col.add(btns); col.add(Box.createVerticalStrut(12));
        col.add(gh);
        col.add(Box.createVerticalGlue());
        JPanel wrap = new JPanel(new GridBagLayout());
        wrap.setOpaque(false);
        wrap.add(col, new GridBagConstraints());
        right.add(wrap, BorderLayout.CENTER);
        right.revalidate();
        right.repaint();
        editing = null;
        enableRowActions(false);
    }

    private void showEditor(Script s, String text) {
        right.removeAll();
        editing = s;
        nameField.setText(s == null ? "" : s.name());
        functionBox.setSelectedItem(s == null ? (only == null ? Function.FILTER.label : only.label) : s.function().label);
        functionBox.setEnabled(only == null);
        editor.setText(text);
        editor.setFont(Ui.MONO);
        editor.setCaretPosition(0);

        JPanel form = Ui.form(Lang.t("Name", "Nome"), nameField, Lang.t("Function", "Função"), functionBox);
        JLabel sig = Ui.label(Function.of(String.valueOf(functionBox.getSelectedItem())).signature);
        sig.setFont(Ui.MONO);
        sig.setForeground(Theme.MUTED);
        for (var al : functionBox.getActionListeners()) functionBox.removeActionListener(al);
        functionBox.addActionListener(e -> sig.setText(Function.of(String.valueOf(functionBox.getSelectedItem())).signature));
        JButton save = Ui.primaryButton("Save", "Salvar", "Save the script to the library", "Salva o script na biblioteca");
        JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        save.addActionListener(e -> save());
        cancel.addActionListener(e -> { onSelect(); });
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        bar.setOpaque(false);
        bar.add(cancel); bar.add(save);

        JPanel top = Ui.vbox(form, Box.createVerticalStrut(4), sig);
        top.setBorder(Ui.pad(0, 0, 6, 0));
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setOpaque(false);
        p.setBorder(Ui.pad(0, 8, 0, 0));
        p.add(top, BorderLayout.NORTH);
        p.add(Ui.scroll(editor), BorderLayout.CENTER);
        p.add(bar, BorderLayout.SOUTH);
        right.add(p, BorderLayout.CENTER);
        right.revalidate();
        right.repaint();
    }

    private void enableRowActions(boolean on) {
        edit.setEnabled(on); duplicate.setEnabled(on); export.setEnabled(on); delete.setEnabled(on);
    }

    // ---- actions ----

    private Script selected() {
        int r = table.getSelectedRow();
        return r < 0 || r >= scripts.size() ? null : scripts.get(r);
    }

    private void onSelect() {
        Script s = selected();
        enableRowActions(s != null);
        if (s == null) { showEmpty(); return; }
        showEditor(s, read(s.file()));
    }

    private void newScript() {
        Function f = only == null ? Function.FILTER : only;
        showEditor(null, "// " + f.signature + "\n" + template(f));
        nameField.setText(Lang.t("Untitled", "Sem título"));
        nameField.selectAll();
        nameField.requestFocusInWindow();
    }

    private static String template(Function f) {
        return switch (f) {
            case FILTER -> "return true;\n";
            case CUSTOM_ACTION -> "// act on the message\n";
            case SCAN_CHECK -> "return java.util.List.of();\n";
            case TABLE_COLUMN -> "return requestResponse.response() == null ? \"\" : requestResponse.response().statusCode();\n";
        };
    }

    private void editSelected() { if (selected() != null) onSelect(); }

    private void save() {
        String name = nameField.getText().strip();
        if (name.isEmpty()) { JOptionPane.showMessageDialog(this, Lang.t("Enter a name for the script.", "Dê um nome ao script."),
                Lang.t("Save", "Salvar"), JOptionPane.WARNING_MESSAGE); return; }
        Function f = Function.of(String.valueOf(functionBox.getSelectedItem()));
        Path file = root().resolve(f.dir()).resolve(safe(name) + ".java");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, editor.getText());
            if (editing != null && !editing.file().equals(file)) Files.deleteIfExists(editing.file());
        } catch (IOException e) {
            Debug.error("script library could not save '" + name + "'", e);
            JOptionPane.showMessageDialog(this,
                    Lang.t("Could not save the script. Make sure the scripts folder can be written to.",
                            "Não foi possível salvar o script. Verifique se a pasta de scripts pode ser gravada."),
                    Lang.t("Save", "Salvar"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        reload("");
        selectByFile(file);
    }

    private void duplicateSelected() {
        Script s = selected();
        if (s == null) return;
        Path copy = s.file().resolveSibling(safe(s.name()) + " copy.java");
        try {
            Files.copy(s.file(), copy);
        } catch (IOException e) {
            Debug.error("script library could not duplicate '" + s.name() + "'", e);
            JOptionPane.showMessageDialog(this, Lang.t("Could not duplicate the script.", "Não foi possível duplicar o script."),
                    Lang.t("Duplicate", "Duplicar"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        reload("");
        selectByFile(copy);
    }

    private void exportSelected() {
        Script s = selected();
        if (s == null) return;
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setSelectedFile(new java.io.File(s.file().getFileName().toString()));
        if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            try { Files.copy(s.file(), fc.getSelectedFile().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException e) {
                Debug.error("script library could not export '" + s.name() + "' to " + fc.getSelectedFile(), e);
                JOptionPane.showMessageDialog(this,
                        Lang.t("Could not export the script. Make sure the destination can be written to.",
                                "Não foi possível exportar o script. Verifique se o destino pode ser gravado."),
                        Lang.t("Export script", "Exportar script"), JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void deleteSelected() {
        Script s = selected();
        if (s == null) return;
        if (JOptionPane.showConfirmDialog(this, Lang.t("Delete \"", "Excluir \"") + s.name() + Lang.t("\"?", "\"?"),
                Lang.t("Delete script", "Excluir script"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
        try { Files.deleteIfExists(s.file()); }
        catch (IOException e) {
            Debug.error("script library could not delete '" + s.name() + "'", e);
            JOptionPane.showMessageDialog(this, Lang.t("Could not delete the script.", "Não foi possível excluir o script."),
                    Lang.t("Delete script", "Excluir script"), JOptionPane.ERROR_MESSAGE);
        }
        reload("");
    }

    private void importScript() {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path src = fc.getSelectedFile().toPath();
        Function f = only == null ? Function.FILTER : only;
        if (only == null) {
            String pick = (String) JOptionPane.showInputDialog(this, Lang.t("Function of the imported script:", "Função do script importado:"),
                    Lang.t("Import", "Importar"),
                    JOptionPane.QUESTION_MESSAGE, null, functionBox.getModel().getSize() > 0
                            ? java.util.stream.IntStream.range(0, functionBox.getItemCount()).mapToObj(functionBox::getItemAt).toArray(String[]::new)
                            : new String[]{Function.FILTER.label}, Function.FILTER.label);
            if (pick == null) return;
            f = Function.of(pick);
        }
        String base = src.getFileName().toString().replaceAll("\\.[^.]+$", "");
        Path dst = root().resolve(f.dir()).resolve(safe(base) + ".java");
        try {
            Files.createDirectories(dst.getParent());
            Files.copy(src, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Debug.error("script library could not import " + src, e);
            JOptionPane.showMessageDialog(this,
                    Lang.t("Could not import the script. Make sure the scripts folder can be written to.",
                            "Não foi possível importar o script. Verifique se a pasta de scripts pode ser gravada."),
                    Lang.t("Import", "Importar"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        reload("");
        selectByFile(dst);
    }

    private void selectByFile(Path f) {
        for (int i = 0; i < scripts.size(); i++) if (scripts.get(i).file().equals(f)) { table.setRowSelectionInterval(i, i); return; }
    }

    private static String safe(String name) { return name.replaceAll("[^A-Za-z0-9 _.-]", "_"); }

    private static String read(Path p) {
        try { return Files.readString(p); } catch (IOException e) { return ""; }
    }

    /** Re-read the library from disk. */
    public void reload(String query) {
        String q = query == null ? "" : query.strip().toLowerCase();
        scripts.clear();
        model.setRowCount(0);
        for (Function f : Function.values()) {
            if (only != null && f != only) continue;
            Path dir = root().resolve(f.dir());
            if (!Files.isDirectory(dir)) continue;
            try (var ds = Files.newDirectoryStream(dir, "*.java")) {
                for (Path p : ds) {
                    String name = p.getFileName().toString().replaceAll("\\.java$", "");
                    if (!q.isEmpty() && !name.toLowerCase().contains(q)) continue;
                    scripts.add(new Script(name, f, p, Files.getLastModifiedTime(p).toMillis()));
                }
            } catch (IOException ignore) { }
        }
        scripts.sort((a, b) -> Long.compare(b.modified(), a.modified()));
        for (Script s : scripts) {
            model.addRow(new Object[]{s.name(), s.function().labelL(), Lang.t("Library", "Biblioteca"), FMT.format(Instant.ofEpochMilli(s.modified()))});
        }
        if (scripts.isEmpty()) showEmpty();
        listCards.show(listPane, scripts.isEmpty() ? "empty" : "list");
    }
}
