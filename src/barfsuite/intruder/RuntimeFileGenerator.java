package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.LineNumberReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Streams payloads from a file, one per line. */
class RuntimeFileGenerator extends AbstractGenerator {

    private final JTextField pathField = Ui.field("");
    private final JLabel countLabel = Ui.label(barfsuite.ui.Lang.t("no file selected", "nenhum arquivo selecionado"));
    private final JPanel panel;
    private int lines = -1;

    RuntimeFileGenerator() {
        pathField.setEditable(false);
        JButton choose = Ui.button(barfsuite.ui.Lang.t("Select file...", "Escolher arquivo..."));
        choose.addActionListener(e -> choose());
        panel = Ui.vbox(Ui.form(barfsuite.ui.Lang.t("File:", "Arquivo:"), Ui.row(pathField, choose)), countLabel);
    }

    private void choose() {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        if (fc.showOpenDialog(panel) != JFileChooser.APPROVE_OPTION) return;
        pathField.setText(fc.getSelectedFile().getAbsolutePath());
        countLines();
        fire();
    }

    private void countLines() {
        lines = 0;
        try (LineNumberReader r = new LineNumberReader(new InputStreamReader(new FileInputStream(pathField.getText()), StandardCharsets.UTF_8))) {
            while (r.readLine() != null) lines++;
            countLabel.setText(lines + barfsuite.ui.Lang.t(" lines", " linhas"));
        } catch (Exception e) {
            lines = -1;
            countLabel.setText(barfsuite.ui.Lang.t("Could not read file", "Não foi possível ler o arquivo"));
        }
    }

    @Override public String label() { return barfsuite.ui.Lang.t(" runtime file", " arquivo em execução"); }
    @Override public JComponent config() { return panel; }

    @Override public List<String> generate() {
        List<String> out = new ArrayList<>();
        if (pathField.getText().isEmpty()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(pathField.getText()), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null && out.size() < CAP) out.add(line);
        } catch (Exception e) {
            // A payload source that cannot be read must not silently become an
            // empty attack: the start flow surfaces this with the other errors.
            throw new IllegalStateException(barfsuite.ui.Lang.t("Could not read ", "Não foi possível ler ")
                    + pathField.getText() + ": " + e.getMessage());
        }
        return out;
    }

    /** The line count capped at what generate() will materialise; an unreadable file counts as
     *  nothing - the start flow re-reads the file and surfaces the failure with the other errors. */
    @Override public int count() { return lines < 0 ? 0 : (int) Math.min(lines, CAP); }

    /** The file path, for tab duplication and project save. */
    @Override public java.io.Serializable saveState() {
        return new String[]{pathField.getText()};
    }

    /** Point at the saved file again and recount it. */
    @Override public void restoreState(java.io.Serializable s) {
        if (!(s instanceof String[] st) || st.length == 0 || st[0] == null || st[0].isEmpty()) return;
        pathField.setText(st[0]);
        countLines();
    }
}
