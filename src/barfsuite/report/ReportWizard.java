package barfsuite.report;

import barfsuite.core.Issue;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/**
 * The report wizard: format, details to include, requests and responses,
 * issue types, file and structure, then a progress page that says the report
 * is complete and how large it is.
 */
public final class ReportWizard extends JDialog {
    public static final long serialVersionUID = 7502205450255740837L;
    private static final int PAGES = 6;
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final JButton back = Ui.button(Lang.t("Back", "Voltar")),
            next = Ui.primaryButton(Lang.t("Next", "Avançar"), null), cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
    private int step;
    private final List<Issue> issues;
    private final String baseName;

    // Format
    private final JRadioButton asHtml = Ui.radio("Generate report (HTML)", "Gerar relatório (HTML)", true);
    private final JRadioButton asMarkdown = Ui.radio("Generate report (Markdown)", "Gerar relatório (Markdown)", false);
    private final JRadioButton asJson = Ui.radio("Export issue data (JSON)", "Exportar dados de issues (JSON)", false);
    private final JRadioButton asXml = Ui.radio("Export issue data (XML)", "Exportar dados de issues (XML)", false);
    private final JCheckBox base64 = Ui.check("Base64-encode requests and responses", "Codificar requisições e respostas em Base64", true);
    // Details
    private final JCheckBox background = Ui.check("Issue background", "Contexto do issue", true),
            remediation = Ui.check("Remediation background", "Contexto da correção", true),
            references = Ui.check("References", "Referências", true),
            detail = Ui.check("Issue detail (where applicable)", "Detalhe do issue (quando aplicável)", true),
            remediationDetail = Ui.check("Remediation detail (where applicable)", "Detalhe da correção (quando aplicável)", true),
            classifications = Ui.check("Vulnerability classifications (where applicable)", "Classificações da vulnerabilidade (quando aplicável)", true);
    // Messages
    private final MessageChoice requests = new MessageChoice("requests", "requisições"), responses = new MessageChoice("responses", "respostas");
    // Types
    private final List<String> typeNames = new ArrayList<>();
    private final List<Integer> typeCounts = new ArrayList<>();
    private final List<Boolean> typeOn = new ArrayList<>();
    private final JCheckBox falsePositives = Ui.check("Include false positives", "Incluir falsos positivos", false);
    // File and structure
    private final JTextField file = Ui.field(""), title = Ui.field("Barf Suite Scanner Report");
    private final JComboBox<String> organize = new JComboBox<>(new String[]{
            Lang.t("By type", "Por tipo"), Lang.t("By severity", "Por severidade"), Lang.t("By URL", "Por URL")});
    private final JComboBox<String> levels = new JComboBox<>(new String[]{"1", "2", Lang.t("None", "Nenhum")});
    private final JCheckBox summaryTable = Ui.check("Summary table", "Tabela-resumo", true),
            summaryChart = Ui.check("Summary bar chart", "Gráfico de barras-resumo", true);
    // Progress
    private final JProgressBar bar = new JProgressBar(0, 100);
    private final JLabel done = Ui.label(" ");

    /** One of the two "how much of the message" choices. */
    private static final class MessageChoice {
        final JRadioButton none, extract = Ui.radio("Include relevant extract", "Incluir extrato relevante", true),
                full = Ui.radio("Include full", "Incluir completo", false);
        final JCheckBox limit = Ui.check("Limit to", "Limitar a", false);
        final JSpinner bytes = new JSpinner(new SpinnerNumberModel(5000, 100, 10_000_000, 500));
        final String what, whatPt;
        MessageChoice(String what, String whatPt) {
            this.what = what; this.whatPt = whatPt;
            none = Ui.radio("Do not include " + what, "Não incluir " + whatPt, false);
            ButtonGroup g = new ButtonGroup(); g.add(none); g.add(extract); g.add(full);
            bytes.setFont(Ui.PLAIN);
        }
        JComponent panel(String heading) {
            JPanel lim = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            lim.setOpaque(false);
            lim.add(limit); lim.add(bytes); lim.add(Ui.label(Lang.t("bytes", "bytes")));
            JLabel h = Ui.label(heading);
            h.setFont(Ui.BOLD);
            return stack(h, none, extract, full, lim);
        }
        Report.Messages how() { return none.isSelected() ? Report.Messages.NONE : full.isSelected() ? Report.Messages.FULL : Report.Messages.EXTRACT; }
        int cap() { return limit.isSelected() ? (Integer) bytes.getValue() : 0; }
    }

    public ReportWizard(Frame owner, List<Issue> issues, String baseName) {
        super(owner, Lang.t("Report issues", "Relatório de issues"), true);
        this.issues = issues;
        // Stamped with the time, so a later report never writes over an earlier one.
        this.baseName = baseName + "-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        // Escape closes the wizard without writing a report, as Cancel does.
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        Map<String, Integer> counts = new LinkedHashMap<>();
        List<Issue> sorted = new ArrayList<>(issues);
        sorted.sort(java.util.Comparator.comparingInt(Issue::rank));
        for (Issue i : sorted) counts.merge(i.title(), 1, Integer::sum);
        for (Map.Entry<String, Integer> e : counts.entrySet()) { typeNames.add(e.getKey()); typeCounts.add(e.getValue()); typeOn.add(true); }

        ButtonGroup fmt = new ButtonGroup(); fmt.add(asHtml); fmt.add(asMarkdown); fmt.add(asJson); fmt.add(asXml);
        base64.setBorder(Ui.pad(0, 24, 0, 0));
        base64.setEnabled(false);
        asXml.addItemListener(e -> base64.setEnabled(asXml.isSelected()));
        content.add(page(Lang.t("Select the report format", "Escolha o formato do relatório"),
                Lang.t("Choose a readable report, or the issue data for another tool to read.",
                        "Escolha um relatório legível, ou os dados dos issues para outra ferramenta ler."),
                stack(asHtml, asMarkdown, asJson, asXml, base64)), "0");
        content.add(page(Lang.t("Select the types of details to include", "Escolha os tipos de detalhes a incluir"),
                Lang.t("Each kind of detail is included for the issues that have it.",
                        "Cada tipo de detalhe é incluído para os issues que o têm."),
                stack(background, remediation, references, detail, remediationDetail, classifications)), "1");
        JPanel two = new JPanel(new GridLayout(1, 2, 30, 0));
        two.setOpaque(false);
        two.add(requests.panel(Lang.t("HTTP requests", "Requisições HTTP")));
        two.add(responses.panel(Lang.t("HTTP responses", "Respostas HTTP")));
        content.add(page(Lang.t("Select how HTTP messages should be shown", "Escolha como as mensagens HTTP devem ser mostradas"),
                Lang.t("A relevant extract is the headers and the part of the body the issue points at.",
                        "Um extrato relevante são os headers e a parte do corpo que o issue aponta."),
                two), "2");
        content.add(page(Lang.t("Select the issue types to include", "Escolha os tipos de issue a incluir"),
                Lang.t("Untick a type to leave every issue of that type out.",
                        "Desmarque um tipo para deixar de fora todos os issues desse tipo."),
                typesPanel()), "3");
        content.add(page(Lang.t("Select the file and the structure", "Escolha o arquivo e a estrutura"),
                Lang.t("Choose where the report is saved and how it is laid out.",
                        "Escolha onde o relatório é salvo e como ele é organizado."),
                structurePanel()), "4");
        bar.setStringPainted(true);
        content.add(page(Lang.t("Generating report", "Gerando relatório"),
                Lang.t("The report is written to the file you chose.",
                        "O relatório é gravado no arquivo que você escolheu."),
                stack(bar, Box.createVerticalStrut(8), done)), "5");

        cancel.addActionListener(e -> dispose());
        back.addActionListener(e -> go(step - 1));
        next.addActionListener(e -> onNext());
        Ui.sameSize(cancel, back, next);
        JPanel bar2 = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 10));
        bar2.setBackground(Theme.BG);
        bar2.setBorder(Ui.pad(0, 0, 0, 14));
        bar2.add(cancel); bar2.add(back); bar2.add(next);
        setLayout(new BorderLayout());
        add(content, BorderLayout.CENTER);
        add(bar2, BorderLayout.SOUTH);
        go(0);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 720), screen.width), Math.min(Math.max(getHeight(), 500), screen.height));
        setLocationRelativeTo(owner);
    }

    private JComponent typesPanel() {
        AbstractTableModel m = new AbstractTableModel() {
            @Override public int getRowCount() { return typeNames.size(); }
            @Override public int getColumnCount() { return 3; }
            @Override public String getColumnName(int c) { return c == 0 ? "" : c == 1 ? Lang.t("Issue type", "Tipo de issue") : Lang.t("Count", "Contagem"); }
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : c == 2 ? Integer.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return c == 0; }
            @Override public Object getValueAt(int r, int c) { return c == 0 ? typeOn.get(r) : c == 1 ? typeNames.get(r) : typeCounts.get(r); }
            @Override public void setValueAt(Object v, int r, int c) { typeOn.set(r, Boolean.TRUE.equals(v)); fireTableCellUpdated(r, c); }
        };
        JTable t = new JTable(m);
        Ui.styleTable(t);
        // The tick and the count stay narrow; the type's name takes the rest.
        Ui.exactWidths(t, 36, 320, 70);
        t.getColumnModel().getColumn(0).setMaxWidth(36);
        t.getColumnModel().getColumn(2).setMaxWidth(70);
        JButton all = Ui.button(Lang.t("Select all", "Selecionar todos")),
                none = Ui.button(Lang.t("Select none", "Desmarcar todos"));
        all.addActionListener(e -> { for (int i = 0; i < typeOn.size(); i++) typeOn.set(i, true); m.fireTableDataChanged(); });
        none.addActionListener(e -> { for (int i = 0; i < typeOn.size(); i++) typeOn.set(i, false); m.fireTableDataChanged(); });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.setOpaque(false);
        buttons.add(all); buttons.add(none); buttons.add(Box.createHorizontalStrut(14)); buttons.add(falsePositives);
        falsePositives.setOpaque(false);
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.add(Ui.scroll(t), BorderLayout.CENTER);
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    /** The format page's choice. */
    private Report.Format format() {
        if (asMarkdown.isSelected()) return Report.Format.MARKDOWN;
        if (asJson.isSelected()) return Report.Format.JSON;
        if (asXml.isSelected()) return Report.Format.XML;
        return Report.Format.HTML;
    }

    /** The file extension each format is saved as. */
    private static String extension(Report.Format f) {
        return switch (f) {
            case HTML -> ".html";
            case XML -> ".xml";
            case MARKDOWN -> ".md";
            case JSON -> ".json";
        };
    }

    private JComponent structurePanel() {
        JButton choose = Ui.button(Lang.t("Select file...", "Escolher arquivo..."));
        choose.addActionListener(e -> {
            JFileChooser fc = new barfsuite.ui.FileChooser();
            fc.setSelectedFile(new File(file.getText().isBlank() ? baseName + extension(format()) : file.getText()));
            if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) file.setText(fc.getSelectedFile().getAbsolutePath());
        });
        organize.setFont(Ui.PLAIN);
        levels.setFont(Ui.PLAIN);
        levels.setSelectedIndex(1);
        JPanel g = Ui.form(
                Lang.t("File:", "Arquivo:"), Ui.fieldWith(file, choose),
                Lang.t("Report title:", "Título do relatório:"), title,
                Lang.t("Issue organization:", "Organização dos issues:"), Ui.natural(organize),
                Lang.t("Table of contents levels:", "Níveis do sumário:"), Ui.natural(levels),
                "", Ui.natural(summaryTable),
                "", Ui.natural(summaryChart));
        summaryTable.setOpaque(false); summaryChart.setOpaque(false);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(g, BorderLayout.NORTH);
        return p;
    }

    Report.Options options() {
        Report.Options o = new Report.Options();
        o.format = format();
        o.html = o.format == Report.Format.HTML;
        o.base64 = base64.isSelected();
        o.background = background.isSelected();
        // "Remediation detail" is advice written for one finding. No check here produces any, so
        // the box adds nothing on its own: it does not stand in for the general remediation text.
        o.remediation = remediation.isSelected();
        o.references = references.isSelected();
        o.detail = detail.isSelected();
        o.classifications = classifications.isSelected();
        o.requests = requests.how(); o.requestLimit = requests.cap();
        o.responses = responses.how(); o.responseLimit = responses.cap();
        o.types = new java.util.HashSet<>();
        for (int i = 0; i < typeNames.size(); i++) if (typeOn.get(i)) o.types.add(typeNames.get(i));
        o.falsePositives = falsePositives.isSelected();
        o.title = title.getText().isBlank() ? "Barf Suite Scanner Report" : title.getText().trim();
        o.organize = Report.Organize.values()[organize.getSelectedIndex()];
        o.contentsLevels = levels.getSelectedIndex() == 2 ? 0 : levels.getSelectedIndex() + 1;
        o.summaryTable = summaryTable.isSelected();
        o.summaryChart = summaryChart.isSelected();
        return o;
    }

    private void onNext() {
        if (step == PAGES - 1) { dispose(); return; }
        if (step == PAGES - 2) {
            if (file.getText().isBlank()) {
                JOptionPane.showMessageDialog(this, Lang.t("Select a file for the report.", "Escolha um arquivo para o relatório."),
                        Lang.t("Report issues", "Relatório de issues"), JOptionPane.WARNING_MESSAGE);
                return;
            }
            go(step + 1);
            generate();
            return;
        }
        go(step + 1);
    }

    private void generate() {
        final Report.Options o = options();
        final File target = new File(file.getText().trim());
        back.setEnabled(false); next.setEnabled(false);
        bar.setIndeterminate(true);
        bar.setString(Lang.t("Generating", "Gerando"));
        new SwingWorker<Long, Void>() {
            @Override protected Long doInBackground() throws Exception {
                String out = switch (o.format) {
                    case HTML -> Report.html(issues, o);
                    case XML -> Report.xml(issues, o);
                    case MARKDOWN -> Report.markdown(issues, o);
                    case JSON -> Report.json(issues, o);
                };
                byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
                java.nio.file.Files.write(target.toPath(), bytes);
                return (long) bytes.length;
            }
            @Override protected void done() {
                bar.setIndeterminate(false);
                try {
                    long size = get();
                    bar.setValue(100);
                    bar.setString(Lang.t("Report completed", "Relatório concluído"));
                    done.setText(Lang.t("Report completed: ", "Relatório concluído: ") + String.format(Locale.ROOT, "%,d", size)
                            + Lang.t(" bytes written to ", " bytes gravados em ") + target.getName());
                    cancel.setVisible(false);
                    next.setText(Lang.t("Close", "Fechar"));
                } catch (Exception e) {
                    bar.setValue(0);
                    bar.setString(Lang.t("Failed", "Falhou"));
                    Throwable c = e.getCause() == null ? e : e.getCause();
                    barfsuite.core.Debug.error("report write failed", c);
                    done.setText(Lang.t("The report could not be written. Check the file's folder and permissions.",
                            "Não foi possível gravar o relatório. Verifique a pasta e as permissões do arquivo."));
                    back.setEnabled(true);
                }
                next.setEnabled(true);
            }
        }.execute();
    }

    private void go(int i) {
        step = Math.max(0, Math.min(PAGES - 1, i));
        cards.show(content, String.valueOf(step));
        back.setEnabled(step > 0 && step < PAGES - 1);
        next.setText(step == PAGES - 1 ? Lang.t("Close", "Fechar") : Lang.t("Next", "Avançar"));
        if (step == PAGES - 2 && file.getText().isBlank()) {
            file.setText(new File(System.getProperty("user.home"), baseName + extension(format())).getAbsolutePath());
        }
    }

    private static JPanel stack(Component... parts) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setOpaque(false);
        for (Component c : parts) {
            if (c instanceof JComponent j) { j.setAlignmentX(Component.LEFT_ALIGNMENT); j.setOpaque(false); }
            p.add(c);
            p.add(Box.createVerticalStrut(6));
        }
        return p;
    }

    private static JComponent page(String heading, String text, JComponent body) {
        JPanel p = new JPanel(new BorderLayout(0, 14));
        p.setBackground(Theme.BG);
        p.setBorder(Ui.pad(18, 22, 10, 22));
        JPanel head = new JPanel(new BorderLayout(0, 6));
        head.setOpaque(false);
        head.add(Ui.heading(heading), BorderLayout.NORTH);
        JTextArea note = Ui.note(text);
        note.setOpaque(false);
        head.add(note, BorderLayout.CENTER);
        p.add(head, BorderLayout.NORTH);
        p.add(body, BorderLayout.CENTER);
        return p;
    }
}
