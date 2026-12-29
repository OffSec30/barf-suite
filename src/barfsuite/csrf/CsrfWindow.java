package barfsuite.csrf;

import barfsuite.core.*;
import barfsuite.ui.*;

import javax.swing.*;
import java.awt.*;

/**
 * The CSRF proof-of-concept engagement tool: a popup window opened from the
 * right-click "send to CSRF PoC" action, seeded with the chosen request. It
 * generates a self-submitting HTML page that reproduces the request cross-site.
 */
public class CsrfWindow extends JFrame {
    public static final long serialVersionUID = 6677534442091381314L;

    private final SuiteContext ctx;
    private final MessageEditor reqEditor;
    private final JTextArea output = new JTextArea();
    private final JTextField hostField = Ui.field("");
    private final JTextField portField = Ui.shortField("443");
    private final JCheckBox sslBox = Ui.check("SSL", true);

    public CsrfWindow(SuiteContext ctx, HttpService svc, HttpMessage req) {
        super(Lang.t("CSRF proof of concept", "Prova de conceito de CSRF"));
        this.ctx = ctx;
        reqEditor = new MessageEditor(ctx, MessageEditor.REQUEST, true);
        if (svc != null) { hostField.setText(svc.host()); portField.setText(String.valueOf(svc.port())); sslBox.setSelected(svc.secure()); }
        reqEditor.setMessage(svc, req == null ? new HttpMessage(new byte[0]) : req.copy());
        output.setFont(Ui.MONO);

        JButton gen = Ui.primaryButton("Generate", "gerar", "Build the CSRF proof of concept", "Construir a prova de conceito de CSRF");
        JButton save = Ui.button(Lang.t("Save...", "salvar..."));
        JButton copy = Ui.button(Lang.t("Copy", "copiar"));
        JButton open = Ui.button("Open in browser", "abrir no navegador", "Write to a temporary file and open it", "Grava em um arquivo temporário e abre");
        gen.addActionListener(e -> generate());
        save.addActionListener(e -> save());
        copy.addActionListener(e -> copy());
        open.addActionListener(e -> openInBrowser());

        JPanel north = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        north.add(gen); north.add(save); north.add(copy); north.add(open);
        north.add(Ui.label(Lang.t("host", "host"))); north.add(hostField);
        north.add(Ui.label(Lang.t("port", "porta"))); north.add(portField);
        north.add(sslBox);

        JPanel reqPanel = new JPanel(new BorderLayout());
        reqPanel.add(Ui.bold(" " + Lang.t("request", "requisição")), BorderLayout.NORTH);
        reqPanel.add(reqEditor, BorderLayout.CENTER);
        JPanel outPanel = new JPanel(new BorderLayout());
        outPanel.add(Ui.bold(" " + Lang.t("CSRF proof of concept", "prova de conceito de CSRF")), BorderLayout.NORTH);
        outPanel.add(Ui.scroll(output), BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, reqPanel, outPanel);
        split.setDividerSize(1);
        Ui.balance(split, 0.5);

        setLayout(new BorderLayout());
        add(north, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        // Dispose on close: a hidden-but-undisposed frame is retained by AWT
        // for the rest of the session, dragging its whole component tree and
        // the request copy in the editor with it.
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 820), screen.width), Math.min(Math.max(getHeight(), 560), screen.height));
        setLocationRelativeTo(ctx.frame());
        generate();
    }

    private HttpService svc() {
        int port;
        try { port = Integer.parseInt(portField.getText().trim()); } catch (Exception e) { port = sslBox.isSelected() ? 443 : 80; }
        return new HttpService(hostField.getText().trim(), port, sslBox.isSelected());
    }

    private void generate() {
        output.setText(CsrfPoc.generate(svc(), new HttpMessage(reqEditor.bytes())));
        output.setCaretPosition(0);
    }

    private void save() {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setSelectedFile(new java.io.File("csrf-poc.html"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try (java.io.PrintWriter w = new java.io.PrintWriter(fc.getSelectedFile(), java.nio.charset.StandardCharsets.UTF_8)) {
            w.print(output.getText());
        } catch (Exception ex) {
            Debug.error("CSRF PoC save failed", ex);
            JOptionPane.showMessageDialog(this, Lang.t("The file could not be saved.", "Não foi possível salvar o arquivo."),
                    Lang.t("CSRF PoC", "Prova de conceito de CSRF"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void copy() {
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(output.getText()), null);
        ctx.alert("CSRF PoC", Lang.t("copied to clipboard", "copiado para a área de transferência"));
    }

    /** The PoC file of this window, created at the first open and reused after. */
    private java.io.File pocFile;

    private void openInBrowser() {
        try {
            // One file per window: clicking Open again rewrites it instead of
            // piling up a temp file per click.
            if (pocFile == null) {
                pocFile = java.io.File.createTempFile("barfsuite-csrf", ".html");
                pocFile.deleteOnExit();   // the browser keeps the file open; clean up at exit
            }
            try (java.io.PrintWriter w = new java.io.PrintWriter(pocFile, java.nio.charset.StandardCharsets.UTF_8)) { w.print(output.getText()); }
            if (!barfsuite.ui.AboutDialog.open(pocFile.toURI().toString()))
                ctx.alert("CSRF PoC", Lang.t("saved to ", "salvo em ") + pocFile.getAbsolutePath() + Lang.t(" (open it manually)", " (abra-o manualmente)"));
        } catch (Exception ex) {
            Debug.error("CSRF PoC open in browser failed", ex);
            JOptionPane.showMessageDialog(this, Lang.t("The PoC page could not be opened in the browser.", "Não foi possível abrir a página de PoC no navegador."),
                    Lang.t("CSRF PoC", "Prova de conceito de CSRF"), JOptionPane.ERROR_MESSAGE);
        }
    }
}
