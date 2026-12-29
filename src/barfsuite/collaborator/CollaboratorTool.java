package barfsuite.collaborator;

import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.oast.Collaborator;
import barfsuite.oast.Interaction;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The collaborator tab: an out-of-band interaction view, in the spirit of the
 * commercial tool's Collaborator and ZAP's OAST.
 *
 * <p>It drives one {@link Collaborator} session. The top bar mints a payload to
 * copy into a manual test and shows the registration status; the table lists
 * every DNS, HTTP or SMTP callback a target made to a payload, and the lower
 * pane shows the raw request of the selected one. The active scanner shares the
 * same session, so a callback its blind checks triggered appears here too.
 *
 * <p>Plain table and buttons, matching the rest of the suite.
 */
public class CollaboratorTool implements ToolModule {

    private SuiteContext ctx;
    private Collaborator collab;
    private InteractionTableModel model;
    private JTable table;
    /** The interactions that have been selected at least once; the rest are shown in bold. */
    private final java.util.Set<Interaction> viewed = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private JLabel statusLabel;
    private JTextField payloadField;
    private JTabbedPane detailTabs;
    private javax.swing.table.TableRowSorter<InteractionTableModel> sorter;

    @Override public String name() { return "collaborator"; }

    /**
     * The unique label of a payload hostname, without the server location. The
     * nonce is the first label; the rest names the Collaborator server.
     */
    static String uniquePrefix(String host) {
        if (host == null) return "";
        int dot = host.indexOf('.');
        return dot < 0 ? host : host.substring(0, dot);
    }

    @Override public boolean alwaysTabbed() { return false; }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        this.collab = ctx.collaborator();
        collab.addListener(new Collaborator.Listener() {
            @Override public void interactionsAdded(List<Interaction> added) {
                SwingUtilities.invokeLater(() -> { model.add(added); refreshStatus(); });
            }
            @Override public void statusChanged(String status) {
                SwingUtilities.invokeLater(CollaboratorTool.this::refreshStatus);
            }
        });
    }

    @Override public Tab[] tabs() {
        return new Tab[]{
            new Tab("1", buildMain())
        };
    }

    // ---------------------------------------------------------------- main tab

    private JComponent buildMain() {
        model = new InteractionTableModel();
        // An interaction stays in bold until it has been looked at, as in the reference.
        table = new JTable(model) {
            @Override public Component prepareRenderer(javax.swing.table.TableCellRenderer r, int row, int col) {
                Component c = super.prepareRenderer(r, row, col);
                Interaction i = model.at(convertRowIndexToModel(row));
                c.setFont(i != null && !viewed.contains(i) ? Ui.BOLD : Ui.PLAIN);
                return c;
            }
        };
        Ui.styleTable(table);
        sorter = new barfsuite.ui.NumberSorter<>(model);
        table.setRowSorter(sorter);
        Ui.newestFirst(table, 0);
        Ui.distributeWidths(table, 40, 150, 70, 380, 160, 160);
        barfsuite.ui.RowSelection.watch(table, model::at, this::showSelected);

        // Detail area as tabs, rebuilt per interaction so the set matches the
        // protocol, as the commercial tool does: a DNS lookup shows the query, an
        // HTTP request shows both the request and the response the server sent.
        detailTabs = new JTabbedPane();
        detailTabs.setFont(Ui.PLAIN);

        // Empty state over the table until the first interaction arrives, built
        // with the suite's shared empty-state builder.
        final CardLayout tableCards = new CardLayout();
        final JPanel tableArea = new JPanel(tableCards);
        tableArea.setOpaque(false);
        JButton learn = Ui.button(Lang.t("Learn more", "Saiba mais"));
        learn.addActionListener(e -> barfsuite.ui.Unbuilt.openProject(table));
        tableArea.add(barfsuite.ui.EmptyState.of(barfsuite.ui.EmptyState.art(), 43,
                Lang.t("Your interactions will appear here", "Suas interações aparecerão aqui"),
                Lang.t("Click \"Copy to clipboard\" to generate Collaborator payloads that you can use when testing",
                        "Clique em \"Copiar para a área de transferência\" para gerar payloads do Collaborator que você pode usar durante os testes"),
                360, barfsuite.ui.Theme.BG, learn), "empty");
        tableArea.add(Ui.scroll(table), "table");
        tableCards.show(tableArea, "empty");
        model.addTableModelListener(e -> tableCards.show(tableArea, model.getRowCount() == 0 ? "empty" : "table"));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                tableArea, detailTabs);
        split.setResizeWeight(0.5);
        split.setBorder(null);
        // Give the detail pane half the height once the tab is laid out, rather
        // than leaving it a thin strip under a mostly empty table.
        split.addComponentListener(new java.awt.event.ComponentAdapter() {
            private boolean set = false;
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                if (!set && split.getHeight() > 0) { set = true; split.setDividerLocation(0.5); }
            }
        });

        // Toolbar: one button mints a fresh payload and copies it, then the
        // polling controls and the session status.
        statusLabel = Ui.label("not started", "não iniciado");
        JButton copy = Ui.primaryButton("Copy to clipboard", "Copiar para a área de transferência",
                "Generate a new payload hostname and copy it to the clipboard",
                "Gera um novo hostname de payload e copia-o para a área de transferência");
        JButton pollNow = Ui.button("Poll now", "Consultar agora",
                "Poll the server for new interactions", "Consulta o servidor em busca de novas interações");
        JCheckBox auto = Ui.check("Polling automatically", "Consultar automaticamente", false);
        auto.setToolTipText(Lang.t("Register with the collaborator server and poll it periodically",
                "Registra-se no servidor collaborator e consulta-o periodicamente"));

        payloadField = Ui.field("");
        payloadField.setEditable(false);
        payloadField.setFont(Ui.MONO);

        final JTextField count = Ui.shortField("1");
        count.setToolTipText(Lang.t("Number of payloads generated by Copy to clipboard",
                "Número de payloads gerados pelo botão \"Copiar para a área de transferência\""));
        final JCheckBox includeLocation = Ui.check("Include Collaborator server location", "Incluir a localização do servidor Collaborator", true);
        includeLocation.setToolTipText(Lang.t("Copy the full hostname rather than only the unique prefix",
                "Copia o hostname completo em vez de apenas o prefixo único"));

        final Runnable[] mint = new Runnable[1];
        copy.addActionListener(e -> {
            if (collab.isRunning()) { mint[0].run(); return; }
            register(new JComponent[] {copy, auto, pollNow}, () -> { auto.setSelected(true); mint[0].run(); }, () -> { });
        });
        mint[0] = () -> {
            int n;
            try { n = Integer.parseInt(count.getText().trim()); }
            catch (NumberFormatException nfe) { n = 1; }
            n = Math.max(1, Math.min(100, n));

            // Each call mints a fresh nonce, so asking for several gives several
            // distinct payloads rather than the same one repeated.
            java.util.List<String> minted = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                String h = collab.payloadHost();
                if (h == null) break;
                minted.add(includeLocation.isSelected() ? h : uniquePrefix(h));
            }
            if (minted.isEmpty()) {
                JOptionPane.showMessageDialog(ctx.frame(), Lang.t("Could not generate a payload.",
                        "Não foi possível gerar um payload."),
                        "Collaborator", JOptionPane.WARNING_MESSAGE);
                return;
            }
            String joined = String.join("\n", minted);
            payloadField.setText(minted.size() == 1 ? minted.get(0)
                    : minted.get(0) + "   (+" + (minted.size() - 1)
                        + Lang.t(" more on the clipboard)", " mais na área de transferência)"));
            payloadField.setCaretPosition(0);
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(joined), null);
            ctx.alert("collaborator", minted.size() == 1
                    ? Lang.t("copied collaborator payload ", "payload do collaborator copiado: ") + minted.get(0)
                    : Lang.t("copied ", "copiados ") + minted.size() + Lang.t(" collaborator payloads", " payloads do collaborator"));
            refreshStatus();
        };
        pollNow.addActionListener(e -> {
            if (collab.isRunning()) collab.pollNow();
            else JOptionPane.showMessageDialog(ctx.frame(),
                    Lang.t("Enable \"Polling automatically\" or copy a payload first.",
                            "Ative \"Consultar automaticamente\" ou copie um payload primeiro."),
                    "Collaborator", JOptionPane.INFORMATION_MESSAGE);
        });
        auto.addActionListener(e -> {
            if (auto.isSelected()) {
                register(new JComponent[] {copy, auto, pollNow}, () -> { }, () -> auto.setSelected(false));
                return;
            } else {
                collab.stop();
            }
            refreshStatus();
        });

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        bar.setOpaque(false);
        bar.add(Ui.label("Payloads to generate:", "Payloads a gerar:"));
        bar.add(count);
        bar.add(copy);
        bar.add(includeLocation);
        bar.add(new JSeparator(SwingConstants.VERTICAL) {{ setPreferredSize(new Dimension(1, Ui.tall(22))); }});
        bar.add(pollNow);
        bar.add(auto);
        statusLabel.setForeground(Theme.MUTED);
        auto.addPropertyChangeListener("text", e -> {});
        bar.add(Box.createHorizontalStrut(12));
        bar.add(statusLabel);
        statusLabel.setVisible(false);

        // The payload row stretches the field to the full width so the whole
        // hostname is always visible, never clipped.
        JPanel payloadRow = new JPanel(new BorderLayout(6, 0));
        payloadRow.setOpaque(false);
        payloadRow.setBorder(Ui.pad(0, 8, 4, 8));
        payloadRow.add(Ui.label("Payload:", "Payload:"), BorderLayout.WEST);
        payloadRow.add(payloadField, BorderLayout.CENTER);

        // Filter row, as in the reference: protocol toggles and a search box.
        JToggleButton fHttp = filterToggle("HTTP"), fDns = filterToggle("DNS"), fSmtp = filterToggle("SMTP");
        JTextField search = Ui.searchField(18);
        search.setToolTipText(Lang.t("Show only interactions containing this text",
                "Mostra apenas as interações que contêm este texto"));
        Runnable applyFilter = () -> {
            final String q = search.getText().trim().toLowerCase();
            // No chip pressed means no filter: every protocol shows.
            boolean any = fHttp.isSelected() || fDns.isSelected() || fSmtp.isSelected();
            final boolean http = !any || fHttp.isSelected(), dns = !any || fDns.isSelected(), smtp = !any || fSmtp.isSelected();
            sorter.setRowFilter(new RowFilter<InteractionTableModel, Integer>() {
                @Override public boolean include(Entry<? extends InteractionTableModel, ? extends Integer> en) {
                    String type = en.getStringValue(2);
                    boolean typeOk = ("HTTP".equals(type) && http) || ("DNS".equals(type) && dns)
                            || ("SMTP".equals(type) && smtp)
                            || !("HTTP".equals(type) || "DNS".equals(type) || "SMTP".equals(type));
                    if (!typeOk) return false;
                    if (q.isEmpty()) return true;
                    for (int c = 0; c < en.getValueCount(); c++) {
                        if (en.getStringValue(c).toLowerCase().contains(q)) return true;
                    }
                    return false;
                }
            });
        };
        for (JToggleButton t : new JToggleButton[]{fHttp, fDns, fSmtp}) t.addActionListener(e -> applyFilter.run());
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e)  { applyFilter.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e)  { applyFilter.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { applyFilter.run(); }
        });
        JButton clear = Ui.button("Clear", "Limpar", "Remove the collected interactions", "Remove as interações coletadas");
        clear.addActionListener(e -> { collab.clear(); model.clearAll(); detailTabs.removeAll(); });

        JPanel filterLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        filterLeft.setOpaque(false);
        filterLeft.add(new JLabel(barfsuite.ui.Glyphs.funnel(16, Theme.ICON)));
        filterLeft.add(Ui.label("Filter", "Filtro"));
        filterLeft.add(fHttp); filterLeft.add(fDns); filterLeft.add(fSmtp);
        JPanel filterRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 2));
        filterRight.setOpaque(false);
        filterRight.add(search);
        filterRight.add(barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.help(), Lang.t("About Collaborator", "Sobre o Collaborator"), () -> JOptionPane.showMessageDialog(ctx.frame(),
                Lang.t("Copy a payload, place it where the target may issue an out-of-band request, then monitor this tab for interactions.",
                        "Copie um payload, coloque-o onde o alvo possa fazer uma requisição out-of-band e monitore esta aba para ver as interações."),
                "Collaborator", JOptionPane.INFORMATION_MESSAGE)));
        filterRight.add(barfsuite.ui.Glyphs.menuButton(Lang.t("More", "Mais"), () -> {
            JPopupMenu m = new JPopupMenu();
            JMenuItem c = new JMenuItem(Lang.t("Clear interaction history", "Limpar histórico de interações"));
            c.setFont(Ui.PLAIN);
            c.addActionListener(e -> clear.doClick());
            m.add(c);
            JMenuItem st = new JMenuItem(collab.status());
            st.setEnabled(false);
            m.add(st);
            return m;
        }));
        JPanel filterRow = new JPanel(new BorderLayout());
        filterRow.setOpaque(false);
        filterRow.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Ui.GRID), Ui.pad(2, 4, 2, 4)));
        filterRow.add(filterLeft, BorderLayout.WEST);
        filterRow.add(filterRight, BorderLayout.EAST);

        payloadRow.setVisible(false);
        JPanel top = Ui.vbox(bar, payloadRow, filterRow);
        top.setBorder(Ui.pad(2, 2, 0, 2));

        JPanel root = new JPanel(new BorderLayout());
        root.add(top, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        refreshStatus();
        return root;
    }

    /** A small on/off chip for the protocol filter, off by default. */
    private static JToggleButton filterToggle(String text) {
        return Ui.chip(text);
    }

    private static JComponent proseTab(String content) {
        JTextArea a = new JTextArea(content);
        a.setEditable(false);
        a.setFont(Ui.PLAIN);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setBorder(Ui.pad(10, 10, 10, 10));
        a.setCaretPosition(0);
        return Ui.scroll(a);
    }

    private static JComponent textTab(String content, boolean wrap) {
        JTextArea a = new JTextArea(content);
        a.setEditable(false);
        a.setFont(Ui.MONO);
        a.setLineWrap(wrap);
        a.setWrapStyleWord(wrap);
        a.setCaretPosition(0);
        return Ui.scroll(a);
    }

    /** Mint a fresh payload, show it and copy it. Returns false if not running. */
    private boolean generatePayload() {
        String host = collab.payloadHost();
        if (host == null) return false;
        payloadField.setText(host);
        payloadField.setCaretPosition(0);
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(host), null);
        ctx.alert("collaborator", Lang.t("generated collaborator payload ", "payload do collaborator gerado: ") + host);
        return true;
    }

    /** Put the number of interactions not yet looked at on the tool's tab, so one that arrives is seen from any tool. */
    private void showUnread() {
        if (ctx != null && model != null) ctx.setToolCount(name(), model.unread());
    }

    private void showSelected() {
        int keep = detailTabs.getSelectedIndex();
        detailTabs.removeAll();
        int row = table.getSelectedRow();
        if (row < 0) return;
        Interaction i = model.at(table.convertRowIndexToModel(row));
        if (i == null) return;
        if (viewed.add(i)) { table.repaint(); showUnread(); }

        // Description, phrased like the commercial tool and naming the query type
        // for a DNS lookup.
        StringBuilder d = new StringBuilder();
        if (i.isDns()) {
            String qt = i.queryType().isBlank() ? "" : Lang.t(" of type ", " do tipo ") + i.queryType();
            d.append(Lang.t("The collaborator server received a DNS lookup",
                    "O servidor collaborator recebeu uma consulta DNS")).append(qt)
             .append(Lang.t(" for the domain name ", " para o nome de domínio ")).append(i.fullId()).append(".\n\n");
            d.append(Lang.t("The lookup was received from IP address ",
                    "A consulta foi recebida do endereço IP ")).append(i.remoteAddress());
        } else if (i.isHttp()) {
            d.append(Lang.t("The collaborator server received an HTTP request.\n\n",
                    "O servidor collaborator recebeu uma requisição HTTP.\n\n"));
            d.append(Lang.t("The request was received from IP address ",
                    "A requisição foi recebida do endereço IP ")).append(i.remoteAddress());
        } else if (i.isSmtp()) {
            d.append(Lang.t("The collaborator server received an SMTP connection.\n\n",
                    "O servidor collaborator recebeu uma conexão SMTP.\n\n"));
            d.append(Lang.t("The connection was received from IP address ",
                    "A conexão foi recebida do endereço IP ")).append(i.remoteAddress());
        } else {
            d.append(Lang.t("The collaborator server received a ",
                    "O servidor collaborator recebeu uma interação ")).append(i.protocol().toUpperCase())
             .append(Lang.t(" interaction.\n\n", ".\n\n"));
            d.append(Lang.t("It was received from IP address ",
                    "Foi recebida do endereço IP ")).append(i.remoteAddress());
        }
        d.append(Lang.t(" at ", " em ")).append(i.timestamp()).append(".");
        detailTabs.addTab(Lang.t("description", "descrição"), textTab(d.toString(), true));

        // Per-protocol tabs, matching the commercial tool.
        if (i.isDns()) {
            detailTabs.addTab(Lang.t("DNS query", "Consulta DNS"), textTab(orNone(i.rawRequest(), "query"), false));
        } else if (i.isHttp()) {
            detailTabs.addTab(Lang.t("Request to Collaborator", "Requisição ao Collaborator"), textTab(orNone(i.rawRequest(), "request"), false));
            detailTabs.addTab(Lang.t("Response from Collaborator", "Resposta do Collaborator"), textTab(orNone(i.rawResponse(), "response"), false));
        } else {
            detailTabs.addTab(Lang.t("Interaction", "Interação"), textTab(orNone(i.rawRequest(), "data"), false));
            if (!i.rawResponse().isBlank())
                detailTabs.addTab(Lang.t("Response", "Resposta"), textTab(i.rawResponse(), false));
        }

        // Keep the same tab selected across rows where it still exists, so a
        // tester watching the request tab is not bounced back to description.
        if (keep >= 0 && keep < detailTabs.getTabCount()) detailTabs.setSelectedIndex(keep);
    }

    private static String orNone(String s, String what) {
        if (s != null && !s.isBlank()) return s;
        String w = switch (what) {
            case "query"    -> Lang.t("query", "consulta");
            case "request"  -> Lang.t("request", "requisição");
            case "response" -> Lang.t("response", "resposta");
            case "data"     -> Lang.t("data", "dados");
            default         -> what;
        };
        return Lang.t("(no raw ", "(sem registro bruto de ") + w + Lang.t(" recorded for this interaction)", " nesta interação)");
    }

    /**
     * Register with the Collaborator server away from the window's own thread,
     * since a server that does not answer takes seconds to give up on and the
     * window must not stand still meanwhile. The controls given are greyed
     * until it is settled; then one of the two follow-ups runs.
     */
    private void register(JComponent[] busy, Runnable then, Runnable failed) {
        for (JComponent c : busy) c.setEnabled(false);
        if (statusLabel != null) {
            statusLabel.setText(Lang.t("registering with the Collaborator server...",
                    "registrando-se no servidor collaborator..."));
            statusLabel.setForeground(barfsuite.ui.Theme.MUTED);
        }
        Thread t = new Thread(() -> {
            String err = collab.start();
            SwingUtilities.invokeLater(() -> {
                for (JComponent c : busy) c.setEnabled(true);
                refreshStatus();
                if (err == null) { then.run(); return; }
                failed.run();
                JOptionPane.showMessageDialog(ctx.frame(), err, "Collaborator", JOptionPane.WARNING_MESSAGE);
            });
        }, "collaborator-register");
        t.setDaemon(true);
        t.start();
    }

    private void refreshStatus() {
        if (statusLabel == null) return;
        statusLabel.setText(collab.status());
        statusLabel.setForeground(collab.isRunning() ? barfsuite.ui.Theme.OK : barfsuite.ui.Theme.MUTED);
    }

    // ------------------------------------------------------------- options tab

    private JComponent buildOptions() {
        OptionsPage page = new OptionsPage();

        JTextArea intro = Ui.note(
            Lang.t("The collaborator captures out-of-band interactions: a DNS, HTTP or SMTP callback that "
            + "a target makes to a hostname injected by the scanner. This is how blind vulnerabilities "
            + "such as server-side request forgery, blind cross-site scripting and Log4Shell are "
            + "confirmed: the evidence is the target contacting a host that only the scanner "
            + "knew about.",
            "O collaborator captura interações out-of-band: uma resposta DNS, HTTP ou SMTP que o alvo "
            + "faz a um hostname injetado pelo scanner. É assim que vulnerabilidades cegas como "
            + "server-side request forgery, cross-site scripting cego e Log4Shell são confirmadas: "
            + "a evidência é o alvo contatar um host que só o scanner conhecia."));
        page.section(Lang.t("about", "sobre"), intro);

        JTextField server = Ui.field(collab.serverUrl());
        JTextField tokenField = Ui.field(
                ctx.settings().get(Collaborator.TOKEN_KEY, ""), 34);
        JButton apply = Ui.button("Apply and restart", "aplicar e reiniciar",
                "Save the server and restart the collaborator session",
                "Salva o servidor e reinicia a sessão do collaborator");
        apply.addActionListener(e -> {
            ctx.settings().set(Collaborator.SERVER_KEY, server.getText().trim());
            ctx.settings().set(Collaborator.TOKEN_KEY, tokenField.getText().trim());
            register(new JComponent[] {apply}, () -> { }, () -> { });
        });
        JTextArea serverNote = Ui.note(
            Lang.t("Use the public default for convenience, or a self-hosted interactsh server when an "
            + "engagement forbids any target interaction from transiting a third party. The "
            + "interaction contents are encrypted to this client either way, but a self-hosted "
            + "server keeps everything, including the callbacks themselves, under your control. An "
            + "authentication token is only needed if your server requires one.",
            "Use o padrão público por conveniência, ou um servidor interactsh próprio quando o "
            + "trabalho proíbe que qualquer interação do alvo transite por um terceiro. O conteúdo "
            + "das interações é cifrado para este cliente de qualquer forma, mas um servidor próprio "
            + "mantém tudo, incluindo os próprios callbacks, sob o seu controle. Um token de "
            + "autenticação só é necessário se o seu servidor exigir um."));
        page.section(Lang.t("collaborator server", "servidor collaborator"),
                OptionsPage.fieldRow(Lang.t("server URL", "URL do servidor"), server, ""),
                OptionsPage.fieldRow(Lang.t("auth token", "token de autenticação"), tokenField, Lang.t("(optional)", "(opcional)")),
                apply, serverNote);

        return page;
    }

    // ------------------------------------------------------------ table model

    private final class InteractionTableModel extends AbstractTableModel {
    public static final long serialVersionUID = 5969607300014567928L;
        private final String[] cols = {"#", Lang.t("Time", "Hora"), Lang.t("Type", "Tipo"), Lang.t("Payload", "Payload"),
                                       Lang.t("Source IP address", "IP de origem"), Lang.t("Comment", "Comentário")};
        private final List<Interaction> rows = new ArrayList<>();
        private final SimpleDateFormat fmt = utc();
        private static SimpleDateFormat utc() {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MMM-dd HH:mm:ss.SSS 'UTC'", java.util.Locale.ENGLISH);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return f;
        }

        void add(List<Interaction> added) {
            if (added.isEmpty()) return;
            int from = rows.size();
            rows.addAll(added);
            fireTableRowsInserted(from, rows.size() - 1);
            showUnread();
        }

        void clearAll() { rows.clear(); viewed.clear(); fireTableDataChanged(); showUnread(); }

        /** The interactions that have not been selected yet. */
        int unread() {
            int n = 0;
            for (Interaction i : rows) if (!viewed.contains(i)) n++;
            return n;
        }

        Interaction at(int row) { return (row >= 0 && row < rows.size()) ? rows.get(row) : null; }

        @Override public int getRowCount()    { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Integer.class : String.class; }

        @Override public Object getValueAt(int r, int c) {
            Interaction i = rows.get(r);
            return switch (c) {
                case 0 -> r + 1;
                case 1 -> i.receivedAt() > 0 ? fmt.format(new Date(i.receivedAt())) : i.timestamp();
                case 2 -> i.protocol().toUpperCase();
                case 3 -> i.fullId();
                case 4 -> i.remoteAddress();
                default -> "";
            };
        }
    }
}
