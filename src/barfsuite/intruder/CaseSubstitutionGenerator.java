package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Generates case variants of each base item from a set of modifications. */
class CaseSubstitutionGenerator extends AbstractGenerator {

    private final JCheckBox noChange = Ui.check("no change", "sem alteração", true);
    private final JCheckBox lower    = Ui.check("to lower case", "para minúsculas", false);
    private final JCheckBox upper    = Ui.check("to upper case", "para maiúsculas", false);
    private final JCheckBox proper1  = Ui.check("to Propername", "para Propername", false);
    private final JCheckBox proper2  = Ui.check("to ProperName", "para ProperName", false);
    private final JPanel panel;

    CaseSubstitutionGenerator() {
        for (JCheckBox c : new JCheckBox[]{noChange, lower, upper, proper1, proper2}) {
            c.addActionListener(e -> fire());
        }
        panel = Ui.vbox(noChange, lower, upper, proper1, proper2);
    }

    /** Selected case modes, mapped to {@link PayloadProcessor} indices. */
    private List<Integer> modes() {
        List<Integer> m = new ArrayList<>();
        if (noChange.isSelected()) m.add(0);
        if (lower.isSelected())    m.add(1);
        if (upper.isSelected())    m.add(2);
        if (proper1.isSelected())  m.add(3);
        if (proper2.isSelected())  m.add(4);
        return m;
    }

    @Override public String label() { return barfsuite.ui.Lang.t(" case substitution", " substituição de caixa"); }
    @Override public JComponent config() { return panel; }

    /** The variants the attack will actually send: distinct, capped, empty when no mode is ticked. */
    private List<String> build() {
        List<Integer> modes = modes();
        Set<String> out = new LinkedHashSet<>();
        for (String item : base) {
            for (int mode : modes) {
                out.add(PayloadProcessor.applyCase(item, mode));
                if (out.size() >= CAP) return new ArrayList<>(out);
            }
        }
        return new ArrayList<>(out);
    }

    /** count() runs the exact pipeline generate() runs - dedupe and cap included -
     *  so the label never promises payloads the set will not produce. The base is
     *  the marked positions' original values, small enough to make this cheap. */
    @Override public int count() { return build().size(); }

    @Override public List<String> generate() { return build(); }

    /** Which case modes are ticked, for tab duplication and project save. */
    @Override public java.io.Serializable saveState() {
        return new boolean[]{ noChange.isSelected(), lower.isSelected(), upper.isSelected(),
                proper1.isSelected(), proper2.isSelected() };
    }

    /** Restore a snapshot from {@link #saveState()}; anything else is ignored. */
    @Override public void restoreState(java.io.Serializable s) {
        if (!(s instanceof boolean[] sel) || sel.length < 5) return;
        noChange.setSelected(sel[0]);
        lower.setSelected(sel[1]);
        upper.setSelected(sel[2]);
        proper1.setSelected(sel[3]);
        proper2.setSelected(sel[4]);
    }
}
