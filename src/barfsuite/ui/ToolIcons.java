package barfsuite.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;

/** Small two-tone glyphs for the top-right tool strip, drawn so they need no files. */
final class ToolIcons {
    private ToolIcons() {}

    private static final int SZ = 18;

    private interface Draw { void paint(Graphics2D g); }

    private static Icon make(Draw d) { return make(d, null); }

    /** The strokes in the text colour, with one small detail picked out in the accent. */
    private static Icon make(Draw d, Draw detail) {
        BufferedImage img = new BufferedImage(SZ, SZ, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(Theme.TEXT);
        g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        d.paint(g);
        if (detail != null) {
            g.setColor(Theme.ACCENT);
            detail.paint(g);
        }
        g.dispose();
        return new ImageIcon(img);
    }

    /** A globe: a circle with a narrow meridian and the equator, their crossing marked. */
    static Icon browser() {
        return make(g -> {
            g.draw(new java.awt.geom.Ellipse2D.Double(1, 1, 16, 16));
            g.draw(new java.awt.geom.Ellipse2D.Double(5.5, 1, 7, 16));
            g.draw(new java.awt.geom.Line2D.Double(1, 9, 17, 9));
        }, g -> g.fill(new java.awt.geom.Ellipse2D.Double(7.4, 7.4, 3.2, 3.2)));
    }

    /** A console prompt: a chevron with its cursor underscore in the accent. */
    static Icon console() {
        return make(g -> {
            g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            java.awt.geom.Path2D p = new java.awt.geom.Path2D.Double();
            p.moveTo(2, 4); p.lineTo(8, 9); p.lineTo(2, 14);
            g.draw(p);
        }, g -> {
            g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new java.awt.geom.Line2D.Double(10, 14.5, 16, 14.5));
        });
    }

    /** A magnifier, a glint in its lens. */
    static Icon search() {
        return make(g -> {
            g.draw(new java.awt.geom.Ellipse2D.Double(2, 2, 10, 10));
            g.draw(new java.awt.geom.Line2D.Double(11, 11, 16, 16));
        }, g -> g.fill(new java.awt.geom.Ellipse2D.Double(4.4, 4.4, 2.6, 2.6)));
    }

    /** An information mark: a circle with a dot and a stem. */
    static Icon info() {
        return make(g -> {
            g.draw(new java.awt.geom.Ellipse2D.Double(1, 1, 16, 16));
            g.fill(new java.awt.geom.Ellipse2D.Double(8.1, 4.6, 1.8, 1.8));
            g.draw(new java.awt.geom.Line2D.Double(9, 8.3, 9, 13));
        });
    }

    /** The settings cog, its hub picked out in the accent. */
    static Icon gear() {
        Icon cog = Glyphs.gear(SZ, Theme.TEXT);
        return make(g -> cog.paintIcon(null, g, 0, 0),
                g -> g.fill(new java.awt.geom.Ellipse2D.Double(7.4, 7.4, 3.2, 3.2)));
    }
}
