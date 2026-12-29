package barfsuite.ui.settings;

import barfsuite.core.Settings;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * A small editable table persisted in one settings key: rows are lines, cells
 * are tab-separated. An optional leading "Enabled" column is a checkbox. Add
 * and Edit open a form built from the column names; extra buttons (Up, Down,
 * Paste URL, Load...) can be asked for. Used by every settings table that has
 * no model of its own: platform authentication, DNS overrides, certificates,
 * API keys, scheduled tasks.
 */
public final class KeyedTable extends JPanel {
    public static final long serialVersionUID = -1904831884568904175L;

    /**
     * The two tables whose rows carry a secret: which cell is the password,
     * and which cells name the secret alongside it. A saved or loaded row
     * hands the password to the {@link barfsuite.core.SecretsStore} and keeps
     * none in the settings, so plaintext credentials never sit in the
     * preferences store; editing a row shows the stored secret so it can be
     * changed, and saving sweeps away the entries of rows deleted or renamed
     * since.
     */
    private static final java.util.Map<String, int[]> SECRET_COLUMNS = java.util.Map.of(
            "auth.platform.rows", new int[]{4, 1, 3},
            "tls.client.rows", new int[]{9, 1, 8});

    private final Settings settings;
    private final String key;
    private final String[] cols;
    private final boolean enabledColumn;
    private final int[] secretColumns;
    private final List<String[]> rows = new ArrayList<>();
    /**
     * Built in the constructor, not here. A field initialiser runs before the
     * constructor body, so a model created at this point would be handed to a
     * JTable that immediately asks it how many columns it has, while the
     * column names were still null. Every settings page carrying one of these
     * tables threw on the way open.
     */
    private final AbstractTableModel model;
    private final JTable table;

    /**
     * @param cols          column names; if the first is "Enabled" it becomes a checkbox column
     * @param buttons       which buttons to show, from: Add, Edit, Remove, Up, Down, Paste URL, Load...
     */
    public KeyedTable(Settings settings, String key, String[] cols, int height, String... buttons) {
        super(new BorderLayout(8, 0));
        this.settings = settings;
        this.key = key;
        this.cols = cols;
        this.enabledColumn = cols.length > 0 && "Enabled".equals(cols[0]);
        this.secretColumns = SECRET_COLUMNS.get(key);
        this.model = new AbstractTableModel() {
            @Override public int getRowCount() { return rows.size(); }
            @Override public int getColumnCount() { return KeyedTable.this.cols.length; }
            @Override public String getColumnName(int c) { return head(KeyedTable.this.cols[c]); }
            @Override public Class<?> getColumnClass(int c) { return enabledColumn && c == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return enabledColumn && c == 0; }
            @Override public Object getValueAt(int r, int c) {
                String v = c < rows.get(r).length ? rows.get(r)[c] : "";
                return enabledColumn && c == 0 ? !"false".equals(v) : v;
            }
            @Override public void setValueAt(Object v, int r, int c) {
                if (enabledColumn && c == 0) { rows.get(r)[0] = String.valueOf(Boolean.TRUE.equals(v)); save(); }
            }
        };
        this.table = new JTable(model);
        setOpaque(false);
        load();
        Ui.styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        List<JButton> bs = new ArrayList<>();
        for (String b : buttons.length == 0 ? new String[]{"Add", "Edit", "Remove"} : buttons) {
            JButton btn = Ui.button(label(b));
            switch (b) {
                case "Add" -> btn.addActionListener(e -> { String[] r = adder != null ? adder.get() : form(null); if (r != null) { rows.add(r); save(); model.fireTableDataChanged(); } });
                case "Edit" -> btn.addActionListener(e -> {
                    int i = table.getSelectedRow();
                    if (i < 0) return;
                    String[] was = rows.get(i);
                    // Only the edit flow may treat a blank password cell as
                    // "no password": the form pre-fills it from the store, so
                    // an empty cell here is the user clearing the field. A row
                    // that was never edited keeps its empty cell with the
                    // secret alive in the store, and save() must not touch it.
                    boolean hadSecret = secretColumns != null
                            && barfsuite.core.SecretsStore.get(secretKey(was)) != null;
                    String[] r = form(was);
                    if (r == null) return;
                    rows.set(i, r);
                    if (hadSecret && secretColumns[0] < r.length && r[secretColumns[0]].isEmpty()) {
                        // Only the row's previous key is cleared. Clearing the
                        // new key as well would delete another row's secret
                        // when this edit renames the row onto that row's
                        // identity; the renamed row simply keeps the secret
                        // that identity already had, and save()'s sweep clears
                        // the old key if nothing else names it.
                        barfsuite.core.SecretsStore.set(secretKey(was), null);
                    }
                    save();
                    model.fireTableDataChanged();
                });
                case "Remove" -> btn.addActionListener(e -> { int i = table.getSelectedRow(); if (i >= 0) { rows.remove(i); save(); model.fireTableDataChanged(); } });
                case "Up" -> btn.addActionListener(e -> move(-1));
                case "Down" -> btn.addActionListener(e -> move(1));
                case "Paste URL" -> btn.addActionListener(e -> {
                    try {
                        Object t = Toolkit.getDefaultToolkit().getSystemClipboard().getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                        if (t != null) { String[] r = blank(); r[enabledColumn ? 1 : 0] = String.valueOf(t).trim(); rows.add(r); save(); model.fireTableDataChanged(); }
                    } catch (Exception ignore) { }
                });
                case "Load..." -> btn.addActionListener(e -> {
                    JFileChooser fc = new barfsuite.ui.FileChooser();
                    if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
                    try {
                        for (String line : java.nio.file.Files.readAllLines(fc.getSelectedFile().toPath())) {
                            if (line.isBlank()) continue;
                            String[] r = blank(); r[enabledColumn ? 1 : 0] = line.strip(); rows.add(r);
                        }
                        save(); model.fireTableDataChanged();
                    } catch (java.io.IOException ex) { JOptionPane.showMessageDialog(this, Ui.failure("Could not read the file", "Não foi possível ler o arquivo", ex), Lang.t("Load", "Carregar"), JOptionPane.ERROR_MESSAGE); }
                });
                default -> { }
            }
            bs.add(btn);
        }
        this.buttonList = bs;
        this.scroll = Ui.withEmptyState(Ui.scroll(table), table,
                "No entries yet", "Nenhuma entrada ainda",
                "Add an entry with the buttons, or load a list from a text file.",
                "Adicione uma entrada com os botões ou carregue uma lista de um arquivo de texto.");
        this.height = height < 150 ? 150 : height;
        table.putClientProperty(Ui.KEEP_WIDTHS, Boolean.TRUE);
        arrange();
    }

    private final List<JButton> buttonList;
    private final JScrollPane scroll;
    private int width = 540, height, buttonWidth = 87, pitch = 27, gap = 5;

    private final java.util.Set<String> locked = new java.util.HashSet<>();

    /** The localized heading of one column; the names passed in stay English, as the form's field keys. */
    private static String head(String col) {
        return switch (col) {
            case "Enabled" -> Lang.t("Enabled", "Ativado");
            case "Destination host" -> Lang.t("Destination host", "Host de destino");
            case "Type" -> Lang.t("Type", "Tipo");
            case "Username" -> Lang.t("Username", "Usuário");
            case "Password" -> Lang.t("Password", "Senha");
            case "Domain" -> Lang.t("Domain", "Domínio");
            case "Domain hostname" -> Lang.t("Domain hostname", "Nome do host do domínio");
            case "Hostname" -> Lang.t("Hostname", "Nome do host");
            case "IP address" -> Lang.t("IP address", "Endereço IP");
            case "Host" -> Lang.t("Host", "Host");
            case "Alias" -> Lang.t("Alias", "Alias");
            case "Subject" -> Lang.t("Subject", "Assunto");
            case "Issuer" -> Lang.t("Issuer", "Emissor");
            case "Intermediate CA" -> Lang.t("Intermediate CA", "CA intermediária");
            case "Key" -> Lang.t("Key", "Chave");
            case "File" -> Lang.t("File", "Arquivo");
            case "Certificate" -> Lang.t("Certificate", "Certificado");
            case "Name" -> Lang.t("Name", "Nome");
            case "URL" -> Lang.t("URL", "URL");
            case "Value" -> Lang.t("Value", "Valor");
            case "Token" -> Lang.t("Token", "Token");
            case "Description" -> Lang.t("Description", "Descrição");
            case "When" -> Lang.t("When", "Quando");
            case "Created" -> Lang.t("Created", "Criada");
            case "Time" -> Lang.t("Time", "Horário");
            case "Repeat" -> Lang.t("Repeat", "Repetir");
            case "Task" -> Lang.t("Task", "Tarefa");
            case "Action" -> Lang.t("Action", "Ação");
            default -> col;
        };
    }

    /** The localized text of one button; the names passed in stay English, as the behaviour keys. */
    private static String label(String b) {
        return switch (b) {
            case "Add" -> Lang.t("Add", "Adicionar");
            case "Edit" -> Lang.t("Edit", "Editar");
            case "Remove" -> Lang.t("Remove", "Remover");
            case "Up" -> Lang.t("Up", "Subir");
            case "Down" -> Lang.t("Down", "Descer");
            case "Paste URL" -> Lang.t("Paste URL", "Colar URL");
            case "Load..." -> Lang.t("Load...", "Carregar...");
            default -> b;
        };
    }

    /** Columns the form neither shows nor changes: they are set when the row is made. */
    public KeyedTable lock(String... columns) { locked.addAll(java.util.Arrays.asList(columns)); return this; }

    private java.util.function.Supplier<String[]> adder;

    /** Make new rows some other way than the form: the supplier returns the row, or null to add nothing. */
    public KeyedTable adder(java.util.function.Supplier<String[]> adder) { this.adder = adder; return this; }

    /** What the buttons say, in the order they were asked for. */
    public KeyedTable labels(String... texts) {
        for (int i = 0; i < texts.length && i < buttonList.size(); i++) buttonList.get(i).setText(texts[i]);
        return this;
    }

    /** The table's size on the page; its arrow doubles the height to show more rows. */
    public KeyedTable size(int width, int height) { this.width = width; this.height = height; arrange(); return this; }

    /** How wide the buttons are, how far apart their tops stand, and how far the table is from them. */
    public KeyedTable buttons(int width, int pitch, int gap) { this.buttonWidth = width; this.pitch = pitch; this.gap = gap; arrange(); return this; }

    /** The widths of the columns as shown, in order. */
    public KeyedTable widths(int... widths) { Ui.exactWidths(table, widths); return this; }

    /** Keep a column out of the table; it is still asked for when a row is added or edited. */
    /** What a double-click on a row does; it is given the row's cells. */
    public KeyedTable onOpen(java.util.function.Consumer<String[]> open) {
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                if (e.getClickCount() == 2 && row >= 0) open.accept(rows.get(table.convertRowIndexToModel(row)));
            }
        });
        return this;
    }

    /** Read the rows again from the settings, after something else changed them. */
    public void reload() { load(); model.fireTableDataChanged(); }

    public KeyedTable hide(String column) {
        for (int i = 0; i < table.getColumnModel().getColumnCount(); i++) {
            javax.swing.table.TableColumn c = table.getColumnModel().getColumn(i);
            if (column.equals(cols[c.getModelIndex()])) { table.removeColumn(c); break; }
        }
        return this;
    }

    private void arrange() {
        removeAll();
        // A table that is only read has no buttons beside it.
        if (buttonList.isEmpty()) {
            setLayout(new BorderLayout());
            add(barfsuite.ui.Sections.withArrow(scroll, width, height), BorderLayout.CENTER);
            return;
        }
        setLayout(new BorderLayout(gap, 0));
        JPanel column = new JPanel(new GridLayout(buttonList.size(), 1, 0, pitch - 22));
        column.setOpaque(false);
        for (JButton b : buttonList) { b.setPreferredSize(new Dimension(buttonWidth + 4 * Ui.fontGrowth(), Ui.tall(22))); column.add(b); }
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(column, BorderLayout.NORTH);
        add(top, BorderLayout.WEST);
        add(barfsuite.ui.Sections.withArrow(scroll, width, height), BorderLayout.CENTER);
    }

    private String[] blank() {
        String[] r = new String[cols.length];
        java.util.Arrays.fill(r, "");
        if (enabledColumn) r[0] = "true";
        return r;
    }

    private void move(int d) {
        int i = table.getSelectedRow(), to = i + d;
        if (i < 0 || to < 0 || to >= rows.size()) return;
        String[] r = rows.remove(i);
        rows.add(to, r);
        save(); model.fireTableDataChanged();
        table.setRowSelectionInterval(to, to);
    }

    private final java.util.Map<String, String[]> choices = new java.util.HashMap<>();

    /** A column whose value is one of a fixed few: the form offers them in a list. */
    public KeyedTable choices(String column, String... values) { choices.put(column, values); return this; }

    private String[] form(String[] editing) {
        int from = enabledColumn ? 1 : 0;
        JComponent[] fields = new JComponent[cols.length];
        java.util.List<Object> formParts = new ArrayList<>();
        for (int c = from; c < cols.length; c++) {
            if (locked.contains(cols[c])) continue;
            String value = editing == null || c >= editing.length ? "" : editing[c];
            if (choices.containsKey(cols[c])) {
                JComboBox<String> box = Ui.combo(choices.get(cols[c]));
                for (String v : choices.get(cols[c])) if (v.equalsIgnoreCase(value)) box.setSelectedItem(v);
                fields[c] = box;
            } else if (cols[c].toLowerCase().contains("password")) {
                if (secretColumns != null && c == secretColumns[0] && value.isEmpty() && editing != null) {
                    // The stored row keeps no password; editing shows the secret
                    // so it can be changed, and saving moves it back to the store.
                    String stored = barfsuite.core.SecretsStore.get(secretKey(editing));
                    if (stored != null) value = stored;
                }
                JPasswordField pf = Ui.passwordField(value);
                pf.setFont(Ui.PLAIN);
                fields[c] = pf;
            } else {
                fields[c] = Ui.field(value);
            }
            formParts.add(head(cols[c]) + ":");
            formParts.add(fields[c]);
        }
        JPanel f = Ui.form(formParts.toArray());
        f.setBorder(Ui.pad(10, 10, 10, 10));
        int ok = JOptionPane.showConfirmDialog(this, f, editing == null ? Lang.t("Add entry", "Adicionar entrada") : Lang.t("Edit entry", "Editar entrada"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (ok != JOptionPane.OK_OPTION) return null;
        String[] r = blank();
        if (editing != null && enabledColumn) r[0] = editing[0];
        for (int c = from; c < cols.length; c++) {
            if (fields[c] == null) { r[c] = editing != null && c < editing.length ? editing[c] : ""; continue; }
            r[c] = fields[c] instanceof JPasswordField pf ? new String(pf.getPassword())
                    : fields[c] instanceof JComboBox<?> box ? String.valueOf(box.getSelectedItem())
                    : ((JTextField) fields[c]).getText().strip();
        }
        return r;
    }

    private void load() {
        rows.clear();
        String v = settings.get(key, "");
        if (v.isEmpty()) return;
        boolean migrated = false;
        for (String line : v.split("\n")) {
            if (line.isEmpty()) continue;
            String[] cells = line.split("\t", -1);
            String[] r = blank();
            System.arraycopy(cells, 0, r, 0, Math.min(cells.length, r.length));
            if (secretColumns != null && secretColumns[0] < r.length && !r[secretColumns[0]].isEmpty()) {
                // One-time migration: a password typed before the secrets file
                // existed moves there and the row keeps none. The writes of the
                // whole batch are held back, so the table costs one store write.
                barfsuite.core.SecretsStore.set(secretKey(r), r[secretColumns[0]], true);
                r[secretColumns[0]] = "";
                migrated = true;
            }
            rows.add(r);
        }
        if (migrated) {
            barfsuite.core.SecretsStore.persistNow();
            save();
        }
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        for (String[] r : rows) {
            String[] out = r;
            if (secretColumns != null && secretColumns[0] < r.length && !r[secretColumns[0]].isEmpty()) {
                out = r.clone();
                barfsuite.core.SecretsStore.set(secretKey(r), r[secretColumns[0]]);
                out[secretColumns[0]] = "";
            }
            // Each cell is flattened before the tab join: a tab or a newline
            // typed into a cell would otherwise read back as a cell or row
            // boundary and shuffle the columns after the next load. A tab
            // becomes four spaces so a pasted path or rule keeps its shape.
            for (int i = 0; i < out.length; i++) {
                if (i > 0) sb.append('\t');
                sb.append(out[i].replace("\t", "    ").replace("\r", " ").replace("\n", " "));
            }
            sb.append('\n');
        }
        // A table carrying large cells (the TLS tables embed whole
        // certificates) can outgrow the ~8 KB preferences value limit, and
        // every save after that throws silently: keep the newest rows that
        // fit, so saving never throws and the freshest entries persist.
        String value = sb.toString();
        if (value.length() > 7800) {
            String[] lines = value.split("\n", -1);
            java.util.ArrayDeque<String> keep = new java.util.ArrayDeque<>();
            int total = 0;
            for (int i = lines.length - 1; i >= 0; i--) {
                int len = lines[i].length() + 1;
                if (total + len > 7800) break;
                keep.addFirst(lines[i]);
                total += len;
            }
            value = String.join("\n", keep);
        }
        settings.set(key, value);
        if (secretColumns != null) sweepOrphanSecrets();
    }

    /**
     * A row deleted or renamed leaves its secret behind in the store forever,
     * since the rows no longer name it: sweep the prefixes this table has ever
     * written - the settings row key an older build used and the canonical one -
     * keeping the keys the current rows still carry.
     */
    private void sweepOrphanSecrets() {
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (String[] r : rows) keep.add(secretKey(r));
        barfsuite.core.SecretsStore.removeByPrefix(key + "|", keep);
        barfsuite.core.SecretsStore.removeByPrefix(secretPrefix(), keep);
    }

    /**
     * The secret's name: the password's own cells cannot name it, so the
     * identity cells do. The name is built by SecretsStore, the same
     * constructors the runtime reads with - the table once wrote
     * {@code auth.platform.rows|host|user} where the runtime read
     * {@code auth|host|user}, and the migrated secrets went unread.
     */
    private String secretKey(String[] r) {
        String a = secretColumns[1] < r.length ? r[secretColumns[1]] : "";
        String b = secretColumns[2] < r.length ? r[secretColumns[2]] : "";
        return switch (key) {
            case "auth.platform.rows" -> barfsuite.core.SecretsStore.authKey(a, b);
            default -> barfsuite.core.SecretsStore.tlsClientKey(a, b); // tls.client.rows, the only other secret table
        };
    }

    /** The prefix every secret of this table's rows carries, including the one rows wrote under before the canonical keys. */
    private String secretPrefix() {
        return switch (key) {
            case "auth.platform.rows" -> "auth|";
            default -> "tlsclient|"; // tls.client.rows
        };
    }

    public List<String[]> rows() { return new ArrayList<>(rows); }
    public JTable table() { return table; }
}
