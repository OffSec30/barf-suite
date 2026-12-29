package barfsuite.dashboard;

import barfsuite.engine.ScanConfig;
import barfsuite.engine.ScanConfigStore;
import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The scan configuration step shared by the New scan wizard and the live task
 * dialog: a preset chooser (Lightweight / Fast / Balanced / Deep / Custom) with
 * Save and Load, and, for Custom, a tree of configuration pages: crawl
 * optimization, limits, login functions, error handling and project overrides
 * under "Crawl configuration"; audit behaviour, scan checks, JavaScript
 * analysis and insertion points under "Audit configuration". The controls that
 * drive the engine map onto {@link ScanConfig}; the rest are kept with the
 * configuration so a saved one reloads exactly as it was.
 */
public final class ScanConfigPanel extends JPanel {
    public static final long serialVersionUID = -245530573897744565L;

    /** Which trees to show. */
    public enum Mode { CRAWL_AND_AUDIT, CRAWL, AUDIT, PASSIVE_CRAWL }

    public record Preset(String name, String description) {}
    // The names are keys (ScanConfig.preset(name), "Custom" comparisons); only the descriptions are shown.
    public static final List<Preset> PRESETS = List.of(
            new Preset("Lightweight", Lang.t("Gain fast feedback on a site's security. Will complete within 15 minutes.",
                    "Dá um retorno rápido sobre a segurança de um site. Conclui em até 15 minutos.")),
            new Preset("Fast", Lang.t("Greater coverage while keeping scan times low. Generally completes within one hour.",
                    "Maior cobertura mantendo os tempos de scan baixos. Em geral conclui em até uma hora.")),
            new Preset("Balanced", Lang.t("Provides a balance between coverage and speed. Generally completes within a few hours.",
                    "Equilibra cobertura e velocidade. Em geral conclui em algumas horas.")),
            new Preset("Deep", Lang.t("Achieve comprehensive coverage. Scanning time depends on the target site's size and complexity.",
                    "Atinge cobertura abrangente. O tempo de scan depende do tamanho e da complexidade do site alvo.")),
            new Preset("Custom", Lang.t("Configure the default scan settings to meet your needs.",
                    "Configura as definições padrão de scan para atender às suas necessidades.")));

    private final Mode mode;
    private final JComboBox<Preset> preset = new JComboBox<>(PRESETS.toArray(new Preset[0]));
    private final JPanel custom = new JPanel(new BorderLayout(8, 0));
    private final CardLayout pageCards = new CardLayout();
    private final JPanel pages = new JPanel(pageCards);
    private final Map<String, JComponent> pageByName = new LinkedHashMap<>();

    // ---- Crawl optimization
    private final JComboBox<String> crawlStrategy = Ui.combo(new String[]{Lang.t("Fastest", "O mais rápido"), Lang.t("Faster", "Mais rápido"), "Normal",
            Lang.t("More complete", "Mais completo"), Lang.t("Most complete", "O mais completo")});
    private final JComboBox<String> crawlSpeed = Ui.combo(new String[]{Lang.t("Fast", "Rápido"), "Normal", Lang.t("Slow", "Lento")});
    private final JCheckBox submitForms = Ui.check("Submit forms while crawling", "Enviar formulários durante o crawl", true);
    private final JCheckBox crawlDynamic = Ui.check("Use dynamic analysis (drive a browser to crawl JavaScript applications)",
            "Usar análise dinâmica (dirigir um navegador para fazer crawl de aplicações JavaScript)", true);
    // ---- Crawl limits
    private final JSpinner maxDepth = spin(10, 0, 100, 1);
    private final JSpinner maxCrawlMin = spin(0, 0, 1440, 5);
    private final JSpinner maxLocations = spin(0, 0, 100000, 100);
    private final JSpinner maxRequests = spin(0, 0, 1000000, 1000);
    private final JSpinner ajaxDepth = spin(10, 0, 100, 1);
    private final JSpinner ajaxStates = spin(0, 0, 10000, 10);
    // ---- Login functions
    private final JCheckBox selfRegister = Ui.check("Attempt to self-register a user", "Tentar auto-registrar um usuário", true);
    private final JCheckBox triggerFailures = Ui.check("Trigger login failures", "Disparar falhas de login", true);
    private final JCheckBox useRecorded = Ui.check("Use recorded login sequences", "Usar sequências de login gravadas", false);
    // ---- Handling application errors during crawl
    private final JSpinner crawlTimeouts = spin(2, 1, 100, 1);
    private final JSpinner crawlErrors = spin(5, 1, 100, 1);
    private final JSpinner crawlErrorPct = spin(50, 0, 100, 5);
    private final JSpinner crawlRetries = spin(1, 0, 10, 1);
    // ---- Crawl project option overrides
    private final JCheckBox overrideProject = Ui.check("Override project settings for this crawl", "Substituir as configurações do projeto neste crawl", false);
    private final JCheckBox ovFollowRedirects = Ui.check("Follow redirections", "Seguir redirecionamentos", true);
    private final JCheckBox ovKeepAlive = Ui.check("Use HTTP/1 keep-alive", "Usar HTTP/1 keep-alive", true);
    private final JCheckBox ovHttp2 = Ui.check("Default to HTTP/2 if the server supports it", "Usar HTTP/2 por padrão se o servidor suportar", true);
    // ---- Audit behaviour
    private final JComboBox<String> auditSpeed = Ui.combo(new String[]{"Fast", "Normal", "Thorough"});
    private final JComboBox<String> auditAccuracy = Ui.combo(new String[]{"Minimize false negatives", "Normal", "Minimize false positives"});
    private final JCheckBox skipIneffective = Ui.check("Skip checks unlikely to be effective", "Pular checks com pouca chance de serem eficazes", true);
    private final JCheckBox maintainSession = Ui.check("Automatically maintain session (doesn't apply to audit-only scans)",
            "Manter a sessão automaticamente (não se aplica a scans somente de audit)", true);
    private final JCheckBox followRedirects = Ui.check("Follow redirections when necessary", "Seguir redirecionamentos quando necessário", true);
    private final JCheckBox parallelPhases = Ui.check("Allow crawl and audit phases to run in parallel", "Permitir que as fases de crawl e audit rodem em paralelo", true);
    private final JSpinner maxScanMin = spin(0, 0, 10080, 10);
    private final JCheckBox consolidatePassive = Ui.check("Consolidate frequently occurring passive issues", "Consolidar issues passivas que ocorrem com frequência", true);
    private final JSpinner connectTimeout = spin(10, 1, 600, 1);
    private final JSpinner requestTimeout = spin(120, 1, 3600, 10);
    private final JSpinner failChecks = spin(2, 1, 100, 1);
    private final JSpinner failPoints = spin(2, 1, 100, 1);
    private final JSpinner failItems = spin(60, 1, 10000, 10);
    private final JCheckBox failPctOn = Ui.check("", false);
    private final JSpinner failPct = spin(10, 0, 100, 5);
    private final JSpinner followUpPasses = spin(1, 0, 10, 1);
    // ---- JavaScript analysis
    private final JCheckBox jsDynamic = Ui.check("Use dynamic analysis techniques", "Usar técnicas de análise dinâmica", true);
    private final JCheckBox jsStatic = Ui.check("Use static analysis techniques", "Usar técnicas de análise estática", false);
    private final JCheckBox jsMissing = Ui.check("Make requests for missing site resources", "Fazer requisições para recursos ausentes do site", true);
    private final JCheckBox jsOutOfScope = Ui.check("Fetch previously undiscovered resources and data from out-of-scope hosts",
            "Obter recursos e dados não descobertos anteriormente de hosts fora do escopo", true);
    private final JSpinner jsDynamicSecs = spin(30, 1, 3600, 5);
    private final JSpinner jsStaticSecs = spin(30, 1, 3600, 5);
    // ---- Insertion points
    private final JCheckBox ipQuery = Ui.check("URL parameter values", "Valores de parâmetros na URL", true);
    private final JCheckBox ipBody = Ui.check("Body parameter values", "Valores de parâmetros no corpo", true);
    private final JCheckBox ipCookie = Ui.check("Cookie parameter values", "Valores de parâmetros no Cookie", true);
    private final JCheckBox ipName = Ui.check("Parameter name", "Nome do parâmetro", true);
    private final JCheckBox ipHeaders = Ui.check("HTTP headers", "Headers HTTP", true);
    private final JCheckBox ipEntireBody = Ui.check("Entire body (for relevant content types)", "Corpo inteiro (para tipos de conteúdo relevantes)", true);
    private final JCheckBox ipFilename = Ui.check("URL path filename", "Nome de arquivo no caminho da URL", true);
    private final JCheckBox ipFolders = Ui.check("URL path folders", "Pastas no caminho da URL", true);
    private final JCheckBox rpcMultipart = Ui.check("Multipart", true);
    private final JCheckBox rpcXml = Ui.check("XML", true);
    private final JCheckBox rpcJson = Ui.check("JSON", true);
    private final JCheckBox rpcGwt = Ui.check("GWT", true);
    private final JCheckBox rpcOdata = Ui.check("OData", true);
    private final JCheckBox nested = Ui.check("Use nested insertion points", "Usar insertion points aninhados", true);
    private final JSpinner maxPoints = spin(30, 1, 1000, 5);
    private final JCheckBox[] relocate = {
            Ui.check("URL to body", "URL para o corpo", false), Ui.check("URL to cookie", "URL para o cookie", false), Ui.check("Body to URL", "Corpo para a URL", false),
            Ui.check("Body to cookie", "Corpo para o cookie", false), Ui.check("Cookie to URL", "Cookie para a URL", false), Ui.check("Cookie to body", "Cookie para o corpo", false)};
    private final SkipTable skipInjection = new SkipTable(defaultSkipInjection());
    private final SkipTable skipAll = new SkipTable(defaultSkipAll());
    // ---- Scan checks
    private final ChecksTable checks = new ChecksTable();
    // ---- Live passive crawl
    private final JCheckBox pcLinks = Ui.check("Links", "Links", true);
    private final JCheckBox pcForms = Ui.check("Form submissions", "Envios de formulário", false);
    private final JCheckBox pcEverything = Ui.check("Everything", "Tudo", false);
    private final JCheckBox pcItself = Ui.check("The item itself", "O próprio item", true);
    private final JCheckBox pcSameDomain = Ui.check("Items on the same domain", "Itens no mesmo domínio", true);
    private final JCheckBox pcInScope = Ui.check("URLs in scope with", "URLs no escopo com", true);
    private final JRadioButton pcSuiteScope = Ui.radio("Suite scope", "Escopo da suíte", true);
    private final JRadioButton pcCustomScope = Ui.radio("Custom scope", "Escopo personalizado", false);

    public ScanConfigPanel(Mode mode) {
        super(new BorderLayout(0, 10));
        this.mode = mode;
        setOpaque(false);

        // Header row: Save / Load on the right, preset combo beneath the note.
        JButton save = Ui.button("Save", "Salvar", "Save this configuration to the library", "Salva esta configuração na biblioteca");
        JButton load = Ui.button("Load", "Carregar", "Load a configuration from the library", "Carrega uma configuração da biblioteca");
        save.addActionListener(e -> save());
        load.addActionListener(e -> load());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false);
        actions.add(save); actions.add(load);

        preset.setFont(Ui.PLAIN);
        preset.setRenderer(new PresetRenderer());
        preset.setMaximumRowCount(6);
        preset.setPreferredSize(new Dimension(Ui.em(580), Ui.tall(44)));   // wide enough for the longest description
        preset.addActionListener(e -> onPreset());

        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Ui.note(mode == Mode.PASSIVE_CRAWL
                ? Lang.t("Select how the live passive crawl adds items to the site map.",
                        "Selecione como o crawl passivo ao vivo adiciona itens ao mapa de sites.")
                : Lang.t("Select the scan configuration you want to run. Choose Custom to adjust every setting.",
                        "Selecione a configuração de scan que deseja executar. Escolha Personalizado para ajustar todas as configurações.")), BorderLayout.CENTER);
        head.add(actions, BorderLayout.EAST);
        top.add(head, BorderLayout.NORTH);
        JPanel presetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        presetRow.setOpaque(false);
        presetRow.add(preset);
        if (mode != Mode.PASSIVE_CRAWL) top.add(presetRow, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        // The tree + pages.
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("config");
        if (mode == Mode.PASSIVE_CRAWL) {
            DefaultMutableTreeNode pc = node(root, "Live passive crawl configuration");
            leaf(pc, "Live passive crawl", passiveCrawlPage());
        } else {
            if (mode != Mode.AUDIT) {
                DefaultMutableTreeNode crawl = node(root, "Crawl configuration");
                leaf(crawl, "Crawl optimization", crawlOptimizationPage());
                leaf(crawl, "Crawl limits", crawlLimitsPage());
                leaf(crawl, "Login functions", loginFunctionsPage());
                leaf(crawl, "Handling application errors during crawl", crawlErrorsPage());
                leaf(crawl, "Crawl project option overrides", crawlOverridesPage());
            }
            if (mode != Mode.CRAWL) {
                DefaultMutableTreeNode audit = node(root, "Audit configuration");
                leaf(audit, "Audit behaviour", auditBehaviourPage());
                leaf(audit, "Scan checks", checks);
                leaf(audit, "JavaScript analysis", javascriptPage());
                leaf(audit, "Insertion points strategy", insertionPointsPage());
            }
        }
        // The tree node's name is both its display and, via pageByName, the card key:
        // translated once in node()/leaf() so both sides stay consistent.
        JTree tree = new JTree(new DefaultTreeModel(root));
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setFont(Ui.PLAIN);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
        tree.addTreeSelectionListener(e -> {
            Object o = tree.getLastSelectedPathComponent();
            if (o instanceof DefaultMutableTreeNode n && pageByName.containsKey(String.valueOf(n.getUserObject())))
                pageCards.show(pages, String.valueOf(n.getUserObject()));
        });
        JScrollPane ts = Ui.scroll(tree);
        ts.setPreferredSize(new Dimension(250, 10));
        pages.setOpaque(false);
        custom.setOpaque(false);
        custom.add(ts, BorderLayout.WEST);
        custom.add(pages, BorderLayout.CENTER);
        add(custom, BorderLayout.CENTER);
        // Select the first leaf.
        for (int i = 0; i < tree.getRowCount(); i++) {
            Object o = tree.getPathForRow(i).getLastPathComponent();
            if (o instanceof DefaultMutableTreeNode n && n.isLeaf()) { tree.setSelectionRow(i); break; }
        }

        preset.setSelectedIndex(mode == Mode.PASSIVE_CRAWL ? 4 : 2);   // Balanced, or Custom for passive crawl
        onPreset();
    }

    /** The tree shows each page's name in the interface language; name and card key stay consistent inside this panel. */
    private static String treeName(String name) {
        return switch (name) {
            case "Live passive crawl configuration" -> Lang.t("Live passive crawl configuration", "Configuração do crawl passivo ao vivo");
            case "Live passive crawl" -> Lang.t("Live passive crawl", "Crawl passivo ao vivo");
            case "Crawl configuration" -> Lang.t("Crawl configuration", "Configuração de crawl");
            case "Crawl optimization" -> Lang.t("Crawl optimization", "Otimização de crawl");
            case "Crawl limits" -> Lang.t("Crawl limits", "Limites de crawl");
            case "Login functions" -> Lang.t("Login functions", "Funções de login");
            case "Handling application errors during crawl" -> Lang.t("Handling application errors during crawl", "Tratamento de erros da aplicação durante o crawl");
            case "Crawl project option overrides" -> Lang.t("Crawl project option overrides", "Substituições das opções de projeto do crawl");
            case "Audit configuration" -> Lang.t("Audit configuration", "Configuração de audit");
            case "Audit behaviour" -> Lang.t("Audit behaviour", "Comportamento de audit");
            case "Scan checks" -> Lang.t("Scan checks", "Checagens de scan");
            case "JavaScript analysis" -> Lang.t("JavaScript analysis", "Análise de JavaScript");
            case "Insertion points strategy" -> Lang.t("Insertion points strategy", "Estratégia de insertion points");
            default -> name;
        };
    }

    private DefaultMutableTreeNode node(DefaultMutableTreeNode parent, String name) {
        DefaultMutableTreeNode n = new DefaultMutableTreeNode(treeName(name));
        parent.add(n);
        return n;
    }

    private void leaf(DefaultMutableTreeNode parent, String name, JComponent page) {
        String shown = treeName(name);
        parent.add(new DefaultMutableTreeNode(shown));
        pageByName.put(shown, page);
        pages.add(page, shown);
    }

    private static JSpinner spin(int v, int min, int max, int step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(v, min, max, step));
        s.setFont(Ui.PLAIN);
        s.setPreferredSize(new Dimension(80, s.getPreferredSize().height));
        return s;
    }

    private static JPanel row(Component... c) { return Ui.row(c); }

    // ---- pages ----

    private JComponent crawlOptimizationPage() {
        OptionsPage p = new OptionsPage();
        p.section(Lang.t("Crawl optimization", "Otimização de crawl"),
                Ui.note(Lang.t("Controls how thoroughly and how quickly the crawler explores the site.",
                        "Controla quão a fundo e quão rapidamente o crawler explora o site.")),
                OptionsPage.labelRow(Lang.t("Crawl strategy:", "Estratégia de crawl:"), crawlStrategy),
                OptionsPage.labelRow(Lang.t("Crawl speed:", "Velocidade de crawl:"), crawlSpeed),
                submitForms, crawlDynamic);
        crawlStrategy.setSelectedItem("Normal");
        crawlSpeed.setSelectedItem("Normal");
        return p;
    }

    private JComponent crawlLimitsPage() {
        OptionsPage p = new OptionsPage();
        p.section(Lang.t("Crawl limits", "Limites de crawl"),
                Ui.note(Lang.t("Stop the crawl when any of these limits is reached. 0 means no limit.",
                        "Interrompe o crawl quando qualquer um desses limites for atingido. 0 significa sem limite.")),
                OptionsPage.fieldRow(Lang.t("Maximum link depth:", "Profundidade máxima de links:"), asField(maxDepth), ""),
                OptionsPage.fieldRow(Lang.t("Maximum crawl time:", "Tempo máximo de crawl:"), asField(maxCrawlMin), Lang.t("minutes", "minutos")),
                OptionsPage.fieldRow(Lang.t("Maximum unique locations discovered:", "Número máximo de locais únicos descobertos:"), asField(maxLocations), ""),
                OptionsPage.fieldRow(Lang.t("Maximum request count:", "Número máximo de requisições:"), asField(maxRequests), ""));
        p.section(Lang.t("Dynamic analysis limits", "Limites da análise dinâmica"),
                OptionsPage.fieldRow(Lang.t("Maximum click depth:", "Profundidade máxima de cliques:"), asField(ajaxDepth), ""),
                OptionsPage.fieldRow(Lang.t("Maximum UI states explored:", "Número máximo de estados de UI explorados:"), asField(ajaxStates), ""));
        return p;
    }

    private JComponent loginFunctionsPage() {
        OptionsPage p = new OptionsPage();
        p.section(Lang.t("Login functions", "Funções de login"),
                Ui.note(Lang.t("Controls how the crawler handles login and registration forms.",
                        "Controla como o crawler trata formulários de login e registro.")),
                selfRegister, triggerFailures, useRecorded);
        return p;
    }

    private JComponent crawlErrorsPage() {
        OptionsPage p = new OptionsPage();
        p.section(Lang.t("Handling application errors during crawl", "Tratamento de erros da aplicação durante o crawl"),
                Ui.note(Lang.t("Pause the crawl when the application stops responding normally, to avoid overloading it.",
                        "Pausa o crawl quando a aplicação para de responder normalmente, para não sobrecarregá-la.")),
                row(Ui.label(Lang.t("If", "Se")), crawlTimeouts, Ui.label(Lang.t("consecutive requests time out, pause the crawl",
                        "requisições consecutivas expirarem, pausa o crawl"))),
                row(Ui.label(Lang.t("If", "Se")), crawlErrors, Ui.label(Lang.t("consecutive requests fail, pause the crawl",
                        "requisições consecutivas falharem, pausa o crawl"))),
                row(Ui.label(Lang.t("Pause the crawl if", "Pausa o crawl se")), crawlErrorPct, Ui.label(Lang.t("% of requests fail", "% das requisições falharem"))),
                row(Ui.label(Lang.t("On completion of each crawl phase do", "Ao concluir cada fase de crawl, faz")), crawlRetries,
                        Ui.label(Lang.t("follow-up passes to retry failed operations", "passadas de acompanhamento para repetir operações que falharam"))));
        return p;
    }

    private JComponent crawlOverridesPage() {
        OptionsPage p = new OptionsPage();
        JPanel inner = Ui.vbox(ovFollowRedirects, ovKeepAlive, ovHttp2);
        overrideProject.addItemListener(e -> { for (Component c : inner.getComponents()) c.setEnabled(overrideProject.isSelected()); });
        for (Component c : inner.getComponents()) c.setEnabled(false);
        p.section(Lang.t("Crawl project option overrides", "Substituições das opções de projeto do crawl"),
                Ui.note(Lang.t("The crawl normally uses the project's connection and HTTP settings. Override them here for this crawl only.",
                        "O crawl normalmente usa as configurações de conexão e HTTP do projeto. Substitua-as aqui apenas para este crawl.")),
                overrideProject, OptionsPage.indent(inner, 24));
        return p;
    }

    private JComponent auditBehaviourPage() {
        OptionsPage p = new OptionsPage();
        auditSpeed.setSelectedItem("Normal");
        auditAccuracy.setSelectedItem("Normal");
        p.section(Lang.t("Audit strategy", "Estratégia de audit"),
                OptionsPage.labelRow(Lang.t("Audit speed:", "Velocidade do audit:"), auditSpeed),
                OptionsPage.labelRow(Lang.t("Audit accuracy:", "Precisão do audit:"), auditAccuracy),
                skipIneffective, maintainSession, followRedirects, parallelPhases);
        p.section(Lang.t("Total scan time", "Tempo total de scan"),
                OptionsPage.fieldRow(Lang.t("Maximum scan time:", "Tempo máximo de scan:"), asField(maxScanMin), Lang.t("minutes (0 = no limit)", "minutos (0 = sem limite)")));
        p.section(Lang.t("Issue noise reduction", "Redução de ruído de issues"), consolidatePassive);
        p.section(Lang.t("Audit network timeouts", "Timeouts de rede do audit"),
                OptionsPage.fieldRow(Lang.t("Maximum time to establish a connection:", "Tempo máximo para estabelecer uma conexão:"), asField(connectTimeout), "s"),
                OptionsPage.fieldRow(Lang.t("Maximum time to complete the request after connecting:", "Tempo máximo para completar a requisição após conectar:"), asField(requestTimeout), "s"));
        failPctOn.setText("");
        p.section(Lang.t("Handling repeated timeouts during audit", "Tratamento de timeouts repetidos durante o audit"),
                row(Ui.label(Lang.t("If", "Se")), failChecks, Ui.label(Lang.t("consecutive audit checks fail, skip remaining checks in the current insertion point",
                        "checks de audit consecutivos falharem, pula os checks restantes no insertion point atual"))),
                row(Ui.label(Lang.t("If", "Se")), failPoints, Ui.label(Lang.t("consecutive insertion points fail, skip remaining insertion points and flag",
                        "insertion points consecutivos falharem, pula os insertion points restantes e sinaliza"))),
                row(Ui.label(Lang.t("Pause the audit if", "Pausa o audit se")), failItems, Ui.label(Lang.t("consecutive audit items fail", "itens de audit consecutivos falharem"))),
                row(failPctOn, Ui.label(Lang.t("or if", "ou se")), failPct, Ui.label(Lang.t("% of audit items fail", "% dos itens de audit falharem"))),
                row(Ui.label(Lang.t("On completion of each audit phase do", "Ao concluir cada fase de audit, faz")), followUpPasses,
                        Ui.label(Lang.t("follow-up passes to retry failed operations", "passadas de acompanhamento para repetir operações que falharam"))));
        return p;
    }

    private JComponent javascriptPage() {
        OptionsPage p = new OptionsPage();
        p.section(Lang.t("JavaScript analysis", "Análise de JavaScript"),
                Ui.note(Lang.t("Controls how the audit analyses the site's JavaScript for DOM-based issues and hidden resources.",
                        "Controla como o audit analisa o JavaScript do site para encontrar issues baseadas em DOM e recursos ocultos.")),
                jsDynamic, jsStatic, jsMissing, jsOutOfScope,
                OptionsPage.fieldRow(Lang.t("Maximum dynamic analysis time per item:", "Tempo máximo de análise dinâmica por item:"), asField(jsDynamicSecs), "s"),
                OptionsPage.fieldRow(Lang.t("Maximum static analysis time per item:", "Tempo máximo de análise estática por item:"), asField(jsStaticSecs), "s"));
        return p;
    }

    private JComponent insertionPointsPage() {
        OptionsPage p = new OptionsPage();
        p.section(Lang.t("Set insertion point types", "Definir tipos de insertion point"),
                Ui.note(Lang.t("Locations where the audit inserts payloads.", "Locais onde o audit insere payloads.")),
                ipQuery, ipBody, ipCookie, ipName, ipHeaders, ipEntireBody,
                OptionsPage.indent(row(rpcMultipart, rpcXml, rpcJson, rpcGwt, rpcOdata), 24),
                ipFilename, ipFolders);
        p.section(Lang.t("Ignore specific insertion points", "Ignorar insertion points específicos"),
                Ui.bold(Lang.t("Skip server-side injection tests for these parameters", "Pular testes de injeção server-side para estes parâmetros")), skipInjection,
                Box.createVerticalStrut(8),
                Ui.bold(Lang.t("Skip all tests for these parameters", "Pular todos os testes para estes parâmetros")), skipAll);
        p.section(Lang.t("Nested insertion points", "Insertion points aninhados"), nested);
        p.section(Lang.t("Insertion point limits", "Limites de insertion points"),
                OptionsPage.fieldRow(Lang.t("Maximum insertion points per base request:", "Número máximo de insertion points por requisição base:"), asField(maxPoints), ""));
        p.section(Lang.t("Payload relocation rules", "Regras de realocação de payload"),
                Ui.note(Lang.t("Also test each payload in these alternative locations.", "Também testa cada payload nestes locais alternativos.")),
                row(relocate[0], relocate[1], relocate[2]), row(relocate[3], relocate[4], relocate[5]));
        return p;
    }

    private JComponent passiveCrawlPage() {
        OptionsPage p = new OptionsPage();
        ButtonGroup g = new ButtonGroup();
        g.add(pcSuiteScope); g.add(pcCustomScope);
        p.section(Lang.t("Types of item to add", "Tipos de item a adicionar"), pcLinks, pcForms);
        p.section(Lang.t("URLs to add", "URLs a adicionar"), pcEverything, pcItself, pcSameDomain,
                row(pcInScope, pcSuiteScope, pcCustomScope));
        return p;
    }

    /**
     * Size a spinner to sit on a field row.
     *
     * <p>This used to reach inside the spinner and hand back its editor's text
     * field. Adding that field to a row took it out of the editor, because a
     * component has one parent, and the editor was left with no children. The
     * next setValue on the spinner then threw, which is what stopped the New
     * scan wizard opening at all. The spinner goes on the row whole.
     */
    private static JSpinner asField(JSpinner s) {
        JTextField f = ((JSpinner.DefaultEditor) s.getEditor()).getTextField();
        f.setColumns(5);
        f.setFont(Ui.PLAIN);
        return s;
    }

    // ---- presets ----

    private void onPreset() {
        Preset p = (Preset) preset.getSelectedItem();
        boolean isCustom = p == null || "Custom".equals(p.name());
        custom.setVisible((isCustom && !(p == null && mustChoose)) || mode == Mode.PASSIVE_CRAWL);
        if (!isCustom && p != null) apply(ScanConfig.preset(p.name()));
        revalidate();
        repaint();
    }

    private boolean mustChoose;

    /**
     * Start with no configuration selected: the list says to select one, and
     * {@link #chosen()} is false until the user has. A scan is not started on
     * a configuration nobody picked.
     */
    public void requireChoice() {
        mustChoose = true;
        preset.setSelectedIndex(-1);
        onPreset();
    }

    /** Whether a configuration is selected. Always true where one is selected to begin with. */
    public boolean chosen() { return preset.getSelectedItem() != null; }

    public String presetName() {
        Preset p = (Preset) preset.getSelectedItem();
        return p == null ? "Custom" : p.name();
    }

    /** Put a configuration's values into the controls. */
    public void apply(ScanConfig c) {
        maxDepth.setValue(c.crawlDepth());
        maxCrawlMin.setValue(c.crawlDurationMin());
        submitForms.setSelected(c.submitForms());
        crawlDynamic.setSelected(c.ajaxSpider());
        jsDynamic.setSelected(c.ajaxSpider());
        jsDynamicSecs.setValue(Math.max(1, c.ajaxMaxDurationMin() == 0 ? 30 : c.ajaxMaxDurationMin() * 60));
        ajaxDepth.setValue(c.ajaxMaxDepth());
        ajaxStates.setValue(c.ajaxMaxStates());
        auditSpeed.setSelectedItem(switch (c.attackStrength()) { case "LOW" -> "Fast"; case "HIGH", "INSANE" -> "Thorough"; default -> "Normal"; });
        auditAccuracy.setSelectedItem(switch (c.alertThreshold()) { case "LOW" -> "Minimize false negatives"; case "HIGH" -> "Minimize false positives"; default -> "Normal"; });
        int inj = c.injectableMask();
        ipQuery.setSelected((inj & ScanConfig.INJECT_QUERY) != 0);
        ipBody.setSelected((inj & ScanConfig.INJECT_BODY) != 0);
        ipFilename.setSelected((inj & ScanConfig.INJECT_PATH) != 0);
        ipFolders.setSelected((inj & ScanConfig.INJECT_PATH) != 0);
        ipHeaders.setSelected((inj & ScanConfig.INJECT_HEADERS) != 0);
        ipCookie.setSelected((inj & ScanConfig.INJECT_COOKIE) != 0);
        int rpc = c.rpcMask();
        rpcMultipart.setSelected((rpc & ScanConfig.RPC_MULTIPART) != 0);
        rpcXml.setSelected((rpc & ScanConfig.RPC_XML) != 0);
        rpcJson.setSelected((rpc & ScanConfig.RPC_JSON) != 0);
        rpcGwt.setSelected((rpc & ScanConfig.RPC_GWT) != 0);
        rpcOdata.setSelected((rpc & ScanConfig.RPC_ODATA) != 0);
        maxScanMin.setValue(c.scanDurationMin());
    }

    /** The engine configuration the controls describe. */
    public ScanConfig config() {
        String name = presetName();
        int inj = 0;
        if (ipQuery.isSelected()) inj |= ScanConfig.INJECT_QUERY;
        if (ipBody.isSelected()) inj |= ScanConfig.INJECT_BODY;
        if (ipFilename.isSelected() || ipFolders.isSelected()) inj |= ScanConfig.INJECT_PATH;
        if (ipHeaders.isSelected()) inj |= ScanConfig.INJECT_HEADERS;
        if (ipCookie.isSelected()) inj |= ScanConfig.INJECT_COOKIE;
        int rpc = 0;
        if (ipEntireBody.isSelected()) {
            if (rpcMultipart.isSelected()) rpc |= ScanConfig.RPC_MULTIPART;
            if (rpcXml.isSelected()) rpc |= ScanConfig.RPC_XML;
            if (rpcJson.isSelected()) rpc |= ScanConfig.RPC_JSON;
            if (rpcGwt.isSelected()) rpc |= ScanConfig.RPC_GWT;
            if (rpcOdata.isSelected()) rpc |= ScanConfig.RPC_ODATA;
        }
        String strength = switch (String.valueOf(auditSpeed.getSelectedItem())) { case "Fast" -> "LOW"; case "Thorough" -> "HIGH"; default -> "MEDIUM"; };
        String threshold = switch (String.valueOf(auditAccuracy.getSelectedItem())) { case "Minimize false negatives" -> "LOW"; case "Minimize false positives" -> "HIGH"; default -> "MEDIUM"; };
        boolean dyn = crawlDynamic.isSelected() && jsDynamic.isSelected();
        return new ScanConfig(name,
                (Integer) maxDepth.getValue(), (Integer) maxCrawlMin.getValue(), submitForms.isSelected(),
                dyn, Math.max(0, (Integer) jsDynamicSecs.getValue() / 60), (Integer) ajaxDepth.getValue(), (Integer) ajaxStates.getValue(),
                strength, threshold, inj, rpc, 0, (Integer) maxScanMin.getValue());
    }

    /** Live passive crawl choices, for the task description. */
    public String passiveCrawlSummary() {
        List<String> add = new ArrayList<>();
        if (pcLinks.isSelected()) add.add("links");
        if (pcForms.isSelected()) add.add("form submissions");
        List<String> urls = new ArrayList<>();
        if (pcEverything.isSelected()) urls.add("everything");
        if (pcItself.isSelected()) urls.add("the item itself");
        if (pcSameDomain.isSelected()) urls.add("same domain");
        if (pcInScope.isSelected()) urls.add(pcSuiteScope.isSelected() ? "URLs in suite scope" : "URLs in custom scope");
        return "Add " + String.join(", ", add) + ". " + String.join(", ", urls) + ".";
    }

    private void save() {
        String suggested = "Custom".equals(presetName()) ? "" : presetName() + " (copy)";
        String name = (String) JOptionPane.showInputDialog(this, Lang.t("Name for this configuration:", "Nome desta configuração:"),
                Lang.t("Save configuration", "Salvar configuração"), JOptionPane.PLAIN_MESSAGE, null, null, suggested);
        if (name == null || name.isBlank()) return;
        name = name.strip();
        if (ScanConfigStore.exists(name) && JOptionPane.showConfirmDialog(this,
                Lang.t("\"" + name + "\" already exists. Replace it?", "\"" + name + "\" já existe. Substituí-la?"),
                Lang.t("Save configuration", "Salvar configuração"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        try {
            ScanConfigStore.save(name, config());
            saveCustom(name);
        }
        catch (java.io.IOException e) {
            barfsuite.core.Debug.error("configuration save failed", e);
            JOptionPane.showMessageDialog(this, Lang.t("The configuration could not be saved. Check the folder and permissions.",
                    "Não foi possível salvar a configuração. Verifique a pasta e as permissões."),
                    Lang.t("Save configuration", "Salvar configuração"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void load() {
        List<String> names = ScanConfigStore.names();
        if (names.isEmpty()) {
            JOptionPane.showMessageDialog(this, Lang.t("No saved configurations. Configure a scan and click Save to add it to the library.",
                    "Nenhuma configuração salva. Configure um scan e clique em Salvar para adicioná-la à biblioteca."),
                    Lang.t("Load configuration", "Carregar configuração"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Object pick = JOptionPane.showInputDialog(this, Lang.t("Saved configuration:", "Configuração salva:"), Lang.t("Load configuration", "Carregar configuração"),
                JOptionPane.PLAIN_MESSAGE, null, names.toArray(), names.get(0));
        if (pick == null) return;
        try {
            preset.setSelectedIndex(4);
            apply(ScanConfigStore.load(pick.toString()));
            // The controls the engine config does not carry come from the same
            // file's "custom." section; a configuration saved before it existed
            // has none, and the controls keep their current values, as before.
            applyCustom(loadCustom(pick.toString()));
        } catch (java.io.IOException e) {
            barfsuite.core.Debug.error("configuration load failed", e);
            JOptionPane.showMessageDialog(this, Lang.t("The configuration could not be loaded. It may have been moved or edited outside the suite.",
                    "Não foi possível carregar a configuração. Ela pode ter sido movida ou editada fora da suíte."),
                    Lang.t("Load configuration", "Carregar configuração"), JOptionPane.ERROR_MESSAGE);
        }
    }

    // ---- the "custom." section: every control the engine config does not carry ----

    /**
     * The configuration's properties file, where the custom section rides
     * beside the engine values {@link ScanConfigStore} writes. The file naming
     * mirrors ScanConfigStore's own (private there); if it ever changed, the
     * engine values would still load and only the custom section would go
     * missing, so this stays safe to be wrong.
     */
    private static java.nio.file.Path configFile(String name) {
        String file = name.trim().replaceAll("[^A-Za-z0-9 ._-]", "_") + ".properties";
        return java.nio.file.Path.of(System.getProperty("user.home"), ".barfsuite", "scan-configs", file);
    }

    /**
     * Write the custom controls into the saved file's "custom." section: read
     * the file ScanConfigStore just wrote back, add the keys, store it whole.
     */
    private void saveCustom(String name) throws java.io.IOException {
        java.util.Properties p = new java.util.Properties();
        java.nio.file.Path f = configFile(name);
        if (java.nio.file.Files.exists(f)) {
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(f)) { p.load(in); }
        }
        putCombo(p, "crawlStrategy", crawlStrategy);
        putCombo(p, "crawlSpeed", crawlSpeed);
        putSpin(p, "maxLocations", maxLocations);
        putSpin(p, "maxRequests", maxRequests);
        putCheck(p, "selfRegister", selfRegister);
        putCheck(p, "triggerFailures", triggerFailures);
        putCheck(p, "useRecorded", useRecorded);
        putSpin(p, "crawlTimeouts", crawlTimeouts);
        putSpin(p, "crawlErrors", crawlErrors);
        putSpin(p, "crawlErrorPct", crawlErrorPct);
        putSpin(p, "crawlRetries", crawlRetries);
        putCheck(p, "overrideProject", overrideProject);
        putCheck(p, "ovFollowRedirects", ovFollowRedirects);
        putCheck(p, "ovKeepAlive", ovKeepAlive);
        putCheck(p, "ovHttp2", ovHttp2);
        putCheck(p, "skipIneffective", skipIneffective);
        putCheck(p, "maintainSession", maintainSession);
        putCheck(p, "followRedirects", followRedirects);
        putCheck(p, "parallelPhases", parallelPhases);
        putCheck(p, "consolidatePassive", consolidatePassive);
        putSpin(p, "connectTimeout", connectTimeout);
        putSpin(p, "requestTimeout", requestTimeout);
        putSpin(p, "failChecks", failChecks);
        putSpin(p, "failPoints", failPoints);
        putSpin(p, "failItems", failItems);
        putCheck(p, "failPctOn", failPctOn);
        putSpin(p, "failPct", failPct);
        putSpin(p, "followUpPasses", followUpPasses);
        putCheck(p, "jsStatic", jsStatic);
        putCheck(p, "jsMissing", jsMissing);
        putCheck(p, "jsOutOfScope", jsOutOfScope);
        putSpin(p, "jsStaticSecs", jsStaticSecs);
        putCheck(p, "ipEntireBody", ipEntireBody);
        putCheck(p, "ipName", ipName);
        putCheck(p, "nested", nested);
        putSpin(p, "maxPoints", maxPoints);
        for (int i = 0; i < relocate.length; i++) putCheck(p, "relocate." + i, relocate[i]);
        putSkip(p, "skipInjection", skipInjection.rules);
        putSkip(p, "skipAll", skipAll.rules);
        for (Map.Entry<String, Boolean> en : checks.enabledStates().entrySet())
            p.setProperty("custom.check." + en.getKey(), String.valueOf(en.getValue()));
        putCheck(p, "pcLinks", pcLinks);
        putCheck(p, "pcForms", pcForms);
        putCheck(p, "pcEverything", pcEverything);
        putCheck(p, "pcItself", pcItself);
        putCheck(p, "pcSameDomain", pcSameDomain);
        putCheck(p, "pcInScope", pcInScope);
        putCheck(p, "pcSuiteScope", pcSuiteScope);
        try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(f)) {
            p.store(out, "Barf Suite scan configuration");
        }
    }

    /** The "custom." keys of a saved configuration, empty when the file predates the section or cannot be read. */
    private static java.util.Properties loadCustom(String name) {
        java.util.Properties p = new java.util.Properties();
        java.nio.file.Path f = configFile(name);
        if (java.nio.file.Files.exists(f)) {
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(f)) { p.load(in); }
            catch (java.io.IOException e) { barfsuite.core.Debug.error("configuration custom section read failed", e); }
        }
        return p;
    }

    /** Put the custom controls' values back from a saved "custom." section. */
    private void applyCustom(java.util.Properties p) {
        setCombo(crawlStrategy, intOf(p, "crawlStrategy", crawlStrategy.getSelectedIndex()));
        setCombo(crawlSpeed, intOf(p, "crawlSpeed", crawlSpeed.getSelectedIndex()));
        setSpin(maxLocations, intOf(p, "maxLocations", (Integer) maxLocations.getValue()));
        setSpin(maxRequests, intOf(p, "maxRequests", (Integer) maxRequests.getValue()));
        setCheck(selfRegister, boolOf(p, "selfRegister", selfRegister.isSelected()));
        setCheck(triggerFailures, boolOf(p, "triggerFailures", triggerFailures.isSelected()));
        setCheck(useRecorded, boolOf(p, "useRecorded", useRecorded.isSelected()));
        setSpin(crawlTimeouts, intOf(p, "crawlTimeouts", (Integer) crawlTimeouts.getValue()));
        setSpin(crawlErrors, intOf(p, "crawlErrors", (Integer) crawlErrors.getValue()));
        setSpin(crawlErrorPct, intOf(p, "crawlErrorPct", (Integer) crawlErrorPct.getValue()));
        setSpin(crawlRetries, intOf(p, "crawlRetries", (Integer) crawlRetries.getValue()));
        setCheck(overrideProject, boolOf(p, "overrideProject", overrideProject.isSelected()));
        setCheck(ovFollowRedirects, boolOf(p, "ovFollowRedirects", ovFollowRedirects.isSelected()));
        setCheck(ovKeepAlive, boolOf(p, "ovKeepAlive", ovKeepAlive.isSelected()));
        setCheck(ovHttp2, boolOf(p, "ovHttp2", ovHttp2.isSelected()));
        setCheck(skipIneffective, boolOf(p, "skipIneffective", skipIneffective.isSelected()));
        setCheck(maintainSession, boolOf(p, "maintainSession", maintainSession.isSelected()));
        setCheck(followRedirects, boolOf(p, "followRedirects", followRedirects.isSelected()));
        setCheck(parallelPhases, boolOf(p, "parallelPhases", parallelPhases.isSelected()));
        setCheck(consolidatePassive, boolOf(p, "consolidatePassive", consolidatePassive.isSelected()));
        setSpin(connectTimeout, intOf(p, "connectTimeout", (Integer) connectTimeout.getValue()));
        setSpin(requestTimeout, intOf(p, "requestTimeout", (Integer) requestTimeout.getValue()));
        setSpin(failChecks, intOf(p, "failChecks", (Integer) failChecks.getValue()));
        setSpin(failPoints, intOf(p, "failPoints", (Integer) failPoints.getValue()));
        setSpin(failItems, intOf(p, "failItems", (Integer) failItems.getValue()));
        setCheck(failPctOn, boolOf(p, "failPctOn", failPctOn.isSelected()));
        setSpin(failPct, intOf(p, "failPct", (Integer) failPct.getValue()));
        setSpin(followUpPasses, intOf(p, "followUpPasses", (Integer) followUpPasses.getValue()));
        setCheck(jsStatic, boolOf(p, "jsStatic", jsStatic.isSelected()));
        setCheck(jsMissing, boolOf(p, "jsMissing", jsMissing.isSelected()));
        setCheck(jsOutOfScope, boolOf(p, "jsOutOfScope", jsOutOfScope.isSelected()));
        setSpin(jsStaticSecs, intOf(p, "jsStaticSecs", (Integer) jsStaticSecs.getValue()));
        setCheck(ipEntireBody, boolOf(p, "ipEntireBody", ipEntireBody.isSelected()));
        setCheck(ipName, boolOf(p, "ipName", ipName.isSelected()));
        setCheck(nested, boolOf(p, "nested", nested.isSelected()));
        setSpin(maxPoints, intOf(p, "maxPoints", (Integer) maxPoints.getValue()));
        for (int i = 0; i < relocate.length; i++) setCheck(relocate[i], boolOf(p, "relocate." + i, relocate[i].isSelected()));
        readSkip(p, "skipInjection", skipInjection.rules);
        readSkip(p, "skipAll", skipAll.rules);
        Map<String, Boolean> states = new LinkedHashMap<>();
        for (String k : p.stringPropertyNames())
            if (k.startsWith("custom.check.")) states.put(k.substring("custom.check.".length()), Boolean.parseBoolean(p.getProperty(k)));
        if (!states.isEmpty()) checks.applyStates(states);
    }

    private static void putCombo(java.util.Properties p, String key, JComboBox<String> c) {
        p.setProperty("custom." + key, String.valueOf(c.getSelectedIndex()));
    }

    private static void putSpin(java.util.Properties p, String key, JSpinner s) {
        p.setProperty("custom." + key, String.valueOf(s.getValue()));
    }

    private static void putCheck(java.util.Properties p, String key, JToggleButton b) {
        p.setProperty("custom." + key, String.valueOf(b.isSelected()));
    }

    private static boolean boolOf(java.util.Properties p, String key, boolean def) {
        return Boolean.parseBoolean(p.getProperty("custom." + key, String.valueOf(def)).trim());
    }

    private static int intOf(java.util.Properties p, String key, int def) {
        try { return Integer.parseInt(p.getProperty("custom." + key, String.valueOf(def)).trim()); }
        catch (NumberFormatException e) { return def; }
    }

    private static void setCombo(JComboBox<String> c, int i) {
        if (i >= 0 && i < c.getItemCount()) c.setSelectedIndex(i);
    }

    private static void setSpin(JSpinner s, int v) {
        javax.swing.SpinnerNumberModel m = (javax.swing.SpinnerNumberModel) s.getModel();
        s.setValue(Math.max(((Number) m.getMinimum()).intValue(), Math.min(((Number) m.getMaximum()).intValue(), v)));
    }

    private static void setCheck(JToggleButton b, boolean on) { b.setSelected(on); }

    /** One skip rule as five keys, so an expression holding any separator survives. */
    private static void putSkip(java.util.Properties p, String key, List<SkipRule> rules) {
        p.setProperty("custom." + key + ".count", String.valueOf(rules.size()));
        for (int i = 0; i < rules.size(); i++) {
            SkipRule r = rules.get(i);
            String k = "custom." + key + "." + i + ".";
            p.setProperty(k + "on", String.valueOf(r.enabled()));
            p.setProperty(k + "param", r.parameter());
            p.setProperty(k + "item", r.item());
            p.setProperty(k + "match", r.matchType());
            p.setProperty(k + "expr", r.expression());
        }
    }

    private static void readSkip(java.util.Properties p, String key, List<SkipRule> rules) {
        int n = Math.min(500, intOf(p, key + ".count", -1));
        if (n < 0) return;   // no section: keep the rules as they are
        rules.clear();
        for (int i = 0; i < n; i++) {
            String k = "custom." + key + "." + i + ".";
            String expr = p.getProperty(k + "expr", "");
            if (expr.isBlank()) continue;
            rules.add(new SkipRule(boolOf(p, key + "." + i + ".on", true),
                    p.getProperty(k + "param", "Any parameter"), p.getProperty(k + "item", "Name"),
                    p.getProperty(k + "match", "Matches"), expr));
        }
    }

    /** Icon + title + grey description, both in the list and in the closed combo. */
    private static final class PresetRenderer extends JPanel implements ListCellRenderer<Preset> {
    public static final long serialVersionUID = -4628469680678344613L;
        private final JLabel title = Ui.bold("");
        private final JLabel desc = Ui.label("");
        private final JLabel icon = new JLabel();
        PresetRenderer() {
            super(new BorderLayout(8, 0));
            setBorder(Ui.pad(4, 6, 4, 6));
            JPanel text = new JPanel(new GridLayout(2, 1));
            text.setOpaque(false);
            desc.setForeground(Theme.MUTED);
            text.add(title); text.add(desc);
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
        }
        @Override public Component getListCellRendererComponent(JList<? extends Preset> list, Preset v, int i, boolean sel, boolean focus) {
            title.setText(v == null ? Lang.t("Select a scan configuration", "Selecione uma configuração de scan") : v.name());
            desc.setText(v == null ? Lang.t("Choose a preset, or Custom to adjust every setting.", "Escolha um predefinido ou Personalizado para ajustar todas as configurações.") : v.description());
            icon.setIcon(v == null ? null : Glyphs.bolt(16, sel ? Color.WHITE : Ui.ACCENT));
            setBackground(sel && v != null ? Ui.SELECTION : Theme.BG);
            setOpaque(true);
            title.setForeground(v == null ? Theme.MUTED : Theme.TEXT);
            desc.setForeground(Theme.MUTED);
            return this;
        }
    }

    // ---- the "skip these parameters" tables ----

    record SkipRule(boolean enabled, String parameter, String item, String matchType, String expression) {}

    private static List<SkipRule> defaultSkipInjection() {
        List<SkipRule> l = new ArrayList<>();
        l.add(new SkipRule(true, "Cookie", "Name", "Matches regex", "^aspsessionid.*$"));
        l.add(new SkipRule(true, "Cookie", "Name", "Matches regex", "^\\.aspnet.*$"));
        l.add(new SkipRule(true, "Body parameter", "Name", "Matches regex", "^__event.*$"));
        l.add(new SkipRule(true, "Body parameter", "Name", "Matches regex", "^__viewstate.*$"));
        for (String n : new String[]{"jsessionid", "cfid", "cftoken", "phpsessid", "sessionid"})
            l.add(new SkipRule(true, "Any parameter", "Name", "Matches", n));
        return l;
    }

    private static List<SkipRule> defaultSkipAll() {
        List<SkipRule> l = new ArrayList<>();
        for (String n : new String[]{"version", "encoding", "standalone", "xmlns", "xml:lang", "lang"})
            l.add(new SkipRule(true, "XML attribute", "Name", "Matches", n));
        for (String n : new String[]{"_ga", "_gid", "_gat", "^_ga_.*$", "^_gac_.*$", "^aws.*$"})
            l.add(new SkipRule(true, "Cookie", "Name", n.startsWith("^") ? "Matches regex" : "Matches", n));
        return l;
    }

    private static final class SkipTable extends JPanel {
    public static final long serialVersionUID = 9133495025939862199L;
        final List<SkipRule> rules;
        private final AbstractTableModel model = new AbstractTableModel() {
            private final String[] cols = {Lang.t("Enabled", "Habilitada"), Lang.t("Parameter", "Parâmetro"), Lang.t("Item", "Item"), Lang.t("Match type", "Tipo de correspondência"), Lang.t("Expression", "Expressão")};
            @Override public int getRowCount() { return rules.size(); }
            @Override public int getColumnCount() { return cols.length; }
            @Override public String getColumnName(int c) { return cols[c]; }
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return c == 0; }
            @Override public Object getValueAt(int r, int c) {
                SkipRule x = rules.get(r);
                return switch (c) { case 0 -> x.enabled(); case 1 -> x.parameter(); case 2 -> x.item(); case 3 -> x.matchType(); default -> x.expression(); };
            }
            @Override public void setValueAt(Object v, int r, int c) {
                if (c == 0) { SkipRule x = rules.get(r); rules.set(r, new SkipRule(Boolean.TRUE.equals(v), x.parameter(), x.item(), x.matchType(), x.expression())); }
            }
        };
        SkipTable(List<SkipRule> initial) {
            super(new BorderLayout(8, 0));
            setOpaque(false);
            rules = new ArrayList<>(initial);
            JTable t = new JTable(model);
            Ui.styleTable(t);
            t.getColumnModel().getColumn(0).setMaxWidth(70);
            JButton add = Ui.button(Lang.t("Add", "Adicionar")), edit = Ui.button(Lang.t("Edit", "Editar")), remove = Ui.button(Lang.t("Remove", "Remover"));
            add.addActionListener(e -> { SkipRule r = dialog(null); if (r != null) { rules.add(r); model.fireTableDataChanged(); } });
            edit.addActionListener(e -> { int i = t.getSelectedRow(); if (i >= 0) { SkipRule r = dialog(rules.get(i)); if (r != null) { rules.set(i, r); model.fireTableDataChanged(); } } });
            remove.addActionListener(e -> { int i = t.getSelectedRow(); if (i >= 0) { rules.remove(i); model.fireTableDataChanged(); } });
            add(Ui.buttonColumn(add, edit, remove), BorderLayout.WEST);
            JScrollPane sp = Ui.scroll(t);
            sp.setPreferredSize(new Dimension(Ui.em(560), Ui.tall(130)));
            add(sp, BorderLayout.CENTER);
        }
        private SkipRule dialog(SkipRule editing) {
            JComboBox<String> param = Ui.combo(new String[]{"Any parameter", "URL parameter", "Body parameter", "Cookie", "HTTP header", "XML attribute", "JSON parameter"});
            JComboBox<String> item = Ui.combo(new String[]{"Name", "Value"});
            JComboBox<String> match = Ui.combo(new String[]{"Matches", "Matches regex"});
            JTextField expr = Ui.field(editing == null ? "" : editing.expression());
            if (editing != null) { param.setSelectedItem(editing.parameter()); item.setSelectedItem(editing.item()); match.setSelectedItem(editing.matchType()); }
            JPanel form = Ui.form(Lang.t("Parameter:", "Parâmetro:"), param, "Item:", item, Lang.t("Match type:", "Tipo de correspondência:"), match, Lang.t("Expression:", "Expressão:"), expr);
            form.setBorder(Ui.pad(10, 10, 10, 10));
            int ok = JOptionPane.showConfirmDialog(this, form,
                    (editing == null ? Lang.t("Add", "Adicionar") : Lang.t("Edit", "Editar")) + Lang.t(" parameter rule", " regra de parâmetro"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (ok != JOptionPane.OK_OPTION || expr.getText().isBlank()) return null;
            return new SkipRule(editing == null || editing.enabled(), String.valueOf(param.getSelectedItem()), String.valueOf(item.getSelectedItem()),
                    String.valueOf(match.getSelectedItem()), expr.getText().strip());
        }
    }

    // ---- Scan checks: Built-in / Custom / Extension ----

    record Check(String id, String name, String type, boolean javascript, String severity, String methods, boolean enabled) {}

    private static final class ChecksTable extends JPanel {
    public static final long serialVersionUID = 8564841352006424429L;
        private final List<Check> all = new ArrayList<>();
        private final List<Check> shown = new ArrayList<>();
        private final java.util.Set<String> typeFilter = new java.util.HashSet<>(List.of("Passive", "Light", "Medium", "Intrusive", "JavaScript"));
        private String query = "";
        private boolean loaded;
        private final JLabel status = Ui.label("");
        private final AbstractTableModel model = new AbstractTableModel() {
            private final String[] cols = {"", Lang.t("Name", "Nome"), Lang.t("Type", "Tipo"), "JavaScript", Lang.t("Typical severity", "Severidade típica"),
                    Lang.t("Type index", "Índice de tipo"), Lang.t("Detection methods", "Métodos de detecção")};
            @Override public int getRowCount() { return shown.size(); }
            @Override public int getColumnCount() { return cols.length; }
            @Override public String getColumnName(int c) { return cols[c]; }
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return c == 0; }
            @Override public Object getValueAt(int r, int c) {
                Check x = shown.get(r);
                return switch (c) { case 0 -> x.enabled(); case 1 -> x.name(); case 2 -> typeLabel(x.type()); case 3 -> x.javascript() ? Lang.t("Yes", "Sim") : "";
                    case 4 -> x.severity(); case 5 -> x.id(); default -> methodsLabel(x.methods());
                };
            }
            @Override public void setValueAt(Object v, int r, int c) {
                if (c != 0) return;
                Check x = shown.get(r);
                Check y = new Check(x.id(), x.name(), x.type(), x.javascript(), x.severity(), x.methods(), Boolean.TRUE.equals(v));
                shown.set(r, y);
                int i = all.indexOf(x); if (i >= 0) all.set(i, y);
            }
        };
        private final JTable table = new JTable(model);

        ChecksTable() {
            super(new BorderLayout());
            setOpaque(false);
            JTabbedPane tabs = new JTabbedPane();
            tabs.setFont(Ui.PLAIN);
            tabs.addTab(Lang.t("Built-in", "Embutidos"), builtIn());
            tabs.addTab(Lang.t("Custom", "Personalizados"), customTab());
            tabs.addTab(Lang.t("Extension", "Extensões"), extensionTab());
            add(tabs, BorderLayout.CENTER);
            addHierarchyListener(e -> { if (isShowing() && !loaded) { loaded = true; load(); } });
        }

        /** The check type's word for the interface; the English value stays the filter key. */
        private static String typeLabel(String t) {
            return switch (t) {
                case "Passive" -> Lang.t("Passive", "Passiva");
                case "Light" -> Lang.t("Light", "Leve");
                case "Medium" -> Lang.t("Medium", "Média");
                case "Intrusive" -> Lang.t("Intrusive", "Intrusiva");
                default -> t;
            };
        }

        /** The detection methods are engine data; only the label is shown translated. */
        private static String methodsLabel(String m) {
            return switch (m) {
                case "Passive" -> Lang.t("Passive", "Passiva");
                case "Active" -> Lang.t("Active", "Ativa");
                default -> m;
            };
        }

        private JComponent builtIn() {
            JPanel p = new JPanel(new BorderLayout(0, 6));
            p.setOpaque(false);
            p.setBorder(Ui.pad(8, 4, 4, 4));
            JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            chips.setOpaque(false);
            chips.add(new JLabel(Glyphs.funnel(14, Theme.MUTED)));
            chips.add(Ui.label(Lang.t("Filter", "Filtro")));
            for (String t : new String[]{"Passive", "Light", "Medium", "Intrusive", "JavaScript"}) {
                JToggleButton b = new JToggleButton(typeLabel(t), true);
                b.setFont(Ui.PLAIN); b.setFocusable(false);
                b.addActionListener(e -> { if (b.isSelected()) typeFilter.add(t); else typeFilter.remove(t); refilter(); });
                chips.add(b);
            }
            JTextField search = Ui.field("");
            search.putClientProperty("JTextField.placeholderText", Lang.t("Search", "Pesquisa"));
            search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) { query = search.getText(); refilter(); }
                public void removeUpdate(javax.swing.event.DocumentEvent e) { query = search.getText(); refilter(); }
                public void changedUpdate(javax.swing.event.DocumentEvent e) { query = search.getText(); refilter(); }
            });
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            right.setOpaque(false);
            right.add(search);
            right.add(Glyphs.button(Glyphs.help(), Lang.t("The scanner's built-in checks, from the engine's policy",
                    "Os checks embutidos do scanner, da política do mecanismo"), null));
            right.add(Glyphs.menuButton(Lang.t("More", "Mais"), () -> {
                JPopupMenu m = new JPopupMenu();
                JMenuItem on = new JMenuItem(Lang.t("Enable all shown", "Habilitar todos os exibidos")), off = new JMenuItem(Lang.t("Disable all shown", "Desabilitar todos os exibidos"));
                on.setFont(Ui.PLAIN); off.setFont(Ui.PLAIN);
                on.addActionListener(e -> setAll(true)); off.addActionListener(e -> setAll(false));
                m.add(on); m.add(off);
                return m;
            }));
            JPanel bar = new JPanel(new BorderLayout());
            bar.setOpaque(false);
            bar.add(chips, BorderLayout.WEST);
            bar.add(right, BorderLayout.EAST);
            p.add(bar, BorderLayout.NORTH);
            Ui.styleTable(table);
            table.getColumnModel().getColumn(0).setMaxWidth(32);
            Ui.distributeWidths(table, 32, 260, 80, 80, 110, 80, 160);
            p.add(Ui.scroll(table), BorderLayout.CENTER);
            status.setForeground(Theme.MUTED);
            p.add(status, BorderLayout.SOUTH);
            return p;
        }

        private void setAll(boolean on) {
            for (int i = 0; i < shown.size(); i++) model.setValueAt(on, i, 0);
            model.fireTableDataChanged();
        }

        /** The enabled flag of every check known so far, by id, for a saved configuration. */
        Map<String, Boolean> enabledStates() {
            Map<String, Boolean> m = new LinkedHashMap<>();
            for (Check c : all) m.put(c.id(), c.enabled());
            return m;
        }

        /** Checks read from a saved configuration, applied now or when the engine's list lands. */
        void applyStates(Map<String, Boolean> states) {
            pendingStates = states;
            applyPending();
        }

        private Map<String, Boolean> pendingStates;

        /** Apply the saved flags to the checks loaded so far; an engine not yet started applies them on load. */
        private void applyPending() {
            if (pendingStates == null || all.isEmpty()) return;
            for (int i = 0; i < all.size(); i++) {
                Check x = all.get(i);
                Boolean on = pendingStates.get(x.id());
                if (on != null && on != x.enabled())
                    all.set(i, new Check(x.id(), x.name(), x.type(), x.javascript(), x.severity(), x.methods(), on));
            }
            pendingStates = null;
            refilter();
        }

        private JComponent customTab() {
            JPanel col = new JPanel();
            col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
            col.setOpaque(false);
            JLabel icon = new JLabel(Glyphs.bolt(48, Ui.ACCENT));
            JLabel h = Ui.heading("Extend the scanner with custom scan checks", "Estenda o scanner com checks de scan personalizados");
            JTextArea t = Ui.note(Lang.t("A custom check runs against every audit item. Custom checks are stored in the Script library under Extensions.",
                    "Um check personalizado roda contra cada item de audit. Checks personalizados ficam na biblioteca de Scripts em Extensões."));
            Ui.sizeNote(t, 420);
            JButton learn = Ui.button(Lang.t("Learn more", "Saiba mais"));
            learn.addActionListener(e -> barfsuite.ui.Unbuilt.openProject(this));
            JButton go = Ui.primaryButton("Go to custom scan checks", "Ir para os checks de scan personalizados",
                    "Open Extensions > Custom scan checks", "Abre Extensões > Checks de scan personalizados");
            go.addActionListener(e -> {
                java.awt.Window w = SwingUtilities.getWindowAncestor(this);
                for (java.awt.Frame f : java.awt.Frame.getFrames()) if (f instanceof barfsuite.ui.SuiteFrame sf) { sf.selectTool("extensions"); break; }
                if (w instanceof JDialog d) d.toBack();
            });
            for (JComponent c : new JComponent[]{icon, h, t, Ui.row(learn, go)}) { c.setAlignmentX(Component.CENTER_ALIGNMENT); col.add(c); col.add(Box.createVerticalStrut(10)); }
            JPanel wrap = new JPanel(new GridBagLayout());
            wrap.setOpaque(false);
            wrap.add(col, new GridBagConstraints());
            return wrap;
        }

        private JComponent extensionTab() {
            JPanel p = new JPanel(new BorderLayout(0, 6));
            p.setOpaque(false);
            p.setBorder(Ui.pad(8, 4, 4, 4));
            JCheckBox enabled = Ui.check("Enabled", "Habilitado", true);
            p.add(Ui.row(enabled, Ui.note(Lang.t("Run checks provided by loaded extensions.", "Executa checks fornecidos por extensões carregadas."))), BorderLayout.NORTH);
            javax.swing.table.DefaultTableModel m = new javax.swing.table.DefaultTableModel(new Object[]{Lang.t("Check", "Check"), Lang.t("Extension", "Extensão"),
                    Lang.t("Type", "Tipo"), Lang.t("Check runs", "Execução do check")}, 0) {
                @Override public boolean isCellEditable(int r, int c) { return false; }
            };
            JTable t = new JTable(m);
            Ui.styleTable(t);
            p.add(Ui.scroll(t), BorderLayout.CENTER);
            return p;
        }

        private void refilter() {
            shown.clear();
            String q = query.strip().toLowerCase();
            for (Check c : all) {
                if (!typeFilter.contains(c.type()) && !(c.javascript() && typeFilter.contains("JavaScript"))) continue;
                if (!q.isEmpty() && !c.name().toLowerCase().contains(q)) continue;
                shown.add(c);
            }
            model.fireTableDataChanged();
        }

        /** Read the engine's policy off the EDT; the engine starts on first use. */
        private void load() {
            status.setText(Lang.t("Loading the scanner's checks from the engine...", "Carregando os checks do scanner do mecanismo..."));
            new Thread(() -> {
                List<Check> out = new ArrayList<>();
                String note;
                try {
                    barfsuite.engine.ZapEngine ze = barfsuite.engine.ZapEngine.shared();
                    if (ze == null || !ze.available()) {
                        note = Lang.t("Scan engine not installed: run ./fetch-zap.sh to list its checks.",
                                "Mecanismo de scan não instalado: execute ./fetch-zap.sh para listar os checks dele.");
                    } else {
                        ze.start();
                        for (var s : ze.api().passiveScanners())
                            out.add(new Check(barfsuite.engine.ZapApi.str(s, "id"), barfsuite.engine.ZapApi.str(s, "name"), "Passive", false,
                                    "", "Passive", "true".equalsIgnoreCase(barfsuite.engine.ZapApi.str(s, "enabled"))));
                        for (var s : ze.api().activeScanners()) {
                            String strength = barfsuite.engine.ZapApi.str(s, "attackStrength");
                            String type = switch (strength == null ? "" : strength.toUpperCase()) { case "LOW" -> "Light"; case "HIGH", "INSANE" -> "Intrusive"; default -> "Medium"; };
                            out.add(new Check(barfsuite.engine.ZapApi.str(s, "id"), barfsuite.engine.ZapApi.str(s, "name"), type, false,
                                    "", "Active", "true".equalsIgnoreCase(barfsuite.engine.ZapApi.str(s, "enabled"))));
                        }
                        note = out.size() + Lang.t(" checks from the engine's policy. Enable or disable them under Scanner.",
                                " checks da política do mecanismo. Habilite ou desabilite-os em Scanner.");
                    }
                } catch (Exception e) {
                    barfsuite.core.Debug.error("engine checks load failed", e);
                    note = Lang.t("Could not read the engine's checks.",
                            "Não foi possível ler os checks do mecanismo.");
                }
                final String fnote = note;
                SwingUtilities.invokeLater(() -> { all.clear(); all.addAll(out); refilter(); applyPending(); status.setText(fnote); });
            }, "scan-checks-load").start();
        }
    }
}
