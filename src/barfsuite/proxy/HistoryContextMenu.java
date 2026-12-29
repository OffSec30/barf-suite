package barfsuite.proxy;

import barfsuite.core.*;
import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.Color;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Right-click actions for a history table, in the reference order: scope,
 * scanning, send-to for each tool, record an issue, open in browser,
 * engagement tools, notes and highlight, delete and clear, copy, save, site
 * map, documentation.
 */
public class HistoryContextMenu {

    private final SuiteContext ctx;
    private final JTable table;
    private final HistoryModel model;                               // null: a non-history table, driven by the resolver below
    private final java.util.function.IntFunction<LogEntry> resolver;
    private final java.util.function.Consumer<LogEntry> remover;    // null: no delete action

    public HistoryContextMenu(SuiteContext ctx, JTable table, HistoryModel model) {
        this.ctx = ctx;
        this.table = table;
        this.model = model;
        this.resolver = model::at;
        this.remover = model::remove;
    }

    /**
     * For any table of entries that is not the proxy history model: a
     * row-to-entry resolver and a remover (or null for no delete). The actions
     * that only make sense against the whole history model (clear, new history
     * window) are left off in this mode.
     */
    public HistoryContextMenu(SuiteContext ctx, JTable table,
                              java.util.function.IntFunction<LogEntry> resolver,
                              java.util.function.Consumer<LogEntry> remover) {
        this.ctx = ctx;
        this.table = table;
        this.model = null;
        this.resolver = resolver;
        this.remover = remover;
    }

    /** Repaint the rows the changed entries sit in, through the model when there is one. */
    private void refresh(List<LogEntry> changed) {
        if (model == null) { table.repaint(); return; }
        // One row event per changed entry, not a whole-table rebuild: a
        // data-changed event drops the selection and scrolls the table while
        // a note or a highlight was all that moved.
        for (LogEntry e : changed) model.updated(e);
    }

    public void install() {
        // Hotkeys reach this menu's items through the table.
        table.putClientProperty(barfsuite.ui.Hotkeys.MENU, (java.util.function.Supplier<JPopupMenu>) this::build);
        table.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e)  { maybe(e); }
            @Override public void mouseReleased(MouseEvent e) { maybe(e); }
            private void maybe(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = table.rowAtPoint(e.getPoint());
                if (row >= 0 && !table.isRowSelected(row)) table.setRowSelectionInterval(row, row);
                build().show(table, e.getX(), e.getY());
            }
        });
    }

    private List<LogEntry> selected() {
        List<LogEntry> out = new ArrayList<>();
        for (int r : table.getSelectedRows()) {
            LogEntry e = resolver.apply(table.convertRowIndexToModel(r));
            if (e != null) out.add(e);
        }
        return out;
    }

    private JPopupMenu build() {
        JPopupMenu menu = new JPopupMenu();
        List<LogEntry> sel = selected();
        if (sel.isEmpty()) return menu;
        LogEntry first = sel.get(0);
        boolean single = sel.size() == 1;
        String path = first.request() == null ? "/" : first.request().path();

        // The heading is the item's URL in bold black, on the rows' text edge; it is not a row and does not light up.
        JLabel title = new JLabel(Ui.truncate(first.url(), 60));
        title.setFont(Ui.BOLD);
        title.setForeground(Theme.TEXT);
        title.setBorder(Ui.pad(3, 29, 3, 10));
        menu.add(title);
        menu.addSeparator();

        // Scope.
        boolean inScope = single && ctx.scope().isInScope(first);
        if (inScope) {
            addK(menu, "Remove from scope", Lang.t("Remove from scope", "Remover do escopo"), null, () -> {
                ctx.scope().removeUrl(first.service(), path, false);
                ctx.scopeChanged();
            });
        } else {
            addK(menu, single ? "Add to scope" : "Add selection to scope",
                    single ? Lang.t("Add to scope", "Adicionar ao escopo") : Lang.t("Add selection to scope", "Adicionar seleção ao escopo"), null, () -> {
                for (LogEntry e : sel) ctx.scope().includeUrl(e.service(), e.request() == null ? "/" : e.request().path(), false);
                ctx.scopeChanged();
            });
        }

        menu.addSeparator();
        // Scanning: the live passive audit covers passive; an active scan of the item goes to the dashboard.
        addK(menu, "Scan", Lang.t("Scan", "Escanear"), null, () -> scan(sel, true));
        addK(menu, "Passive scan selected message", Lang.t("Passive scan selected message", "Varredura passiva da mensagem selecionada"), null, () -> scan(sel, false));
        addK(menu, "Active scan selected message", Lang.t("Active scan selected message", "Varredura ativa da mensagem selecionada"), null, () -> scan(sel, true));

        menu.addSeparator();
        // Send to each tool in the reference's order and then the browser rows; the tools only Barf Suite sends to follow.
        List<String> order = List.of("intruder", "repeater", "sequencer", "organizer", "comparer");
        List<String> sinks = ctx.sinkNames();
        List<String> ordered = new ArrayList<>();
        for (String t : order) if (sinks.contains(t)) ordered.add(t);
        int referenceSends = ordered.size();
        for (String t : sinks) if (!ordered.contains(t) && !isEngagement(t)) ordered.add(t);
        for (int n = 0; n < ordered.size(); n++) {
            String tool = ordered.get(n);
            if (n == referenceSends) browserRows(menu, first);
            String label = Lang.t("Send to ", "Enviar para o ") + Lang.toolLabel(tool);
            String enName = "Send to " + capitalise(tool);   // the canonical action name the hotkeys are stored under
            String hk = switch (tool) { case "intruder" -> "Ctrl+I"; case "repeater" -> "Ctrl+R"; case "organizer" -> "Ctrl+O"; default -> null; };
            if (ctx.sinkTakesSingleItem(tool)) {
                if (first.request() != null) addK(menu, enName + " (request)", label + Lang.t(" (request)", " (solicitação)"), hk, () -> ctx.sendTo(tool, first.service(), first.request().copy(), null, null));
                if (first.response() != null) addK(menu, enName + " (response)", label + Lang.t(" (response)", " (resposta)"), null, () -> ctx.sendTo(tool, first.service(), null, first.response().copy(), null));
            } else {
                addK(menu, enName, label, hk, () -> { for (LogEntry e : sel) ctx.sendTo(tool, e.service(),
                        e.request() == null ? null : e.request().copy(), e.response() == null ? null : e.response().copy(), null); });
            }
        }

        if (ordered.size() == referenceSends) browserRows(menu, first);
        menu.addSeparator();

        // Engagement tools.
        JMenu eng = sub(Lang.t("Engagement tools", "Ferramentas de engajamento"));
        for (String t : sinks) if (isEngagement(t)) {
            String label = barfsuite.ui.Engagement.label(t);
            addK(eng, label, label, null, () -> ctx.sendTo(t, first.service(), first.request() == null ? null : first.request().copy(),
                    first.response() == null ? null : first.response().copy(), null));
        }
        addK(eng, "Schedule task", Lang.t("Schedule task", "Agendar tarefa"), null, () -> JOptionPane.showMessageDialog(table,
                Lang.t("Scheduled tasks are configured under Settings > Tasks > Schedule tasks.",
                       "Tarefas agendadas são configuradas em Settings > Tasks > Schedule tasks."),
                Lang.t("Schedule task", "Agendar tarefa"), JOptionPane.INFORMATION_MESSAGE));
        menu.add(eng);
        JMenu record = sub(Lang.t("Record an issue", "Registrar uma issue"));
        addK(record, "Create a new issue", Lang.t("Create a new issue", "Criar uma nova issue"), null, () -> newIssue(first));
        addK(record, "Add to existing issue", Lang.t("Add to existing issue", "Adicionar a uma issue existente"), null, () -> addToIssue(first));
        menu.add(record);
        menu.addSeparator();
        if (model != null) {
            addK(menu, "Show new history window", Lang.t("Show new history window", "Abrir nova janela de histórico"), null, () -> newHistoryWindow());
            menu.addSeparator();
        }

        // Annotate.
        addK(menu, "Add notes", Lang.t("Add notes", "Adicionar notas"), null, () -> {
            String v = (String) JOptionPane.showInputDialog(table, Lang.t("Notes:", "Notas:"),
                    Lang.t("Add notes", "Adicionar notas"), JOptionPane.PLAIN_MESSAGE, null, null, first.notes());
            if (v != null) { first.setNotes(v); refresh(List.of(first)); }
        });
        JMenu highlight = sub(Lang.t("Highlight", "Destacar"));
        for (String[] c : new String[][]{{"", "none", "nenhuma"}, {"#ff6b6b", "red", "vermelha"}, {"#ffa94d", "orange", "laranja"}, {"#ffe066", "yellow", "amarela"}, {"#8ce99a", "green", "verde"},
                {"#66d9e8", "cyan", "ciano"}, {"#74c0fc", "blue", "azul"}, {"#faa2c1", "pink", "rosa"}, {"#e599f7", "magenta", "magenta"}, {"#ced4da", "grey", "cinza"}}) {
            JMenuItem mi = new JMenuItem(Lang.t(c[1], c[2]));
            mi.setFont(Ui.PLAIN);
            if (!c[0].isEmpty()) { mi.setOpaque(true); mi.setBackground(Color.decode(c[0])); }
            else mi.setBorder(BorderFactory.createDashedBorder(Theme.BORDER));
            mi.addActionListener(e -> { for (LogEntry en : sel) en.setHighlight(c[1].equals("none") ? "" : c[1]); refresh(sel); });
            highlight.add(mi);
        }
        menu.add(highlight);

        // Delete / clear.
        if (remover != null) {
            addK(menu, single ? "Delete item" : "Delete selected items",
                    single ? Lang.t("Delete item", "Excluir item") : Lang.t("Delete selected items", "Excluir itens selecionados"), null, () -> { for (LogEntry e : sel) remover.accept(e); });
        }
        if (model != null) {
            addK(menu, "Clear history", Lang.t("Clear history", "Limpar histórico"), null, () -> {
                if (JOptionPane.showConfirmDialog(table, Lang.t("Clear the entire history?", "Limpar todo o histórico?"),
                        Lang.t("Clear history", "Limpar histórico"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION) model.clear();
            });
        }

        // Copy / save.
        addK(menu, single ? "Copy URL" : "Copy selected URLs",
                single ? Lang.t("Copy URL", "Copiar URL") : Lang.t("Copy selected URLs", "Copiar URLs selecionadas"), null, () -> {
            StringBuilder sb = new StringBuilder();
            for (LogEntry e : sel) sb.append(e.url()).append('\n');
            clip(sb.toString().trim());
        });
        addK(menu, "Copy as curl command (bash)", Lang.t("Copy as curl command (bash)", "Copiar como comando curl (bash)"), null, () -> clip(curl(first)));
        if (first.response() != null) addK(menu, "Copy links in response", Lang.t("Copy links in response", "Copiar links da resposta"), null, () -> clip(links(first)));
        addK(menu, "Save item", Lang.t("Save item", "Salvar item"), null, () -> saveItem(first));
        addK(menu, "Add to site map", Lang.t("Add to site map", "Adicionar ao mapa do site"), null, () -> { for (LogEntry e : sel) ctx.siteMapChanged(e); });
        menu.addSeparator();
        addK(menu, "Proxy history documentation", Lang.t("Proxy history documentation", "Documentação do histórico do proxy"), null, () -> barfsuite.ui.Unbuilt.openProject(table));
        return menu;
    }

    // ---- actions ----

    /** Hand the chosen requests to the scanner: an audit of each, or a passive read of each. */
    private void scan(List<LogEntry> sel, boolean active) {
        if (!ctx.hasSink("scanner")) {
            ctx.alert("proxy", "The scanner is not available in this window");
            return;
        }
        for (LogEntry e : sel) {
            if (e.request() == null) continue;
            ctx.sendTo("scanner", e.service(), e.request().copy(),
                    e.response() == null ? null : e.response().copy(), active ? "active" : "passive");
        }
    }

    private void newIssue(LogEntry e) {
        JTextField title = Ui.field("");
        JComboBox<Issue.Severity> sev = Ui.combo(Issue.Severity.values());
        JComboBox<Issue.Confidence> conf = Ui.combo(Issue.Confidence.values());
        JTextArea detail = new JTextArea(5, 30);
        detail.setFont(Ui.PLAIN);
        JPanel form = Ui.vbox(Ui.form(Lang.t("Issue name:", "Nome da issue:"), title, Lang.t("Severity:", "Severidade:"), sev, Lang.t("Confidence:", "Confiança:"), conf), Ui.label(Lang.t("Detail:", "Detalhe:")), Ui.scroll(detail));
        form.setBorder(Ui.pad(10, 10, 10, 10));
        if (JOptionPane.showConfirmDialog(table, form, Lang.t("Create a new issue", "Criar uma nova issue"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        if (title.getText().isBlank()) return;
        Issue i = new Issue(title.getText().strip(), (Issue.Severity) sev.getSelectedItem(), (Issue.Confidence) conf.getSelectedItem(),
                e.service(), e.request() == null ? "/" : e.request().path(), "", detail.getText(), "", "", e.request(), e.response());
        ctx.addIssue(i);
    }

    private void addToIssue(LogEntry e) {
        List<Issue> issues = ctx.issues();
        if (issues.isEmpty()) { JOptionPane.showMessageDialog(table, Lang.t("No issues exist. Create a new issue instead.", "Não existem issues. Crie uma nova issue."),
                Lang.t("Add to existing issue", "Adicionar a uma issue existente"), JOptionPane.INFORMATION_MESSAGE); return; }
        Object pick = JOptionPane.showInputDialog(table, Lang.t("Issue:", "Issue:"), Lang.t("Add to existing issue", "Adicionar a uma issue existente"), JOptionPane.PLAIN_MESSAGE, null,
                issues.stream().map(Issue::title).toArray(), issues.get(0).title());
        if (pick == null) return;
        Issue target = null;
        for (Issue i : issues) if (i.title().equals(pick)) { target = i; break; }
        if (target == null) return;
        // The chosen message becomes proof of the finding: it accumulates in
        // the issue's evidence, the views refresh and the change stamp moves,
        // so the project's next save carries it - the same path a de-dup hit
        // takes. Only now is the success said, and only because it happened.
        target.appendEvidence(evidenceText(e));
        ctx.issuesChanged();
        ctx.touch();
        ctx.alert("proxy", "Added " + e.url() + " as evidence to \"" + target.title() + "\"");
    }

    /** The chosen message as evidence text: its request and response, each capped like the report's excerpts. */
    private static String evidenceText(LogEntry e) {
        StringBuilder sb = new StringBuilder("From history #").append(e.number()).append(" - ").append(e.url());
        if (e.request() != null) sb.append("\n--- request ---\n").append(capped(e.request().raw()));
        if (e.response() != null) sb.append("\n--- response ---\n").append(capped(e.response().raw()));
        return sb.toString();
    }

    private static String capped(byte[] raw) {
        String s = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
        return s.length() > 4000 ? s.substring(0, 4000) + "\n... (truncated)" : s;
    }

    private void openInBrowser(LogEntry e) {
        try { java.awt.Desktop.getDesktop().browse(java.net.URI.create(e.url())); }
        catch (Exception ex) { clip(e.url()); JOptionPane.showMessageDialog(table,
                Lang.t("Could not open a browser. The URL has been copied to the clipboard.", "Não foi possível abrir um navegador. A URL foi copiada para a área de transferência."),
                Lang.t("Open in browser", "Abrir no navegador"), JOptionPane.INFORMATION_MESSAGE); }
    }

    private void newHistoryWindow() {
        JFrame f = new JFrame(Lang.t("Proxy history", "Histórico do proxy"));
        JTable t = new JTable(model);
        Ui.styleTable(t);
        f.setContentPane(Ui.scroll(t));
        java.awt.Rectangle screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        f.pack();
        f.setSize(Math.min(Math.max(f.getWidth(), 1000), screen.width), Math.min(Math.max(f.getHeight(), 600), screen.height));
        f.setLocationRelativeTo(table);
        f.setVisible(true);
    }

    /** A string as an ANSI-C shell literal: the backslash is doubled before the
     *  quote is escaped, so neither a backslash nor a quote can break the
     *  argument open or smuggle an escape like \n into the command. */
    private static String ansiC(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private static String curl(LogEntry e) {
        HttpMessage r = e.request();
        if (r == null) return "";
        StringBuilder sb = new StringBuilder("curl -i -s -k -X $'").append(ansiC(r.method())).append("' ");
        for (String h : r.headerLines()) sb.append("-H $'").append(ansiC(h)).append("' ");
        if (r.body().length > 0) sb.append("--data-binary $'").append(ansiC(new String(r.body(), java.nio.charset.StandardCharsets.ISO_8859_1))).append("' ");
        sb.append("$'").append(ansiC(e.url())).append("'");
        return sb.toString();
    }

    private static String links(LogEntry e) {
        String body = new String(e.response().body(), java.nio.charset.StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(?:href|src|action)\\s*=\\s*[\"']([^\"'#]+)").matcher(body);
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        while (m.find()) out.add(m.group(1));
        return String.join("\n", out);
    }

    private void saveItem(LogEntry e) {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setSelectedFile(new java.io.File("item-" + e.number() + ".txt"));
        if (fc.showSaveDialog(table) != JFileChooser.APPROVE_OPTION) return;
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(fc.getSelectedFile())) {
            if (e.request() != null) out.write(e.request().raw());
            out.write("\n\n".getBytes());
            if (e.response() != null) out.write(e.response().raw());
        } catch (java.io.IOException ex) {
            Debug.error("proxy history: could not save item", ex);
            JOptionPane.showMessageDialog(table, Lang.t("Could not save: ", "Não foi possível salvar: ")
                    + Lang.t("the details are in the debug log.", "os detalhes estão no log de depuração."),
                    Lang.t("Save item", "Salvar item"), JOptionPane.ERROR_MESSAGE);
        }
    }

    // ---- helpers ----

    private static boolean isEngagement(String t) { return barfsuite.ui.Engagement.isEngagement(t); }
    private static String capitalise(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    /** "Open response in browser" and "Request in browser". */
    private void browserRows(JPopupMenu menu, LogEntry first) {
        if (first.response() != null) addK(menu, "Open response in browser", Lang.t("Open response in browser", "Abrir resposta no navegador"), null,
                () -> barfsuite.ui.MessageActions.openResponseInBrowser(
                        table, ctx, first.service(), first.request(), first.response()));
        JMenu inBrowser = sub(Lang.t("Request in browser", "Requisição no navegador"));
        addK(inBrowser, "In original session", Lang.t("In original session", "Na sessão original"), null, () -> openInBrowser(first));
        addK(inBrowser, "In current browser session", Lang.t("In current browser session", "Na sessão atual do navegador"), null, () -> openInBrowser(first));
        menu.add(inBrowser);
    }

    private static void clip(String s) { java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(s), null); }

    private static JMenu sub(String text) {
        JMenu m = new JMenu(text);
        m.setFont(Ui.PLAIN);
        return m;
    }

    /**
     * Adds an item whose display wording and its hotkey action name are kept
     * apart: the action name stays the canonical English string under which
     * Settings &gt; Hotkeys stores the binding, while the label speaks the
     * chosen language.
     */
    private void addK(JComponent menu, String actionName, String label, String hotkey, Runnable action) {
        JMenuItem mi = new JMenuItem(label);
        mi.setFont(Ui.PLAIN);
        // The dispatcher looks for the canonical English name under which the
        // binding is stored, whatever language this label speaks.
        mi.putClientProperty(barfsuite.ui.Hotkeys.ACTION_NAME, actionName);
        // The key shown is the one the action is bound to now, which Settings > Hotkeys can change.
        String bound = barfsuite.ui.Hotkeys.bindingOf(ctx.settings(), actionName);
        KeyStroke stroke = barfsuite.ui.Hotkeys.keyStroke(bound.isEmpty() && hotkey != null
                && barfsuite.ui.Hotkeys.bound(ctx.settings(), hotkey) == null ? hotkey : bound);
        if (stroke != null) mi.setAccelerator(stroke);
        mi.addActionListener(e -> action.run());
        menu.add(mi);
    }
}
