package barfsuite.extensions;

import barfsuite.core.Settings;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Sections;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;

/**
 * Settings > Extensions > Core extension settings: startup and load behaviour,
 * and where the Java, Python and Ruby runtimes for extensions live.
 */
public final class CoreExtensionSettingsPanel extends OptionsPage {
    public static final long serialVersionUID = -3788429698555689919L;

    public CoreExtensionSettingsPanel(Settings s) {
        JCheckBox reload = bind(s, ExtensionLoader.RELOAD_ON_STARTUP, true, Lang.t("Automatically reload extensions on startup", "Recarregar extensões automaticamente na inicialização"));
        JCheckBox update = bind(s, "ext.updateOnStartup", true, Lang.t("Automatically update installed extensions on startup", "Atualizar extensões instaladas automaticamente na inicialização"));
        section(Lang.t("Startup behaviour", "Comportamento na inicialização"),
                Ui.note(Lang.t("Use these settings to control how Barf Suite handles extensions on startup.",
                        "Use estas configurações para controlar como o Barf Suite lida com extensões na inicialização.")),
                reload, update);

        JCheckBox hide = bind(s, "ext.hideReloadDialog", true, Lang.t("Hide dialog on reload", "Ocultar diálogo ao recarregar"));
        section(Lang.t("Load behaviour", "Comportamento ao carregar"),
                Ui.note(Lang.t("Use this setting to choose whether the Load extension dialog appears when you reload an extension.",
                        "Use esta configuração para escolher se o diálogo Carregar extensão aparece quando você recarrega uma extensão.")),
                hide, Sections.gap(0));

        // A caption over each path, the field and its button on the line beneath. The page puts 5px between
        // every two parts, so the empty gap that closes a section adds the 5px the reference leaves there.
        section(Lang.t("Java environment", "Ambiente Java"),
                Ui.note(Lang.t("Use this setting to configure the environment that should be used to execute extensions that are written in Java.",
                        "Use esta configuração para definir o ambiente a ser usado para executar extensões escritas em Java.")),
                captioned(Lang.t("Folder for loading library JAR files (optional):", "Pasta para carregar arquivos JAR de bibliotecas (opcional):"), pathRow(s, ExtensionLoader.JAVA_LIBS, true, 709)), Sections.gap(0));

        section(Lang.t("Python environment", "Ambiente Python"),
                Ui.note(Lang.t("Use these settings to configure the environment that should be used to execute extensions that are written in Python. "
                      + "To use Python extensions, you will need to download Jython, which is a Python interpreter implemented in Java.",
                       "Use estas configurações para definir o ambiente a ser usado para executar extensões escritas em Python. "
                      + "Para usar extensões Python, você precisará baixar o Jython, um interpretador Python implementado em Java.")),
                captioned(Lang.t("Location of Jython standalone JAR file:", "Localização do arquivo JAR standalone do Jython:"), pathRow(s, "ext.jython", false, 363)),
                Sections.gap(10),
                captioned(Lang.t("Folder for loading modules (optional):", "Pasta para carregar módulos (opcional):"), pathRow(s, "ext.pythonModules", true, 363)), Sections.gap(0));

        section(Lang.t("Ruby environment", "Ambiente Ruby"),
                Ui.note(Lang.t("Use this setting to configure the environment that should be used to execute extensions that are written in Ruby. "
                      + "To use Ruby extensions, you will need to download JRuby, which is a Ruby interpreter implemented in Java.",
                       "Use esta configuração para definir o ambiente a ser usado para executar extensões escritas em Ruby. "
                      + "Para usar extensões Ruby, você precisará baixar o JRuby, um interpretador Ruby implementado em Java.")),
                captioned(Lang.t("Location of JRuby JAR file:", "Localização do arquivo JAR do JRuby:"), pathRow(s, "ext.jruby", false, 363)), Sections.gap(0));
    }

    private static JCheckBox bind(Settings s, String key, boolean def, String text) {
        JCheckBox c = Ui.check(text, s.getBool(key, def));
        c.addItemListener(e -> s.setBool(key, c.isSelected()));
        return c;
    }

    /** A caption directly above its row, as one part of the page. */
    private static JPanel captioned(String caption, JComponent row) {
        JLabel l = Sections.caption(caption);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setOpaque(false);
        p.add(l);
        p.add(Box.createVerticalStrut(5));
                p.add(row);
        return p;
    }

    /** A path field of the given width (at the smallest font) with its chooser button beside it. */
    private static JPanel pathRow(Settings s, String key, boolean folder, int width) {
        JComponent[] parts = barfsuite.ui.settings.SettingsPage.path(s, key, "", folder,
                folder ? Lang.t("Select folder...", "Escolher pasta...") : Lang.t("Select file...", "Escolher arquivo..."), width);
        return barfsuite.ui.settings.SettingsPage.line(22, parts[0], 5, parts[1]);
    }
}
