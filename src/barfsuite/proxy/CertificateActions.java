package barfsuite.proxy;

import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;

import javax.swing.*;
import java.awt.Component;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The CA certificate actions beneath the proxy listeners: hand the certificate
 * to another tool, adopt one from another installation, or start again with a
 * fresh authority.
 */
final class CertificateActions {

    private CertificateActions() {}

    private static final String TITLE = Lang.t("CA Certificate", "Certificado CA");

    /**
     * Export the certificate, its key or both for another tool or installation,
     * or import a certificate and key to use here. What is imported is read and
     * checked first: a file that is not what it should be is refused and the
     * current authority stays.
     */
    static void importExport(Component parent, SuiteContext ctx, ProxyServer server) {
        CertificateAuthority ca = server == null ? null : server.ca();
        if (ca == null) return;
        String[] labels = {
            Lang.t("Certificate in DER format", "Certificado em formato DER"),
            Lang.t("Private key in DER format", "Chave privada em formato DER"),
            Lang.t("Certificate and private key in PKCS#12 keystore", "Certificado e chave privada em keystore PKCS#12"),
            Lang.t("Certificate and private key in DER format", "Certificado e chave privada em formato DER"),
            Lang.t("Certificate and private key from PKCS#12 keystore", "Certificado e chave privada de um keystore PKCS#12")};
        JRadioButton[] pick = new JRadioButton[labels.length];
        ButtonGroup group = new ButtonGroup();
        JPanel page = new JPanel();
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        JLabel intro = new JLabel(Lang.t("<html><body style='width:420px'>You can export your certificate and key for use in other"
                + " tools, or in another installation of Barf Suite. You can import a certificate and key to use in this"
                + " installation. You can also export the current certificate by visiting http://barfsuite/cert in your"
                + " browser.</body></html>",
                "<html><body style='width:420px'>Você pode exportar o seu certificado e a sua chave para uso em outras"
                + " ferramentas ou em outra instalação do Barf Suite. Você pode importar um certificado e uma chave para usar nesta"
                + " instalação. Você também pode exportar o certificado atual visitando http://barfsuite/cert no seu"
                + " navegador.</body></html>"));
        intro.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(intro);
        for (int i = 0; i < labels.length; i++) {
            if (i == 0 || i == 3) {
                page.add(Box.createVerticalStrut(12));
                JLabel head = new JLabel(i == 0 ? Lang.t("Export", "Exportar") : Lang.t("Import", "Importar"));
                head.setFont(head.getFont().deriveFont(java.awt.Font.BOLD));
                head.setAlignmentX(Component.LEFT_ALIGNMENT);
                page.add(head);
                page.add(Box.createVerticalStrut(4));
            }
            pick[i] = new JRadioButton(labels[i]);
            pick[i].setAlignmentX(Component.LEFT_ALIGNMENT);
            group.add(pick[i]);
            page.add(pick[i]);
        }
        String nextB = Lang.t("Next", "Avançar"), cancelB = Lang.t("Cancel", "Cancelar");
        String[] next = {nextB, cancelB};
        while (true) {
            int go = JOptionPane.showOptionDialog(parent, page, TITLE, JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE, null, next, next[0]);
            if (go != 0) return;
            int chosen = -1;
            for (int i = 0; i < pick.length; i++) if (pick[i].isSelected()) chosen = i;
            if (chosen < 0) continue;
            try {
                switch (chosen) {
                    case 0 -> export(parent, ctx, "barfsuite-ca.der", "certificate", ca.caCertificateDer());
                    case 1 -> export(parent, ctx, "barfsuite-ca-key.der", "private key", ca.caKeyDer());
                    case 2 -> exportStore(parent, ctx, ca);
                    case 3 -> importFiles(parent, ctx, ca);
                    default -> importStore(parent, ctx, ca);
                }
                return;
            } catch (Back back) {
                // the first page again
            } catch (Exception e) {
                barfsuite.core.Debug.error("CA certificate export/import failed", e);
                JOptionPane.showMessageDialog(parent, (chosen < 3 ? Lang.t("Failed to export certificate: ", "Falha ao exportar o certificado: ")
                                                                   : Lang.t("Failed to import certificate: ", "Falha ao importar o certificado: "))
                        + Lang.t("the details are in the debug log.", "os detalhes estão no log de depuração."),
                        TITLE, JOptionPane.WARNING_MESSAGE);
            }
        }
    }

    /** The user went back to the first page. */
    private static final class Back extends RuntimeException {
    public static final long serialVersionUID = 250896667934457412L;
        Back() { super(null, null, false, false); }
    }

    private static void export(Component parent, SuiteContext ctx, String name, String what, byte[] data) throws Exception {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setSelectedFile(new File(name));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) throw new Back();
        Path out = fc.getSelectedFile().toPath();
        Files.write(out, data);
        if (!what.equals("certificate")) CertificateAuthority.ownerOnly(out);
        ctx.alert("proxy", "exported the CA " + what + " to " + out);
        String done = switch (what) {
            case "certificate" -> Lang.t("The certificate was successfully exported.", "O certificado foi exportado com sucesso.");
            case "private key" -> Lang.t("The private key was successfully exported.", "A chave privada foi exportada com sucesso.");
            default -> Lang.t("The certificate and private key were successfully exported.",
                    "O certificado e a chave privada foram exportados com sucesso.");
        };
        JOptionPane.showMessageDialog(parent, done, TITLE, JOptionPane.INFORMATION_MESSAGE);
    }

    private static void exportStore(Component parent, SuiteContext ctx, CertificateAuthority ca) throws Exception {
        JPasswordField password = new JPasswordField(24);
        String nextB = Lang.t("Next", "Avançar"), backB = Lang.t("Back", "Voltar");
        String[] next = {nextB, backB};
        while (true) {
            int go = JOptionPane.showOptionDialog(parent, barfsuite.ui.Ui.form(Lang.t("Password for the keystore:", "Senha do keystore:"), password), TITLE,
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, next, next[0]);
            if (go != 0) throw new Back();
            if (password.getPassword().length > 0) break;
            JOptionPane.showMessageDialog(parent, Lang.t("Password is required", "A senha é obrigatória"), TITLE, JOptionPane.WARNING_MESSAGE);
        }
        export(parent, ctx, "barfsuite-ca.p12", "certificate and private key", ca.storeBytes(password.getPassword()));
    }

    /** A text field with a button that fills it from a file chooser. */
    private static JPanel fileRow(Component parent, JTextField field) {
        JButton select = barfsuite.ui.Ui.button(Lang.t("Select file...", "Selecionar arquivo..."));
        select.addActionListener(e -> {
            JFileChooser fc = new barfsuite.ui.FileChooser();
            if (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) field.setText(fc.getSelectedFile().getPath());
        });
        JPanel row = new JPanel(new java.awt.BorderLayout(6, 0));
        row.add(field, java.awt.BorderLayout.CENTER);
        row.add(select, java.awt.BorderLayout.EAST);
        return row;
    }

    private static void importFiles(Component parent, SuiteContext ctx, CertificateAuthority ca) throws Exception {
        JTextField cert = barfsuite.ui.Ui.field("", 30), key = barfsuite.ui.Ui.field("", 30);
        JPanel page = new JPanel();
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        for (Object[] row : new Object[][] {
                {Lang.t("Select the file containing the CA certificate to import.", "Selecione o arquivo que contém o certificado CA a importar."), cert},
                {Lang.t("Select the file containing the private key to import.", "Selecione o arquivo que contém a chave privada a importar."), key}}) {
            JLabel l = new JLabel((String) row[0]);
            l.setAlignmentX(Component.LEFT_ALIGNMENT);
            JPanel r = fileRow(parent, (JTextField) row[1]);
            r.setAlignmentX(Component.LEFT_ALIGNMENT);
            page.add(l); page.add(Box.createVerticalStrut(4)); page.add(r); page.add(Box.createVerticalStrut(10));
        }
        String nextB = Lang.t("Next", "Avançar"), backB = Lang.t("Back", "Voltar");
        String[] next = {nextB, backB};
        while (true) {
            int go = JOptionPane.showOptionDialog(parent, page, TITLE, JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, next, next[0]);
            if (go != 0) throw new Back();
            if (!cert.getText().isBlank() && !key.getText().isBlank()) break;
            JOptionPane.showMessageDialog(parent, Lang.t("Both files are required", "Ambos os arquivos são obrigatórios"), TITLE, JOptionPane.WARNING_MESSAGE);
        }
        adopt(parent, ctx, ca, CertificateAuthority.readFiles(Path.of(cert.getText().trim()), Path.of(key.getText().trim())));
    }

    private static void importStore(Component parent, SuiteContext ctx, CertificateAuthority ca) throws Exception {
        JTextField file = barfsuite.ui.Ui.field("", 30);
        JPasswordField password = new JPasswordField(24);
        JPanel page = new JPanel();
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        JLabel l = new JLabel(Lang.t("Select the file containing the keystore to import, and the password for the keystore.",
                "Selecione o arquivo que contém o keystore a importar e a senha do keystore."));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel r = fileRow(parent, file);
        r.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel pw = barfsuite.ui.Ui.form(Lang.t("Password:", "Senha:"), password);
        pw.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(l); page.add(Box.createVerticalStrut(4)); page.add(r); page.add(Box.createVerticalStrut(8)); page.add(pw);
        String nextB = Lang.t("Next", "Avançar"), backB = Lang.t("Back", "Voltar");
        String[] next = {nextB, backB};
        while (true) {
            int go = JOptionPane.showOptionDialog(parent, page, TITLE, JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, next, next[0]);
            if (go != 0) throw new Back();
            if (file.getText().isBlank()) { JOptionPane.showMessageDialog(parent, Lang.t("A file is required", "Um arquivo é obrigatório"), TITLE, JOptionPane.WARNING_MESSAGE); continue; }
            if (password.getPassword().length == 0) { JOptionPane.showMessageDialog(parent, Lang.t("Password is required", "A senha é obrigatória"), TITLE, JOptionPane.WARNING_MESSAGE); continue; }
            break;
        }
        adopt(parent, ctx, ca, CertificateAuthority.readStore(Path.of(file.getText().trim()), password.getPassword()));
    }

    private static void adopt(Component parent, SuiteContext ctx, CertificateAuthority ca, CertificateAuthority.Pair pair) throws Exception {
        ca.adopt(pair);
        if (!ca.ownerOnly(ca.storePath())) {
            ctx.alert("proxy", "the private key of the imported CA could not be restricted to this user; "
                    + "other local accounts may be able to read it");
        }
        ctx.alert("proxy", "imported a CA certificate: " + pair.cert().getSubjectX500Principal().getName());
        JOptionPane.showMessageDialog(parent, Lang.t("The CA certificate was successfully imported. The proxy uses it for new"
                + " connections from now on.\nA browser already open may need restarting.",
                "O certificado CA foi importado com sucesso. O proxy o usa para novas conexões a partir de agora."
                + "\nUm navegador já aberto pode precisar ser reiniciado."), TITLE, JOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * Throw the current authority away so a new one is generated. Every client
     * that trusted the old certificate stops trusting this proxy, which is why
     * it is confirmed first.
     */
    static void regenerate(Component parent, SuiteContext ctx, ProxyServer server) {
        int ok = JOptionPane.showConfirmDialog(parent,
                Lang.t("Generate a new CA certificate?\n\n"
                + "Every browser and tool that trusts the current certificate will stop trusting "
                + "this proxy until the new certificate is installed.",
                "Gerar um novo certificado CA?\n\n"
                + "Todo navegador e ferramenta que confia no certificado atual deixará de confiar "
                + "neste proxy até que o novo certificado seja instalado."),
                Lang.t("Regenerate CA certificate", "Regenerar certificado CA"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (ok != JOptionPane.OK_OPTION) return;
        try {
            Files.deleteIfExists(server.ca().storePath());
            ctx.alert("proxy", "deleted the CA store; a new authority is generated at the next start");
            JOptionPane.showMessageDialog(parent,
                    Lang.t("The CA store has been removed. A new certificate is generated when Barf Suite "
                    + "next starts and must then be trusted in your browser.",
                    "O repositório de CAs foi removido. Um novo certificado é gerado quando o Barf Suite "
                    + "iniciar novamente e deverá então ser confiável no seu navegador."),
                    Lang.t("Regenerate CA certificate", "Regenerar certificado CA"), JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            barfsuite.core.Debug.error("CA store removal failed", e);
            JOptionPane.showMessageDialog(parent, Lang.t("Could not remove the CA store: ", "Não foi possível remover o repositório de CAs: ")
                            + Lang.t("the details are in the debug log.", "os detalhes estão no log de depuração."),
                    Lang.t("Regenerate CA certificate", "Regenerar certificado CA"), JOptionPane.WARNING_MESSAGE);
        }
    }
}
