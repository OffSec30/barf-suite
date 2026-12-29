package barfsuite.ui.theme;

import barfsuite.ui.Theme;

import javax.swing.*;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.basic.BasicSpinnerUI;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * The last of the stock Metal chrome, closed out in the suite's own language:
 * the etched scroll-pane outline, Metal's folder/leaf tree marks and bevelled
 * spinner arrows, and the file chooser's stray greys all redrawn flat. Called
 * once from {@code Theme.install()}, after the main sweep has had its say.
 */
public final class BarfKit {
    private BarfKit() {}

    public static void install(UIDefaults d) {
        // Metal draws an etched ridge around every scroll pane that does not
        // pick its own border; a hairline keeps the quiet surfaces quiet.
        d.put("ScrollPane.border", BorderFactory.createLineBorder(Theme.BORDER));
        // The same for titled groups: a hairline box instead of the etched one.
        d.put("TitledBorder.border", BorderFactory.createLineBorder(Theme.BORDER));
        // A row that stays selected while the pane loses focus keeps a wash of
        // the accent, so the selection never vanishes - it just goes quiet.
        d.put("List.selectionInactiveBackground", new ColorUIResource(wash(0x16)));
        d.put("Tree.selectionInactiveBackground", new ColorUIResource(wash(0x16)));
        // Tree node marks in the drawn, two-tone style of the rest of the icons.
        d.put("Tree.leafIcon", new NodeMark(NodeMark.PAGE));
        d.put("Tree.closedIcon", new NodeMark(NodeMark.FOLDER));
        d.put("Tree.openIcon", new NodeMark(NodeMark.FOLDER_OPEN));
        // Spinner arrows: flat chevrons on a quiet button, no bevels.
        d.put("SpinnerUI", FlatSpinnerUI.class.getName());
        // The file chooser rides the shared palette instead of Metal's defaults.
        d.put("FileChooser.background", new ColorUIResource(Theme.BG));
        d.put("FileChooser.foreground", new ColorUIResource(Theme.TEXT));
        d.put("FileChooser.selectionBackground", new ColorUIResource(Theme.ACCENT_LIGHT));
        d.put("FileChooser.selectionForeground", new ColorUIResource(Theme.TEXT));
    }

    /** The accent washed over the page at the given alpha. */
    private static Color wash(int alpha) {
        return new Color((Theme.ACCENT.getRed() * alpha + Theme.BG.getRed() * (255 - alpha)) / 255,
                (Theme.ACCENT.getGreen() * alpha + Theme.BG.getGreen() * (255 - alpha)) / 255,
                (Theme.ACCENT.getBlue() * alpha + Theme.BG.getBlue() * (255 - alpha)) / 255);
    }

    /** A drawn tree node mark: a page for leaves, a folder for groups. */
    private static final class NodeMark implements Icon, javax.swing.plaf.UIResource {
        static final int PAGE = 0, FOLDER = 1, FOLDER_OPEN = 2;

        private final int kind;

        NodeMark(int kind) { this.kind = kind; }

        @Override public int getIconWidth() { return 16; }
        @Override public int getIconHeight() { return 16; }

        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.translate(x, y);
            g2.setColor(Theme.MUTED);
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            if (kind == PAGE) {
                Path2D.Float p = new Path2D.Float();
                p.moveTo(4.6f, 1.6f);
                p.lineTo(9.4f, 1.6f);
                p.lineTo(11.6f, 3.8f);
                p.lineTo(11.6f, 14.4f);
                p.lineTo(4.6f, 14.4f);
                p.closePath();
                g2.draw(p);
                g2.draw(new Line2D.Float(6.2f, 6.2f, 10f, 6.2f));
                g2.setColor(Theme.ACCENT);
                g2.draw(new Line2D.Float(6.2f, 4.1f, 8f, 4.1f));
            } else {
                boolean open = kind == FOLDER_OPEN;
                Path2D.Float body = new Path2D.Float();
                body.moveTo(2.4f, open ? 5.2f : 4.4f);
                body.lineTo(2.4f, 13.4f);
                body.lineTo(13.6f, 13.4f);
                body.lineTo(13.6f, open ? 6.6f : 5.8f);
                g2.draw(body);
                Path2D.Float flap = new Path2D.Float();
                flap.moveTo(2.4f, 4.4f);
                flap.lineTo(5.6f, 4.4f);
                flap.lineTo(7f, 5.8f);
                if (open) {
                    flap.lineTo(13.6f, 5.8f);
                    flap.lineTo(14.8f, 4.4f);
                    flap.lineTo(11f, 4.4f);
                    flap.lineTo(9.8f, 3f);
                    flap.lineTo(6.6f, 3f);
                    flap.lineTo(5.6f, 4.4f);
                } else {
                    flap.lineTo(13.6f, 5.8f);
                }
                g2.draw(flap);
                g2.setColor(Theme.ACCENT);
                g2.fill(new RoundRectangle2D.Float(2.4f, 12.2f, 11.2f, 1.2f, 1.2f, 1.2f));
            }
            g2.dispose();
        }
    }

    /** Spinner arrows as flat chevrons on a quiet, hover-lit button. */
    public static final class FlatSpinnerUI extends BasicSpinnerUI {
        public static ComponentUI createUI(JComponent c) { return new FlatSpinnerUI(); }

        @Override protected Component createPreviousButton() {
            JButton b = chevron(true);
            installPreviousButtonListeners(b);
            return b;
        }

        @Override protected Component createNextButton() {
            JButton b = chevron(false);
            installNextButtonListeners(b);
            return b;
        }

        private JButton chevron(boolean up) {
            JButton b = new JButton() {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int w = getWidth(), h = getHeight();
                    if (getModel().isRollover() || getModel().isPressed()) {
                        g2.setColor(Theme.SURFACE_2);
                        g2.fill(new RoundRectangle2D.Float(0, 0, w - 1, h - 1, 4, 4));
                    }
                    g2.setColor(Theme.MUTED);
                    g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    Path2D.Float p = new Path2D.Float();
                    float cx = w / 2f, cy = h / 2f, dy = up ? -2f : 2f;
                    p.moveTo(cx - 3f, cy + dy);
                    p.lineTo(cx, cy - dy);
                    p.lineTo(cx + 3f, cy + dy);
                    g2.draw(p);
                    g2.dispose();
                }
            };
            b.setPreferredSize(new Dimension(16, 10));
            b.setFocusable(false);
            b.setBorder(BorderFactory.createEmptyBorder());
            b.setOpaque(false);
            b.setContentAreaFilled(false);
            return b;
        }
    }
}
