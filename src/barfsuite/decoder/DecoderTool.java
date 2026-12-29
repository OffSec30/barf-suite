package barfsuite.decoder;

import barfsuite.core.Bytes;
import barfsuite.core.Debug;
import barfsuite.core.SuiteContext;
import barfsuite.core.ToolModule;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * A vertical chain of stages. Each transform applied to a stage appends its
 * result below as a new stage, so a nested encoding is peeled one layer at a
 * time and every intermediate form stays on screen.
 */
public class DecoderTool implements ToolModule {

    private static final int CONTROL_WIDTH = 172 + Math.round(9.5f * Ui.fontGrowth());   // 191 at 13px, as measured
    private static final int RADIO_ROW = Ui.roomy(21);
    private static final int STAGE_HEIGHT = RADIO_ROW + 5 + 4 * Ui.tall(22) + 15;   // 129, or 140 at 13px

    private final JPanel root = new JPanel(new BorderLayout(0, 6));
    private final JPanel column = new JPanel();
    private final List<Stage> stages = new ArrayList<>();

    // While the first stage holds no data its editor is swapped for a friendly
    // hint; a click on the hint hands the pane back and focuses the editor.
    private final CardLayout inputCards = new CardLayout();
    private final JPanel inputArea = new JPanel(inputCards);
    private final JPanel inputHint = buildInputHint();

    /** Suppresses the editor and combo listeners while the chain is rebuilt. */
    private boolean updating;

    public DecoderTool() {
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        column.setOpaque(false);

        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        holder.add(column, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(holder);
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setBackground(barfsuite.ui.Theme.BG);
        scroll.getVerticalScrollBar().setUnitIncrement(25);

        // 20px under the tab strip, 10px at the sides, on the page colour.
        root.setBackground(barfsuite.ui.Theme.BG);
        root.setBorder(Ui.pad(20, 10, 10, 10));
        root.add(scroll, BorderLayout.CENTER);

        setData(new byte[0]);
    }

    @Override public String name() { return "decoder"; }

    @Override public Tab[] tabs() { return new Tab[]{ new Tab("decoder", root) }; }

    @Override public java.io.Serializable saveState() {
        if (stages.isEmpty()) return null;
        String input = stages.get(0).area.getText();
        return (input == null || input.isEmpty()) ? null : input;
    }

    @Override public void restoreState(java.io.Serializable state) {
        // Setting the first stage's text fires its listener, which re-runs the
        // whole decode pipeline.
        if (state instanceof String s && !stages.isEmpty()) stages.get(0).area.setText(s);
    }

    @Override public void init(SuiteContext ctx) {
        ctx.registerSink("decoder", (svc, req, resp, caption) -> {
            byte[] data = req != null ? req.raw() : resp != null ? resp.raw() : new byte[0];
            SwingUtilities.invokeLater(() -> setData(data));
        });
    }

    // ---- the empty first stage ----

    /** The friendly pane shown over the first stage's editor while it is empty. */
    private JPanel buildInputHint() {
        JPanel hint = barfsuite.ui.EmptyState.of(barfsuite.ui.EmptyState.art(0.4), 4,
                Lang.t("Nothing to decode yet", "Nada para decodificar ainda"),
                Lang.t("Click here and type, or paste data, to start decoding.",
                        "Clique aqui e digite, ou cole dados, para começar a decodificar."),
                Ui.em(280), barfsuite.ui.Theme.CONTENT);
        hint.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { showInputEditor(); }
        });
        return hint;
    }

    /** Hand the pane back to the editor and put the caret in it. */
    private void showInputEditor() {
        inputCards.show(inputArea, "editor");
        if (!stages.isEmpty()) stages.get(0).area.requestFocusInWindow();
    }

    /** Swap the first stage's editor for the hint while it holds no data. */
    private void updateHint() {
        if (stages.isEmpty()) return;
        Stage first = stages.get(0);
        boolean empty = first.area.getText().isEmpty();
        inputCards.show(inputArea, empty && !first.area.isFocusOwner() ? "hint" : "editor");
    }

    // ---- the chain ----

    /** Replace everything with a single stage holding these bytes. */
    private void setData(byte[] data) {
        stages.clear();
        Stage first = new Stage(true);
        first.data = data == null ? new byte[0] : data;
        chooseView(first);
        stages.add(first);
        render(first);
        relayout();
    }

    /**
     * Recompute every stage from the first editor downwards, adding the stage
     * a transform produces and dropping anything left over below the chain.
     */
    private void rerun() {
        Stage first = stages.get(0);
        first.data = read(first);
        int i = 0;
        while (i < stages.size()) {
            Stage s = stages.get(i);
            s.clearError();
            if (s.opKind == null) break;
            byte[] out;
            try {
                out = Transforms.apply(s.opKind, s.opName, s.data);
            } catch (Exception ex) {
                out = s.data;                    // malformed input leaves the data alone
                Debug.error("decoder transform '" + s.opName + "' failed", ex);
                s.showError(Lang.t("could not apply this operation", "não foi possível aplicar esta operação"), describe(ex));
            }
            Stage next;
            if (i + 1 < stages.size()) {
                next = stages.get(i + 1);
                next.data = out;
            } else {
                next = new Stage(false);
                next.data = out;
                chooseView(next);
                stages.add(next);
            }
            render(next);
            i++;
        }
        dropBelow(i);
        relayout();
    }

    private void apply(Stage s, String kind, String name) {
        s.opKind = kind;
        s.opName = name;
        dropBelow(stages.indexOf(s));
        rerun();
    }

    private void dropBelow(int index) {
        while (stages.size() > index + 1) stages.remove(stages.size() - 1);
    }

    private void relayout() {
        column.removeAll();
        for (Stage s : stages) column.add(s.panel);
        column.revalidate();
        column.repaint();
    }

    // ---- stage data and display ----

    private void render(Stage s) {
        boolean was = updating;
        updating = true;
        s.area.setText(s.hexView ? Transforms.spacedHex(s.data) : Bytes.str(s.data));
        s.area.setCaretPosition(0);
        updating = was;
        if (s.first) updateHint();
    }

    private byte[] read(Stage s) {
        return s.hexView ? Transforms.looseHex(s.area.getText()) : Bytes.bytes(s.area.getText());
    }

    /** Binary data is unreadable as text, so such a stage opens in hex. */
    private void chooseView(Stage s) {
        boolean binary = false;
        for (byte b : s.data) {
            int v = b & 0xff;
            if (v > 127 || v == 127 || (v < 32 && v != 9 && v != 10 && v != 13)) {
                binary = true;
                break;
            }
        }
        s.hexView = binary;
        boolean was = updating;
        updating = true;
        s.hex.setSelected(binary);
        s.text.setSelected(!binary);
        updating = was;
    }

    private void select(JComboBox<String> combo, String item) {
        boolean was = updating;
        updating = true;
        combo.setSelectedItem(item);
        updating = was;
    }

    private void reset(JComboBox<String> combo) {
        select(combo, combo.getItemAt(0));
    }

    private static String describe(Exception ex) {
        String m = ex.getMessage();
        if (m == null || m.isEmpty()) m = ex.getClass().getSimpleName();
        if (Character.isUpperCase(m.charAt(0))) m = Character.toLowerCase(m.charAt(0)) + m.substring(1);
        return m;
    }

    /**
     * The colour each transform is drawn in, in the dropdowns and on the stage
     * it produced.
     *
     * <p>Deliberate fixed colours, as RowHighlights.INK is: a categorical
     * palette (one hue per transform family, url red, html orange, base64
     * yellow, gzip rose...) that nothing in the theme stands for. Mapping
     * them onto the theme's semantic tokens (severity, error, accent) would
     * give the hues meanings they do not carry, so the historical colours
     * stay until a categorical palette token exists.
     */
    static Color opColour(String name) {
        if (name == null) return null;
        return switch (name.trim().toLowerCase()) {
            case "url" -> new Color(0xE0, 0x3C, 0x3C);
            case "html" -> new Color(0xE8, 0x82, 0x0C);
            case "base64" -> new Color(0xD4, 0xC2, 0x00);
            case "ascii hex" -> new Color(0x2E, 0xA0, 0x4A);
            case "hex" -> barfsuite.ui.Theme.CONTROL;
            case "octal" -> new Color(0x1F, 0x9E, 0xA8);
            case "binary" -> new Color(0xC0, 0x3C, 0xC0);
            case "gzip", "deflate", "brotli" -> new Color(0xE0, 0x7A, 0x7A);
            default -> null;
        };
    }

    /** Dropdown rows tinted by their transform's colour. */
    private static final class OpRenderer extends DefaultListCellRenderer {
    public static final long serialVersionUID = 3946015918033312578L;
        @Override public Component getListCellRendererComponent(JList<?> list, Object v, int i, boolean sel, boolean f) {
            super.getListCellRendererComponent(list, v, i, sel, f);
            Color c = opColour(String.valueOf(v));
            // missing token: a fixed light colour for text on the strong chip
            // hues; white is the only value that reads on all of them.
            if (c != null && !sel && i >= 0) { setOpaque(true); setBackground(c); setForeground(Color.WHITE); }
            return this;
        }
    }

    /** One link in the chain: the data, how it is shown, and what it feeds. */
    private final class Stage {

        final boolean first;
        byte[] data = new byte[0];
        boolean hexView;
        String opKind;
        String opName;

        final JTextArea area = Ui.undoable(new JTextArea());
        final JRadioButton text = Ui.radio("Text", "Texto", true);
        final JRadioButton hex = Ui.radio("Hex", "Hex", false);
        final JComboBox<String> decode = Ui.combo(Transforms.decodeItems());
        final JComboBox<String> encode = Ui.combo(Transforms.encodeItems());
        final JComboBox<String> hash = Ui.combo(Transforms.hashItems());
        final JButton smart = Ui.button("Smart decode", "Decodificação inteligente",
                "Detect the encoding and decode one layer", "Detecta a codificação e decodifica uma camada");
        final JLabel error = Ui.label(" ");
        final JPanel panel = new JPanel(new BorderLayout(10, 0));

        Stage(boolean first) {
            this.first = first;
            area.setFont(Ui.PLAIN);
            area.setLineWrap(true);
            area.setEditable(first);
            area.setBackground(barfsuite.ui.Theme.CONTENT);

            ButtonGroup group = new ButtonGroup();
            group.add(text);
            group.add(hex);

            error.setForeground(Ui.ERROR_RED);

            if (first) {
                area.getDocument().addDocumentListener(new DocumentListener() {
                    @Override public void insertUpdate(DocumentEvent e) { edited(); }
                    @Override public void removeUpdate(DocumentEvent e) { edited(); }
                    @Override public void changedUpdate(DocumentEvent e) { edited(); }
                });
                // The hint comes back when the empty editor is left.
                area.addFocusListener(new java.awt.event.FocusAdapter() {
                    @Override public void focusLost(java.awt.event.FocusEvent e) { updateHint(); }
                });
            }

            Runnable view = () -> {
                if (updating) return;
                data = read(this);               // read under the old view before switching
                hexView = hex.isSelected();
                render(this);
                if (first) rerun();
            };
            text.addActionListener(e -> view.run());
            hex.addActionListener(e -> view.run());

            decode.setRenderer(new OpRenderer());
            encode.setRenderer(new OpRenderer());
            decode.addActionListener(e -> chosen(decode, Transforms.DECODE, encode, hash));
            encode.addActionListener(e -> chosen(encode, Transforms.ENCODE, decode, hash));
            hash.addActionListener(e -> chosen(hash, Transforms.HASH, decode, encode));
            smart.addActionListener(e -> smartDecode());

            JScrollPane sp = Ui.scroll(area);
            sp.setPreferredSize(new Dimension(Ui.em(200), STAGE_HEIGHT));
            panel.setOpaque(false);
            panel.setBorder(Ui.pad(0, 0, 10, 0));
            // The pane keeps its own height; the controls beside it may run a line longer.
            JPanel paneTop = new JPanel(new BorderLayout());
            paneTop.setOpaque(false);
            // The first stage shows the empty-state hint instead of its editor
            // while there is no data; only one first stage exists at a time.
            if (first) {
                inputArea.removeAll();
                inputArea.add(sp, "editor");
                inputArea.add(inputHint, "hint");
            }
            paneTop.add(first ? inputArea : sp, BorderLayout.NORTH);
            panel.add(paneTop, BorderLayout.CENTER);
            panel.add(controls(), BorderLayout.EAST);
        }

        private JComponent controls() {
            JPanel p = new JPanel();
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            p.setOpaque(false);
            // Text at the left edge, Hex 50px in, the help mark 123px in; a 21px row.
            JPanel radios = new JPanel(null);
            radios.setOpaque(false);
            for (JRadioButton r : new JRadioButton[] { text, hex }) { r.setBorder(null); r.setOpaque(false); radios.add(r); }
            int g = Ui.fontGrowth();
            text.setBounds(0, 0, 50 + 3 * g, RADIO_ROW);
            hex.setBounds(50 + Math.round(3.5f * g), 0, 60 + 3 * g, RADIO_ROW);
            if (first) {
                JButton help = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.help(21, barfsuite.ui.Theme.TEXT), Lang.t("About Decoder", "Sobre o Decodificador"), () ->
                        JOptionPane.showMessageDialog(panel, Lang.t("Enter or paste data in the top pane, then select a decode, encode or hash operation.\n"
                                + "Each result opens in a new pane below, and the source text is highlighted in the pane above.",
                                "Digite ou cole dados no painel superior e selecione uma operação de decodificação, codificação ou hash.\n"
                                + "Cada resultado abre em um novo painel abaixo, e o texto de origem fica destacado no painel acima."), Lang.t("Decoder", "Decodificador"), JOptionPane.INFORMATION_MESSAGE));
                help.setBorder(null);
                help.setBounds(123 + 8 * g, 0, RADIO_ROW, RADIO_ROW);
                radios.add(help);
            }
            radios.setPreferredSize(new Dimension(CONTROL_WIDTH, RADIO_ROW));
            for (JComponent c : new JComponent[] { decode, encode, hash, smart }) {
                c.setPreferredSize(new Dimension(CONTROL_WIDTH, Ui.tall(22)));
            }
            p.add(fixed(radios));
            p.add(Box.createVerticalStrut(5));
            p.add(fixed(decode));
            p.add(Box.createVerticalStrut(5));
            p.add(fixed(encode));
            p.add(Box.createVerticalStrut(5));
            p.add(fixed(hash));
            p.add(Box.createVerticalStrut(5));
            p.add(fixed(smart));
            p.add(fixed(error));
            return p;
        }

        /** Pin a control to the column width so long names cannot widen it. */
        private JComponent fixed(JComponent c) {
            int h = c.getPreferredSize().height;
            c.setPreferredSize(new Dimension(CONTROL_WIDTH, h));
            c.setMaximumSize(new Dimension(CONTROL_WIDTH, h));
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            return c;
        }

        private void edited() {
            if (updating) return;
            updateHint();
            // the rerun rewrites the documents below, which Swing forbids
            // while a document event is still being delivered
            SwingUtilities.invokeLater(DecoderTool.this::rerun);
        }

        private void chosen(JComboBox<String> combo, String kind, JComboBox<String> a, JComboBox<String> b) {
            if (updating || combo.getSelectedIndex() <= 0) return;
            reset(a);
            reset(b);
            String name = (String) combo.getSelectedItem();
            apply(this, kind, name);
            // The combo returns to its prompt; the colour of the pane below says what was applied.
            reset(combo);
            Color c = opColour(name);
            if (c != null) area.setBackground(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
        }

        private void smartDecode() {
            if (updating) return;
            String guess = Transforms.guess(data);
            if (guess == null) {
                showError(Lang.t("no encoding recognised", "nenhuma codificação reconhecida"));
                return;
            }
            select(decode, guess);
            reset(encode);
            reset(hash);
            apply(this, Transforms.DECODE, guess);
        }

        void showError(String message) {
            showError(message, null);
        }

        /** A friendly inline error; the technical reason lives in its tooltip. */
        void showError(String message, String detail) {
            error.setText(message);
            error.setToolTipText(detail == null ? message : message + " - " + detail);
        }

        void clearError() {
            error.setText(" ");
            error.setToolTipText(null);
        }
    }

    // ── Agent bridge: the transforms as pure functions, no UI ──

    /** The decode menu names, trimmed: apply() takes the bare name, not the menu label. */
    public static List<String> agentDecodeItems() {
        return java.util.Arrays.stream(Transforms.decodeItems()).map(String::trim).toList();
    }

    /** The encode menu names, trimmed the same way. */
    public static List<String> agentEncodeItems() {
        return java.util.Arrays.stream(Transforms.encodeItems()).map(String::trim).toList();
    }

    /** The hash menu names, trimmed the same way. */
    public static List<String> agentHashItems() {
        return java.util.Arrays.stream(Transforms.hashItems()).map(String::trim).toList();
    }

    /** Apply one transform: kind is "decode", "encode" or "hash", named as in the menus. */
    public static byte[] agentApply(String kind, String name, byte[] data) throws Exception {
        return Transforms.apply(kind, name, data);
    }

    /** The best single decode worth trying, or null when nothing is recognised. */
    public static String agentGuess(byte[] data) { return Transforms.guess(data); }
}
