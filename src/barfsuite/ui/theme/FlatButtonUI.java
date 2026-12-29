package barfsuite.ui.theme;

import barfsuite.ui.Theme;

import javax.swing.*;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.UIResource;
import javax.swing.plaf.basic.BasicButtonUI;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/**
 * Flat rounded buttons in the Barf language. The default is a quiet grey pill
 * that darkens on hover and press; a button marked with {@link Theme#PRIMARY}
 * is filled with the accent and reads as the main action of its panel, and
 * under the pointer or the keyboard it lights a glow ring just inside its
 * edge. A button marked with {@link #OUTLINED} is a ghost: nothing but a
 * hairline over the panel it sits on, filled in when the pointer reaches it.
 * Toggle buttons use the same shape and show their on state with the accent
 * fill.
 */
public class FlatButtonUI extends BasicButtonUI {

    private static final FlatButtonUI INSTANCE = new FlatButtonUI();

    /** Client property: Boolean.TRUE draws the button as a ghost, a hairline over its panel. */
    public static final String OUTLINED = "barfsuite.button.outlined";

    public static ComponentUI createUI(JComponent c) { return INSTANCE; }

    @Override protected void installDefaults(AbstractButton b) {
        super.installDefaults(b);
        b.setRolloverEnabled(true);
        b.setOpaque(false);
        b.setFocusPainted(false);
    }

    @Override public void paint(Graphics g, JComponent c) {
        AbstractButton b = (AbstractButton) c;
        ButtonModel m = b.getModel();
        boolean primary = Boolean.TRUE.equals(b.getClientProperty(Theme.PRIMARY))
                || (b instanceof JToggleButton && m.isSelected());
        boolean custom = b.isBackgroundSet() && !(b.getBackground() instanceof UIResource);
        // The quiet one of a pair: a ghost that shows its panel through a hairline.
        boolean outlined = Boolean.TRUE.equals(b.getClientProperty(OUTLINED));
        // The pill arc: the suite's radius, raised so an ordinary button rounds
        // like a pill (kept inside the bounds, since a RoundRectangle2D arc
        // wider than its rectangle does not paint).
        int arc = Math.min(Theme.RADIUS * 6, Math.min(c.getWidth(), c.getHeight()));

        if (b.isContentAreaFilled()) {
            Color fill;
            boolean ring = false;
            if (outlined && m.isEnabled()) {
                // A ghost is nothing but its outline; hover fills it with the
                // raised surface, press with the deeper one.
                fill = m.isPressed() ? Theme.SURFACE_3 : m.isRollover() ? Theme.SURFACE_2 : null;
            } else if (custom) {
                fill = b.getBackground();
            } else if (!m.isEnabled()) {
                // A disabled button goes white with its outline kept; a disabled
                // primary button goes flat grey, as in the reference.
                fill = primary ? Theme.BORDER : Theme.CONTENT;
            } else if (primary) {
                fill = m.isPressed() ? Theme.ACCENT_DARK : Theme.ACCENT;
                // Hover and press light the glow ring around the fill.
                ring = m.isRollover() || m.isArmed();
            } else {
                fill = m.isPressed() ? Theme.SURFACE_3 : m.isRollover() ? Theme.SURFACE_2 : Theme.SURFACE;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            if (fill != null) {
                g2.setColor(fill);
                g2.fill(new RoundRectangle2D.Float(0, 0, c.getWidth(), c.getHeight(), arc, arc));
            }
            if (outlined || (!primary && !custom)) {
                g2.setColor(Theme.BUTTON_BORDER);
                g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, c.getWidth() - 1, c.getHeight() - 1, arc, arc));
            }
            if (ring) {
                // The glow: a 1px ring kept just inside the edge, so nothing clips.
                g2.setColor(Theme.GLOW);
                g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, c.getWidth() - 1, c.getHeight() - 1, arc, arc));
            }
            g2.dispose();
        }
        super.paint(g, c);
    }

    @Override protected void paintText(Graphics g, AbstractButton b, Rectangle r, String text) {
        ButtonModel m = b.getModel();
        boolean primary = Boolean.TRUE.equals(b.getClientProperty(Theme.PRIMARY))
                || (b instanceof JToggleButton && m.isSelected());
        // On the accent fill the label takes the on-accent colour: dark over the
        // bright green of the dark theme, dark warm brown over the light orange.
        Color fg = !m.isEnabled() ? Theme.DISABLED_TEXT : primary ? Theme.ON_ACCENT : b.getForeground();
        Graphics2D g2 = (Graphics2D) g.create();
        barfsuite.ui.Theme.textSmoothing(g2);
        FontMetrics fm = g2.getFontMetrics(b.getFont());
        int mnemonic = b.getDisplayedMnemonicIndex();
        g2.setColor(fg);
        javax.swing.plaf.basic.BasicGraphicsUtils.drawStringUnderlineCharAt(b, g2, text, mnemonic,
                r.x + getTextShiftOffset(), r.y + fm.getAscent() + getTextShiftOffset());
        g2.dispose();
    }

    @Override protected void paintButtonPressed(Graphics g, AbstractButton b) {}
    @Override protected void paintFocus(Graphics g, AbstractButton b, Rectangle v, Rectangle t, Rectangle i) {}
}
