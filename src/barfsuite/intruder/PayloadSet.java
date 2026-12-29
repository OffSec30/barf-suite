package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * One payload set: a generator-type combo, the selected generator's
 * configuration panel, and a payload-processing panel beneath.
 */
public class PayloadSet extends JPanel {
    public static final long serialVersionUID = -1209953121602174117L;

    private final PayloadGenerator[] generators = {
            new SimpleListGenerator(),
            new RuntimeFileGenerator(),
            new NumbersGenerator(),
            new DatesGenerator(),
            new BruteForcerGenerator(),
            new NullPayloadsGenerator(),
            new CharacterSubstitutionGenerator(),
            new CaseSubstitutionGenerator(),
            new CustomIteratorGenerator(),
            new CharacterBlocksGenerator(),
            new CharacterFrobberGenerator(),
            new BitFlipperGenerator(),
    };

    private final JComboBox<String> typeCombo;
    /** The "Payload type" row, so the panel can put the counts under it. */
    private JPanel typeRow;
    private final JPanel cards = new JPanel(new CardLayout());
    private final PayloadProcessor processor = new PayloadProcessor();
    private Runnable onChange;

    public PayloadSet() {
        super();
        setOpaque(false);

        String[] labels = new String[generators.length];
        for (int i = 0; i < generators.length; i++) {
            labels[i] = generators[i].label().trim();
            final int idx = i;
            generators[i].onChange(() -> { if (onChange != null) onChange.run(); });
            cards.add(generators[i].config(), String.valueOf(idx));
        }
        cards.setOpaque(false);
        typeCombo = Ui.combo(labels);
        typeCombo.addActionListener(e -> {
            showCard(typeCombo.getSelectedIndex());
            if (onChange != null) onChange.run();
        });

        this.typeRow = summary(Ui.label("0"), Ui.label("0"));
        JPanel config = Ui.section(barfsuite.ui.Lang.t("Payload configuration", "Configuração de payload"),
                barfsuite.ui.Lang.t("This payload type lets you configure a simple list of strings that are used as payloads.",
                   "Este tipo de payload permite configurar uma lista simples de strings usadas como payloads."),
                cards);
        setLayout(new BorderLayout());
        body = barfsuite.ui.Sections.column(0, barfsuite.ui.Sections.fill(typeRow), barfsuite.ui.Sections.fill(config),
                barfsuite.ui.Sections.fill(processor));
        add(body, BorderLayout.CENTER);
        showCard(0);
    }

    private JPanel body;

    /** Type, then the two counts: a 22px row and two of 20, 5px apart, 10px above the first rule. */
    private JPanel summary(javax.swing.JLabel payloadCount, javax.swing.JLabel requestCount) {
        JPanel p = barfsuite.ui.Sections.column(5,
                Ui.labelled(barfsuite.ui.Lang.t("Payload type:", "Tipo de payload:"), PayloadsPanel.LABEL_WIDTH, typeCombo, 22),
                Ui.labelled(barfsuite.ui.Lang.t("Payload count:", "Contagem de payloads:"), PayloadsPanel.LABEL_WIDTH, payloadCount, 20),
                Ui.labelled(barfsuite.ui.Lang.t("Request count:", "Contagem de requisições:"), PayloadsPanel.LABEL_WIDTH, requestCount, 20));
        p.setBorder(Ui.pad(0, 10, 10, 10));
        return p;
    }

    /**
     * Put the panel's count rows directly under the type row, which is the
     * order the reference uses: position, type, then the two counts.
     */
    void setSummary(javax.swing.JLabel payloadCount, javax.swing.JLabel requestCount) {
        body.remove(typeRow);
        typeRow = summary(payloadCount, requestCount);
        body.add(barfsuite.ui.Sections.fill(typeRow), 0);
        revalidate();
    }

    private void showCard(int i) {
        ((CardLayout) cards.getLayout()).show(cards, String.valueOf(i));
    }

    private PayloadGenerator current() { return generators[typeCombo.getSelectedIndex()]; }

    public void onChange(Runnable r) { this.onChange = r; }

    public void setBase(List<String> base) { for (PayloadGenerator g : generators) g.setBase(base); }

    /**
     * Make the simple list the selected generator and replace its rows with
     * {@code items} (agent bridge, EDT). SimpleListGenerator is the first generator.
     */
    public void useSimpleList(List<String> items) {
        typeCombo.setSelectedIndex(0);
        if (generators[0] instanceof SimpleListGenerator s) s.setItems(items);
    }

    /** Raw payload count for this set, or -1 when unbounded. */
    public int count() { return current().count(); }

    /** What one set contributes to an attack: the sent payloads and their pre-encoding originals. */
    public record Materialised(List<String> payloads, java.util.Map<String, String> originals) {}

    /**
     * Materialise this set in a single pass over its generator: the payloads
     * as they will be sent, plus each one against what it was before the
     * request's URL-encoding, where the two differ. The generator's payloads
     * are built once, not once per consumer.
     */
    public Materialised materialise() {
        List<String> payloads = new ArrayList<>();
        java.util.Map<String, String> originals = new java.util.HashMap<>();
        for (String p : current().generate()) {
            String sent = processor.process(p), plain = processor.processPlain(p);
            if (sent == null) continue; // a skip rule dropped it
            payloads.add(sent);
            if (plain != null && !sent.equals(plain)) originals.putIfAbsent(sent, plain);
        }
        return new Materialised(payloads, originals);
    }

    /** A snapshot of this set: the selected generator type and its configuration. */
    public java.io.Serializable saveState() {
        java.util.ArrayList<Object> out = new java.util.ArrayList<>();
        out.add(typeCombo.getSelectedIndex());
        out.add(current().saveState());
        return out;
    }

    /** Restore a snapshot from {@link #saveState()}; anything else is ignored. */
    public void restoreState(java.io.Serializable s) {
        if (!(s instanceof java.util.List<?> snap) || snap.isEmpty()) return;
        int idx = snap.get(0) instanceof Number n ? n.intValue() : 0;
        if (idx < 0 || idx >= generators.length) idx = 0;
        typeCombo.setSelectedIndex(idx);
        if (snap.size() > 1 && snap.get(1) instanceof java.io.Serializable gen) current().restoreState(gen);
    }

    /** The processed payloads this set will contribute to an attack. */
    public List<String> payloads() {
        List<String> raw = current().generate();
        java.util.List<String> out = new java.util.ArrayList<>(raw.size());
        for (String p : raw) {
            String processed = processor.process(p);
            if (processed != null) out.add(processed); // null = a skip rule dropped it
        }
        return out;
    }
}
