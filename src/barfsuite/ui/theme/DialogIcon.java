package barfsuite.ui.theme;

import barfsuite.ui.Theme;

import javax.swing.*;
import javax.swing.plaf.UIResource;
import java.awt.*;

/** Flat message-box marks: a filled circle with a glyph, in the colour of the message kind. */
public class DialogIcon implements Icon, UIResource {

    public enum Kind { INFO, QUESTION, WARNING, ERROR }

    private static final int SIZE = 36;
    private final Kind kind;

    public DialogIcon(Kind kind) { this.kind = kind; }

    @Override public int getIconWidth()  { return SIZE; }
    @Override public int getIconHeight() { return SIZE; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        barfsuite.ui.Theme.textSmoothing(g2);
        Color fill = switch (kind) {
            case INFO, QUESTION -> Theme.ACCENT;
            case WARNING -> Theme.WARN;
            case ERROR -> Theme.ERROR;
        };
        g2.setColor(fill);
        g2.fillOval(x, y, SIZE, SIZE);
        String glyph = switch (kind) {
            case INFO -> "i";
            case QUESTION -> "?";
            case WARNING, ERROR -> "!";
        };
        g2.setColor(glyphColour(kind));
        g2.setFont(new Font("Dialog", Font.BOLD, 20));
        FontMetrics fm = g2.getFontMetrics();
        int tx = x + (SIZE - fm.stringWidth(glyph)) / 2;
        int ty = y + (SIZE - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(glyph, tx, ty);
        g2.dispose();
    }

    /**
     * The glyph over the disc: white on the light theme's deep tones; in the
     * dark theme, where the disc is bright, the glyph goes dark so it reads -
     * except on the error red, where white keeps its alarm.
     */
    private static Color glyphColour(Kind kind) {
        if (!Theme.dark || kind == Kind.ERROR) return Color.WHITE;
        return Theme.ON_ACCENT;
    }
}
