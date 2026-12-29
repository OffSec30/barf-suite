package barfsuite.ui.settings;

import barfsuite.core.Settings;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.Dimension;

/** Settings > Tools pages that no tool owns: Comparer, and the browser's data / running / logging blocks. */
public final class ToolPages {
    private ToolPages() {}

    public static final String COMPARER_SYNC = "comparer.syncViews";

    public static SettingsPage comparer(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        p.block(Lang.t("Sync Comparer results view", "Sincronizar a visão de resultados do Comparador"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to control whether the two panes of a new Comparer results window scroll together.",
                       "Use esta configuração para controlar se os dois painéis de uma nova janela de resultados do Comparador rolam juntos."),
                () -> s.setBool(COMPARER_SYNC, false),
                SettingsPage.check(s, COMPARER_SYNC, false, Lang.t("Sync views in new Comparer results windows",
                        "Sincronizar as visões em novas janelas de resultados do Comparador")));
        return p;
    }

    public static SettingsPage browser(SuiteContext ctx, JComponent existing) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        String def = barfsuite.proxy.BrowserFlags.defaultDataFolder(), logDef = barfsuite.proxy.BrowserFlags.defaultLogFolder();
        JComponent[] data = SettingsPage.path(s, "browser.dataFolder", def, true, Lang.t("Select folder...", "Escolher pasta..."), 364);
        JComponent[] log = SettingsPage.path(s, "browser.logFolder", logDef, true, Lang.t("Select folder...", "Escolher pasta..."), 364);
        for (JComponent[] row : new JComponent[][]{data, log}) Ui.sized(row[1], 124);
        JButton clear = clearButton(s);
        Ui.sized(clear, 87);
        p.block(Lang.t("Browser data", "Dados do navegador"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to control the storage of settings and history for Barf Suite's browser. If you deselect this setting, you stop "
              + "storing browser data, but any past data is retained.",
                       "Use esta configuração para controlar o armazenamento das configurações e do histórico do navegador do Barf Suite. Se a desmarcar, "
              + "você para de armazenar dados do navegador, mas os dados anteriores são mantidos."),
                () -> { s.setBool("browser.storeData", true); s.set("browser.dataFolder", def); ((JTextField) data[0]).setText(def); },
                SettingsPage.check(s, "browser.storeData", true, Lang.t("Store browser data", "Armazenar dados do navegador")),
                barfsuite.ui.Sections.gap(5),
                barfsuite.ui.Sections.caption(Lang.t("Browser data folder (we recommend using a dedicated folder)",
                        "Pasta de dados do navegador (recomendamos usar uma pasta dedicada)")),
                SettingsPage.line(22, data[0], 5, data[1]),
                barfsuite.ui.Sections.gap(15),
                barfsuite.ui.Sections.text(Lang.t("Remove all files from the specified folder, including files that weren't created by Barf Suite.",
                        "Remover todos os arquivos da pasta indicada, inclusive arquivos que não foram criados pelo Barf Suite.")),
                barfsuite.ui.Sections.gap(5),
                clear);
        JLabel note = barfsuite.ui.Sections.caption(Lang.t("Note: Scanning hostile websites without the sandbox increases the risk of your local system being compromised",
                "Nota: scanear sites hostis sem o sandbox aumenta o risco de comprometimento do seu sistema local"));
        p.block(Lang.t("Browser running", "Execução do navegador"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to control whether Barf Suite's browser can run without a sandbox or attempt to use the GPU.",
                       "Use estas configurações para controlar se o navegador do Barf Suite pode executar sem sandbox ou tentar usar a GPU."),
                () -> { s.setBool("browser.noSandbox", false); s.setBool("browser.gpu", true); },
                SettingsPage.check(s, "browser.noSandbox", false, Lang.t("Allow Barf Suite's browser to run without a sandbox",
                        "Permitir que o navegador do Barf Suite execute sem sandbox")),
                OptionsPage.indent(note, 17),
                barfsuite.ui.Sections.gap(5),
                SettingsPage.check(s, "browser.gpu", true, Lang.t("Use the GPU", "Usar a GPU")));
        p.block(Lang.t("Browser logging", "Registro do navegador"), SettingsPage.Kind.PROJECT,
                Lang.t("If this setting is selected then communication with Barf Suite's browser is logged to the specified folder. A new pair of log "
              + "files is started each time the browser is launched.",
                       "Se esta configuração estiver marcada, a comunicação com o navegador do Barf Suite é registrada na pasta indicada. Um novo par de "
              + "arquivos de log começa a cada vez que o navegador é iniciado."),
                () -> { s.setBool("browser.log", false); s.set("browser.logFolder", logDef); ((JTextField) log[0]).setText(logDef); },
                SettingsPage.check(s, "browser.log", false, Lang.t("Log browser communication", "Registrar a comunicação do navegador")),
                barfsuite.ui.Sections.gap(5),
                barfsuite.ui.Sections.caption(Lang.t("Log folder", "Pasta de log")),
                SettingsPage.line(22, log[0], 5, log[1]));
        if (existing != null) p.addSection(existing);
        return p;
    }

    private static JButton clearButton(Settings s) {
        JButton b = Ui.button("Clear all", "Limpar tudo", "delete the browser data folder's contents", "apaga o conteúdo da pasta de dados do navegador");
        b.addActionListener(e -> {
            java.io.File dir = new java.io.File(s.get("browser.dataFolder", System.getProperty("user.home") + "/.barfsuite/browser"));
            if (!dir.isDirectory()) { JOptionPane.showMessageDialog(b, Lang.t("The browser data folder does not exist.", "A pasta de dados do navegador não existe."), Lang.t("Clear all", "Limpar tudo"), JOptionPane.INFORMATION_MESSAGE); return; }
            if (JOptionPane.showConfirmDialog(b, Lang.t("Delete all contents of ", "Excluir todo o conteúdo de ") + dir + "?", Lang.t("Clear all", "Limpar tudo"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
            try (var walk = java.nio.file.Files.walk(dir.toPath())) {
                walk.sorted(java.util.Comparator.reverseOrder()).filter(pth -> !pth.equals(dir.toPath())).forEach(pth -> pth.toFile().delete());
            } catch (java.io.IOException ex) { JOptionPane.showMessageDialog(b, Ui.failure("Could not clear", "Não foi possível limpar", ex), Lang.t("Clear all", "Limpar tudo"), JOptionPane.ERROR_MESSAGE); }
        });
        return b;
    }
}
