package barfsuite.ui;

import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.Issue;
import barfsuite.core.SuiteContext;

import javax.swing.*;
import java.awt.*;

/** A small dialog for noting a finding by hand, attached to the chosen request. */
public final class ManualIssue {
    private ManualIssue() {}

    public static void record(Component parent, SuiteContext ctx, HttpService svc,
                              HttpMessage req, HttpMessage resp) {
        JTextField title = new JTextField(30);
        JComboBox<Issue.Severity> sev = new JComboBox<>(Issue.Severity.values());
        sev.setSelectedItem(Issue.Severity.MEDIUM);
        JComboBox<Issue.Confidence> conf = new JComboBox<>(Issue.Confidence.values());
        conf.setSelectedItem(Issue.Confidence.FIRM);
        JTextArea detail = new JTextArea(6, 30);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);

        // The Detail note is a full-width row of its own, the label above it.
        JPanel p = Ui.form(
                Lang.t("Title", "Título"), title,
                Lang.t("Severity", "Severidade"), sev,
                Lang.t("Confidence", "Confiança"), conf,
                Ui.label(Lang.t("Detail", "Detalhe")), null,
                new JScrollPane(detail), null);

        int r = JOptionPane.showConfirmDialog(parent, p, Lang.t("Record an issue", "Registrar um issue"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return;
        String t = title.getText().trim();
        if (t.isEmpty()) return;

        Issue.Builder b = Issue.builder(t)
                .severity((Issue.Severity) sev.getSelectedItem())
                .confidence((Issue.Confidence) conf.getSelectedItem())
                .service(svc)
                .detail(detail.getText().trim())
                .dedupe(Issue.Dedupe.PATH);
        if (req != null) { b.path(req.path()); b.request(req.copy()); }
        if (resp != null) b.response(resp.copy());
        Issue issue = b.build();
        issue.setSource("Manual");
        ctx.addIssue(issue);
    }
}
