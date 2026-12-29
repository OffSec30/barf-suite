package barfsuite.discover;

import barfsuite.core.ToolModule;
import barfsuite.ui.AppIcon;
import barfsuite.ui.Glyphs;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;
import barfsuite.ui.Unbuilt;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;

/**
 * The Discover tool: a landing page with a hero band, resource links and a
 * gallery of features, then the getting-started guide and the roadmap.
 *
 * <p>The roadmap is generated from {@link Unbuilt#all()} - every planned but
 * unbuilt feature with its location and reference code - so the list stays in
 * step with the placeholders in the interface.
 */
public class DiscoverTool implements ToolModule {

    @Override public String name() { return "discover"; }

    @Override public boolean alwaysTabbed() { return true; }

    @Override public Tab[] tabs() {
        return new Tab[]{
                new Tab(Lang.t("Getting started", "Primeiros passos"), fromTheTop(Ui.scroll(landing()))),
                new Tab(Lang.t("Roadmap", "Roteiro"), roadmap()),
        };
    }

    /**
     * A page that opens at its top. Text inside it would otherwise pull the
     * view down to itself as the page is first laid out, cutting off the
     * heading. Scrolling by hand afterwards is left alone until the page is
     * next opened.
     */
    private static JScrollPane fromTheTop(JScrollPane sp) {
        Runnable top = () -> SwingUtilities.invokeLater(() -> SwingUtilities.invokeLater(
                () -> sp.getViewport().setViewPosition(new Point(0, 0))));
        sp.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && sp.isShowing()) top.run();
        });
        return sp;
    }

    /** Hero band, resource cards, "Discover more" gallery, then the four-step guide. */
    private JComponent landing() {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBackground(Theme.BG);

        // Hero band.
        JPanel hero = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                // The band is a dark room in either theme: the palette's ink in
                // the claro one, the console's green-cast black in the dark
                // one - the white text over it reads against both.
                g2.setPaint(new GradientPaint(0, 0,
                        Theme.dark ? new Color(0x0F, 0x16, 0x12) : Theme.TEXT,
                        getWidth(), getHeight(),
                        Theme.dark ? new Color(0x08, 0x0D, 0x0B) : Theme.TEXT.darker()));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(new Color(Theme.ACCENT.getRed(), Theme.ACCENT.getGreen(), Theme.ACCENT.getBlue(), 90));
                g2.setStroke(new BasicStroke(2f));
                g2.drawLine(getWidth() / 4, getHeight(), getWidth() / 2, 0);
                g2.dispose();
            }
        };
        hero.setPreferredSize(new Dimension(10, Ui.em(260)));
        hero.setMaximumSize(new Dimension(Integer.MAX_VALUE, Ui.em(260)));
        JPanel heroText = new JPanel();
        heroText.setLayout(new BoxLayout(heroText, BoxLayout.Y_AXIS));
        heroText.setOpaque(false);
        JLabel headline = new JLabel("<html>Barf Suite, <span style='color:#"
                + String.format("%06X", Theme.ACCENT.getRGB() & 0xFFFFFF) + "'>open.</span></html>");
        headline.setFont(Ui.HEADING.deriveFont((float) Ui.em(36)));
        headline.setForeground(Color.WHITE);
        JLabel blurb = new JLabel("<html><div style='width:560px'>" + Lang.t(
                "A free web security testing suite: proxy, crawler, scanner, Intruder, Repeater and more, "
              + "built on the OWASP ZAP engine and shaped by its community.",
                "Um conjunto gratuito de testes de segurança web: proxy, crawler, scanner, "
              + "Intruder, Repeater e mais, construído sobre o motor OWASP ZAP e moldado pela sua comunidade.")
                + "</div></html>");
        blurb.setFont(Ui.PLAIN.deriveFont((float) Ui.em(16)));
        blurb.setForeground(new Color(0xE6, 0xE6, 0xEA));
        JLabel small = new JLabel(Lang.t("Free under the AGPL. No accounts, no licence keys.",
                "Gratuito sob a AGPL. Sem contas, sem chaves de licença."));
        small.setFont(Ui.PLAIN);
        small.setForeground(new Color(0xB0, 0xB4, 0xC0));
        JButton start = Ui.primaryButton("Get started", "Começar",
                "Go to the four-step guide below", "Ir para o guia de quatro passos abaixo");
        start.addActionListener(e -> {
            Container p = root.getParent();
            while (p != null && !(p instanceof JScrollPane)) p = p.getParent();
            if (p instanceof JScrollPane sp) sp.getVerticalScrollBar().setValue(sp.getVerticalScrollBar().getMaximum());
        });
        JButton learn = Ui.button("Learn more", "Saiba mais",
                "Open the project page", "Abrir a página do projeto");
        learn.setIcon(Glyphs.help(14, Theme.ICON));
        learn.addActionListener(e -> Unbuilt.openProject(root));
        for (JComponent c : new JComponent[]{headline, blurb, small, Ui.row(start, learn)}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            heroText.add(c);
            heroText.add(Box.createVerticalStrut(12));
        }
        JPanel heroRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 30, 0));
        heroRow.setOpaque(false);
        heroRow.add(new JLabel(AppIcon.icon(96)));
        heroRow.add(heroText);
        hero.add(heroRow, new GridBagConstraints());
        root.add(hero);

        // Resource cards.
        JPanel cards = new JPanel(new GridLayout(1, 5, 16, 0));
        cards.setOpaque(false);
        cards.setBorder(Ui.pad(16, 24, 16, 24));
        cards.add(resource(Lang.t("Documentation", "Documentação"), Lang.t("README and guides", "README e guias"), Glyphs.book(28, Theme.ICON), Unbuilt.PROJECT_URL + "#readme"));
        cards.add(resource(Lang.t("Roadmap", "Roteiro"), Lang.t("planned features", "funcionalidades planejadas"), Glyphs.arrow(28, Theme.ICON, 0), Unbuilt.PROJECT_URL + "/blob/main/ROADMAP.md"));
        cards.add(resource(Lang.t("Issues", "Issues"), Lang.t("report a bug or request a feature", "reporte um bug ou solicite uma funcionalidade"), Glyphs.help(28, Theme.ICON), Unbuilt.PROJECT_URL + "/issues"));
        cards.add(resource(Lang.t("Releases", "Versões"), Lang.t("download the latest build", "baixe a versão mais recente"), Glyphs.export(28, Theme.ICON), Unbuilt.PROJECT_URL + "/releases/latest"));
        cards.add(resource(Lang.t("Contributing", "Como contribuir"), Lang.t("how to submit a pull request", "como enviar um pull request"), Glyphs.github(28, Theme.ICON), Unbuilt.PROJECT_URL + "/blob/main/CONTRIBUTING.md"));
        cards.setMaximumSize(new Dimension(Integer.MAX_VALUE, 110));
        root.add(cards);

        // Discover more: feature tiles.
        JLabel more = new JLabel(Lang.t("Discover more", "Descubra mais"));
        more.setFont(Ui.BOLD.deriveFont((float) Ui.em(22)));
        more.setAlignmentX(Component.CENTER_ALIGNMENT);
        more.setBorder(Ui.pad(16, 0, 8, 0));
        root.add(more);
        JPanel gallery = new JPanel(new GridLayout(1, 4, 16, 0));
        gallery.setOpaque(false);
        gallery.setBorder(Ui.pad(8, 24, 24, 24));
        gallery.add(tile(Lang.t("Command palette", "Paleta de comandos"), Lang.t("Press Ctrl+K and type a destination: any tool, sub-tab or setting.", "Pressione Ctrl+K e digite um destino: qualquer ferramenta, sub-aba ou configuração."), "proxy|\n> Go to Proxy\n> Go to Proxy > HTTP history\n> Go to Proxy > Intercept"));
        gallery.add(tile(Lang.t("Scripts", "Scripts"), Lang.t("Filters, custom actions and scan checks are short Java scripts stored in a single library.", "Filtros, ações personalizadas e verificações de scan são pequenos scripts Java guardados em uma única biblioteca."), "boolean matches(HttpRequestResponse r,\n        Utilities u) {\n  return r.hasResponse();\n}"));
        gallery.add(tile(Lang.t("Intruder", "Intruder"), Lang.t("Payload positions, four attack types, resource pools and grep rules.", "Posições de payload, quatro tipos de ataque, pools de recursos e regras grep."), "POST /login HTTP/1.1\nHost: §target§\n\nuser=§admin§&pass=§x§"));
        gallery.add(tile(Lang.t("Inspector", "Inspetor"), Lang.t("Every message editor includes an inspector for attributes, parameters and headers.", "Todo editor de mensagens inclui um inspetor de atributos, parâmetros e headers."), "Request attributes      2\nRequest query params    3\nRequest headers        19"));
        gallery.setMaximumSize(new Dimension(Integer.MAX_VALUE, 240));
        root.add(gallery);

        root.add(gettingStarted());
        return root;
    }

    private JComponent resource(String title, String sub, Icon icon, String url) {
        JPanel p = new JPanel(new BorderLayout(10, 0));
        p.setOpaque(false);
        JLabel ic = new JLabel(icon);
        ic.setOpaque(true);
        ic.setBackground(Theme.SURFACE);
        ic.setPreferredSize(new Dimension(56, 56));
        ic.setHorizontalAlignment(SwingConstants.CENTER);
        p.add(ic, BorderLayout.WEST);
        JPanel text = new JPanel(new GridLayout(2, 1));
        text.setOpaque(false);
        JLabel t = Ui.bold(title);
        JLabel s = Ui.label(sub);
        s.setForeground(Theme.MUTED);
        text.add(t); text.add(s);
        p.add(text, BorderLayout.CENTER);
        p.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        p.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (!barfsuite.ui.AboutDialog.open(url)) {
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                            .setContents(new java.awt.datatransfer.StringSelection(url), null);
                    JOptionPane.showMessageDialog(e.getComponent(),
                            Lang.t("Could not open a browser.\nThe link has been copied to the clipboard:\n",
                                    "Não foi possível abrir um navegador.\nO link foi copiado para a área de transferência:\n") + url,
                            Lang.t("Open link", "Abrir link"), JOptionPane.INFORMATION_MESSAGE);
                }
            }
        });
        return p;
    }

    private JComponent tile(String title, String desc, String sample) {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBackground(Theme.CARD);
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Ui.GRID), Ui.pad(10, 12, 10, 12)));
        JTextArea code = new JTextArea(sample);
        code.setFont(Ui.MONO);
        code.setEditable(false);
        code.setBackground(Theme.SURFACE);
        code.setBorder(Ui.pad(8, 8, 8, 8));
        p.add(code, BorderLayout.CENTER);
        JPanel text = new JPanel(new BorderLayout());
        text.setOpaque(false);
        text.add(Ui.bold(title), BorderLayout.NORTH);
        JTextArea d = Ui.note(desc);
        Ui.sizeNote(d, 260);
        text.add(d, BorderLayout.CENTER);
        p.add(text, BorderLayout.SOUTH);
        return p;
    }

    private JComponent gettingStarted() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(Ui.pad(16, 24, 24, 24));
        root.setOpaque(false);

        JPanel head = new JPanel();
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        head.setOpaque(false);
        JLabel h = Ui.heading("Getting started", "Primeiros passos");
        h.setAlignmentX(Component.LEFT_ALIGNMENT);
        JComponent intro = Ui.note(Lang.t("Barf Suite is a free web security "
                + "testing suite. A typical workflow follows these four steps.",
                "O Barf Suite é um conjunto gratuito de testes de segurança "
                + "web. Um fluxo de trabalho típico segue estes quatro passos."));
        intro.setAlignmentX(Component.LEFT_ALIGNMENT);
        intro.setMaximumSize(new Dimension(900, intro.getPreferredSize().height));
        head.add(h);
        head.add(Box.createVerticalStrut(4));
        head.add(intro);
        root.add(head, BorderLayout.NORTH);

        JPanel cards = new JPanel(new GridLayout(2, 2, 12, 12));
        cards.setOpaque(false);
        cards.add(card(Lang.t("1. Set the target scope", "1. Defina o escopo do alvo"),
                Lang.t("Choose which hosts and URLs are in scope on the Target > Scope tab, "
                      + "so that the tools act only on the targets you intend to test.",
                       "Escolha quais hosts e URLs estão no escopo na aba Target > Scope, "
                      + "para que as ferramentas atuem apenas nos alvos que você pretende testar.")));
        cards.add(card(Lang.t("2. Map the website", "2. Mapeie o site"),
                Lang.t("Browse the target through the proxy, or run a crawl, to build the "
                      + "site map on the Target tab and discover content and features.",
                       "Navegue pelo alvo através do proxy, ou execute um crawl, para construir o "
                      + "mapa do site na aba Target e descobrir conteúdo e funcionalidades.")));
        cards.add(card(Lang.t("3. Analyse the attack surface", "3. Analise a superfície de ataque"),
                Lang.t("Review the site map and proxy history to understand parameters, "
                      + "endpoints and technologies worth testing.",
                       "Revise o mapa do site e o histórico do proxy para entender parâmetros, "
                      + "endpoints e tecnologias que valem um teste.")));
        cards.add(card(Lang.t("4. Test for vulnerabilities", "4. Teste vulnerabilidades"),
                Lang.t("Run a scan from the Dashboard, and use Intruder, Repeater and the "
                      + "other tools to investigate findings manually.",
                       "Execute um scan pelo Dashboard e use o Intruder, o Repeater e as "
                      + "outras ferramentas para investigar achados manualmente.")));
        JPanel cardsWrap = new JPanel(new BorderLayout());
        cardsWrap.setOpaque(false);
        cardsWrap.add(cards, BorderLayout.NORTH);
        root.add(cardsWrap, BorderLayout.CENTER);
        root.setMaximumSize(new Dimension(Integer.MAX_VALUE, 360));
        return root;
    }

    private JComponent card(String title, String desc) {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Ui.GRID), Ui.pad(12, 14, 12, 14)));
        JLabel t = Ui.bold(title);
        JComponent d = Ui.note(desc);
        p.add(t, BorderLayout.NORTH);
        p.add(d, BorderLayout.CENTER);
        p.setPreferredSize(new Dimension(420, Math.max(104, p.getPreferredSize().height)));
        return p;
    }

    private JComponent roadmap() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(Ui.pad(16, 16, 16, 16));
        root.setOpaque(false);

        JPanel head = new JPanel();
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        head.setOpaque(false);
        JLabel h = Ui.heading("Roadmap", "Roteiro");
        h.setAlignmentX(Component.LEFT_ALIGNMENT);
        JComponent intro = Ui.note(Lang.t("Barf Suite is developed in the open. The features below are present "
                + "in the interface but not yet implemented, each with a reference code. "
                + "To implement one, open a pull request on the main project: "
                + "accepted work is merged with full credit. To discuss a feature or "
                + "request that it be prioritised, open an issue on the project.",
                "O Barf Suite é desenvolvido abertamente. As funcionalidades abaixo aparecem "
                + "na interface mas ainda não foram implementadas, cada uma com um código de referência. "
                + "Para implementar uma, abra um pull request no projeto principal: "
                + "trabalho aceito é mesclado com crédito integral. Para discutir uma funcionalidade ou "
                + "pedir que ela seja priorizada, abra uma issue no projeto."));
        intro.setAlignmentX(Component.LEFT_ALIGNMENT);
        intro.setMaximumSize(new Dimension(900, intro.getPreferredSize().height));
        JButton gh = Ui.primaryButton("Open project on GitHub", "Abrir projeto no GitHub",
                "Open the Barf Suite project page", "Abrir a página do projeto Barf Suite");
        gh.addActionListener(e -> Unbuilt.openProject(root));
        JPanel ghRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        ghRow.setOpaque(false);
        ghRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        ghRow.add(gh);
        head.add(h);
        head.add(Box.createVerticalStrut(4));
        head.add(intro);
        head.add(Box.createVerticalStrut(8));
        head.add(ghRow);
        root.add(head, BorderLayout.NORTH);

        DefaultTableModel model = new DefaultTableModel(new Object[]{
                Lang.t("Area", "Área"), Lang.t("Feature", "Funcionalidade"), Lang.t("Reference", "Referência")}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        for (Unbuilt u : Unbuilt.all()) {
            String area = u.location().contains(" > ") ? u.group() : Lang.t("Suite", "Suíte");
            model.addRow(new Object[]{area, u.feature(), u.code()});
        }
        if (Unbuilt.all().isEmpty()) model.addRow(new Object[]{"", Lang.t("All roadmap features are implemented. Open an issue to propose new ones.", "Todas as funcionalidades do roteiro estão implementadas. Abra uma issue para propor novas."), ""});
        JTable table = new JTable(model);
        Ui.styleTable(table);
        Ui.distributeWidths(table, 140, 300, 220);
        root.add(Ui.scroll(table), BorderLayout.CENTER);
        return root;
    }
}
