package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.util.ArrayList;
import java.util.List;

/**
 * Empty payloads, useful for repeating the base request a fixed number of
 * times or indefinitely.
 */
class NullPayloadsGenerator extends AbstractGenerator {

    private final JRadioButton fixed      = Ui.radio("generate", "gerar", true);
    private final JRadioButton indefinite = Ui.radio("continue indefinitely", "continuar indefinidamente", false);
    private final JTextField countField = Ui.shortField("100");
    private final JPanel panel;

    NullPayloadsGenerator() {
        ButtonGroup g = new ButtonGroup();
        g.add(fixed); g.add(indefinite);
        fixed.addActionListener(e -> fire());
        indefinite.addActionListener(e -> fire());
        countField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e)  { fire(); }
            public void removeUpdate(DocumentEvent e)  { fire(); }
            public void changedUpdate(DocumentEvent e) { fire(); }
        });
        panel = Ui.vbox(
                Ui.row(fixed, countField, Ui.label("payloads")),
                Ui.row(indefinite));
    }

    private int fixedCount() {
        try { return Math.max(0, Integer.parseInt(countField.getText().trim())); } catch (Exception e) { return 0; }
    }

    @Override public String label() { return barfsuite.ui.Lang.t(" null payloads", " payloads nulos"); }
    @Override public JComponent config() { return panel; }

    @Override public int count() {
        if (indefinite.isSelected()) return -1;
        return Math.min(fixedCount(), CAP);
    }

    @Override public List<String> generate() {
        List<String> out = new ArrayList<>();
        int n = indefinite.isSelected() ? CAP : Math.min(fixedCount(), CAP);
        for (int i = 0; i < n; i++) out.add("");
        return out;
    }

    /** The mode and count, for tab duplication and project save. */
    @Override public java.io.Serializable saveState() {
        return new String[]{ indefinite.isSelected() ? "indefinite" : "fixed", countField.getText() };
    }

    /** Restore a snapshot from {@link #saveState()}; anything else is ignored. */
    @Override public void restoreState(java.io.Serializable s) {
        if (!(s instanceof String[] st) || st.length < 2) return;
        indefinite.setSelected("indefinite".equals(st[0]));
        fixed.setSelected(!indefinite.isSelected());
        countField.setText(st[1]);
    }
}
