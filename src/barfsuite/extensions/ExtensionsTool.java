package barfsuite.extensions;

import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.ui.Lang;
import barfsuite.ui.SettingsDialog;

import javax.swing.*;

/**
 * Extensions tool: load and manage add-ons that customise the suite.
 * Six sub-tabs: Installed (what is loaded), Store (the engine's marketplace),
 * APIs (the module contract), Custom scan checks and Script library (user
 * scripts, one function or all), and the settings launcher.
 */
public class ExtensionsTool implements ToolModule {

    private final ExtensionLoader extensions;
    private SuiteContext ctx;

    /** @param extensions the loader that runs the extensions listed under Installed, made by the shell so it outlives this tool's tab. */
    public ExtensionsTool(ExtensionLoader extensions) { this.extensions = extensions; }

    @Override public String name() { return "extensions"; }

    @Override public boolean alwaysTabbed() { return true; }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        SettingsDialog.register("Extensions", () -> new CoreExtensionSettingsPanel(ctx.settings()));
    }

    @Override public Tab[] tabs() {
        JComponent settings = ctx == null ? new JPanel()
                : SettingsDialog.launcher(ctx, "Extensions", Lang.t("Extensions settings", "Configurações de extensões"),
                        Lang.t("Startup and load behaviour for extensions, and the Java, Python and Ruby runtimes they use, are configured under Settings > Extensions.",
                                "O comportamento de inicialização e carregamento das extensões, e os runtimes Java, Python e Ruby que elas usam, são configurados em Settings > Extensions."));
        return new Tab[]{
                new Tab(Lang.t("Installed", "Instaladas"), new InstalledPanel(extensions)),
                new Tab(Lang.t("Store", "Loja"), new StorePanel()),
                new Tab(Lang.t("APIs", "APIs"), new ApisPanel(ctx == null ? null : ctx.settings())),
                new Tab(Lang.t("Custom scan checks", "Verificações de scan personalizadas"), new ScriptLibraryPanel(
                        ScriptLibraryPanel.Function.SCAN_CHECK,
                        Lang.t("Custom scan checks", "Verificações de scan personalizadas"),
                        Lang.t("Extend the scanner with your own checks. A custom scan check is a script that inspects a request "
                              + "and its response and reports issues; the scanner runs every enabled check against each audit item.",
                               "Amplie o scanner com verificações suas. Uma verificação de scan personalizada é um script que inspeciona uma requisição "
                              + "e sua resposta e reporta problemas; o scanner executa cada verificação habilitada contra cada item auditado."),
                        Lang.t("Extend the scanner with custom scan checks", "Amplie o scanner com verificações de scan personalizadas"),
                        Lang.t("Write a check once and the scanner applies it to every audit item. To get started, create a new check or import one.",
                                "Escreva uma verificação uma vez e o scanner a aplica a cada item auditado. Para começar, crie uma nova verificação ou importe uma."))),
                new Tab(Lang.t("Script library", "Biblioteca de scripts"), new ScriptLibraryPanel(
                        null,
                        Lang.t("Script library", "Biblioteca de scripts"),
                        Lang.t("Scripts are small pieces of Java that run from tools across Barf Suite to carry out a range of tasks: "
                              + "filters, custom actions, custom columns and scan checks. Use the library to manage your scripts in one "
                              + "place, then load them directly in compatible tools when needed.",
                               "Scripts são pequenos trechos de Java executados pelas ferramentas do Barf Suite para realizar uma variedade de tarefas: "
                              + "filtros, ações personalizadas, colunas personalizadas e verificações de scan. Use a biblioteca para gerenciar seus scripts em um "
                              + "só lugar e depois carregá-los diretamente nas ferramentas compatíveis quando precisar."),
                        Lang.t("Customize Barf Suite with Java-based scripts", "Personalize o Barf Suite com scripts Java"),
                        Lang.t("To get started, create or import a new script. Looking for ideas? Use a built-in template to create "
                              + "your script or browse the project's GitHub repository for ready-to-use scripts.",
                               "Para começar, crie ou importe um novo script. Procurando ideias? Use um template embutido para criar "
                              + "seu script ou navegue pelo repositório GitHub do projeto em busca de scripts prontos."))),
                new Tab(Lang.t("Extensions settings", "Configurações de extensões"), settings),
        };
    }
}
