package barfsuite.proxy;

import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;

/**
 * Add, edit, start and stop proxy listeners, laid out as the reference does:
 * an Add / Edit / Remove column at the left of the table, the listeners
 * themselves across it, and the CA certificate actions beneath.
 */
public class ListenersPanel extends JPanel {
    public static final long serialVersionUID = -5158238182122493369L;

    private final ProxyServer server;
    private final Model model = new Model();
    private final JTable table = new JTable(model);

    public ListenersPanel(SuiteContext ctx, ProxyServer server) {
        super();
        this.server = server;
        setLayout(new BorderLayout());
        setOpaque(false);

        Ui.styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        // running, interface, invisible, redirect, certificate, TLS, HTTP/2: the reference's widths
        Ui.exactWidths(table, 60, 96, 60, 120, 119, 179, 84);
        table.getColumnModel().getColumn(2).setCellRenderer(new Ui.TickRenderer());

        JButton add = Ui.button("Add", "Adicionar", "Add a proxy listener", "Adiciona um listener de proxy");
        JButton edit = Ui.button("Edit", "Editar", "Edit the selected listener", "Edita o listener selecionado");
        JButton remove = Ui.button("Remove", "Remover", "Remove the selected listener", "Remove o listener selecionado");
        add.addActionListener(e -> addListener());
        edit.addActionListener(e -> editSelected());
        remove.addActionListener(e -> removeSelected());
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                // A double click anywhere but the Running box opens the editor.
                if (e.getClickCount() == 2 && table.columnAtPoint(e.getPoint()) != 0) editSelected();
            }
        });
        Ui.sizedAlike(87, add, edit, remove);

        JButton importExport = Ui.button("Import / export CA certificate", "Importar / exportar certificado CA",
                "Export this installation's CA certificate, or import a CA store",
                "Exporta o certificado CA desta instalação ou importa um repositório de CAs");
        JButton regenerate = Ui.button("Regenerate CA certificate", "Regenerar certificado CA",
                "Replace the CA certificate; clients that trusted the previous certificate must trust the new one",
                "Substitui o certificado CA; clientes que confiaram no certificado anterior devem confiar no novo");
        importExport.addActionListener(e -> CertificateActions.importExport(this, ctx, server));
        regenerate.addActionListener(e -> CertificateActions.regenerate(this, ctx, server));
        Ui.sized(importExport, 208);
        Ui.sized(regenerate, 187);
        JPanel caRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        caRow.setOpaque(false);
        caRow.add(importExport);
        caRow.add(Box.createHorizontalStrut(5));
        caRow.add(regenerate);

        add(barfsuite.ui.Sections.column(0,
                barfsuite.ui.Sections.besideTable(Ui.buttonColumn(add, edit, remove), barfsuite.ui.Sections.withArrow(Ui.scroll(table), 720, 150)),
                barfsuite.ui.Sections.gap(15),
                barfsuite.ui.Sections.text(Lang.t("Each installation of Barf Suite generates its own CA certificate that Proxy listeners can use when negotiating TLS "
                        + "connections. You can import or export this certificate for use in other tools or another installation of Barf Suite.",
                        "Cada instalação do Barf Suite gera o seu próprio certificado CA que os listeners do Proxy podem usar ao negociar conexões TLS. "
                        + "Você pode importar ou exportar este certificado para uso em outras ferramentas ou em outra instalação do Barf Suite.")),
                barfsuite.ui.Sections.gap(15),
                caRow), BorderLayout.CENTER);

        server.onListenersChanged(() -> model.fireTableDataChanged());

    }

    private void addListener() {
        ProxyListener l = ListenerDialog.show(this, null, Lang.t("Add proxy listener", "Adicionar listener de proxy"));
        if (l == null) return;
        for (ProxyListener existing : server.listeners()) {
            if (existing.port == l.port) {
                JOptionPane.showMessageDialog(this, Lang.t("A listener already exists on port ", "Já existe um listener na porta ") + l.port + ".",
                        Lang.t("Proxy listeners", "Listeners do proxy"), JOptionPane.INFORMATION_MESSAGE);
                return;
            }
        }
        server.listeners().add(l);
        startOrSay(l);
        model.fireTableDataChanged();
        table.setRowSelectionInterval(model.getRowCount() - 1, model.getRowCount() - 1);
    }

    private void editSelected() {
        int i = table.getSelectedRow();
        if (i < 0 || i >= server.listeners().size()) return;
        ProxyListener current = server.listeners().get(i);
        ProxyListener edited = ListenerDialog.show(this, current, Lang.t("Edit proxy listener", "Editar listener de proxy"));
        if (edited == null) return;
        // Rebind: the port or the address may have changed under it.
        // A listener that could not start is tried again once its port or
        // address is changed: that change is how the user puts it right.
        boolean wasRunning = current.running;
        boolean moved = current.port != edited.port || !current.bindHost().equals(edited.bindHost())
                || current.bind != edited.bind;
        server.stop(current);
        server.listeners().set(i, edited);
        if (wasRunning || moved) startOrSay(edited);
        model.fireTableDataChanged();
        table.setRowSelectionInterval(i, i);
    }

    /** Starts the listener and, when it cannot start, says why instead of leaving the box silently empty. */
    private void startOrSay(ProxyListener l) {
        if (server.start(l)) return;
        JOptionPane.showMessageDialog(this, Lang.t("Failed to start proxy service on ", "Falha ao iniciar o serviço de proxy em ") + l.interfaceLabel()
                + Lang.t(". Check whether another service is already using this port.",
                         ". Verifique se outro serviço já está usando esta porta."),
                Lang.t("Proxy listeners", "Listeners do proxy"), JOptionPane.ERROR_MESSAGE);
    }

    private void removeSelected() {
        int i = table.getSelectedRow();
        if (i < 0 || i >= server.listeners().size()) return;
        server.stop(server.listeners().get(i));
        server.listeners().remove(i);
        model.fireTableDataChanged();
        int n = model.getRowCount();
        if (n > 0) table.setRowSelectionInterval(Math.min(i, n - 1), Math.min(i, n - 1));
    }

    private class Model extends AbstractTableModel {
    public static final long serialVersionUID = 4330399573624921760L;
        private final String[] cols = {Lang.t("Running", "Em execução"), Lang.t("Interface", "Interface"), Lang.t("Invisible", "Invisível"), Lang.t("Redirect", "Redirecionamento"),
                                       Lang.t("Certificate", "Certificado"), Lang.t("TLS Protocols", "Protocolos TLS"), Lang.t("Support HTTP/2", "Suporta HTTP/2")};
        @Override public int getRowCount() { return server.listeners().size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) {
            return (c == 0 || c == 2 || c == 6) ? Boolean.class : String.class;
        }
        @Override public boolean isCellEditable(int r, int c) { return c == 0 || c == 6; }

        @Override public Object getValueAt(int r, int c) {
            ProxyListener l = server.listeners().get(r);
            return switch (c) {
                case 0 -> l.running;
                case 1 -> l.interfaceLabel();
                case 2 -> l.invisible;
                case 3 -> l.redirectLabel();
                case 4 -> l.certLabel();
                case 5 -> l.tlsLabel();
                default -> l.http2;
            };
        }

        @Override public void setValueAt(Object v, int r, int c) {
            ProxyListener l = server.listeners().get(r);
            if (c == 0) {
                if (Boolean.TRUE.equals(v)) startOrSay(l); else server.stop(l);
            } else if (c == 6) {
                l.http2 = Boolean.TRUE.equals(v);
            }
            fireTableRowsUpdated(r, r);
        }
    }
}
