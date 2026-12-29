package barfsuite.ui.settings;

import barfsuite.core.Settings;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** Settings > User interface pages: Side panel, Message editor, Hotkeys, Display. */
public final class InterfacePages {
    private InterfacePages() {}

    public static final String[] INSPECTOR_WIDGETS = {"Selection", "Request attributes", "Request query parameters",
            "Request body parameters", "Request cookies", "Request headers", "Response headers"};

    /** The settings key of one Inspector widget's Show, Open by default or Wrap text. */
    public static String inspectorKey(String widget, String what) {
        return "inspector." + widget.toLowerCase().replace(' ', '-') + "." + what;
    }

    /** A stored order of names, with any the store does not know appended and any it should not know dropped. */
    public static List<String> ordered(Settings s, String key, String[] all) {
        List<String> out = new ArrayList<>();
        for (String n : s.get(key, "").split("\\|")) if (List.of(all).contains(n) && !out.contains(n)) out.add(n);
        for (String n : all) if (!out.contains(n)) out.add(n);
        return out;
    }

    public static SettingsPage sidePanel(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JRadioButton[] pos = SettingsPage.radios(s, "sidepanel.position", "right", new String[]{"left", "right"}, Lang.t("Left", "Esquerda"), Lang.t("Right", "Direita"));
        JRadioButton[] mode = SettingsPage.radios(s, "sidepanel.mode", "auto", new String[]{"auto", "collapsed"},
                Lang.t("Auto-expanded when there is enough space", "Expandido automaticamente quando há espaço suficiente"), Lang.t("Always collapsed", "Sempre recolhido"));
        JPanel layout = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        layout.setOpaque(false);
        layout.add(SettingsPage.radioGroup(Lang.t("Position", "Posição"), 15, pos));
        layout.add(SettingsPage.groupRule());
        layout.add(SettingsPage.radioGroup(Lang.t("Display mode", "Modo de exibição"), 12, mode));
        p.block(Lang.t("Default side panel layout", "Layout padrão do painel lateral"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to choose the default layout for side panels in all tools except Intruder.",
                       "Use estas configurações para escolher o layout padrão dos painéis laterais em todas as ferramentas, exceto Intruder."),
                () -> { s.remove("sidepanel.position"); s.remove("sidepanel.mode"); pos[1].setSelected(true); mode[0].setSelected(true); },
                layout);

        List<String> names = ordered(s, "inspector.order", INSPECTOR_WIDGETS);
        String[] what = { "show", "open", "wrap" };
        CheckTable table = new CheckTable(new CheckTable.Rows() {
            @Override public int count() { return names.size(); }
            @Override public String name(int r) { return barfsuite.ui.MessageEditor.widgetTitle(names.get(r)); }
            // The selection widget is always there, open, and wrapped: it shows what is selected.
            @Override public boolean locked(int r) { return "Selection".equals(names.get(r)); }
            @Override public boolean get(int r, int c) { return locked(r) || s.getBool(inspectorKey(names.get(r), what[c]), c == 0); }
            @Override public void set(int r, int c, boolean v) { s.setBool(inspectorKey(names.get(r), what[c]), v); }
            @Override public void move(int from, int to) {
                names.add(to, names.remove(from));
                s.set("inspector.order", String.join("|", names));
            }
        }, Lang.t("Widget", "Widget"), new String[] { Lang.t("Show", "Mostrar"), Lang.t("Open by default", "Aberto por padrão"), Lang.t("Wrap text", "Quebrar texto") }, 83, 205, 120, 179, 150);
        p.block(Lang.t("Inspector widgets", "Widgets do inspetor"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to adjust how widgets are displayed in the inspector.",
                       "Use estas configurações para ajustar como os widgets são exibidos no inspetor."),
                () -> { SettingsPage.clearPrefix(s, "inspector."); names.clear(); names.addAll(List.of(INSPECTOR_WIDGETS)); table.repaint(); },
                table);
        return p;
    }

    public static final String[] REQUEST_VIEWS = {"Pretty", "Raw", "Hex", "Headers", "Query params", "Body params", "Cookies", "Attributes"};
    public static final String[] RESPONSE_VIEWS = {"Pretty", "Raw", "Hex", "Render", "Headers"};

    /** The settings key of one editor view's Show or Wrap text; the prefix is editor.request. or editor.response. */
    public static String viewKey(String prefix, String view, String what) {
        return prefix + view.toLowerCase().replace(' ', '-') + "." + what;
    }

    /** Whether a view is on offer unless set otherwise: the text and rendered views are, the tables are not. */
    public static boolean viewShownByDefault(String view) {
        return List.of("Pretty", "Raw", "Hex", "Render").contains(view);
    }

    private static CheckTable viewsTable(Settings s, String prefix, String[] views, Runnable[] reset) {
        List<String> names = ordered(s, prefix + "order", views);
        String[] what = { "show", "wrap" };
        CheckTable table = new CheckTable(new CheckTable.Rows() {
            @Override public int count() { return names.size(); }
            @Override public String name(int r) { return barfsuite.ui.MessageEditor.viewTitle(names.get(r)); }
            // The text views wrap or not from their own toolbar; only the table views have the setting.
            @Override public boolean has(int r, int c) { return c == 0 || !viewShownByDefault(names.get(r)); }
            // Raw is always on offer: it is the message as it is.
            @Override public boolean fixed(int r, int c) { return c == 0 && "Raw".equals(names.get(r)); }
            @Override public boolean get(int r, int c) {
                if (fixed(r, c)) return true;
                return s.getBool(viewKey(prefix, names.get(r), what[c]), c == 0 && viewShownByDefault(names.get(r)));
            }
            @Override public void set(int r, int c, boolean v) { s.setBool(viewKey(prefix, names.get(r), what[c]), v); }
            @Override public void move(int from, int to) {
                names.add(to, names.remove(from));
                s.set(prefix + "order", String.join("|", names));
            }
        }, Lang.t("Type", "Tipo"), new String[] { Lang.t("Show", "Mostrar"), Lang.t("Wrap text", "Quebrar texto") }, 0, 242, 244, 241);
        reset[0] = () -> { SettingsPage.clearPrefix(s, prefix); names.clear(); names.addAll(List.of(views)); table.repaint(); };
        return table;
    }

    public static SettingsPage messageEditor(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        Runnable[] resetRequest = new Runnable[1], resetResponse = new Runnable[1];
        CheckTable requestViews = viewsTable(s, "editor.request.", REQUEST_VIEWS, resetRequest);
        CheckTable responseViews = viewsTable(s, "editor.response.", RESPONSE_VIEWS, resetResponse);
        p.block(Lang.t("Message editor request views", "Visões de requisição do editor de mensagem"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to adjust which views are available from the toolbar above each request and in which order they appear.",
                       "Use estas configurações para ajustar quais visões estão disponíveis na barra de ferramentas acima de cada requisição e em qual ordem aparecem."),
                () -> resetRequest[0].run(), requestViews);
        p.block(Lang.t("Message editor response views", "Visões de resposta do editor de mensagem"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to adjust which views are available from the toolbar above each response and in which order they appear.",
                       "Use estas configurações para ajustar quais visões estão disponíveis na barra de ferramentas acima de cada resposta e em qual ordem aparecem."),
                () -> resetResponse[0].run(), responseViews);
        JTextField font = Ui.field(s.get("editor.font", "Monospaced " + Theme.FONT_SIZE + "pt"));
        font.setEditable(false);
        font.setFocusable(false);
        font.setHorizontalAlignment(SwingConstants.CENTER);
        Ui.sized(font, 314);
        JPanel fontRow = new JPanel();
        fontRow.setLayout(new BoxLayout(fontRow, BoxLayout.X_AXIS));
        fontRow.setOpaque(false);
        JButton change = Ui.button(Lang.t("Change font...", "Alterar fonte..."));
        change.addActionListener(e -> {
            String[] families = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
            JComboBox<String> fam = Ui.combo(families);
            fam.setSelectedItem(s.get("editor.font", "Monospaced " + Theme.FONT_SIZE + "pt").replaceAll(" \\d+pt$", ""));
            JSpinner size = new JSpinner(new SpinnerNumberModel(Theme.FONT_SIZE, 6, 40, 1));
            JPanel f = Ui.form(Lang.t("Family:", "Família:"), fam, Lang.t("Size:", "Tamanho:"), size);
            f.setBorder(Ui.pad(10, 10, 10, 10));
            if (JOptionPane.showConfirmDialog(change, f, Lang.t("Message editor font", "Fonte do editor de mensagem"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                String v = fam.getSelectedItem() + " " + size.getValue() + "pt";
                s.set("editor.font", v); font.setText(v);
            }
        });
        JLabel fontLabel = barfsuite.ui.Sections.caption(Lang.t("Font:", "Fonte:"));
        for (Component c : new Component[] { fontLabel, Box.createHorizontalStrut(5), font, Box.createHorizontalStrut(5), change }) fontRow.add(c);
        fontRow.setPreferredSize(new Dimension(fontLabel.getPreferredSize().width + 10 + 314 + change.getPreferredSize().width, Ui.tall(22)));
        p.block(Lang.t("HTTP message display", "Exibição de mensagens HTTP"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to control how HTTP messages are displayed.",
                       "Use estas configurações para controlar como as mensagens HTTP são exibidas."),
                () -> SettingsPage.clearPrefix(s, "editor.display."),
                fontRow, barfsuite.ui.Sections.gap(10),
                SettingsPage.check(s, "editor.display.highlightRequest", true, Lang.t("Highlight request syntax", "Destacar sintaxe da requisição")),
                SettingsPage.check(s, "editor.display.highlightResponse", true, Lang.t("Highlight response syntax", "Destacar sintaxe da resposta")),
                SettingsPage.check(s, "editor.display.prettyByDefault", true, Lang.t("Pretty print by default", "Formatação amigável por padrão")),
                SettingsPage.check(s, "editor.display.hideDecodedOnHover", false, Lang.t("Hide decoded text on hover", "Ocultar texto decodificado ao passar o mouse")));
        JRadioButton[] cs = SettingsPage.radios(s, "editor.charset", "auto", new String[]{"auto", "platform", "raw", "specific"},
                Lang.t("Recognize automatically based on message headers", "Reconhecer automaticamente pelos headers da mensagem"),
                Lang.t("Use the platform default (UTF-8)", "Usar o padrão da plataforma (UTF-8)"),
                Lang.t("Display as raw bytes", "Exibir como bytes brutos"),
                Lang.t("Use a specific character set:", "Usar um conjunto de caracteres específico:"));
        JComboBox<String> charset = SettingsPage.combo(s, "editor.charset.name", java.nio.charset.Charset.availableCharsets().keySet().toArray(new String[0]), "UTF-8");
        p.block(Lang.t("Character sets", "Conjuntos de caracteres"), SettingsPage.Kind.USER,
                Lang.t("The character set used to display message bodies.",
                       "O conjunto de caracteres usado para exibir os corpos das mensagens."),
                () -> { s.set("editor.charset", "auto"); s.set("editor.charset.name", "UTF-8"); },
                cs[0], cs[1], cs[2], Ui.row(cs[3], charset));
        p.block(Lang.t("HTML rendering", "Renderização de HTML"), SettingsPage.Kind.USER,
                Lang.t("Controls whether the Render view may fetch images, stylesheets and scripts referenced by a page.",
                       "Controla se a visão Renderizar pode carregar imagens, folhas de estilo e scripts referenciados por uma página."),
                () -> s.setBool("render.allowHttp", false),
                SettingsPage.check(s, "render.allowHttp", false, Lang.t("Make additional HTTP requests if required to render the page",
                        "Fazer requisições HTTP adicionais se necessário para renderizar a página")));
        p.block(Lang.t("HTTP message search", "Pesquisa em mensagens HTTP"), SettingsPage.Kind.USER,
                Lang.t("Default options for the search bar at the bottom of each message editor.",
                       "Opções padrão para a barra de pesquisa na parte inferior de cada editor de mensagem."),
                () -> SettingsPage.clearPrefix(s, "editor.search."),
                Ui.row(SettingsPage.check(s, "editor.search.caseSensitive", false, Lang.t("Case sensitive", "Diferenciar maiúsculas de minúsculas")),
                       SettingsPage.check(s, "editor.search.regex", false, Lang.t("Regex", "Expressão regular")),
                       SettingsPage.check(s, "editor.search.autoScroll", false, Lang.t("Auto-scroll to match when text changes",
                               "Rolar automaticamente até a ocorrência quando o texto mudar"))));
        p.block(Lang.t("Hide request headers", "Ocultar headers da requisição"), SettingsPage.Kind.USER,
                Lang.t("Headers that the Pretty view collapses by default, so that the relevant part of a request is immediately visible.",
                       "Headers que a visão Formatado recolhe por padrão, para que a parte relevante de uma requisição fique imediatamente visível."),
                () -> { s.setBool("editor.hideRequestHeaders", false); s.set("editor.hideRequestHeaders.list", ""); },
                SettingsPage.check(s, "editor.hideRequestHeaders", false, Lang.t("Hide the following headers by default:", "Ocultar os seguintes headers por padrão:")),
                new ListBox(s, "editor.hideRequestHeaders.list", List.of("accept", "accept-encoding", "accept-language", "if-modified-since", "if-none-match",
                        "priority", "sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform", "sec-fetch-dest", "sec-fetch-mode", "sec-fetch-site", "sec-fetch-user", "upgrade-insecure-requests"), Lang.t("Enter a new header", "Digite um novo header")));
        p.block(Lang.t("Hide response headers", "Ocultar headers da resposta"), SettingsPage.Kind.USER,
                Lang.t("Headers that the Pretty view collapses by default in responses.",
                       "Headers que a visão Formatado recolhe por padrão nas respostas."),
                () -> { s.setBool("editor.hideResponseHeaders", false); s.set("editor.hideResponseHeaders.list", ""); },
                SettingsPage.check(s, "editor.hideResponseHeaders", false, Lang.t("Hide the following headers by default:", "Ocultar os seguintes headers por padrão:")),
                new ListBox(s, "editor.hideResponseHeaders.list", List.of("accept-ranges", "alt-svc", "cache-control", "cf-ray", "connection", "content-security-policy",
                        "cross-origin-embedder-policy", "cross-origin-opener-policy", "cross-origin-resource-policy", "date", "etag", "expires", "last-modified", "nel",
                        "report-to", "server", "strict-transport-security", "vary", "via", "x-content-type-options", "x-frame-options", "x-xss-protection"), Lang.t("Enter a new header", "Digite um novo header")));
        return p;
    }

    /** A list with Remove / Clear and an Add field, persisted as newline-separated text. */
    static final class ListBox extends JPanel {
    public static final long serialVersionUID = -1494134474909593808L;
        ListBox(Settings s, String key, List<String> defaults, String placeholder) {
            super(new BorderLayout(8, 0));
            setOpaque(false);
            DefaultListModel<String> m = new DefaultListModel<>();
            String cur = s.get(key, "");
            for (String v : cur.isEmpty() ? defaults : List.of(cur.split("\n"))) if (!v.isBlank()) m.addElement(v);
            Runnable save = () -> { StringBuilder sb = new StringBuilder(); for (int i = 0; i < m.size(); i++) sb.append(m.get(i)).append('\n'); s.set(key, sb.toString()); };
            JList<String> list = new JList<>(m);
            list.setFont(Ui.PLAIN);
            JButton remove = Ui.button(Lang.t("Remove", "Remover")), clear = Ui.button(Lang.t("Clear", "Limpar"));
            remove.addActionListener(e -> { int i = list.getSelectedIndex(); if (i >= 0) { m.remove(i); save.run(); } });
            clear.addActionListener(e -> { m.clear(); save.run(); });
            JTextField entry = Ui.field("");
            entry.putClientProperty("JTextField.placeholderText", placeholder);
            JButton add = Ui.button(Lang.t("Add", "Adicionar"));
            add.addActionListener(e -> { if (!entry.getText().isBlank()) { m.addElement(entry.getText().strip()); entry.setText(""); save.run(); } });
            entry.addActionListener(e -> add.doClick());
            JScrollPane sp = Ui.scroll(list);
            sp.setPreferredSize(new Dimension(420, 120));
            add(Ui.buttonColumn(remove, clear), BorderLayout.WEST);
            add(sp, BorderLayout.CENTER);
            add(Ui.row(add, entry), BorderLayout.SOUTH);
        }
    }

    public static SettingsPage hotkeys(SuiteContext ctx) { return new HotkeysPage(ctx.settings()); }

    public static SettingsPage display(SuiteContext ctx, JComponent existingDisplay) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JComboBox<String> fontSize = SettingsPage.combo(s, "ui.fontSize", new String[]{"10", "11", "12", "13", "14", "15", "16", "18", "20"}, String.valueOf(Theme.FONT_SIZE));   // unset, it follows the desktop
        JRadioButton light = Ui.radio("Light (default)", "Padrão (claro)", !Theme.darkPreferred());
        JRadioButton dark = Ui.radio("Dark", "Sombrio (dark)", Theme.darkPreferred());
        ButtonGroup g = new ButtonGroup(); g.add(light); g.add(dark);
        java.awt.event.ItemListener theme = e -> {
            boolean wantDark = dark.isSelected();
            if (wantDark == Theme.dark) return;
            s.set("ui.theme", wantDark ? "dark" : "light");
            try { java.util.prefs.Preferences.userRoot().node("barfsuite.v1").put("ui.theme", wantDark ? "dark" : "light"); } catch (Exception ignore) { }
            if (barfsuite.ui.UiScale.relaunchWith(barfsuite.ui.UiScale.desired(), barfsuite.ui.Main.launchArgs)) System.exit(0);
        };
        light.addItemListener(theme); dark.addItemListener(theme);
        Ui.sized(fontSize, 72);
        light.setBorder(Ui.pad(0, 2, 0, 0));
        dark.setBorder(Ui.pad(0, 2, 0, 0));
        JLabel themeLabel = barfsuite.ui.Sections.caption(Lang.t("Theme:", "Tema:"));
        themeLabel.setPreferredSize(new Dimension(Math.max(54, themeLabel.getPreferredSize().width), themeLabel.getPreferredSize().height));
        JPanel themeRow = SettingsPage.line(22, themeLabel, light, 30, dark);
        themeRow.setBorder(Ui.pad(5, 0, 0, 0));
        themeRow.setPreferredSize(new Dimension(themeRow.getPreferredSize().width, Math.max(25, themeRow.getPreferredSize().height)));
        p.block(Lang.t("Appearance", "Aparência"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to control the appearance of the user interface. Changing the theme restarts the application so that it applies to every panel.",
                       "Use estas configurações para controlar a aparência da interface. Mudar o tema reinicia a aplicação para que se aplique a todos os painéis."),
                () -> { s.remove("ui.fontSize"); },   // back to following the desktop
                SettingsPage.line(22, barfsuite.ui.Sections.caption(Lang.t("Font size:", "Tamanho da fonte:")), 5, fontSize), themeRow);

        // The suite speaks two languages: English, its base, and Portuguese.
        // The choice restarts the application, as the theme change does.
        JRadioButton enLang = Ui.radio("English", !Lang.pt());
        JRadioButton ptLang = Ui.radio("Português", Lang.pt());
        ButtonGroup langs = new ButtonGroup(); langs.add(enLang); langs.add(ptLang);
        java.awt.event.ItemListener language = e -> {
            boolean wantPt = ptLang.isSelected();
            if (wantPt == Lang.pt()) return;
            s.set("ui.lang", wantPt ? "pt" : "en");
            try { java.util.prefs.Preferences.userRoot().node("barfsuite.v1").put("ui.lang", wantPt ? "pt" : "en"); } catch (Exception ignore) { }
            if (barfsuite.ui.UiScale.relaunchWith(barfsuite.ui.UiScale.desired(), barfsuite.ui.Main.launchArgs)) System.exit(0);
        };
        enLang.addItemListener(language); ptLang.addItemListener(language);
        enLang.setBorder(Ui.pad(0, 2, 0, 0));
        ptLang.setBorder(Ui.pad(0, 2, 0, 0));
        JLabel langLabel = barfsuite.ui.Sections.caption(Lang.t("Language:", "Idioma:"));
        langLabel.setPreferredSize(new Dimension(Math.max(70, langLabel.getPreferredSize().width), langLabel.getPreferredSize().height));
        JPanel langRow = SettingsPage.line(22, langLabel, enLang, 30, ptLang);
        langRow.setBorder(Ui.pad(5, 0, 0, 0));
        langRow.setPreferredSize(new Dimension(langRow.getPreferredSize().width, Math.max(25, langRow.getPreferredSize().height)));
        p.block(Lang.t("Language", "Idioma"), SettingsPage.Kind.USER,
                Lang.t("The interface speaks English or Portuguese. Changing the language restarts the application so that every panel follows it.",
                       "A interface fala inglês ou português. Mudar o idioma reinicia a aplicação para que todos os painéis o sigam."),
                () -> { s.remove("ui.lang"); },   // back to English
                langRow);
        if (existingDisplay != null) p.addSection(existingDisplay);

        // A scale chosen by hand is what "configure" means here; left alone, the scale fits the display.
        boolean byHand = barfsuite.ui.UiScale.hasSaved();
        JCheckBox configure = Ui.check("Configure scaling settings", "Configurar ajustes de escala", byHand);
        JCheckBox systemDpi = Ui.check("Use system DPI settings", "Usar configurações de DPI do sistema", false);
        JComboBox<String> factor = Ui.combo(new String[]{"1.0", "1.25", "1.5", "1.75", "2.0", "2.5", "3.0"});
        factor.setSelectedItem(String.valueOf(barfsuite.ui.UiScale.desired()));
        Ui.sized(factor, 72);
        JLabel factorLabel = barfsuite.ui.Sections.caption(Lang.t("Scale factor:", "Fator de escala:"));
        Runnable enable = () -> {
            systemDpi.setEnabled(configure.isSelected());
            boolean manual = configure.isSelected() && !systemDpi.isSelected();
            factor.setEnabled(manual);
            factorLabel.setEnabled(manual);
        };
        enable.run();
        configure.addActionListener(e -> {
            // Ticked, it starts from the display's own scale; unticked, nothing is chosen by hand any more.
            systemDpi.setSelected(configure.isSelected());
            barfsuite.ui.UiScale.clearSaved();
            enable.run();
        });
        systemDpi.addActionListener(e -> {
            if (systemDpi.isSelected()) barfsuite.ui.UiScale.clearSaved();
            enable.run();
        });
        factor.addActionListener(e -> {
            if (!factor.isEnabled()) return;
            try { barfsuite.ui.UiScale.changeTo(Double.parseDouble(String.valueOf(factor.getSelectedItem())), barfsuite.ui.Main.launchArgs); } catch (Exception ignore) { }
        });
        JPanel factorRow = SettingsPage.line(22, factorLabel, 5, factor);
        JComponent dpiRow = OptionsPage.indent(systemDpi, 32), factorIndented = OptionsPage.indent(factorRow, 30);
        dpiRow.setBorder(BorderFactory.createCompoundBorder(Ui.pad(4, 0, 0, 0), dpiRow.getBorder()));
        factorIndented.setBorder(BorderFactory.createCompoundBorder(Ui.pad(4, 0, 0, 0), factorIndented.getBorder()));
        p.restoreMark().block(Lang.t("Scaling", "Escala"), SettingsPage.Kind.USER,
                Lang.t("Use these settings to control the appearance on high-resolution displays. Changing the scale factor restarts the application.",
                       "Use estas configurações para controlar a aparência em telas de alta resolução. Mudar o fator de escala reinicia a aplicação."),
                () -> { barfsuite.ui.UiScale.clearSaved(); configure.setSelected(false); systemDpi.setSelected(false); enable.run(); },
                configure, dpiRow, factorIndented);
        p.block(Lang.t("Title bar appearance", "Aparência da barra de título"), SettingsPage.Kind.USER,
                Lang.t("Choose whether the top-level menu is merged with your system's title bar. Disable this to use your operating system's window styling. Restart for any changes to take effect.",
                       "Escolha se o menu de nível superior é mesclado com a barra de título do seu sistema. Desative para usar o estilo de janela do seu sistema operacional. Reinicie para que as mudanças tenham efeito."),
                () -> s.setBool("ui.mergeTitleBar", !barfsuite.core.Os.MAC),
                SettingsPage.check(s, "ui.mergeTitleBar", !barfsuite.core.Os.MAC, Lang.t("Merge top-level menu with system title bar",
                        "Mesclar menu de nível superior com a barra de título do sistema")));
        JRadioButton[] zebra = SettingsPage.radios(s, "ui.zebra", "on", new String[]{"on", "off"}, Lang.t("Zebra stripe", "Listras zebradas"), Lang.t("No zebra stripe", "Sem listras zebradas"));
        TablePreview striped = new TablePreview(true, zebra[0]), plain = new TablePreview(false, zebra[1]);
        // Tables everywhere follow the choice at once.
        java.awt.event.ItemListener restripe = e -> {
            if (e.getStateChange() != java.awt.event.ItemEvent.SELECTED) return;
            UIManager.put("Table.alternateRowColor", zebra[0].isSelected() ? new javax.swing.plaf.ColorUIResource(Theme.ACCENT_FAINT) : null);
            for (Window w : Window.getWindows()) w.repaint();
        };
        zebra[0].addItemListener(restripe);
        zebra[1].addItemListener(restripe);
        JPanel previews = new JPanel(null);
        previews.setOpaque(false);
        // The two tiles are drawings, an eighth larger at the usual 13px as the reference's are.
        double k = 1 + Ui.fontGrowth() / 16.0;
        int tw = (int) Math.round(162 * k), th = (int) Math.round(89 * k), second = 2 + tw + 67;   // the gap between them stays
        previews.setPreferredSize(new Dimension((int) Math.round(432 * k), th + 35 + Ui.fontGrowth()));
        striped.setBounds(2, 2, tw, th);
        plain.setBounds(second, 2, tw, th);
        zebra[0].setBounds(2, th + 16, 200, Ui.tall(18));
        zebra[1].setBounds(second, th + 16, 200, Ui.tall(18));
        for (JComponent c : new JComponent[] { striped, plain, zebra[0], zebra[1] }) previews.add(c);
        p.block(Lang.t("Table appearance", "Aparência das tabelas"), SettingsPage.Kind.USER,
                Lang.t("Use this setting to control the interface and behaviour of your tables.",
                       "Use esta configuração para controlar a interface e o comportamento das suas tabelas."),
                () -> { s.set("ui.zebra", "on"); zebra[0].setSelected(true); },
                previews);
        JRadioButton[] ev = SettingsPage.radios(s, "ui.issueEvidence", "grouped", new String[]{"grouped", "ungrouped"}, Lang.t("Grouped evidence", "Evidências agrupadas"), Lang.t("Ungrouped evidence", "Evidências separadas"));
        p.block(Lang.t("Issues", "Issues"), SettingsPage.Kind.USER,
                Lang.t("Control how the evidence for an issue is displayed: grouped by request, or one item per piece of evidence.",
                       "Controla como as evidências de um issue são exibidas: agrupadas por requisição, ou um item por evidência."),
                () -> { s.set("ui.issueEvidence", "grouped"); s.setBool("ui.expandEvidence", false); },
                Ui.row(ev[0], Box.createHorizontalStrut(60), ev[1]),
                SettingsPage.check(s, "ui.expandEvidence", false, Lang.t("Expand evidence groups by default", "Expandir grupos de evidências por padrão")));
        TitleActions actions = new TitleActions(s);
        p.block(Lang.t("Title bar actions", "Ações da barra de título"), SettingsPage.Kind.USER,
                Lang.t("Choose the actions shown as icons in the title bar, and the order in which they appear. The settings cog is always shown at the end.",
                       "Escolha as ações mostradas como ícones na barra de título e a ordem em que aparecem. O ícone de configurações é sempre mostrado ao final."),
                () -> { s.set("ui.titleActions", ""); actions.reset(); },
                Ui.note(Lang.t("Drag to reorder. Click the X to remove.", "Arraste para reordenar. Clique no X para remover.")),
                actions);
        return p;
    }

    /**
     * A corner of a table as a picture of one row style: striped or not. The
     * one in force is framed in the accent, and clicking either chooses it.
     * The tiles are drawn in the palettes' own colours, so they always picture
     * the pair exactly.
     */
    private static final class TablePreview extends JComponent {
    public static final long serialVersionUID = -3948019635687370690L;
        private final boolean striped;
        private final JRadioButton choice;
        TablePreview(boolean striped, JRadioButton choice) {
            this.striped = striped;
            this.choice = choice;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mousePressed(java.awt.event.MouseEvent e) { if (!choice.isSelected()) choice.doClick(); }
            });
            choice.addItemListener(e -> { if (getParent() != null) getParent().repaint(); });
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            barfsuite.ui.Theme.textSmoothing(g2);
            double k = 1 + Ui.fontGrowth() / 16.0;
            g2.scale(k, k);
            int w = (int) Math.round(getWidth() / k), h = (int) Math.round(getHeight() / k);
            java.awt.geom.RoundRectangle2D card = new java.awt.geom.RoundRectangle2D.Float(1, 1, w - 2, h - 2, 8, 8);
            g2.setColor(Theme.dark ? Theme.BG : new Color(0xF3, 0xF4, 0xF1));
            g2.fill(card);
            Shape before = g2.getClip();
            g2.clip(card);
            // The table's top-left corner: it runs off the card at the right and the bottom.
            g2.setColor(Theme.dark ? Theme.CARD : Color.WHITE);
            g2.fillRect(13, 12, w, h);
            g2.setFont(Ui.PLAIN.deriveFont(13f));
            FontMetrics fm = g2.getFontMetrics();
            for (int r = 0; r < 3; r++) {
                int y = 12 + r * 26;
                if (striped && r == 1) { g2.setColor(Theme.dark ? Theme.BG : new Color(0xE9, 0xF4, 0xEE)); g2.fillRect(13, y, w, 26); }
                g2.setColor(Theme.dark ? Theme.TEXT : new Color(0x19, 0x1D, 0x1A));
                g2.drawString(Lang.t("Data", "Dados"), 23, y + (26 - fm.getHeight()) / 2 + fm.getAscent());
            }
            g2.setClip(before);
            if (choice.isSelected()) {
                g2.setColor(Theme.dark ? new Color(0x3F, 0xE0, 0x7F) : new Color(0x0C, 0x9E, 0x58));
                g2.setStroke(new BasicStroke(2f));
                g2.draw(new java.awt.geom.RoundRectangle2D.Float(1, 1, w - 2, h - 2, 8, 8));
            } else {
                g2.setColor(Theme.BORDER);
                g2.draw(new java.awt.geom.RoundRectangle2D.Float(1.5f, 0.5f, w - 3, h - 1, 8, 8));
            }
            g2.dispose();
        }
    }

    /** The reorderable list of title bar actions, with an add button and an X per row. */
    static final class TitleActions extends JPanel {
    public static final long serialVersionUID = -4407197175574864824L;
        static final String[] ALL = {"Open browser", "Open command palette", "Open search window"};

        /** The display name of one title-bar action; the stored keys stay English. */
        static String actionTitle(String key) {
            return switch (key) {
                case "Open browser" -> Lang.t("Open browser", "Abrir navegador");
                case "Open command palette" -> Lang.t("Open command palette", "Abrir paleta de comandos");
                case "Open search window" -> Lang.t("Open search window", "Abrir janela de pesquisa");
                default -> key;
            };
        }
        private final Settings s;
        private final List<String> order = new ArrayList<>();
        TitleActions(Settings s) {
            super(new BorderLayout(0, 4));
            this.s = s;
            setOpaque(false);
            String cur = s.get("ui.titleActions", "");
            order.addAll(cur.isEmpty() ? List.of(ALL[0], ALL[1]) : List.of(cur.split("\\|")));
            rebuild();
        }
        private void save() { s.set("ui.titleActions", String.join("|", order)); }

        /** Back to the bar's default actions: the store entry is cleared and the list re-renders. */
        void reset() {
            order.clear();
            order.addAll(List.of(ALL[0], ALL[1]));
            save();
            rebuild();
        }

        private void rebuild() {
            removeAll();
            JPanel top = new JPanel(new BorderLayout());
            top.setOpaque(false);
            JButton add = Glyphs.button(Glyphs.plus(16, Theme.ICON), Lang.t("Add an action", "Adicionar uma ação"), () -> {
                List<String> missing = new ArrayList<>();
                for (String a : ALL) if (!order.contains(a)) missing.add(a);
                if (missing.isEmpty()) return;
                Object pick = JOptionPane.showInputDialog(this, Lang.t("Action:", "Ação:"), Lang.t("Add title bar action", "Adicionar ação à barra de título"), JOptionPane.PLAIN_MESSAGE, null, missing.toArray(), missing.get(0));
                if (pick != null) { order.add(String.valueOf(pick)); save(); rebuild(); }
            });
            top.add(add, BorderLayout.EAST);
            add(top, BorderLayout.NORTH);
            JPanel rows = new JPanel();
            rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
            rows.setOpaque(false);
            for (int i = 0; i < order.size(); i++) {
                final int idx = i;
                String name = order.get(i);
                JPanel row = new JPanel(new BorderLayout(8, 0));
                row.setOpaque(true);
                row.setBackground(Theme.SURFACE);
                row.setBorder(Ui.pad(4, 8, 4, 8));
                row.setMaximumSize(new Dimension(420, 32));
                Icon ic = switch (name) { case "Open browser" -> browserIcon(); case "Open command palette" -> consoleIcon(); default -> searchIcon(); };
                JLabel l = new JLabel(actionTitle(name), ic, SwingConstants.LEADING);
                l.setFont(Ui.PLAIN);
                JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
                right.setOpaque(false);
                right.add(Glyphs.button(Glyphs.arrow(14, Theme.ICON, 2), Lang.t("Move up", "Mover para cima"), () -> { if (idx > 0) { order.add(idx - 1, order.remove(idx)); save(); rebuild(); } }));
                right.add(Glyphs.button(Glyphs.arrow(14, Theme.ICON, 1), Lang.t("Move down", "Mover para baixo"), () -> { if (idx < order.size() - 1) { order.add(idx + 1, order.remove(idx)); save(); rebuild(); } }));
                right.add(Glyphs.button(Glyphs.cross(14, Theme.ICON), Lang.t("Remove", "Remover"), () -> { order.remove(idx); save(); rebuild(); }));
                row.add(l, BorderLayout.CENTER);
                row.add(right, BorderLayout.EAST);
                rows.add(row);
                rows.add(Box.createVerticalStrut(4));
            }
            add(rows, BorderLayout.CENTER);
            revalidate();
            repaint();
        }

        // The row icons draw what the real title bar shows. ToolIcons, the bar's
        // own factory, is package-private in barfsuite.ui, so these mirror its
        // three drawings (globe, console prompt, magnifier) exactly.

        private static Icon browserIcon() {
            return barIcon(g -> {
                g.draw(new java.awt.geom.Ellipse2D.Double(1, 1, 16, 16));
                g.draw(new java.awt.geom.Ellipse2D.Double(5.5, 1, 7, 16));
                g.draw(new java.awt.geom.Line2D.Double(1, 9, 17, 9));
            }, g -> g.fill(new java.awt.geom.Ellipse2D.Double(7.4, 7.4, 3.2, 3.2)));
        }

        private static Icon consoleIcon() {
            return barIcon(g -> {
                g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                java.awt.geom.Path2D p = new java.awt.geom.Path2D.Double();
                p.moveTo(2, 4); p.lineTo(8, 9); p.lineTo(2, 14);
                g.draw(p);
            }, g -> {
                g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(new java.awt.geom.Line2D.Double(10, 14.5, 16, 14.5));
            });
        }

        private static Icon searchIcon() {
            return barIcon(g -> {
                g.draw(new java.awt.geom.Ellipse2D.Double(2, 2, 10, 10));
                g.draw(new java.awt.geom.Line2D.Double(11, 11, 16, 16));
            }, g -> g.fill(new java.awt.geom.Ellipse2D.Double(4.4, 4.4, 2.6, 2.6)));
        }

        private interface Draw { void paint(Graphics2D g); }

        private static Icon barIcon(Draw d, Draw detail) {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(18, 18, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(Theme.TEXT);
            g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            d.paint(g);
            if (detail != null) { g.setColor(Theme.ACCENT); detail.paint(g); }
            g.dispose();
            return new ImageIcon(img);
        }
    }
}
