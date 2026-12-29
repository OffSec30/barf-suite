package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Numeric payloads, sequential or random, in decimal or hexadecimal. */
class NumbersGenerator extends AbstractGenerator {

    private final JTextField from = Ui.shortField("1");
    private final JTextField to   = Ui.shortField("100");
    private final JTextField step = Ui.shortField("1");
    private final JRadioButton sequential = Ui.radio("sequential", "sequencial", true);
    private final JRadioButton random     = Ui.radio("random", "aleatório", false);
    private final JRadioButton decimal     = Ui.radio("decimal", "decimal", true);
    private final JRadioButton hex         = Ui.radio("hex", "hex", false);
    private final JPanel panel;

    NumbersGenerator() {
        ButtonGroup order = new ButtonGroup();
        order.add(sequential); order.add(random);
        ButtonGroup radix = new ButtonGroup();
        radix.add(decimal); radix.add(hex);

        DocumentListener dl = new DocumentListener() {
            public void insertUpdate(DocumentEvent e)  { fire(); }
            public void removeUpdate(DocumentEvent e)  { fire(); }
            public void changedUpdate(DocumentEvent e) { fire(); }
        };
        from.getDocument().addDocumentListener(dl);
        to.getDocument().addDocumentListener(dl);
        step.getDocument().addDocumentListener(dl);

        panel = Ui.vbox(
                Ui.form(barfsuite.ui.Lang.t("From:", "De:"), from, barfsuite.ui.Lang.t("To:", "Até:"), to, barfsuite.ui.Lang.t("Step:", "Passo:"), step),
                Ui.row(sequential, random),
                Ui.row(decimal, hex));
    }

    private double d(JTextField f, double def) {
        try { return Double.parseDouble(f.getText().trim()); } catch (Exception e) { return def; }
    }

    @Override public String label() { return barfsuite.ui.Lang.t(" numbers", " números"); }
    @Override public JComponent config() { return panel; }

    /**
     * The sequential walk from {@code from} toward {@code to} in steps of
     * {@code |step|}, appending each value to {@code out} when it is non-null
     * and returning how many values it produces. count() and generate() both
     * come here, so the live label and the materialised payloads always agree.
     *
     * <p>The decimal path accumulates the step and stops at an epsilon past
     * the end: dividing the span by the step loses the last value whenever
     * IEEE-754 makes the quotient a hair short (0.3 / 0.1 evaluates to
     * 2.99…96, which dropped the final 0.3). Integer ranges are exact in
     * IEEE-754, so they keep the closed form and never walk a long range
     * step by step.
     */
    private int walk(double f, double t, double s, List<String> out) {
        if (s == 0) return 0;
        s = Math.abs(s);
        boolean whole = f == Math.rint(f) && t == Math.rint(t) && s == Math.rint(s);
        if (whole) {
            int n = Math.min(Math.max((int) Math.floor(Math.abs(t - f) / s) + 1, 0), CAP);
            if (out != null) {
                double dir = t >= f ? 1 : -1;
                double cur = f;
                for (int i = 0; i < n; i++) { out.add(format(cur, true)); cur += dir * s; }
            }
            return n;
        }
        double dir = t >= f ? 1 : -1;
        double eps = s * 1e-9;
        double cur = f;
        int n = 0;
        while (n < CAP && (dir > 0 ? cur <= t + eps : cur >= t - eps)) {
            if (out != null) out.add(format(cur, false));
            cur += dir * s;
            n++;
        }
        return n;
    }

    @Override public int count() {
        return walk(d(from, 0), d(to, 0), d(step, 1), null);
    }

    @Override public List<String> generate() {
        double f = d(from, 0), t = d(to, 0), s = d(step, 1);
        List<String> out = new ArrayList<>();
        if (s == 0) return out;
        if (random.isSelected()) {
            int n = walk(f, t, s, null);
            boolean whole = f == Math.rint(f) && t == Math.rint(t) && s == Math.rint(s);
            Random rnd = new Random();
            double lo = Math.min(f, t), hi = Math.max(f, t);
            for (int i = 0; i < n; i++) {
                double v = lo + rnd.nextDouble() * (hi - lo);
                out.add(format(whole ? Math.rint(v) : v, whole));
            }
        } else {
            walk(f, t, s, out);
        }
        return out;
    }

    private String format(double v, boolean whole) {
        if (hex.isSelected()) return Long.toHexString((long) v);
        if (whole) return String.valueOf((long) v);
        return String.valueOf(v);
    }

    /** The bounds, step and the two radio choices, for tab duplication and project save. */
    @Override public java.io.Serializable saveState() {
        return new String[]{ from.getText(), to.getText(), step.getText(),
                random.isSelected() ? "random" : "sequential", hex.isSelected() ? "hex" : "decimal" };
    }

    /** Restore a snapshot from {@link #saveState()}; anything else is ignored. */
    @Override public void restoreState(java.io.Serializable s) {
        if (!(s instanceof String[] st) || st.length < 5) return;
        from.setText(st[0]);
        to.setText(st[1]);
        step.setText(st[2]);
        random.setSelected("random".equals(st[3]));
        sequential.setSelected(!random.isSelected());
        hex.setSelected("hex".equals(st[4]));
        decimal.setSelected(!hex.isSelected());
    }
}
