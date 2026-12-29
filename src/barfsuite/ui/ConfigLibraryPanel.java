package barfsuite.ui;

import barfsuite.engine.ScanConfig;
import barfsuite.engine.ScanConfigStore;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;

/**
 * Settings > Configuration library: the scan configurations saved from the New
 * scan wizard, with their key settings, and a way to remove one.
 */
public class ConfigLibraryPanel extends OptionsPage {
    public static final long serialVersionUID = 1401811423652212738L;

    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{Lang.t("Name", "Nome"), Lang.t("Crawl depth", "Profundidade de crawl"), Lang.t("AJAX crawl", "Crawl AJAX"),
                    Lang.t("Attack strength", "Força do ataque"), Lang.t("Alert threshold", "Limiar de alerta")}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable table = new JTable(model);

    public ConfigLibraryPanel() {
        Ui.styleTable(table);
        Ui.distributeWidths(table, 200, 90, 90, 120, 120);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane sp = Ui.withEmptyState(Ui.scroll(table), table,
                "No saved configurations yet", "Nenhuma configuração salva ainda",
                "Scan configurations saved from the New scan wizard appear here.",
                "As configurações de scan salvas no assistente de novo scan aparecem aqui.");
        sp.setPreferredSize(new Dimension(Ui.em(620), Ui.em(200)));

        JButton refresh = Ui.button("Refresh", "Atualizar", "Reload the saved configurations", "recarrega as configurações salvas");
        JButton remove = Ui.button("Remove", "Remover", "delete the selected configuration", "exclui a configuração selecionada");
        refresh.addActionListener(e -> reload());
        remove.addActionListener(e -> {
            int r = table.getSelectedRow();
            if (r < 0) return;
            String name = String.valueOf(model.getValueAt(r, 0));
            if (JOptionPane.showConfirmDialog(this, Lang.t("Remove the saved configuration \"", "Remover a configuração salva \"") + name + "\"?",
                    Lang.t("Configuration library", "Biblioteca de configurações"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                ScanConfigStore.delete(name);
                reload();
            }
        });
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(Ui.buttonColumn(refresh, remove), BorderLayout.WEST);
        row.add(sp, BorderLayout.CENTER);

        section(Lang.t("Saved scan configurations", "Configurações de scan salvas"),
                Ui.note(Lang.t("Configurations saved from the New scan wizard with Save. Load one from "
                        + "the wizard's Scan configuration step. They are stored in "
                        + "~/.barfsuite/scan-configs, one file per configuration.",
                        "Configurações salvas do assistente de novo scan com Salvar. Carregue uma na etapa "
                        + "Configuração de scan do assistente. Elas ficam em "
                        + "~/.barfsuite/scan-configs, um arquivo por configuração.")),
                row);
        reload();
    }

    /** Re-read the store into the table. */
    public void reload() {
        model.setRowCount(0);
        List<String> names = ScanConfigStore.names();
        for (String n : names) {
            try {
                ScanConfig c = ScanConfigStore.load(n);
                model.addRow(new Object[]{n,
                        c.crawlDepth() == 0 ? Lang.t("unlimited", "ilimitado") : String.valueOf(c.crawlDepth()),
                        c.ajaxSpider() ? Lang.t("on", "ligado") : Lang.t("off", "desligado"),
                        c.attackStrength(), c.alertThreshold()});
            } catch (Exception e) {
                model.addRow(new Object[]{n, "?", "?", "?", "?"});
            }
        }
    }
}
