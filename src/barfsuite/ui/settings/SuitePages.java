package barfsuite.ui.settings;

import barfsuite.core.Settings;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;

/** Settings > Suite pages: REST API, Updates, Performance, Temporary files location, Startup behaviour, Shutdown behaviour. */
public final class SuitePages {
    private SuitePages() {}


    public static SettingsPage restApi(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        String def = barfsuite.core.RestApi.DEFAULT_URL;
        JLabel url = barfsuite.ui.Sections.caption(Lang.t("Service URL: ", "URL do serviço: ") + s.get("rest.url", def));
        JButton change = Ui.button(Lang.t("Change...", "Alterar..."));
        JCheckBox running = SettingsPage.check(s, "rest.running", false, Lang.t("Service running", "Serviço em execução"));
        JCheckBox scopeOnly = SettingsPage.check(s, "rest.scan.scopeOnly", false,
                Lang.t("POST /scan only accepts URLs in the project scope", "POST /scan só aceita URLs no escopo do projeto"));
        JLabel state = barfsuite.ui.Sections.caption("");
        state.setForeground(barfsuite.ui.Theme.ACCENT);
        // The service follows the box; if it could not start, the reason is shown and the box says so.
        Runnable show = () -> SwingUtilities.invokeLater(() -> {
            String problem = ctx.restApi().problem();
            state.setText(problem.isEmpty() ? "" : Lang.t("Could not start: ", "Não foi possível iniciar: ") + problem);
        });
        running.addActionListener(e -> show.run());
        change.addActionListener(e -> {
            String v = JOptionPane.showInputDialog(change, Lang.t("Service URL (the address and port the REST API listens on):",
                    "URL do serviço (o endereço e a porta em que a API REST escuta):"), s.get("rest.url", def));
            if (v == null || v.isBlank()) return;
            try {
                java.net.URI u = java.net.URI.create(v.strip());
                if (u.getHost() == null || !"http".equalsIgnoreCase(u.getScheme())) throw new IllegalArgumentException();
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(change, Lang.t("Enter the service URL as http://address:port, for example ",
                        "Informe a URL do serviço como http://endereço:porta, por exemplo ") + def, Lang.t("Service URL", "URL do serviço"), JOptionPane.ERROR_MESSAGE);
                return;
            }
            s.set("rest.url", v.strip());
            url.setText(Lang.t("Service URL: ", "URL do serviço: ") + v.strip());
            show.run();
        });
        KeyedTable keys = new KeyedTable(s, "rest.keys", new String[]{"Enabled", "Name", "Created", "Key"}, 150, "Add", "Edit", "Remove")
                .labels(Lang.t("New", "Novo"), Lang.t("Edit", "Editar"), Lang.t("Delete", "Excluir")).hide("Key").lock("Created", "Key")
                .size(378, 150).buttons(79, 29, 5).widths(46, 180, 150);
        keys.adder(() -> {
            String name = JOptionPane.showInputDialog(keys, Lang.t("Name for the new API key:", "Nome da nova chave de API:"), Lang.t("New API key", "Nova chave de API"), JOptionPane.PLAIN_MESSAGE);
            if (name == null || name.isBlank()) return null;
            String key = barfsuite.core.RestApi.newKey();
            JTextField shown = Ui.field(key);
            shown.setEditable(false);
            shown.setColumns(30);
            JButton copy = Ui.button(Lang.t("Copy to clipboard", "Copiar para a área de transferência"));
            copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(key), null));
            JPanel box = Ui.vbox(Ui.label(Lang.t("The key is displayed only once. Copy it now. It is included in the path of each request:",
                    "A chave é exibida apenas uma vez. Copie-a agora. Ela faz parte do caminho de cada requisição:")),
                    Ui.row(shown, copy), Ui.label(s.get("rest.url", def) + "/" + key + "/v0.1/"));
            box.setBorder(Ui.pad(10, 10, 10, 10));
            JOptionPane.showMessageDialog(keys, box, Lang.t("New API key", "Nova chave de API"), JOptionPane.PLAIN_MESSAGE);
            return new String[] { "true", name.strip(), new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date()), barfsuite.core.RestApi.hash(key) };
        });
        JLabel heading = Ui.heading(Lang.t("API Keys", "Chaves de API"));
        JComponent configure = (JComponent) barfsuite.ui.Sections.text(Lang.t("Use these settings to configure the REST API.",
                "Use estas configurações para definir a API REST."));
        configure.setBorder(Ui.pad(1, 0, 0, 0));
        // The reference's heading row is 4px taller here (it carries a button we have no use for).
        JPanel block = p.block("REST API", SettingsPage.Kind.USER,
                Lang.t("The REST API can be used by other tools to integrate with Barf Suite. The REST API exposes sensitive functionality and data, so "
              + "keep it on the loopback address and require an API key unless you have a reason not to.",
                       "A API REST pode ser usada por outras ferramentas para se integrar ao Barf Suite. A API REST expõe funcionalidades e dados sensíveis, então "
              + "mantenha-a no endereço de loopback e exija uma chave de API, a menos que haja um motivo para não exigir."),
                () -> { SettingsPage.clearPrefix(s, "rest."); running.setSelected(false); scopeOnly.setSelected(false); },
                configure,
                barfsuite.ui.Sections.gap(6),
                barfsuite.ui.Sections.text(Lang.t("Once configured, the list of endpoints is at: [Service URL]/[API key]/v0.1/",
                        "Depois de configurada, a lista de endpoints fica em: [URL do serviço]/[chave de API]/v0.1/")),
                barfsuite.ui.Sections.gap(5),
                SettingsPage.line(22, url, 20, change, 10, state),
                running,
                scopeOnly,
                SettingsPage.check(s, "rest.noKey", false, Lang.t("Allow access without API key (using this option is not secure)",
                        "Permitir acesso sem chave de API (usar esta opção não é seguro)")),
                barfsuite.ui.Sections.gap(10), heading, barfsuite.ui.Sections.gap(0), keys);
        block.setBorder(BorderFactory.createCompoundBorder(Ui.pad(4, 0, 0, 0), block.getBorder()));
        return p;
    }

    public static SettingsPage updates(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JButton check = Ui.primaryButton("Check for updates", "Verificar atualizações", "open the project's releases page", "abre a página de versões do projeto");
        check.addActionListener(e -> {
            // Stable looks at the latest full release; early adopters see every release, pre-releases too.
            String page = "Stable".equals(s.get("updates.channel", "Stable")) ? "/releases/latest" : "/releases";
            // The shared opener carries the desktop fallbacks; when nothing
            // takes the URL, say so instead of swallowing the click.
            if (!barfsuite.ui.AboutDialog.open(barfsuite.ui.Unbuilt.PROJECT_URL + page))
                JOptionPane.showMessageDialog(p, Lang.t(
                        "The browser did not open. Open the releases page manually:",
                        "O navegador não abriu. Abra a página de versões manualmente:") + "\n"
                        + barfsuite.ui.Unbuilt.PROJECT_URL + page,
                        Lang.t("Check for updates", "Verificar atualizações"), JOptionPane.INFORMATION_MESSAGE);
        });
        JComboBox<String> channel = SettingsPage.combo(s, "updates.channel", new String[]{"Stable", "Early Adopter"}, "Stable");
        Ui.sized(channel, 106);
        JLabel channelLabel = barfsuite.ui.Sections.caption(Lang.t("Channel:", "Canal:"));
        channelLabel.setPreferredSize(new Dimension(61, 18));
        // There is no installer build that updates itself, so as in the reference outside one, the box is off.
        JCheckBox auto = Ui.check("Enable auto-updates (requires restart)", "Habilitar atualizações automáticas (requer reinício)", false);
        auto.setEnabled(false);
        p.block(Lang.t("Updates [installer version only]", "Atualizações [apenas versão instalador]"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to select the update channel that Barf Suite should use.",
                       "Use esta configuração para escolher o canal de atualizações que o Barf Suite deve usar."),
                () -> SettingsPage.clearPrefix(s, "updates."),
                auto,
                barfsuite.ui.Sections.gap(6), OptionsPage.indent(SettingsPage.line(22, channelLabel, channel), 10), barfsuite.ui.Sections.gap(11),
                check);
        return p;
    }

    public static SettingsPage performance(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        String id = s.get("perf.debugId", "");
        if (id.isEmpty()) { id = java.util.UUID.randomUUID().toString(); s.set("perf.debugId", id); }
        JTextField debugId = Ui.field(id);
        debugId.setEditable(false);
        JButton copy = Ui.button(Lang.t("Copy", "Copiar"));
        Ui.sized(copy, 73);
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(debugId.getText()), null));
        JButton email = Ui.button(Lang.t("Email support to report a bug", "Enviar e-mail de suporte para relatar um erro"));
        email.addActionListener(e -> barfsuite.ui.Unbuilt.openProject(email));
        Ui.sized(debugId, 264);
        JComponent[] logDir = SettingsPage.path(s, "perf.logDir", System.getProperty("user.home") + "/.barfsuite/logs", true, Lang.t("Choose folder ...", "Escolher pasta ..."), 315);
        // Barf Suite has nowhere to send feedback to and never sends any: the box is there, and stays off.
        JCheckBox submit = Ui.check("Automatically submit feedback about Barf Suite's performance", "Enviar automaticamente feedback sobre o desempenho do Barf Suite", false);
        submit.setEnabled(false);
        submit.setToolTipText(Lang.t("Barf Suite has no feedback service and sends no data. Use the local log below instead.",
                "O Barf Suite não tem serviço de feedback e não envia dados. Use o registro local abaixo."));
        p.block(Lang.t("Performance feedback", "Feedback de desempenho"), SettingsPage.Kind.USER,
                Lang.t("You can help improve Barf Suite by submitting feedback about its performance. Your feedback contains technical information about Barf Suite's internal functioning.",
                       "Você pode ajudar a melhorar o Barf Suite enviando feedback sobre seu desempenho. Seu feedback contém informações técnicas sobre o funcionamento interno do Barf Suite."),
                () -> s.setBool("perf.logLocal", false),
                OptionsPage.indent(submit, 15),
                barfsuite.ui.Sections.gap(8),
                barfsuite.ui.Sections.text(Lang.t("You can also report a performance problem on the project's issue tracker. To help diagnose a problem specific to your "
                        + "instance, please include your debug ID. This identifies the session in which the problem occurred.",
                        "Você também pode relatar um problema de desempenho no issue tracker do projeto. Para ajudar a diagnosticar um problema específico da sua "
                        + "instância, inclua seu ID de depuração. Ele identifica a sessão em que o problema ocorreu.")),
                barfsuite.ui.Sections.gap(5),
                SettingsPage.line(22, barfsuite.ui.Sections.caption(Lang.t("Debug ID:", "ID de depuração:")), 5, debugId, 5, copy),
                barfsuite.ui.Sections.gap(14), email, barfsuite.ui.Sections.gap(15),
                barfsuite.ui.Sections.text(Lang.t("You can log performance data to a local directory. Attach the resultant file to your report to help diagnose the problem.",
                        "Você pode registrar dados de desempenho em um diretório local. Anexe o arquivo resultante ao seu relatório para ajudar a diagnosticar o problema.")),
                barfsuite.ui.Sections.gap(5),
                OptionsPage.indent(SettingsPage.line(22, SettingsPage.check(s, "perf.logLocal", false, Lang.t("Log performance data to a local directory:", "Registrar dados de desempenho em um diretório local:")), 5, logDir[0], 5, logDir[1]), 17), barfsuite.ui.Sections.gap(0));
        long maxMb = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        int half = barfsuite.core.Launch.halfOfSystemMemoryMb();
        JRadioButton[] r = SettingsPage.radios(s, "perf.memory.mode", "half", new String[]{"half", "custom"}, Lang.t("Set to half of system memory", "Definir como metade da memória do sistema"), Lang.t("Set custom value:", "Definir valor personalizado:"));
        JTextField custom = SettingsPage.number(s, "perf.memory.mb", half, 8);
        Ui.sized(custom, 93);
        Runnable show = () -> custom.setEnabled(r[1].isSelected());
        for (JRadioButton b : r) b.addItemListener(e -> show.run());
        show.run();
        p.restoreMark().block(Lang.t("Maximum memory usage", "Uso máximo de memória"), SettingsPage.Kind.USER,
                Lang.t("Set the maximum system memory available to Barf Suite. Changes apply at the next start. The limit for this session is ", "Defina a memória máxima do sistema disponível para o Barf Suite. As mudanças valem a partir do próximo início. O limite desta sessão é ") + maxMb + " MB.",
                () -> { r[0].setSelected(true); s.set("perf.memory.mode", "half"); custom.setText(String.valueOf(half)); },
                barfsuite.ui.Sections.text(Lang.t("A higher limit improves performance for large projects and long audits, at the expense of other processes on the system.",
                        "Um limite mais alto melhora o desempenho em projetos grandes e auditorias longas, à custa dos outros processos do sistema."), 1 + Ui.fontGrowth()),
                barfsuite.ui.Sections.gap(6 + Ui.fontGrowth()),
                barfsuite.ui.Sections.text(Lang.t("Adjust this limit to balance performance with your system's needs:\n"
                        + "    \u2022  Decrease it if Barf Suite's memory use is impacting your system performance.\n"
                        + "    \u2022  Increase it to speed up Barf Suite when working on large projects or if you have spare RAM.",
                        "Ajuste este limite para equilibrar o desempenho com as necessidades do seu sistema:\n"
                        + "    \u2022  Diminua-o se o uso de memória do Barf Suite estiver afetando o desempenho do seu sistema.\n"
                        + "    \u2022  Aumente-o para acelerar o Barf Suite em projetos grandes ou se houver RAM de sobra.")),
                barfsuite.ui.Sections.gap(21 + Ui.fontGrowth()),
                r[0], SettingsPage.line(22, r[1], 9, custom, 5, barfsuite.ui.Sections.caption("MB")));
        ProjectExtras.memory(p, ctx);
        return p;
    }

    public static SettingsPage tempFiles(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JRadioButton[] r = SettingsPage.radios(s, "temp.mode", "default", new String[]{"default", "custom"}, Lang.t("Use default system temp directory", "Usar o diretório temporário padrão do sistema"), Lang.t("Use custom location:", "Usar local personalizado:"));
        JComponent[] dir = SettingsPage.path(s, "temp.dir", "", true, Lang.t("Choose folder ...", "Escolher pasta ..."), 214);
        p.block(Lang.t("Temporary files location", "Local dos arquivos temporários"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to configure where Barf Suite should store temporary files. Changes will take effect when you restart Barf Suite.",
                       "Use esta configuração para definir onde o Barf Suite deve salvar arquivos temporários. As mudanças valem ao reiniciar o Barf Suite."),
                () -> { s.set("temp.mode", "default"); s.set("temp.dir", ""); },
                r[0], SettingsPage.line(22, r[1], 7, dir[0], 5, dir[1]));
        return p;
    }

    public static SettingsPage startup(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JCheckBox pause = SettingsPage.check(s, "startup.pauseTasks", true, "<html>" + Lang.t("Select <b>Pause automated tasks</b> by default", "Selecionar <b>Pausar tarefas automatizadas</b> por padrão") + "</html>");
        p.block(Lang.t("Automated tasks on startup", "Tarefas automatizadas na inicialização"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to control whether the \"Pause automated tasks\" checkbox is selected by default when you open a project at startup.",
                       "Use esta configuração para controlar se a caixa \"Pausar tarefas automatizadas\" vem marcada por padrão ao abrir um projeto na inicialização."),
                () -> s.setBool("startup.pauseTasks", true),
                pause);
        p.restoreMark().block(Lang.t("Unrecognized project files", "Arquivos de projeto não reconhecidos"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to configure whether a project file from a different installation of Barf Suite should be automatically trusted or not.\n"
              + "By opting not to trust these project files, we will open the project with any potentially harmful settings removed.\n"
              + "Even when this is on, a file from another installation does not bring its authentication, proxy routing, TLS client or OAST settings: tick \"Trust this project file\" when opening to apply them.",
                       "Use esta configuração para definir se um arquivo de projeto de outra instalação do Barf Suite deve ser confiável automaticamente ou não.\n"
              + "Ao optar por não confiar nesses arquivos, o projeto será aberto com qualquer configuração potencialmente nociva removida.\n"
              + "Mesmo com esta opção ligada, um arquivo de outra instalação não traz suas configurações de autenticação, roteamento de proxy, certificado de cliente TLS ou OAST: marque \"Confiar neste arquivo de projeto\" ao abrir para aplicá-las."),
                () -> s.setBool(barfsuite.ui.StateIO.ALWAYS_TRUST, false),
                SettingsPage.check(s, barfsuite.ui.StateIO.ALWAYS_TRUST, false, Lang.t("Always trust project files", "Confiar sempre em arquivos de projeto")));
        return p;
    }

    public static SettingsPage shutdown(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        p.block(Lang.t("Barf Suite's closing behaviour", "Comportamento de encerramento do Barf Suite"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to control whether a confirmation alert appears when you close Barf Suite.",
                       "Use esta configuração para controlar se um alerta de confirmação aparece ao fechar o Barf Suite."),
                () -> s.setBool("suite.noConfirmClose", false),
                SettingsPage.check(s, "suite.noConfirmClose", false, Lang.t("Don't confirm before closing Barf Suite", "Não confirmar antes de fechar o Barf Suite")));
        return p;
    }
}
