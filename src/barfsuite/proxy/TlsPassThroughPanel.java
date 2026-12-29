package barfsuite.proxy;

import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** Edits the TLS pass-through list under the proxy settings. */
class TlsPassThroughPanel extends JPanel {
    public static final long serialVersionUID = 8501575539132277790L;

    private final SuiteContext ctx;
    private final DefaultTableModel model = new DefaultTableModel(new Object[]{Lang.t("Host / port", "Host / porta")}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable table = new JTable(model);

    TlsPassThroughPanel(SuiteContext ctx) {
        super(new BorderLayout());
        this.ctx = ctx;
        setOpaque(false);

        Ui.styleTable(table);
        JScrollPane sp = Ui.withEmptyState(Ui.scroll(table), table,
                "No pass-through hosts yet", "Nenhum host de passagem direta ainda",
                "Hosts whose TLS traffic passes through without decryption appear here.",
                "Os hosts cujo tráfego TLS passa sem descriptografia aparecem aqui.");

        JButton add = Ui.button(Lang.t("Add", "Adicionar"));
        JButton edit = Ui.button(Lang.t("Edit", "Editar"));
        JButton remove = Ui.button(Lang.t("Remove", "Remover"));
        JButton paste = Ui.button("Paste", "Colar", "Add one entry per line from the clipboard",
                "Adiciona uma entrada por linha a partir da área de transferência");
        add.addActionListener(e -> prompt(-1));
        edit.addActionListener(e -> prompt(table.getSelectedRow()));
        remove.addActionListener(e -> {
            List<String> cur = rows();
            int[] sel = table.getSelectedRows();
            for (int i = sel.length - 1; i >= 0; i--) cur.remove(sel[i]);
            TlsPassThrough.setEntries(ctx.settings(), cur);
        });
        paste.addActionListener(e -> {
            try {
                String data = (String) Toolkit.getDefaultToolkit().getSystemClipboard()
                        .getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                if (data == null) return;
                for (String line : data.split("\r\n|\r|\n")) TlsPassThrough.add(ctx.settings(), line);
            } catch (Exception ignored) {}
        });

        JCheckBox auto = Ui.check("Automatically add entries on client TLS negotiation failure",
                "Adiciona entradas automaticamente em falha de negociação TLS do cliente",
                TlsPassThrough.autoAdd(ctx.settings()));
        auto.addActionListener(e -> ctx.settings().setBool(TlsPassThrough.AUTO_ADD_KEY, auto.isSelected()));

        Ui.sizedAlike(87, add, edit, remove, paste);
        auto.setBorder(Ui.pad(0, 2, 0, 0));
        auto.setPreferredSize(new Dimension(auto.getPreferredSize().width + 2, Ui.tall(20)));
        add(barfsuite.ui.Sections.column(0,
                barfsuite.ui.Sections.besideTable(Ui.buttonColumn(add, edit, remove, paste), barfsuite.ui.Sections.withArrow(sp, 516, 150)),
                barfsuite.ui.Sections.gap(5), auto), BorderLayout.CENTER);

        ctx.settings().addListener(key -> {
            if (TlsPassThrough.LIST_KEY.equals(key)) SwingUtilities.invokeLater(this::reload);
            if (TlsPassThrough.AUTO_ADD_KEY.equals(key))
                SwingUtilities.invokeLater(() -> auto.setSelected(TlsPassThrough.autoAdd(ctx.settings())));
        });
        reload();
    }

    private List<String> rows() {
        return new ArrayList<>(TlsPassThrough.entries(ctx.settings()));
    }

    private void reload() {
        model.setRowCount(0);
        for (String e : TlsPassThrough.entries(ctx.settings())) model.addRow(new Object[]{e});
    }

    private void prompt(int row) {
        List<String> cur = rows();
        if (row >= cur.size()) return;
        String v = (String) JOptionPane.showInputDialog(this,
                Lang.t("Host, with an optional port (for example *.example.com or api.example.com:8443):",
                       "Host, com uma porta opcional (por exemplo *.example.com ou api.example.com:8443):"),
                row < 0 ? Lang.t("Add TLS pass-through target", "Adicionar alvo de passagem direta de TLS")
                        : Lang.t("Edit TLS pass-through target", "Editar alvo de passagem direta de TLS"),
                JOptionPane.PLAIN_MESSAGE, null, null, row < 0 ? "" : cur.get(row));
        if (v == null) return;
        v = TlsPassThrough.normalise(v);
        if (v.isEmpty()) return;
        if (row < 0) { TlsPassThrough.add(ctx.settings(), v); return; }
        cur.set(row, v);
        TlsPassThrough.setEntries(ctx.settings(), cur);
    }
}
