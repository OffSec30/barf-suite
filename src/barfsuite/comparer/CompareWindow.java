package barfsuite.comparer;

import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.util.List;
import java.util.Locale;

/** Two panes side by side with the differences between them coloured in. */
final class CompareWindow extends JFrame {
    public static final long serialVersionUID = 2496998798093010238L;

    // Comparer colour key: modified = blue, deleted = red, added = green.
    private static final Color DELETED  = barfsuite.ui.Theme.DIFF_DELETED;
    private static final Color ADDED    = barfsuite.ui.Theme.DIFF_ADDED;
    private static final Color MODIFIED = barfsuite.ui.Theme.DIFF_MODIFIED;

    /** Settings > Tools > Comparer: whether new result windows start with their panes synced. */
    private static boolean syncDefault() {
        try { return java.util.prefs.Preferences.userRoot().node("barfsuite.v1").getBoolean("comparer.syncViews", false); }
        catch (Exception e) { return false; }
    }

    CompareWindow(ComparerTool.Item one, ComparerTool.Item two, boolean words, Frame owner) {
        List<Diff.Block> blocks = Diff.compare(one.data(), two.data(), words);
        int differences = Diff.differences(blocks);
        setTitle((words ? Lang.t("Word", "Comparação de palavras") : Lang.t("Byte", "Comparação de bytes"))
                + Lang.t(" compare of #", ": #") + one.id()
                + Lang.t(" and #", " e #") + two.id()
                + "  (" + differences
                + (differences == 1 ? Lang.t(" difference", " diferença") : Lang.t(" differences", " diferenças")) + ")");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JTextPane left = pane();
        JTextPane right = pane();
        fill(left, blocks, true);
        fill(right, blocks, false);
        JScrollPane leftScroll = Ui.scroll(left);
        JScrollPane rightScroll = Ui.scroll(right);
        Navigator nav = new Navigator(left, leftScroll, right, rightScroll, blocks);

        JPanel centre = new JPanel(new GridLayout(1, 2, 25, 0));
        centre.setOpaque(false);
        centre.add(side(one.data(), leftScroll, nav));
        centre.add(side(two.data(), rightScroll, nav));

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(Ui.pad(10, 10, 10, 10));
        root.add(centre, BorderLayout.CENTER);
        root.add(footer(leftScroll, rightScroll), BorderLayout.SOUTH);

        setContentPane(root);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        pack();
        setSize(Math.min(Math.max(getWidth(), 1100), screen.width), Math.min(Math.max(getHeight(), 720), screen.height));
        setLocationRelativeTo(owner);
    }

    private static JTextPane pane() {
        JTextPane p = new JTextPane();
        p.setFont(Ui.PLAIN);
        p.setEditable(false);
        return p;
    }

    /**
     * Steps through the coloured blocks: every block that is not SAME holds a
     * document offset on each side, and a jump scrolls both panes to the same
     * block, wrapping around at the ends. With no differences at all the
     * arrows keep their old behaviour of paging by one viewport.
     */
    private final class Navigator {
        private final JTextPane leftPane, rightPane;
        private final JScrollPane leftScroll, rightScroll;
        private final int[] leftOffsets, rightOffsets;
        private int current = -1;

        Navigator(JTextPane leftPane, JScrollPane leftScroll, JTextPane rightPane, JScrollPane rightScroll,
                List<Diff.Block> blocks) {
            this.leftPane = leftPane; this.leftScroll = leftScroll;
            this.rightPane = rightPane; this.rightScroll = rightScroll;
            java.util.List<Integer> lo = new java.util.ArrayList<>(), ro = new java.util.ArrayList<>();
            int l = 0, r = 0;
            for (Diff.Block b : blocks) {
                if (b.kind() != Diff.Kind.SAME) { lo.add(l); ro.add(r); }
                l += b.left().length();
                r += b.right().length();
            }
            leftOffsets = lo.stream().mapToInt(Integer::intValue).toArray();
            rightOffsets = ro.stream().mapToInt(Integer::intValue).toArray();
        }

        void previous() { step(-1); }
        void next() { step(1); }

        private void step(int delta) {
            int n = leftOffsets.length;
            if (n == 0) { page(delta); return; }
            current = current < 0 ? (delta > 0 ? 0 : n - 1) : ((current + delta + n) % n);
            scrollTo(leftPane, leftScroll, leftOffsets[current]);
            scrollTo(rightPane, rightScroll, rightOffsets[current]);
        }

        private void page(int delta) {
            for (JScrollPane scroll : new JScrollPane[]{leftScroll, rightScroll}) {
                JScrollBar bar = scroll.getVerticalScrollBar();
                bar.setValue(Math.max(0, bar.getValue() + delta * bar.getVisibleAmount()));
            }
        }

        /** An offset's view position is only known once the panes are laid out, so it is computed as the jump runs. */
        private static void scrollTo(JTextPane pane, JScrollPane scroll, int offset) {
            try {
                var rect = pane.modelToView2D(offset);
                if (rect == null) return;
                scroll.getVerticalScrollBar().setValue(Math.max(0, (int) rect.getY() - 20));
                scroll.getHorizontalScrollBar().setValue(Math.max(0, (int) rect.getX() - 20));
            } catch (BadLocationException ignore) {
                // the offsets came from the same text the document was filled with
            }
        }
    }

    /** One side: Text / Hex tabs with a wrap mark, the coloured text, and the length with step arrows beneath. */
    private JComponent side(byte[] data, JScrollPane scroll, Navigator nav) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setOpaque(false);
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Ui.PLAIN);
        tabs.addTab(Lang.t("Text", "Texto"), scroll);
        barfsuite.ui.HexView hex = new barfsuite.ui.HexView(false);
        hex.setData(data);
        tabs.addTab(Lang.t("Hex", "Hex"), hex);
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(tabs, BorderLayout.CENTER);
        p.add(head, BorderLayout.CENTER);
        JPanel foot = new JPanel(new BorderLayout());
        foot.setOpaque(false);
        foot.add(Ui.label(Lang.t("Length: ", "Tamanho: ") + String.format(Locale.ROOT, "%,d", data.length)), BorderLayout.WEST);
        JPanel arrows = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        arrows.setOpaque(false);
        arrows.add(barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.arrow(16, barfsuite.ui.Theme.ICON, 3), Lang.t("Previous difference", "Diferença anterior"), nav::previous));
        arrows.add(barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.arrow(16, barfsuite.ui.Theme.ICON, 0), Lang.t("Next difference", "Próxima diferença"), nav::next));
        foot.add(arrows, BorderLayout.EAST);
        p.add(foot, BorderLayout.SOUTH);
        return p;
    }

    private static void fill(JTextPane pane, List<Diff.Block> blocks, boolean leftSide) {
        StyledDocument doc = pane.getStyledDocument();
        try {
            for (Diff.Block b : blocks) {
                String text = leftSide ? b.left() : b.right();
                if (!text.isEmpty()) doc.insertString(doc.getLength(), text, attributes(b.kind()));
            }
        } catch (BadLocationException e) {
            // appending at the end of a document cannot be out of range
        }
        pane.setCaretPosition(0);
    }

    private static AttributeSet attributes(Diff.Kind kind) {
        if (kind == Diff.Kind.SAME) return null;
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setForeground(a, barfsuite.ui.Theme.TEXT);
        StyleConstants.setBackground(a, switch (kind) {
            case DELETED -> DELETED;
            case ADDED -> ADDED;
            default -> MODIFIED;
        });
        return a;
    }

    private static JComponent footer(JScrollPane left, JScrollPane right) {
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
        legend.setOpaque(false);
        legend.add(Ui.bold(Lang.t("Key:  ", "Legenda:  ")));
        legend.add(chip(Lang.t(" Modified ", " Modificado "), MODIFIED));
        legend.add(Ui.bold("  "));
        legend.add(chip(Lang.t(" Deleted ", " Excluído "), DELETED));
        legend.add(Ui.bold("  "));
        legend.add(chip(Lang.t(" Added ", " Adicionado "), ADDED));

        // Ticked, the right bar drives off the left bar's model, so one thumb
        // moves both panes together. Unticking hands its own model back, carrying
        // the current position over first: without that the pane keeps the synced
        // position while its thumb springs back to the top.
        BoundedRangeModel ownScroll = right.getVerticalScrollBar().getModel();
        JCheckBox sync = Ui.check("Sync views", "Sincronizar painéis", false);
        sync.addActionListener(e -> {
            JScrollBar bar = right.getVerticalScrollBar();
            if (sync.isSelected()) {
                bar.setModel(left.getVerticalScrollBar().getModel());
            } else {
                ownScroll.setValue(bar.getValue());
                bar.setModel(ownScroll);
            }
        });
        if (syncDefault()) sync.doClick();

        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(legend, BorderLayout.WEST);
        p.add(sync, BorderLayout.EAST);
        return p;
    }

    private static JLabel chip(String text, Color background) {
        JLabel l = Ui.bold(text);
        l.setOpaque(true);
        l.setBackground(background);
        l.setForeground(barfsuite.ui.Theme.TEXT);
        return l;
    }
}
