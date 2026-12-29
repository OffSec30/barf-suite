package barfsuite.agent.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * The agent UI's stroke icons, drawn as vector paths (24-grid, 1.6px stroke,
 * monochrome, inherits currentColor). Each glyph
 * is a {@code Draw} painted into a buffered image with a given colour, the
 * same {@code ToolIcons.make(Draw)} pattern the suite's top strip uses.
 *
 * <p>Everything is monochrome and painted with the colour handed in, so a
 * glyph reads as accent, danger or muted purely by the stroke it is drawn in.
 */
public final class AgentIcons {
    private AgentIcons() {}

    private interface Draw { void paint(Graphics2D g); }

    private static Icon make(int size, Color color, Draw d) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(color);
        // The 24-grid of the SVG originals scales down to the pixel size asked.
        // The stroke is set AFTER the scale, in grid units, so the DEVICE width
        // stays ~1.6px at every size - set before, a 13px icon drew 0.54px
        // ghost-thin strokes (the CTM scales the stroke too).
        double k = size / 24.0;
        g.scale(k, k);
        g.setStroke(new BasicStroke((float) (1.6 / k), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        d.paint(g);
        g.dispose();
        return new ImageIcon(img);
    }

    /** Convenience: an icon by name, for rows configured by data. */
    public static Icon byName(String name, int size, Color c) {
        return switch (name) {
            case "agent" -> agent(size, c);
            case "send" -> send(size, c);
            case "steer" -> steer(size, c);
            case "stop" -> stop(size, c);
            case "skull" -> skull(size, c);
            case "shield" -> shield(size, c);
            case "zap" -> zap(size, c);
            case "bolt" -> bolt(size, c);
            case "gear" -> gear(size, c);
            case "flow" -> flow(size, c);
            case "flag" -> flag(size, c);
            case "browser" -> browser(size, c);
            case "replay" -> replay(size, c);
            case "intercept" -> intercept(size, c);
            case "memory" -> memory(size, c);
            case "skill" -> skill(size, c);
            case "rag" -> rag(size, c);
            case "subagent" -> subagent(size, c);
            case "chevron" -> chevron(size, c);
            case "dot" -> dot(size, c);
            case "plus" -> plus(size, c);
            case "search" -> search(size, c);
            case "star" -> star(size, c);
            case "trash" -> trash(size, c);
            case "pencil" -> pencil(size, c);
            case "check" -> check(size, c);
            case "x" -> x(size, c);
            case "alert" -> alert(size, c);
            case "help" -> help(size, c);
            case "clock" -> clock(size, c);
            default -> dot(size, c);
        };
    }

    /**
     * The agent mark: a hexagonal shell with a reticle of four ticks and a
     * filled core: the skull glyph, drawn here in one colour.
     */
    public static Icon agent(int size, Color c) {
        return make(size, c, g -> {
            Path2D hex = new Path2D.Double();
            hex.moveTo(14.5, 2.75);
            hex.lineTo(9.5, 2.75);
            hex.lineTo(3.4, 7.4);
            hex.lineTo(3.4, 16.6);
            hex.lineTo(9.5, 21.25);
            hex.lineTo(14.5, 21.25);
            hex.lineTo(20.6, 16.6);
            hex.lineTo(20.6, 7.4);
            hex.closePath();
            g.draw(hex);
            g.draw(new Line2D.Double(12, 5.4, 12, 8.5));
            g.draw(new Line2D.Double(12, 15.5, 12, 18.6));
            g.draw(new Line2D.Double(5.4, 12, 8.5, 12));
            g.draw(new Line2D.Double(15.5, 12, 18.6, 12));
            g.fill(new Ellipse2D.Double(10.3, 10.3, 3.4, 3.4));
        });
    }

    /** Send: the arrow up the dock presses. */
    public static Icon send(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(12, 19, 12, 5));
            Path2D head = new Path2D.Double();
            head.moveTo(6, 11);
            head.lineTo(12, 5);
            head.lineTo(18, 11);
            g.draw(head);
        });
    }

    /** Steer: ↪ - inject guidance into the running turn. */
    public static Icon steer(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(4, 6, 4, 12));
            Path2D p = new Path2D.Double();
            p.moveTo(4, 12);
            p.lineTo(12, 12);
            g.draw(p);
            Path2D head = new Path2D.Double();
            head.moveTo(9, 8.5);
            head.lineTo(13, 12);
            head.lineTo(9, 15.5);
            g.draw(head);
            g.draw(new Line2D.Double(13, 18, 18, 18));
        });
    }

    /** Stop: the square of "parar". */
    public static Icon stop(int size, Color c) {
        return make(size, c, g ->
                g.draw(new RoundRectangle2D.Float(6, 6, 12, 12, 3, 3)));
    }

    /** Skull: the Acesso Total - #OwnaEles mark. */
    public static Icon skull(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(7.6, 10.6, 2.8, 2.8));
            g.draw(new Ellipse2D.Double(13.6, 10.6, 2.8, 2.8));
            Path2D p = new Path2D.Double();
            p.moveTo(12, 3);
            p.append(new Arc2D.Double(4, 3, 16, 16, 90, 90, Arc2D.OPEN), true);
            p.quadTo(4, 16.5, 7, 17.1);
            p.lineTo(7, 20);
            p.quadTo(7, 21, 8, 21);
            p.lineTo(16, 21);
            p.quadTo(17, 21, 17, 20);
            p.lineTo(17, 17.1);
            p.quadTo(20, 16.5, 20, 11);
            p.append(new Arc2D.Double(4, 3, 16, 16, 0, 90, Arc2D.OPEN), true);
            p.closePath();
            g.draw(p);
            g.draw(new Line2D.Double(10, 21, 10, 19));
            g.draw(new Line2D.Double(14, 21, 14, 19));
        });
    }

    /** Shield: Seguro - everything asks first. */
    public static Icon shield(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(12, 3);
            p.lineTo(19, 6);
            p.lineTo(19, 11);
            p.curveTo(19, 15.5, 16, 19.5, 12, 21);
            p.curveTo(8, 19.5, 5, 15.5, 5, 11);
            p.lineTo(5, 6);
            p.closePath();
            g.draw(p);
        });
    }

    /** Zap: Operacional / the ⚡ Agente toggle. */
    public static Icon zap(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(13, 2);
            p.lineTo(4, 14);
            p.lineTo(10, 14);
            p.lineTo(9, 22);
            p.lineTo(18, 10);
            p.lineTo(12, 10);
            p.lineTo(13, 2);
            g.draw(p);
        });
    }

    /** Bolt: the ⚡ badge on agent missions (small, solid). */
    public static Icon bolt(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(13, 2);
            p.lineTo(4, 14);
            p.lineTo(10, 14);
            p.lineTo(9, 22);
            p.lineTo(18, 10);
            p.lineTo(12, 10);
            p.lineTo(13, 2);
            p.closePath();
            g.fill(p);
        });
    }

    /** Gear: settings. */
    public static Icon gear(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(9, 9, 6, 6));
            // Eight teeth at the rim.
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * i / 4.0;
                double x1 = 12 + 8.2 * Math.cos(a), y1 = 12 + 8.2 * Math.sin(a);
                double x2 = 12 + 10.5 * Math.cos(a), y2 = 12 + 10.5 * Math.sin(a);
                g.draw(new Line2D.Double(x1, y1, x2, y2));
            }
        });
    }

    /** Flow: the traffic graph - a node with two branches. */
    public static Icon flow(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(3, 10, 4, 4));
            g.draw(new Ellipse2D.Double(17, 3, 4, 4));
            g.draw(new Ellipse2D.Double(17, 17, 4, 4));
            g.draw(new Line2D.Double(7, 12, 12, 12));
            g.draw(new Line2D.Double(12, 12, 12, 5));
            g.draw(new Line2D.Double(12, 5, 17, 5));
            g.draw(new Line2D.Double(12, 12, 12, 19));
            g.draw(new Line2D.Double(12, 19, 17, 19));
        });
    }

    /** Flag: a finding signalled on a flow. */
    public static Icon flag(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(6, 21, 6, 4));
            Path2D p = new Path2D.Double();
            p.moveTo(6, 4);
            p.lineTo(18, 8);
            p.lineTo(6, 12);
            p.closePath();
            g.draw(p);
        });
    }

    /** Browser: a globe. */
    public static Icon browser(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(3, 3, 18, 18));
            g.draw(new Line2D.Double(3, 12, 21, 12));
            Path2D l = new Path2D.Double();
            l.moveTo(12, 3);
            l.curveTo(15.4, 7, 15.4, 17, 12, 21);
            g.draw(l);
            Path2D r = new Path2D.Double();
            r.moveTo(12, 3);
            r.curveTo(8.6, 7, 8.6, 17, 12, 21);
            g.draw(r);
        });
    }

    /** Replay: repeat arrows. */
    public static Icon replay(int size, Color c) {
        return make(size, c, g -> {
            Path2D a1 = new Path2D.Double();
            a1.moveTo(17, 2);
            a1.lineTo(21, 6);
            a1.lineTo(17, 10);
            g.draw(a1);
            Path2D top = new Path2D.Double();
            top.moveTo(3, 11);
            top.lineTo(3, 10);
            top.curveTo(3, 7.2, 5.2, 5, 8, 5);
            top.lineTo(21, 5);
            g.draw(top);
            Path2D a2 = new Path2D.Double();
            a2.moveTo(7, 22);
            a2.lineTo(3, 18);
            a2.lineTo(7, 14);
            g.draw(a2);
            Path2D bottom = new Path2D.Double();
            bottom.moveTo(21, 13);
            bottom.lineTo(21, 14);
            bottom.curveTo(21, 16.8, 18.8, 19, 16, 19);
            bottom.lineTo(3, 19);
            g.draw(bottom);
        });
    }

    /** Intercept: crosshair - armed interception. */
    public static Icon intercept(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(3, 3, 18, 18));
            g.draw(new Line2D.Double(12, 3, 12, 7));
            g.draw(new Line2D.Double(12, 17, 12, 21));
            g.draw(new Line2D.Double(3, 12, 7, 12));
            g.draw(new Line2D.Double(17, 12, 21, 12));
            g.fill(new Ellipse2D.Double(10.6, 10.6, 2.8, 2.8));
        });
    }

    /** Memory: the workspace brain - a jar with a node inside. */
    public static Icon memory(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(8, 3, 16, 3));
            g.draw(new Line2D.Double(8, 3, 8, 6));
            g.draw(new Line2D.Double(16, 3, 16, 6));
            Path2D p = new Path2D.Double();
            p.moveTo(6, 6);
            p.lineTo(18, 6);
            p.lineTo(18, 18);
            p.curveTo(18, 20.2, 15.8, 21.5, 12, 21.5);
            p.curveTo(8.2, 21.5, 6, 20.2, 6, 18);
            p.closePath();
            g.draw(p);
            g.draw(new Ellipse2D.Double(9.6, 10.6, 4.8, 4.8));
        });
    }

    /** Skill: a book of playbooks and skills. */
    public static Icon skill(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(4, 5);
            p.curveTo(4, 3.9, 4.9, 3, 6, 3);
            p.lineTo(20, 3);
            p.lineTo(20, 19);
            p.lineTo(6, 19);
            p.curveTo(4.9, 19, 4, 19.9, 4, 21);
            p.closePath();
            g.draw(p);
            Path2D spine = new Path2D.Double();
            spine.moveTo(4, 19);
            spine.curveTo(4, 17.9, 4.9, 17, 6, 17);
            spine.lineTo(20, 17);
            g.draw(spine);
        });
    }

    /** Rag: the retrieval CPU - a chip with a core. */
    public static Icon rag(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new RoundRectangle2D.Float(6, 6, 12, 12, 3, 3));
            for (int i = 0; i < 4; i++) {
                g.draw(new Line2D.Double(9 + i * 2, 2, 9 + i * 2, 6));
                g.draw(new Line2D.Double(9 + i * 2, 18, 9 + i * 2, 22));
            }
            for (int i = 0; i < 4; i++) {
                g.draw(new Line2D.Double(2, 9 + i * 2, 6, 9 + i * 2));
                g.draw(new Line2D.Double(18, 9 + i * 2, 22, 9 + i * 2));
            }
        });
    }

    /** Subagent: two bots and a link. */
    public static Icon subagent(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(3.7, 3.7, 5.6, 5.6));
            g.draw(new Ellipse2D.Double(15.1, 6.6, 4.8, 4.8));
            g.draw(new Ellipse2D.Double(7.1, 15.1, 4.8, 4.8));
            g.draw(new Line2D.Double(9.2, 7, 15.2, 8.6));
            g.draw(new Line2D.Double(8.7, 8.6, 9.2, 15.2));
            g.draw(new Line2D.Double(15.3, 10.9, 11.1, 15.9));
        });
    }

    /** Chevron: the collapse mark (points right; rotate via a wrapper when open). */
    public static Icon chevron(int size, Color c) { return chevronRight(size, c); }

    public static Icon chevronRight(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(9, 6);
            p.lineTo(15, 12);
            p.lineTo(9, 18);
            g.draw(p);
        });
    }

    public static Icon chevronDown(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(6, 9);
            p.lineTo(12, 15);
            p.lineTo(18, 9);
            g.draw(p);
        });
    }

    public static Icon chevronUp(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(6, 15);
            p.lineTo(12, 9);
            p.lineTo(18, 15);
            g.draw(p);
        });
    }

    /** Dot: a filled disc (the "selected" mark in popovers). */
    public static Icon dot(int size, Color c) {
        return make(size, c, g -> {
            g.setColor(c);
            g.fill(new Ellipse2D.Double(8, 8, 8, 8));
        });
    }

    // ---- sidebar + cards extras ------------------------------------------------------------

    public static Icon plus(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(12, 5, 12, 19));
            g.draw(new Line2D.Double(5, 12, 19, 12));
        });
    }

    public static Icon search(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(4, 4, 14, 14));
            g.draw(new Line2D.Double(20, 20, 15.2, 15.2));
        });
    }

    public static Icon star(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(12, 2);
            p.lineTo(15.09, 8.26);
            p.lineTo(22, 9.27);
            p.lineTo(17, 14.14);
            p.lineTo(18.18, 21.02);
            p.lineTo(12, 17.77);
            p.lineTo(5.82, 21.02);
            p.lineTo(7, 14.14);
            p.lineTo(2, 9.27);
            p.lineTo(8.91, 8.26);
            p.closePath();
            g.draw(p);
        });
    }

    /** A filled star (favourites). */
    public static Icon starFill(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(12, 2);
            p.lineTo(15.09, 8.26);
            p.lineTo(22, 9.27);
            p.lineTo(17, 14.14);
            p.lineTo(18.18, 21.02);
            p.lineTo(12, 17.77);
            p.lineTo(5.82, 21.02);
            p.lineTo(7, 14.14);
            p.lineTo(2, 9.27);
            p.lineTo(8.91, 8.26);
            p.closePath();
            g.fill(p);
        });
    }

    public static Icon trash(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(4, 7, 20, 7));
            Path2D lid = new Path2D.Double();
            lid.moveTo(9, 7);
            lid.lineTo(9, 5);
            lid.quadTo(9, 4, 10, 4);
            lid.lineTo(14, 4);
            lid.quadTo(15, 4, 15, 5);
            lid.lineTo(15, 7);
            g.draw(lid);
            Path2D body = new Path2D.Double();
            body.moveTo(6, 7);
            body.lineTo(7, 20);
            body.quadTo(7, 21, 8, 21);
            body.lineTo(16, 21);
            body.quadTo(17, 21, 17, 20);
            body.lineTo(18, 7);
            g.draw(body);
            g.draw(new Line2D.Double(10, 11, 10, 17));
            g.draw(new Line2D.Double(14, 11, 14, 17));
        });
    }

    public static Icon pencil(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(17, 3);
            p.curveTo(18.6, 1.4, 21.1, 3.9, 19.5, 5.5);
            p.lineTo(7.5, 17.5);
            p.lineTo(3, 18);
            p.lineTo(3.5, 13.5);
            p.closePath();
            g.draw(p);
        });
    }

    public static Icon check(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(4, 12.5);
            p.lineTo(9, 17.5);
            p.lineTo(20, 6.5);
            g.draw(p);
        });
    }

    public static Icon x(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(6, 6, 18, 18));
            g.draw(new Line2D.Double(18, 6, 6, 18));
        });
    }

    /** Alert: the warning triangle. */
    public static Icon alert(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(12, 4);
            p.lineTo(2.5, 20);
            p.lineTo(21.5, 20);
            p.closePath();
            g.draw(p);
            g.draw(new Line2D.Double(12, 10, 12, 14));
            g.draw(new Line2D.Double(12, 17, 12, 17.5));
        });
    }

    /** Help: the question circle. */
    public static Icon help(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(3, 3, 18, 18));
            Path2D q = new Path2D.Double();
            q.moveTo(9.6, 9.2);
            q.curveTo(10.4, 7.4, 13.9, 7.8, 14.5, 9.9);
            q.curveTo(15, 11.8, 12, 12.1, 12, 13.5);
            g.draw(q);
            g.draw(new Line2D.Double(12, 16.8, 12.1, 16.8));
        });
    }

    public static Icon clock(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Ellipse2D.Double(3, 3, 18, 18));
            g.draw(new Line2D.Double(12, 7, 12, 12));
            g.draw(new Line2D.Double(12, 12, 15, 14));
        });
    }

    public static Icon book(int size, Color c) {
        return skill(size, c);
    }

    /** Folder (closed) - the missions-sidebar grouping glyph. */
    public static Icon folder(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(3, 7.5);
            p.quadTo(3, 5.5, 5, 5.5);
            p.lineTo(9.2, 5.5);
            p.lineTo(11.2, 8);
            p.lineTo(19, 8);
            p.quadTo(21, 8, 21, 10);
            p.lineTo(21, 17.5);
            p.quadTo(21, 19.5, 19, 19.5);
            p.lineTo(5, 19.5);
            p.quadTo(3, 19.5, 3, 17.5);
            p.closePath();
            g.draw(p);
        });
    }

    /** Folder with a plus - "nova pasta". */
    public static Icon folderPlus(int size, Color c) {
        return make(size, c, g -> {
            Path2D p = new Path2D.Double();
            p.moveTo(3, 7.5);
            p.quadTo(3, 5.5, 5, 5.5);
            p.lineTo(9.2, 5.5);
            p.lineTo(11.2, 8);
            p.lineTo(19, 8);
            p.quadTo(21, 8, 21, 10);
            p.lineTo(21, 17.5);
            p.quadTo(21, 19.5, 19, 19.5);
            p.lineTo(5, 19.5);
            p.quadTo(3, 19.5, 3, 17.5);
            p.closePath();
            g.draw(p);
            g.draw(new Line2D.Double(12, 11, 12, 16));
            g.draw(new Line2D.Double(9.5, 13.5, 14.5, 13.5));
        });
    }

    /** Broom - "limpar chat". */
    public static Icon broom(int size, Color c) {
        return make(size, c, g -> {
            g.draw(new Line2D.Double(20.5, 3.5, 13.2, 10.8)); // handle
            Path2D head = new Path2D.Double();
            head.moveTo(12.4, 10.2);
            head.lineTo(15.4, 13.2);
            head.lineTo(13.6, 19.4);
            head.quadTo(10, 20.6, 7.2, 18);
            head.lineTo(10.4, 11.2);
            head.closePath();
            g.draw(head);
            g.draw(new Line2D.Double(11.6, 14.4, 10.2, 17.2)); // bristles
            g.draw(new Line2D.Double(13.4, 14.8, 12.6, 17.4));
        });
    }
}
