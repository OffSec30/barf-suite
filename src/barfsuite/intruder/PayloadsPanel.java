package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The payloads tab: a selector for the active payload set, the configuration
 * of each set, and live payload/request counts. The number of sets is driven
 * by the attack type and the number of payload positions.
 */
public class PayloadsPanel extends JPanel {
    public static final long serialVersionUID = 6760378522868188218L;

    /** Maximum payload sets, matching the original. */
    static final int MAX_SETS = 8;

    private final PayloadSet[] sets = new PayloadSet[MAX_SETS];
    private final JPanel cards = new JPanel(new CardLayout());
    private final JComboBox<String> setCombo = new JComboBox<>();
    private final JLabel payloadCount = Ui.label("0");
    private final JLabel requestCount = Ui.label("0");
    private final JButton start = Ui.primaryButton("start attack", "iniciar ataque", "Launch the attack with the current configuration", "Lança o ataque com a configuração atual");

    private AttackType attackType = AttackType.SNIPER;
    private int positions = 0;
    private int activeSetCount = 1;
    /** Which set currently holds the shared count labels, or -1 for none. */
    private int summaryAt = -1;

    /** The width of the label column: the controls beside it all start 96px in. */
    static final int LABEL_WIDTH = Ui.column(96, Ui.PLAIN, barfsuite.ui.Lang.t("Payload position:", "Posição de payload:"));

    public PayloadsPanel() {
        super(new BorderLayout());
        setBackground(barfsuite.ui.Theme.BG);

        for (int i = 0; i < MAX_SETS; i++) {
            sets[i] = new PayloadSet();
            sets[i].onChange(this::refreshCounts);
            cards.add(sets[i], String.valueOf(i));
        }
        cards.setOpaque(false);

        setCombo.setFont(Ui.PLAIN);
        setCombo.setToolTipText(barfsuite.ui.Lang.t("Choose the payload set to configure; the attack type "
                + "determines the number of payload sets available",
                "Escolha o conjunto de payloads a configurar; o tipo de ataque "
                + "determina o número de conjuntos de payloads disponíveis"));
        setCombo.addActionListener(e -> {
            int i = setCombo.getSelectedIndex();
            if (i >= 0 && positions > 0) {
                ((CardLayout) cards.getLayout()).show(cards, String.valueOf(i));
                refreshCounts();
            }
        });

        // Everything scrolls as one column, as the reference's side panel does:
        // the payload position, then the set in front (its type, the two
        // counts and its sections).
        JPanel top = barfsuite.ui.Sections.column(0, Ui.labelled(barfsuite.ui.Lang.t("Payload position:", "Posição de payload:"), LABEL_WIDTH, setCombo, 22));
        top.setBorder(Ui.pad(10, 10, 5, 10));
        JPanel column = barfsuite.ui.Sections.column(0, barfsuite.ui.Sections.fill(top), barfsuite.ui.Sections.fill(cards));
        column.setBackground(barfsuite.ui.Theme.BG);
        column.setOpaque(true);
        JScrollPane sp = Ui.scrollColumn(column);
        sp.getViewport().setBackground(barfsuite.ui.Theme.BG);
        sp.setBackground(barfsuite.ui.Theme.BG);
        add(sp, BorderLayout.CENTER);

        setAttack(AttackType.SNIPER, 0);
    }

    public void setStartAction(Runnable r) {
        for (java.awt.event.ActionListener l : start.getActionListeners()) start.removeActionListener(l);
        start.addActionListener(e -> r.run());
    }

    /** Re-derive the number of payload sets from attack type and positions. */
    public void setAttack(AttackType type, int positions) {
        this.attackType = type;
        this.positions = positions;
        this.activeSetCount = Math.min(Math.max(1, type.setCount(positions)), MAX_SETS);

        int keep = Math.max(0, Math.min(setCombo.getSelectedIndex(), activeSetCount - 1));
        setCombo.removeAllItems();
        if (positions == 0) {
            // Nothing is marked yet, so say so rather than offering set 1.
            setCombo.addItem(barfsuite.ui.Lang.t("No payload positions configured", "Nenhuma posição de payload configurada"));
        } else {
            // One set shared by every position (sniper, battering ram) is named
            // for what it does, as in the reference; otherwise the sets are numbered.
            if (activeSetCount == 1) setCombo.addItem(barfsuite.ui.Lang.t("All payload positions", "Todas as posições de payload"));
            else for (int i = 1; i <= activeSetCount; i++) setCombo.addItem(String.valueOf(i));
            setCombo.setSelectedIndex(keep);
        }
        refreshCounts();
    }

    /** The payload sets this attack will draw from, in position order. */
    public List<PayloadSet> activeSets() {
        List<PayloadSet> out = new ArrayList<>();
        for (int i = 0; i < activeSetCount; i++) out.add(sets[i]);
        return out;
    }

    /**
     * Fill each active payload set with a simple list, in position order
     * (agent bridge, EDT). Extra lists past the active count are ignored;
     * a missing or empty list leaves that set as it is.
     */
    public void setSimplePayloads(List<List<String>> lists) {
        if (lists == null) return;
        for (int i = 0; i < activeSetCount && i < lists.size(); i++) {
            List<String> items = lists.get(i);
            if (items == null || items.isEmpty()) continue;
            sets[i].useSimpleList(items);
        }
        refreshCounts();
    }

    /** A snapshot of the payloads: attack type, position count and each active set's configuration. */
    public java.io.Serializable saveState() {
        java.util.ArrayList<Object> out = new java.util.ArrayList<>();
        out.add(attackType.name());
        out.add(positions);
        for (int i = 0; i < activeSetCount; i++) out.add(sets[i].saveState());
        return out;
    }

    /** Restore a snapshot from {@link #saveState()}; anything else is ignored. */
    public void restoreState(java.io.Serializable s) {
        if (!(s instanceof java.util.List<?> snap) || snap.size() < 2) return;
        AttackType type;
        try { type = AttackType.valueOf(String.valueOf(snap.get(0))); }
        catch (IllegalArgumentException e) { return; }
        int pos = snap.get(1) instanceof Number n ? n.intValue() : 0;
        setAttack(type, pos);
        for (int i = 0; i < activeSetCount && i + 2 < snap.size(); i++) {
            if (snap.get(i + 2) instanceof java.io.Serializable st) sets[i].restoreState(st);
        }
        refreshCounts();
    }

    private void refreshCounts() {
        int idx = positions == 0 ? 0 : setCombo.getSelectedIndex();
        if (idx < 0 || idx >= MAX_SETS) idx = 0;
        // One label cannot sit in two containers, so the count rows move into
        // whichever set is on screen.
        if (idx != summaryAt) {
            sets[idx].setSummary(payloadCount, requestCount);
            summaryAt = idx;
        }
        int c = sets[idx].count();
        payloadCount.setText(c < 0 ? barfsuite.ui.Lang.t("unknown", "desconhecido") : String.valueOf(c));

        int[] sizes = new int[activeSetCount];
        for (int i = 0; i < activeSetCount; i++) {
            int n = sets[i].count();
            sizes[i] = n < 0 ? 0 : n;
        }
        long reqs = attackType.requestCount(positions, sizes);
        // The engine stops at MAX_REQUESTS combinations, so a bigger product
        // would promise requests that will never be sent: show the real number
        // and say what the attack will actually be capped at.
        requestCount.setText(reqs > AttackEngine.MAX_REQUESTS
                ? reqs + " (" + barfsuite.ui.Lang.t("engine caps at 50,000", "o motor limita a 50.000") + ")"
                : String.valueOf(reqs));
    }
}
