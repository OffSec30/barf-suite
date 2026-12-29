package barfsuite.ui;

import barfsuite.agent.ui.AgentIcons;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/**
 * The glyph on each tool's tab, drawn so no file is needed. Every tool of the
 * strip carries its own mark in the Barf two-tone: the body stroked in the
 * muted colour with one small detail picked out in the accent. The agent
 * console's drawn icons ({@code AgentIcons}) are reused where one fits; the
 * rest are drawn here on the same 24-grid, in the same 1.6px line.
 *
 * <p>Icons are rasterised once per tool name and size and cached. Like the
 * other drawn icons of the suite they bake the palette they were drawn in;
 * a theme change relaunches the app, so the cache never outlives its colours.
 */
public final class TabGlyphs {
    private TabGlyphs() {}

    /** Painted on the 24-grid the line icons share (the icon is {@code size} pixels). */
    private interface Detail { void paint(Graphics2D g); }

    private static final Map<String, Icon> CACHE = new HashMap<>();

    /**
     * The glyph of a tool tab - {@code proxy}, {@code target}, {@code intruder}
     * and the rest - at the pixel size asked. A name the registry does not
     * know (an extension's tool, say) gets a plain dot.
     */
    public static Icon glyph(String toolName, int size) {
        String key = toolName + "@" + size;
        synchronized (CACHE) {
            Icon hit = CACHE.get(key);
            if (hit != null) return hit;
            Icon made = draw(toolName, size);
            CACHE.put(key, made);
            return made;
        }
    }

    private static Icon draw(String toolName, int size) {
        return switch (toolName == null ? "" : toolName) {
            // The armed crosshair of interception, its pin in the accent.
            case "proxy" -> twoTone(size, AgentIcons.intercept(size, Theme.MUTED),
                    g -> g.fill(new Ellipse2D.Double(10.6, 10.6, 2.8, 2.8)));
            // The globe, the crossing of its meridian and equator marked.
            case "target" -> twoTone(size, AgentIcons.browser(size, Theme.MUTED),
                    g -> g.fill(new Ellipse2D.Double(10.9, 10.9, 2.2, 2.2)));
            // The bolt, tipped with the accent.
            case "intruder" -> twoTone(size, AgentIcons.zap(size, Theme.MUTED),
                    g -> g.fill(new Ellipse2D.Double(11.7, 0.7, 2.6, 2.6)));
            // The repeat arrows, the forward head picked out.
            case "repeater" -> twoTone(size, AgentIcons.replay(size, Theme.MUTED),
                    g -> g.draw(polyline(17, 2, 21, 6, 17, 10)));
            // The magnifier, a glint in the lens.
            case "discover" -> twoTone(size, AgentIcons.search(size, Theme.MUTED),
                    g -> g.fill(new Ellipse2D.Double(6.1, 6.1, 3, 3)));
            // The flag, its cloth filled.
            case "engagement" -> twoTone(size, AgentIcons.flag(size, Theme.MUTED),
                    g -> g.fill(flagCloth()));
            // The flow graph, its source node filled.
            case "collaborator" -> twoTone(size, AgentIcons.flow(size, Theme.MUTED),
                    g -> g.fill(new Ellipse2D.Double(3, 10, 4, 4)));
            // The shield, checked in the accent.
            case "scanner" -> twoTone(size, AgentIcons.shield(size, Theme.MUTED),
                    g -> g.draw(polyline(8.8, 11.5, 11, 13.7, 15.2, 9.5)));
            // The agent's own skull, its eye sockets lit.
            case "agente" -> twoTone(size, AgentIcons.skull(size, Theme.MUTED), g -> {
                g.fill(new Ellipse2D.Double(7.6, 10.6, 2.8, 2.8));
                g.fill(new Ellipse2D.Double(13.6, 10.6, 2.8, 2.8));
            });
            // The settings cog, its hub filled.
            case "settings" -> twoTone(size, AgentIcons.gear(size, Theme.MUTED),
                    g -> g.fill(new Ellipse2D.Double(10.5, 10.5, 3, 3)));
            // The book, its spine picked out.
            case "logger" -> twoTone(size, AgentIcons.book(size, Theme.MUTED),
                    g -> { Path2D spine = new Path2D.Double();
                           spine.moveTo(4, 19);
                           spine.curveTo(4, 17.9, 4.9, 17, 6, 17);
                           spine.lineTo(20, 17);
                           g.draw(spine); });
            // Three dots in a row, the middle one live.
            case "sequencer" -> drawn(size,
                    g -> { g.fill(dotAt(6, 12)); g.fill(dotAt(18, 12)); },
                    g -> g.fill(dotAt(12, 12)));
            // A check beside a cross: one run, two verdicts.
            case "comparer" -> drawn(size,
                    g -> g.draw(polyline(3, 12.5, 7.5, 17, 11.5, 9.5)),
                    g -> { g.draw(new Line2D.Double(15, 8, 21, 14));
                           g.draw(new Line2D.Double(21, 8, 15, 14)); });
            // A bookmark, its stud in the accent.
            case "organizer" -> drawn(size,
                    g -> { Path2D mark = new Path2D.Double();
                           mark.moveTo(7, 4);
                           mark.lineTo(17, 4);
                           mark.lineTo(17, 20.5);
                           mark.lineTo(12, 15.5);
                           mark.lineTo(7, 20.5);
                           mark.closePath();
                           g.draw(mark); },
                    g -> g.fill(new Ellipse2D.Double(10.4, 7.4, 3.2, 3.2)));
            // Waves rising from a live point.
            case "websockets" -> drawn(size,
                    g -> { g.draw(new Arc2D.Double(6, 12, 12, 12, 195, 150, Arc2D.OPEN));
                           g.draw(new Arc2D.Double(1, 7, 22, 22, 195, 150, Arc2D.OPEN)); },
                    g -> g.fill(new Ellipse2D.Double(9.8, 15.8, 4.4, 4.4)));
            // A plus in a ring: something to load in.
            case "extensions" -> drawn(size,
                    g -> g.draw(new Ellipse2D.Double(3.5, 3.5, 17, 17)),
                    g -> { g.draw(new Line2D.Double(12, 8, 12, 16));
                           g.draw(new Line2D.Double(8, 12, 16, 12)); });
            // A 2x2 of dots, one of them live: the boards at a glance.
            case "dashboard" -> drawn(size,
                    g -> { g.fill(dotAt(7.5, 7.5)); g.fill(dotAt(7.5, 16.5)); g.fill(dotAt(16.5, 16.5)); },
                    g -> g.fill(dotAt(16.5, 7.5)));
            // Angle brackets round a point: encode and decode.
            case "decoder" -> drawn(size,
                    g -> { g.draw(polyline(10, 7, 5.5, 12, 10, 17));
                           g.draw(polyline(14, 7, 18.5, 12, 14, 17)); },
                    g -> g.fill(new Ellipse2D.Double(10.6, 10.6, 2.8, 2.8)));
            default -> drawn(size, g -> g.fill(new Ellipse2D.Double(9.5, 9.5, 5, 5)), null);
        };
    }

    /** The agent console's monochrome glyph with one small accent detail over it. */
    private static Icon twoTone(int size, Icon base, Detail detail) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        base.paintIcon(null, g, 0, 0);
        g.scale(size / 24.0, size / 24.0);
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Theme.ACCENT);
        detail.paint(g);
        g.dispose();
        return new ImageIcon(img);
    }

    /** A glyph drawn here in the agent icons' 24-grid line: body muted, detail accent. */
    private static Icon drawn(int size, Detail body, Detail detail) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 24.0, size / 24.0);
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Theme.MUTED);
        body.paint(g);
        if (detail != null) {
            g.setColor(Theme.ACCENT);
            detail.paint(g);
        }
        g.dispose();
        return new ImageIcon(img);
    }

    /** A filled dot of the shared radius, centred on a grid point. */
    private static Ellipse2D.Double dotAt(double x, double y) {
        return new Ellipse2D.Double(x - 2.4, y - 2.4, 4.8, 4.8);
    }

    /** A three-point stroke, the way the line glyphs bend. */
    private static Path2D polyline(double x1, double y1, double x2, double y2, double x3, double y3) {
        Path2D p = new Path2D.Double();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        p.lineTo(x3, y3);
        return p;
    }

    /** The flag's cloth, exactly where the agent icon strokes it. */
    private static Path2D flagCloth() {
        Path2D p = new Path2D.Double();
        p.moveTo(6, 4);
        p.lineTo(18, 8);
        p.lineTo(6, 12);
        p.closePath();
        return p;
    }
}
