package barfsuite.clickjack;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;

/**
 * The Clickjacking PoC engagement tool: takes a target URL, builds a framing
 * page with {@link ClickjackPoc}, and lets the tester adjust the overlay and
 * save, copy or open it. The point is to show whether the target can be framed
 * at all; a site with the right framing defences stays blank inside the frame.
 */
public class ClickjackWindow extends JFrame {
    public static final long serialVersionUID = -4799510322556175068L;

    private final SuiteContext ctx;
    private final JTextField urlField = Ui.field("");
    private final JSpinner opacity = new JSpinner(new SpinnerNumberModel(50, ClickjackPoc.MIN_OPACITY, ClickjackPoc.MAX_OPACITY, 5));
    private final JSpinner offsetX = new JSpinner(new SpinnerNumberModel(0, -2000, 2000, 10));
    private final JSpinner offsetY = new JSpinner(new SpinnerNumberModel(0, -2000, 2000, 10));
    private final JTextField decoy = Ui.field("Click here");
    private final JTextArea output = new JTextArea();

    public ClickjackWindow(SuiteContext ctx, HttpService svc, HttpMessage req) {
        super(Lang.t("Clickjacking proof of concept", "Prova de conceito de clickjacking"));
        this.ctx = ctx;
        String url = svc == null ? "" : svc.url() + (req == null || req.path() == null || req.path().isEmpty() ? "/" : req.path());
        urlField.setText(url);
        output.setFont(Ui.MONO);
        output.setEditable(false);

        JButton gen = Ui.primaryButton("Generate", "gerar", "Build the clickjacking proof of concept", "Construir a prova de conceito de clickjacking");
        JButton save = Ui.button(Lang.t("Save...", "salvar..."));
        JButton copy = Ui.button(Lang.t("Copy", "copiar"));
        JButton open = Ui.button("Open in browser", "abrir no navegador", "Write to a temporary file and open it", "Grava em um arquivo temporário e abre");
        gen.addActionListener(e -> generate());
        save.addActionListener(e -> save());
        copy.addActionListener(e -> copy());
        open.addActionListener(e -> openInBrowser());
        javax.swing.event.ChangeListener live = e -> generate();
        opacity.addChangeListener(live);
        offsetX.addChangeListener(live);
        offsetY.addChangeListener(live);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        controls.add(gen); controls.add(save); controls.add(copy); controls.add(open);

        JPanel form = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        form.add(Ui.label(Lang.t("target URL", "URL do alvo"))); form.add(urlField);
        form.add(Ui.label(Lang.t("overlay opacity %", "opacidade da sobreposição %"))); form.add(opacity);
        form.add(Ui.label(Lang.t("offset x", "deslocamento x"))); form.add(offsetX);
        form.add(Ui.label(Lang.t("offset y", "deslocamento y"))); form.add(offsetY);
        form.add(Ui.label(Lang.t("decoy text", "texto isca"))); form.add(decoy);
        urlField.setColumns(28);
        decoy.setColumns(14);

        JPanel north = new JPanel(new BorderLayout());
        north.add(controls, BorderLayout.NORTH);
        north.add(form, BorderLayout.CENTER);

        JPanel outPanel = new JPanel(new BorderLayout());
        outPanel.add(Ui.bold(" " + Lang.t("clickjacking proof of concept", "prova de conceito de clickjacking")), BorderLayout.NORTH);
        outPanel.add(Ui.scroll(output), BorderLayout.CENTER);

        setLayout(new BorderLayout());
        add(north, BorderLayout.NORTH);
        add(outPanel, BorderLayout.CENTER);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 820), screen.width), Math.min(Math.max(getHeight(), 560), screen.height));
        setLocationRelativeTo(ctx.frame());
        generate();
    }

    private void generate() {
        output.setText(ClickjackPoc.generate(urlField.getText(),
                (Integer) opacity.getValue(), (Integer) offsetX.getValue(), (Integer) offsetY.getValue(), decoy.getText()));
        output.setCaretPosition(0);
    }

    private void save() {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setSelectedFile(new java.io.File("clickjack-poc.html"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try (java.io.PrintWriter w = new java.io.PrintWriter(fc.getSelectedFile(), java.nio.charset.StandardCharsets.UTF_8)) {
            w.print(output.getText());
        } catch (Exception ex) {
            barfsuite.core.Debug.error("clickjacking PoC save failed", ex);
            JOptionPane.showMessageDialog(this, Lang.t("The file could not be saved.", "Não foi possível salvar o arquivo."),
                    Lang.t("Clickjacking PoC", "Prova de conceito de clickjacking"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void copy() {
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(output.getText()), null);
        ctx.alert("clickjacking PoC", Lang.t("copied to clipboard", "copiado para a área de transferência"));
    }

    /** The PoC file of this window, created at the first open and reused after. */
    private java.io.File pocFile;

    private void openInBrowser() {
        try {
            // One file per window: clicking Open again rewrites it instead of
            // piling up a temp file per click.
            if (pocFile == null) {
                pocFile = java.io.File.createTempFile("barfsuite-clickjack", ".html");
                pocFile.deleteOnExit();
            }
            try (java.io.PrintWriter w = new java.io.PrintWriter(pocFile, java.nio.charset.StandardCharsets.UTF_8)) { w.print(output.getText()); }
            if (!barfsuite.ui.AboutDialog.open(pocFile.toURI().toString()))
                ctx.alert("clickjacking PoC", Lang.t("saved to ", "salvo em ") + pocFile.getAbsolutePath() + Lang.t(" (open it manually)", " (abra-o manualmente)"));
        } catch (Exception ex) {
            barfsuite.core.Debug.error("clickjacking PoC open in browser failed", ex);
            JOptionPane.showMessageDialog(this, Lang.t("The PoC page could not be opened in the browser.", "Não foi possível abrir a página de PoC no navegador."),
                    Lang.t("Clickjacking PoC", "Prova de conceito de clickjacking"), JOptionPane.ERROR_MESSAGE);
        }
    }
}
