package barfsuite.agent.ui;

import barfsuite.agent.SessionMode;
import barfsuite.ui.Lang;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * The agent console palette, ported to Swing and made DARKER: the console
 * reads bg #1B1B21 → card #25262E,
 * a charcoal room inside the suite, lit by one terminal-green accent.
 *
 * <p>Every surface the agent UI paints comes from here, so no default Swing grey
 * survives. Widgets are hand-painted (rounded cards, glow borders, gradient
 * hairlines, pulsing dots) and a small factory of labels, fields, toggles,
 * combos, buttons and scrollbars keeps the seven agent files consistent. The
 * tokens follow the suite's palette - dark by default, light via
 * {@link #sync(boolean)} - so the console wears whichever skin the suite wears.
 */
public final class AgentTheme {
    private AgentTheme() {}

    // ---- palette: the dark tokens ----------------------------------------------
    // The initializers below are the dark palette, restated verbatim by sync(true);
    // sync(false) points every token at the light twin instead. Tokens are
    // non-final so Theme.configure() can drive them.
    /** Page background: charcoal with a cold cast (lifted a shade for long sessions). */
    public static Color BG           = new Color(0x21, 0x21, 0x29);
    /** Sidebar and chrome surfaces. */
    public static Color PANEL        = new Color(0x26, 0x27, 0x2F);
    /** Cards raised off the page. */
    public static Color CARD         = new Color(0x2B, 0x2C, 0x35);
    /** Hover / pressed cards and input fills. */
    public static Color RAISED       = new Color(0x32, 0x33, 0x3E);
    /** Hairlines and outlines. */
    public static Color BORDER       = new Color(0x45, 0x46, 0x4F);
    /** Softer inner rules. */
    public static Color BORDER_SOFT  = new Color(0x38, 0x39, 0x44);
    /** Body text - soft on the eyes, never glaring. */
    public static Color TEXT         = new Color(0xC9, 0xCE, 0xDA);
    /** Secondary text. */
    public static Color MUTED        = new Color(0x99, 0xA1, 0xB2);
    /** Tertiary text (timestamps, footers). */
    public static Color FAINT        = new Color(0x71, 0x77, 0x87);
    /** The accent: terminal green. */
    public static Color ACCENT       = new Color(0x3F, 0xE0, 0x7F);
    /** Dimmed accent for strokes that must not shout. */
    public static Color ACCENT_DIM   = new Color(0x2A, 0xA8, 0x5C);
    /** Accent glow (translucent green) for halos and glow borders. */
    public static Color GLOW         = new Color(0x3F, 0xE0, 0x7F, 0x2E);
    /** Stronger glow ring for primary actions. */
    public static Color GLOW_STRONG  = new Color(0x3F, 0xE0, 0x7F, 0x55);
    /** The operator's bubble tint (blue-violet). */
    public static Color USER_BUBBLE  = new Color(0x5B, 0x6B, 0xFF);
    /** Reasoning / thoughts. */
    public static Color THOUGHT      = new Color(0x8B, 0x5C, 0xF6);
    /** Tool rows and technical data. */
    public static Color TOOL         = new Color(0x4F, 0xC3, 0xF7);
    /** Findings. */
    public static Color SEV_CRITICAL = new Color(0xFF, 0x3B, 0x4E);
    public static Color SEV_HIGH     = new Color(0xFF, 0x6B, 0x4A);
    public static Color SEV_MEDIUM   = new Color(0xFF, 0xB0, 0x20);
    public static Color SEV_LOW      = new Color(0x4F, 0xC3, 0xF7);
    public static Color SEV_INFO     = new Color(0x9F, 0xA8, 0xBC);
    /** Status colours. */
    public static Color OK           = new Color(0x3F, 0xE0, 0x7F);
    public static Color ERROR        = new Color(0xFF, 0x3B, 0x4E);
    public static Color WARN         = new Color(0xFF, 0xB0, 0x20);
    /** Translucent tints over the dark surfaces (the /10-/25 recipes). */
    public static Color TINT_ACCENT  = new Color(0x3F, 0xE0, 0x7F, 0x1F);
    public static Color TINT_OK      = new Color(0x3F, 0xE0, 0x7F, 0x26);
    public static Color TINT_BAD     = new Color(0xFF, 0x3B, 0x4E, 0x26);
    public static Color TINT_WARN    = new Color(0xFF, 0xB0, 0x20, 0x26);
    public static Color TINT_USER    = new Color(0x5B, 0x6B, 0xFF, 0x26);
    public static Color TINT_THOUGHT = new Color(0x8B, 0x5C, 0xF6, 0x26);
    public static Color TINT_TOOL    = new Color(0x4F, 0xC3, 0xF7, 0x1F);
    /** On-accent text (drawn over green fills). */
    public static Color ON_ACCENT    = new Color(0x05, 0x14, 0x0B);

    /**
     * Re-points every token at the active palette. The console wears the
     * suite's palette: every token is an alias of its {@code barfsuite.ui.Theme}
     * counterpart, whose dark values are this console's own and whose claro
     * twin was sampled from the console's daylight mode - one palette, stated
     * once, so the two can never drift. RAISED keeps its own light value (a
     * shade off the suite's SURFACE_2), and the translucent TINT_* stay the
     * console's alpha recipes over the shared tokens. Called by
     * Theme.configure() whenever the suite picks a palette (the app relaunches
     * on theme change, so widgets re-read these fresh).
     */
    public static void sync(boolean dark) {
        BG = barfsuite.ui.Theme.BG;
        PANEL = barfsuite.ui.Theme.SURFACE;
        CARD = barfsuite.ui.Theme.CARD;
        BORDER = barfsuite.ui.Theme.BORDER;
        BORDER_SOFT = barfsuite.ui.Theme.BORDER_SOFT;
        TEXT = barfsuite.ui.Theme.TEXT;
        MUTED = barfsuite.ui.Theme.MUTED;
        FAINT = barfsuite.ui.Theme.FAINT;
        ACCENT = barfsuite.ui.Theme.ACCENT;
        ACCENT_DIM = barfsuite.ui.Theme.ACCENT_DARK;
        GLOW = barfsuite.ui.Theme.GLOW;
        GLOW_STRONG = barfsuite.ui.Theme.GLOW_STRONG;
        USER_BUBBLE = barfsuite.ui.Theme.USER_BUBBLE;
        THOUGHT = barfsuite.ui.Theme.THOUGHT;
        TOOL = barfsuite.ui.Theme.TOOL;
        SEV_CRITICAL = barfsuite.ui.Theme.SEV_CRITICAL;
        SEV_HIGH = barfsuite.ui.Theme.SEV_HIGH;
        SEV_MEDIUM = barfsuite.ui.Theme.SEV_MEDIUM;
        SEV_LOW = barfsuite.ui.Theme.SEV_LOW;
        SEV_INFO = barfsuite.ui.Theme.SEV_INFO;
        OK = barfsuite.ui.Theme.OK;
        ERROR = barfsuite.ui.Theme.ERROR;
        WARN = barfsuite.ui.Theme.WARN;
        ON_ACCENT = barfsuite.ui.Theme.ON_ACCENT;
        RAISED = dark ? barfsuite.ui.Theme.SURFACE_2 : new Color(0xE4, 0xE7, 0xE0);
        TINT_ACCENT = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.ACCENT, 0x1F);
        TINT_OK     = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.OK, 0x26);
        TINT_BAD    = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.ERROR, 0x26);
        TINT_WARN   = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.WARN, 0x26);
        TINT_USER   = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.USER_BUBBLE, 0x26);
        TINT_THOUGHT = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.THOUGHT, 0x26);
        TINT_TOOL   = barfsuite.ui.Theme.alpha(barfsuite.ui.Theme.TOOL, 0x1F);
    }

    // ---- fonts -------------------------------------------------------------------
    /** The suite's interface font - the agent UI inherits the app's face and size. */
    public static final Font UI     = barfsuite.ui.Theme.FONT;
    public static final Font UI_BOLD = barfsuite.ui.Theme.FONT_BOLD;
    /** Headings: bold, one size up. */
    public static final Font HEADING = barfsuite.ui.Theme.FONT_BOLD.deriveFont(
            (float) barfsuite.ui.Theme.FONT_SIZE + 2f);
    /** Technical data: the mono face of the console. */
    public static final Font MONO    = new Font(Font.MONOSPACED, Font.PLAIN, barfsuite.ui.Theme.FONT_SIZE);
    /** Small mono (tool args, footers, badges). */
    public static final Font MONO_SMALL = MONO.deriveFont(
            (float) Math.max(9, barfsuite.ui.Theme.FONT_SIZE - 1));
    /** Small UI text (badges, hints). */
    public static final Font UI_SMALL = UI.deriveFont((float) Math.max(9, barfsuite.ui.Theme.FONT_SIZE - 1));

    /** Corner radius of cards. */
    public static final int RADIUS = 12;
    /** Corner radius of chips, buttons and rows. */
    public static final int RADIUS_SMALL = 8;

    // ---- HTML helpers ------------------------------------------------------------
    /** Escape a user-supplied string for embedding in a JLabel's HTML. */
    public static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** Colour as an inline-CSS #rrggbb token. */
    public static String hex(Color c) {
        return String.format("#%06X", c.getRGB() & 0xFFFFFF);
    }

    // ---- surfaces ----------------------------------------------------------------
    /** An opaque page panel. */
    public static JPanel panel() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(BG);
        p.setOpaque(true);
        return p;
    }

    /** A rounded card with the default border. */
    public static Card card() { return new Card(CARD, BORDER); }

    /** A rounded card with a given fill and hairline. */
    public static Card card(Color fill, Color line) { return new Card(fill, line); }

    /**
     * A rounded, self-painted surface: the single card shape of the console.
     * Radius {@link #RADIUS}, 1px border, optional accent edge and glow ring.
     */
    public static class Card extends JPanel {
    public static final long serialVersionUID = -4838847309632512982L;
        private Color fill;
        private Color line;
        private Color glow;          // optional outer glow ring
        private boolean hoverable;   // brighten on hover
        private boolean hovered;

        public Card(Color fill, Color line) {
            super(new BorderLayout());
            this.fill = fill;
            this.line = line;
            setOpaque(false);
        }

        public Card fill(Color c) { this.fill = c; return this; }
        public Card line(Color c) { this.line = c; return this; }
        public Card glow(Color c) { this.glow = c; return this; }
        public Card hover() { this.hoverable = true; enterHover(); return this; }

        private void enterHover() {
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hovered = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hovered = false; repaint(); }
            });
        }

        /** Tint used when the card is the hoverable row under the pointer. */
        private Color effectiveFill() {
            return hovered && hoverable ? brighten(fill) : fill;
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            int w = getWidth() - 1, h = getHeight() - 1;
            g2.setColor(effectiveFill());
            g2.fill(new RoundRectangle2D.Float(0, 0, w, h, RADIUS, RADIUS));
            g2.dispose();
            super.paintComponent(g);
        }

        @Override protected void paintBorder(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth() - 1, h = getHeight() - 1;
            // 2-layer border trick: a soft glow ring on the edge, then the
            // hairline one pixel inside it. Everything stays inside the
            // bounds - anything past x=-1/y=-1 clips on the top/left edges.
            if (glow != null) {
                g2.setColor(glow);
                g2.draw(new RoundRectangle2D.Float(0, 0, w, h, RADIUS + 2, RADIUS + 2));
            }
            g2.setColor(line);
            g2.draw(new RoundRectangle2D.Float(1, 1, w - 2, h - 2, RADIUS, RADIUS));
            g2.dispose();
        }

        @Override public Dimension getPreferredSize() { return super.getPreferredSize(); }
    }

    /** A couple of shades brighter, for hover states. */
    public static Color brighten(Color c) {
        int r = Math.min(255, c.getRed() + 8), g = Math.min(255, c.getGreen() + 8), b = Math.min(255, c.getBlue() + 10);
        return new Color(r, g, b, c.getAlpha());
    }

    /**
     * The gradient hairline under headers - the brand's signature rule, here in
     * the agent's violet→green: starts on the user-bubble violet, burns to
     * terminal green, fades out to the right.
     */
    public static JComponent hairline() {
        JComponent rule = new JComponent() {
            @Override public Dimension getPreferredSize() { return new Dimension(10, 1); }
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, 1); }
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                int w = getWidth();
                g2.setPaint(new GradientPaint(0, 0, barfsuite.ui.Theme.alpha(USER_BUBBLE, 0x66),
                        w * 0.35f, 0, barfsuite.ui.Theme.alpha(ACCENT, 0x33), true));
                g2.fillRect(0, 0, w, 1);
                g2.setPaint(new GradientPaint(w * 0.75f, 0, barfsuite.ui.Theme.alpha(BG, 0x0D),
                        w, 0, new Color(0, 0, 0, 0)));
                g2.fillRect((int) (w * 0.75f), 0, w, 1);
                g2.dispose();
            }
        };
        rule.setOpaque(false);
        return rule;
    }

    /**
     * The composer dock's gradient frame: violet at the ends, accent in the
     * middle - brighter when the input holds focus.
     */
    public static JComponent gradientFrame(JComponent content, boolean[] focused) {
        JPanel frame = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                int w = getWidth(), h = getHeight();
                boolean hot = focused[0];
                int a = hot ? 0x8C : 0x40;
                Color violet = barfsuite.ui.Theme.alpha(USER_BUBBLE, a);
                Color green = barfsuite.ui.Theme.alpha(ACCENT, a);
                g2.setPaint(new GradientPaint(0, 0, violet, w * 0.5f, h, green, true));
                g2.fill(new RoundRectangle2D.Float(0, 0, w - 1, h - 1, RADIUS, RADIUS));
                if (hot) {
                    g2.setColor(GLOW_STRONG);
                    g2.draw(new RoundRectangle2D.Float(0, 0, w - 1, h - 1, RADIUS + 2, RADIUS + 2));
                }
                g2.dispose();
            }
        };
        frame.setOpaque(false);
        // 1px of gradient bleeds around the inner card.
        frame.setBorder(BorderFactory.createEmptyBorder(1, 1, 1, 1));
        frame.add(content, BorderLayout.CENTER);
        return frame;
    }

    /**
     * Popup chrome shared by the agent's hand-rolled menus: hairline ring plus
     * a gradient rule (violet→green) across the top - mirrors the suite-wide
     * PopFrame used on stock JPopupMenu, so every menu reads the same.
     */
    public static javax.swing.border.Border popFrame() {
        return new javax.swing.border.AbstractBorder() {
            @Override public Insets getBorderInsets(Component c, Insets in) {
                in.set(7, 2, 6, 2);
                return in;
            }

            @Override public Insets getBorderInsets(Component c) {
                return getBorderInsets(c, new Insets(0, 0, 0, 0));
            }

            @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(BORDER);
                g2.drawRect(x, y, w - 1, h - 1);
                g2.setPaint(new GradientPaint(x + w * 0.1f, y + 1f, USER_BUBBLE,
                        x + Math.max(1, w * 0.9f), y + 1f, ACCENT));
                g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(0.5f));
                g2.drawLine(x + 1, y + 1, x + w - 2, y + 1);
                g2.dispose();
            }
        };
    }

    /** Apply the green glow (2-layer border) to any component that paints a border. */
    public static void glowBorder(JComponent c) {
        Border line = BorderFactory.createLineBorder(ACCENT_DIM);
        c.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(GLOW_STRONG), line));
    }

    // ---- severity + mode ----------------------------------------------------------
    /** The severity scale of the findings - one language across traffic and chat. */
    public static Color sevColor(String severity) {
        return switch (severity == null ? "" : severity.toLowerCase()) {
            case "critical" -> SEV_CRITICAL;
            case "high" -> SEV_HIGH;
            case "medium" -> SEV_MEDIUM;
            case "low" -> SEV_LOW;
            default -> SEV_INFO;
        };
    }

    /** A severity's translucent card tint. */
    public static Color sevTint(String severity) {
        Color c = sevColor(severity);
        return barfsuite.ui.Theme.alpha(c, 0x14);
    }

    /** Severity badge: small uppercase pill with the level's colour. */
    public static JLabel sevBadge(String severity) {
        String label = switch (severity == null ? "" : severity.toLowerCase()) {
            case "critical" -> "critical";
            case "high" -> "high";
            case "medium" -> "medium";
            case "low" -> "low";
            default -> "info";
        };
        Color c = sevColor(severity);
        JLabel l = new JLabel(label.toUpperCase()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, RADIUS_SMALL, RADIUS_SMALL));
                g2.dispose();
                super.paintComponent(g);
            }
        };
        l.setFont(UI_SMALL.deriveFont(Font.BOLD));
        l.setForeground(c);
        l.setBackground(barfsuite.ui.Theme.alpha(c, 0x26));
        l.setOpaque(false);
        l.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        // A badge is a pill: hug the content so BoxLayout rows can't stretch it.
        l.setMaximumSize(l.getPreferredSize());
        return l;
    }

    /** The mode's icon: shield (Safe), zap (Operational), skull (Full Access). */
    public static Icon modeIcon(SessionMode mode, int size) {
        return switch (mode) {
            case SEGURO -> AgentIcons.shield(size, OK);
            case OPERACIONAL -> AgentIcons.zap(size, ACCENT);
            case TOTAL -> AgentIcons.skull(size, SEV_CRITICAL);
        };
    }

    /** The mode's tone colour. */
    public static Color modeColor(SessionMode mode) {
        return switch (mode) {
            case SEGURO -> OK;
            case OPERACIONAL -> ACCENT;
            case TOTAL -> SEV_CRITICAL;
        };
    }

    /** Mode chip: a tinted pill with the mode's icon and label. */
    public static JComponent modeChip(SessionMode mode) {
        Color tone = modeColor(mode);
        JPanel chip = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 1)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(barfsuite.ui.Theme.alpha(tone, 0x1A));
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 10, 10));
                g2.setColor(barfsuite.ui.Theme.alpha(tone, 0x4D));
                g2.draw(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 10, 10));
                g2.dispose();
                super.paintComponent(g);
            }
        };
        chip.setOpaque(false);
        JLabel l = new JLabel(mode.label());
        l.setFont(UI_SMALL);
        l.setForeground(tone);
        chip.add(new JLabel(modeIcon(mode, 12)));
        chip.add(l);
        // A chip is a pill: it hugs its content, even inside BoxLayout, whose
        // stretching would otherwise grow it to whatever container it lands in.
        chip.setMaximumSize(chip.getPreferredSize());
        return chip;
    }

    // ---- pulsing dot ---------------------------------------------------------------
    private static final Timer PULSE = new Timer(130, e -> tickPulse());
    private static final List<Reference<Component>> pulsing = new ArrayList<>();

    static {
        PULSE.setRepeats(true);
        PULSE.setInitialDelay(200);
    }

    private static void tickPulse() {
        boolean any = false;
        for (Reference<Component> ref : new ArrayList<>(pulsing)) {
            Component c = ref.get();
            if (c == null || !c.isShowing()) {
                pulsing.remove(ref);
                continue;
            }
            any = true;
            c.repaint(0, 0, c.getWidth(), c.getHeight());
        }
        if (!any) PULSE.stop();
    }

    /** Dot that breathes while its component is on screen - the running marker. */
    public static Icon liveDot(Color color, boolean pulse) {
        return new Icon() {
            @Override public int getIconWidth() { return 9; }
            @Override public int getIconHeight() { return 9; }
            @Override public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                float phase = pulse ? (float) ((System.nanoTime() / 130_000_000L) % 10) / 10f : 0f;
                float alpha = pulse ? 0.35f + 0.65f * Math.abs(phase * 2f - 1f) : 1f;
                Color ring = barfsuite.ui.Theme.alpha(color, (int) (alpha * 90));
                Color core = barfsuite.ui.Theme.alpha(color, (int) (alpha * 255));
                // The whole dot lives inside the icon rect: a ring painted one
                // pixel out gets clipped wherever the icon sits at an edge.
                g2.setColor(ring);
                g2.fillOval(x, y, 9, 9);
                g2.setColor(core);
                g2.fillOval(x + 1, y + 1, 7, 7);
                g2.dispose();
                if (pulse) {
                    synchronized (pulsing) {
                        boolean known = false;
                        for (Reference<Component> ref : pulsing) {
                            if (ref.get() == c) { known = true; break; }
                        }
                        if (!known) {
                            pulsing.add(new WeakReference<>(c));
                            PULSE.start();
                        }
                    }
                }
            }
        };
    }

    /** A steady dot of any colour, 7px. */
    public static Icon dot(Color color) { return liveDot(color, false); }

    /** Register a self-painting component for the shared pulse repaint (draw-your-own dots). */
    public static void registerPulse(Component c) {
        synchronized (pulsing) {
            for (Reference<Component> ref : pulsing) {
                if (ref.get() == c) return;
            }
            pulsing.add(new WeakReference<>(c));
            PULSE.start();
        }
    }

    // ---- labels ---------------------------------------------------------------------
    public static JLabel label(String text) {
        JLabel l = new JLabel(text);
        l.setFont(UI);
        l.setForeground(TEXT);
        return l;
    }

    public static JLabel muted(String text) {
        JLabel l = label(text);
        l.setForeground(MUTED);
        return l;
    }

    public static JLabel faint(String text) {
        JLabel l = label(text);
        l.setForeground(FAINT);
        return l;
    }

    public static JLabel bold(String text) {
        JLabel l = label(text);
        l.setFont(UI_BOLD);
        return l;
    }

    public static JLabel heading(String text) {
        JLabel l = label(text);
        l.setFont(HEADING);
        return l;
    }

    public static JLabel mono(String text) {
        JLabel l = label(text);
        l.setFont(MONO);
        return l;
    }

    public static JLabel monoSmall(String text) {
        JLabel l = label(text);
        l.setFont(MONO_SMALL);
        return l;
    }

    /** A wrapped, HTML-rendered rich label in the console's colours. */
    public static JLabel html(String body) {
        JLabel l = new JLabel("<html>" + body + "</html>");
        l.setFont(UI);
        l.setForeground(TEXT);
        l.setOpaque(false);
        return l;
    }

    // ---- fields ----------------------------------------------------------------------
    /** Dark single-line field with placeholder support. */
    public static JTextField field(String placeholder) { return field(placeholder, 0); }

    public static JTextField field(String placeholder, int columns) {
        JTextField f = new JTextField(columns) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                String ph = (String) getClientProperty("agent.placeholder");
                if (ph == null || !getText().isEmpty()) return;
                Graphics2D g2 = (Graphics2D) g.create();
                barfsuite.ui.Theme.textSmoothing(g2);
                g2.setColor(FAINT);
                g2.setFont(getFont());
                java.awt.FontMetrics fm = g2.getFontMetrics();
                Insets in = getInsets();
                g2.drawString(ph, in.left + 1, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                g2.dispose();
            }
        };
        f.setBackground(RAISED);
        f.setForeground(TEXT);
        f.setCaretColor(TEXT);
        f.setSelectionColor(TINT_USER);
        f.setSelectedTextColor(TEXT);
        f.setFont(UI);
        f.setBorder(fieldBorder());
        f.putClientProperty("agent.placeholder", placeholder);
        return f;
    }

    /** Dark mono field. */
    public static JTextField monoField(String placeholder, int columns) {
        JTextField f = field(placeholder, columns);
        f.setFont(MONO);
        return f;
    }

    /** Field border: soft rounded hairline, accent when focused. */
    public static Border fieldBorder() {
        return new FieldBorder();
    }

    private static final class FieldBorder extends javax.swing.border.AbstractBorder {
    public static final long serialVersionUID = -8954839868156094481L;
        @Override public Insets getBorderInsets(Component c, Insets in) { in.set(4, 8, 4, 8); return in; }
        @Override public Insets getBorderInsets(Component c) { return getBorderInsets(c, new Insets(0, 0, 0, 0)); }
        @Override public boolean isBorderOpaque() { return false; }
        @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            boolean focus = c instanceof JTextField f && f.hasFocus();
            g2.setColor(focus ? ACCENT_DIM : BORDER);
            g2.draw(new RoundRectangle2D.Float(x, y, w - 1, h - 1, RADIUS_SMALL, RADIUS_SMALL));
            g2.dispose();
        }
    }

    /** Dark multi-line input with placeholder. */
    public static JTextArea area(String placeholder, int rows) {
        JTextArea a = new JTextArea(rows, 0) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                String ph = (String) getClientProperty("agent.placeholder");
                if (ph == null || !getText().isEmpty()) return;
                Graphics2D g2 = (Graphics2D) g.create();
                barfsuite.ui.Theme.textSmoothing(g2);
                g2.setColor(FAINT);
                g2.setFont(getFont());
                java.awt.FontMetrics fm = g2.getFontMetrics();
                Insets in = getInsets();
                g2.drawString(ph, in.left + 1, in.top + fm.getAscent());
                g2.dispose();
            }
        };
        a.setBackground(new Color(0, 0, 0, 0));
        a.setForeground(TEXT);
        a.setCaretColor(ACCENT);
        a.setSelectionColor(TINT_USER);
        a.setSelectedTextColor(TEXT);
        a.setFont(UI);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setOpaque(false);
        a.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 6));
        a.putClientProperty("agent.placeholder", placeholder);
        return a;
    }

    // ---- switch ------------------------------------------------------------------------
    /** Console toggle: violet-on track in the suite, here the accent green. */
    public static JCheckBox switchBox(String text, boolean selected) {
        JCheckBox c = new JCheckBox(text, selected) {
            @Override public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                return new Dimension(d.width, Math.max(20, d.height));
            }
        };
        Icon icon = new Icon() {
            @Override public int getIconWidth() { return 30; }
            @Override public int getIconHeight() { return 16; }
            @Override public void paintIcon(Component comp, Graphics g, int x, int y) {
                boolean on = ((AbstractButton) comp).isSelected();
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(on ? ACCENT : BORDER);
                g2.fill(new RoundRectangle2D.Float(x, y, 30, 16, 16, 16));
                g2.setColor(on ? ON_ACCENT : FAINT);
                g2.fillOval(on ? x + 16 : x + 3, y + 3, 10, 10);
                g2.dispose();
            }
        };
        c.setIcon(icon);
        c.setSelectedIcon(icon);
        c.setIconTextGap(8);
        c.setFont(UI);
        c.setForeground(text == null || text.isEmpty() ? MUTED : TEXT);
        c.setFocusable(true); // a settings toggle is an action: SPACE flips it
        c.setOpaque(false);
        return c;
    }

    // ---- buttons -------------------------------------------------------------------------
    /** Button styles. */
    public enum BtnStyle { PRIMARY, GHOST, DANGER, OK, PLAIN }

    /** A hand-painted console button. PRIMARY carries the green glow. */
    public static JButton button(String text, Icon icon, BtnStyle style) {
        JButton b = new AgentButton(text, icon, style, null);
        return b;
    }

    public static JButton button(String text, Icon icon, BtnStyle style, Color tone) {
        return new AgentButton(text, icon, style, tone);
    }

    public static final class AgentButton extends JButton {
    public static final long serialVersionUID = 265594845286909520L;
        private final BtnStyle style;
        private final Color tone;
        private boolean over;
        private boolean down;

        AgentButton(String text, Icon icon, BtnStyle style, Color tone) {
            super(text);
            this.style = style;
            this.tone = tone;
            if (icon != null) {
                setIcon(icon);
                setDisabledIcon(disabledIcon(icon));
            }
            setFont(UI_BOLD);
            // Reachable by Tab: without a mouse the operator still has to
            // answer permission and elicitation cards, confirm #Pwn3dAll and
            // switch modes - every gate of the console is an AgentButton.
            setFocusable(true);
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setHorizontalTextPosition(SwingConstants.RIGHT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter m = new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { over = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { over = false; down = false; repaint(); }
                @Override public void mousePressed(MouseEvent e) { down = true; repaint(); }
                @Override public void mouseReleased(MouseEvent e) { down = false; repaint(); }
            };
            addMouseListener(m);
        }

        private Color fill() {
            if (!isEnabled()) return style == BtnStyle.GHOST ? CARD : new Color(0, 0, 0, 0);
            switch (style) {
                case PRIMARY: return down ? ACCENT_DIM : over ? brighten(ACCENT) : ACCENT;
                case OK: return down ? ACCENT_DIM : over ? brighten(OK) : OK;
                case GHOST: return down ? BORDER : over ? RAISED : CARD;
                case DANGER: return over ? TINT_BAD : new Color(0, 0, 0, 0);
                case PLAIN: return over ? RAISED : new Color(0, 0, 0, 0);
            }
            return CARD;
        }

        private Color stroke() {
            if (!isEnabled()) {
                return style == BtnStyle.PLAIN || style == BtnStyle.DANGER ? new Color(0, 0, 0, 0) : BORDER_SOFT;
            }
            switch (style) {
                case PRIMARY: return over ? ACCENT : ACCENT_DIM;
                case OK: return OK;
                case GHOST: return over ? brighten(BORDER) : BORDER;
                case DANGER: return barfsuite.ui.Theme.alpha(AgentTheme.ERROR, over ? 0x99 : 0x66);
                case PLAIN: return new Color(0, 0, 0, 0);
            }
            return BORDER;
        }

        private Color textColor() {
            if (!isEnabled()) return FAINT;
            switch (style) {
                case PRIMARY: case OK: return ON_ACCENT;
                case DANGER: return AgentTheme.ERROR;
                case GHOST: return TEXT;
                case PLAIN: return MUTED;
            }
            return TEXT;
        }

        /** Rasterizes a vector icon into a grayed-out disabled variant. */
        private static Icon disabledIcon(Icon src) {
            int w = Math.max(1, src.getIconWidth()), h = Math.max(1, src.getIconHeight());
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D ig = img.createGraphics();
            src.paintIcon(null, ig, 0, 0);
            ig.dispose();
            return new ImageIcon(javax.swing.GrayFilter.createDisabledImage(img));
        }

        @Override protected void paintComponent(Graphics g) {
            setForeground(textColor());
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            int w = getWidth() - 1, h = getHeight() - 1;
            // Glow: 2-layer border - soft ring one pixel out, firm line on the
            // edge; drawn inside the bounds so neither side clips.
            if ((style == BtnStyle.PRIMARY || style == BtnStyle.OK) && isEnabled()) {
                g2.setColor(GLOW_STRONG);
                g2.draw(new RoundRectangle2D.Float(0, 0, w, h, RADIUS_SMALL + 2, RADIUS_SMALL + 2));
            }
            g2.setColor(fill());
            g2.fill(new RoundRectangle2D.Float(1, 1, w - 2, h - 2, RADIUS_SMALL, RADIUS_SMALL));
            g2.setColor(stroke());
            g2.draw(new RoundRectangle2D.Float(1, 1, w - 2, h - 2, RADIUS_SMALL, RADIUS_SMALL));
            g2.dispose();
            super.paintComponent(g);
        }
    }

    // ---- combo (dark select) ---------------------------------------------------------------
    /**
     * A dark select: a button that opens a popup of options. Replaces JComboBox,
     * whose stock chrome cannot go dark without owning the look and feel.
     */
    public static final class AgentCombo extends JButton {
    public static final long serialVersionUID = -6249946177494608082L;
        private final List<String> options;
        private final List<String> descriptions;
        private final Color[] tones;
        private int selected;
        private String prefix;
        private boolean over;
        private JPopupMenu openPop;

        public AgentCombo(List<String> options, int selected) {
            this(options, options, null, selected);
        }

        public AgentCombo(List<String> options, List<String> descriptions, Color[] tones, int selected) {
            super();
            this.options = List.copyOf(options);
            this.descriptions = descriptions == null ? this.options : List.copyOf(descriptions);
            this.tones = tones;
            this.selected = Math.max(0, selected);
            setFont(UI);
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setHorizontalAlignment(SwingConstants.LEFT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addActionListener(e -> togglePopup());
            // Keyboard selection: with the combo focused, DOWN/UP open the
            // popup and walk a highlight row, ENTER picks the highlighted row,
            // ESC closes without picking. Focus stays on the combo (the rows
            // keep their mouse behaviour), so the popup itself needs no focus.
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "agent.combo.toggle");
            getActionMap().put("agent.combo.toggle", new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                    if (openPop != null && openPop.isVisible()) pickKeyRow();
                    else togglePopup();
                }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_DOWN, 0), "agent.combo.down");
            getActionMap().put("agent.combo.down", new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) { moveKeyRow(1); }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_UP, 0), "agent.combo.up");
            getActionMap().put("agent.combo.up", new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) { moveKeyRow(-1); }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), "agent.combo.esc");
            getActionMap().put("agent.combo.esc", new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                    if (openPop != null && openPop.isVisible()) openPop.setVisible(false);
                }
            });
        }

        public void prefix(String p) { this.prefix = p; refresh(); }
        public int selectedIndex() { return selected; }
        public String selectedValue() {
            if (options.isEmpty()) return "";
            return options.get(Math.max(0, Math.min(selected, options.size() - 1)));
        }

        public void setSelected(int i) {
            this.selected = options.isEmpty() ? 0 : Math.max(0, Math.min(options.size() - 1, i));
            refresh();
        }

        private void refresh() {
            String label = selectedValue();
            String show = prefix == null ? label : prefix + label;
            setText(show + "  ▾");
            repaint();
        }

        private void togglePopup() {
            if (openPop != null && openPop.isVisible()) {
                openPop.setVisible(false);
                openPop = null;
                return;
            }
            openPopup();
        }

        private void openPopup() {
            JPopupMenu pop = new JPopupMenu();
            openPop = pop;
            keyRow = selected; // keyboard starts on the selection; ENTER picks it
            // Own the popup chrome: the menu surface in CARD with a hairline,
            // so no stock Swing grey peeks around the body.
            pop.setBackground(CARD);
            pop.setBorder(popFrame());
            JPanel body = new JPanel();
            body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
            body.setBackground(CARD);
            body.setOpaque(true);
            for (int i = 0; i < options.size(); i++) {
                body.add(comboRow(i));
            }
            // Long lists scroll instead of running off the screen.
            if (options.size() > 6) {
                JScrollPane scroller = new JScrollPane(body,
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                scroller.setBorder(null);
                scroller.getVerticalScrollBar().setUI(new DarkScrollBar());
                int rows = Math.min(options.size(), 6);
                int rowH = options.isEmpty() ? 0 : body.getPreferredSize().height / options.size();
                scroller.setPreferredSize(new Dimension(body.getPreferredSize().width,
                        rows * rowH + 4));
                pop.add(scroller);
            } else {
                pop.add(body);
            }
            // Leaving the popup by keyboard/dismiss must not leave a phantom
            // hover row lit for the next open.
            pop.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { }
                @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                    openPop = null;
                    keyRow = -1;
                    for (Component c : body.getComponents()) c.repaint();
                }
                @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
                    openPop = null;
                    keyRow = -1;
                    for (Component c : body.getComponents()) c.repaint();
                }
            });
            // Below the combo by default; above when that would leave the
            // screen bottom and above fits - staying below when neither fits.
            int h = pop.getPreferredSize().height;
            int dy = getHeight() + 3;
            if (isShowing()) {
                Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
                Point s = new Point(0, dy + h);
                SwingUtilities.convertPointToScreen(s, this);
                if (s.y > screen.y + screen.height) {
                    Point a = new Point(0, -h - 3);
                    SwingUtilities.convertPointToScreen(a, this);
                    if (a.y >= screen.y) dy = -h - 3;
                }
            }
            pop.show(this, 0, dy);
        }

        private JPanel comboRow(int idx) {
            boolean sel = idx == selected;
            JPanel row = new JPanel(new BorderLayout(8, 0)) {
                @Override protected void paintComponent(Graphics g) {
                    super.paintComponent(g);
                    // Hover and keyboard lights are painted, not stored: the
                    // background stays the row's own tone, so closing the popup
                    // can't leave a stale highlight behind.
                    if (rowHover == idx || keyRow == idx) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setColor(barfsuite.ui.Theme.alpha(TEXT, 0x14));
                        g2.fillRect(0, 0, getWidth(), getHeight());
                        g2.dispose();
                    }
                }
            };
            row.setBackground(sel ? RAISED : CARD);
            row.setOpaque(true);
            row.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
            Color tone = tones == null ? null : tones[idx];
            JLabel l = label(options.get(idx));
            l.setForeground(sel ? (tone != null ? tone : TEXT) : MUTED);
            row.add(l, BorderLayout.CENTER);
            if (sel) {
                JLabel check = label("●");
                check.setForeground(ACCENT);
                check.setFont(UI_SMALL);
                row.add(check, BorderLayout.EAST);
            }
            row.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { rowHover = idx; row.repaint(); }
                @Override public void mouseExited(MouseEvent e) { rowHover = -1; row.repaint(); }
                @Override public void mouseClicked(MouseEvent e) {
                    setSelected(idx);
                    Container p = row.getParent();
                    while (p != null && !(p instanceof JPopupMenu)) p = p.getParent();
                    if (p instanceof JPopupMenu pop) pop.setVisible(false);
                    fireAction();
                }
            });
            return row;
        }

        /** The row currently under the pointer inside the open popup. */
        private int rowHover = -1;

        /** The row the keyboard walk highlights while the popup is open (-1 closed). */
        private int keyRow = -1;

        /** Walk the highlight a step; a closed popup opens first, on the selection. */
        private void moveKeyRow(int delta) {
            if (options.isEmpty()) return;
            if (openPop == null || !openPop.isVisible()) { togglePopup(); return; }
            keyRow = Math.max(0, Math.min(options.size() - 1, keyRow + delta));
            openPop.repaint();
        }

        /** Pick the keyboard-highlighted row and close, as a row's click does. */
        private void pickKeyRow() {
            if (keyRow < 0 || keyRow >= options.size()) return;
            setSelected(keyRow);
            if (openPop != null) openPop.setVisible(false);
            fireAction();
        }

        /** Extra behaviour per pick: callers override via this handle. */
        public java.util.function.IntConsumer onSelect;

        private void fireAction() {
            if (onSelect != null) onSelect.accept(selected);
        }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            // Height follows the font so bigger system fonts never clip the label.
            return new Dimension(d.width + 6, Math.max(22, getFontMetrics(getFont()).getHeight() + 4));
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(over ? RAISED : PANEL);
            g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8));
            g2.setColor(BORDER);
            g2.draw(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8));
            g2.dispose();
            super.paintComponent(g);
        }

        {
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { over = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { over = false; repaint(); }
            });
        }
    }

    // ---- scrollbars ---------------------------------------------------------------------------
    /** A scroll pane on the console's colours: BG viewport, dark thin thumb. */
    public static JScrollPane scroll(Component view, Color viewportBg) {
        JScrollPane sp = new JScrollPane(view,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setBorder(null);
        sp.setBackground(viewportBg);
        sp.getViewport().setBackground(viewportBg);
        sp.setOpaque(true);
        sp.getVerticalScrollBar().setUI(new DarkScrollBar());
        sp.getHorizontalScrollBar().setUI(new DarkScrollBar());
        sp.getVerticalScrollBar().setUnitIncrement(16);
        return sp;
    }

    /** Thin flat scrollbar on the dark palette. */
    public static final class DarkScrollBar extends BasicScrollBarUI {
        @Override protected void configureScrollBarColors() {
            thumbColor = BORDER;
            trackColor = new Color(0, 0, 0, 0);
        }

        @Override protected JButton createDecreaseButton(int orientation) { return zero(); }
        @Override protected JButton createIncreaseButton(int orientation) { return zero(); }

        private JButton zero() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            return b;
        }

        @Override protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.width <= 0 || r.height <= 0) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(isThumbRollover() ? brighten(BORDER) : BORDER);
            int pad = 2;
            g2.fill(new RoundRectangle2D.Float(r.x + pad, r.y + pad,
                    Math.max(2, r.width - pad * 2), Math.max(2, r.height - pad * 2), 4, 4));
            g2.dispose();
        }

        @Override protected void paintTrack(Graphics g, JComponent c, Rectangle r) { /* dark, silent */ }

        @Override public Dimension getPreferredSize(JComponent c) {
            return c instanceof javax.swing.JScrollBar sb && sb.getOrientation() == SwingConstants.VERTICAL
                    ? new Dimension(9, super.getPreferredSize(c).height)
                    : new Dimension(super.getPreferredSize(c).width, 9);
        }
    }

    // ---- chips ----------------------------------------------------------------------------------
    /** A static chip: tinted pill with mono text, tone coloured. */
    public static JComponent chip(String text, Color tone) {
        JLabel l = new JLabel(text);
        l.setFont(MONO_SMALL);
        l.setForeground(tone);
        JPanel chip = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 1)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(barfsuite.ui.Theme.alpha(tone, 0x1A));
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 10, 10));
                g2.setColor(barfsuite.ui.Theme.alpha(tone, 0x44));
                g2.draw(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 10, 10));
                g2.dispose();
                super.paintComponent(g);
            }
        };
        chip.setOpaque(false);
        chip.add(l);
        // A chip is a pill: it hugs its content, even inside BoxLayout, whose
        // stretching would otherwise grow it to whatever container it lands in.
        chip.setMaximumSize(chip.getPreferredSize());
        return chip;
    }

    /** A toggle chip (selected options in elicitation cards). */
    public static JToggleButton toggleChip(String text, String tip, Color tone) {
        JToggleButton t = new JToggleButton(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth() - 1, h = getHeight() - 1;
                if (isSelected()) {
                    g2.setColor(barfsuite.ui.Theme.alpha(tone, 0x26));
                    g2.fill(new RoundRectangle2D.Float(0, 0, w, h, 8, 8));
                    g2.setColor(tone);
                    g2.draw(new RoundRectangle2D.Float(0, 0, w, h, 8, 8));
                } else {
                    g2.setColor(PANEL);
                    g2.fill(new RoundRectangle2D.Float(0, 0, w, h, 8, 8));
                    g2.setColor(BORDER);
                    g2.draw(new RoundRectangle2D.Float(0, 0, w, h, 8, 8));
                }
                g2.dispose();
                super.paintComponent(g);
            }
        };
        t.setToolTipText(tip);
        t.setFont(UI_SMALL);
        t.setFocusable(true); // an elicitation answer is an action: Tab + SPACE picks it
        t.setOpaque(false);
        t.setContentAreaFilled(false);
        t.setBorderPainted(false);
        t.setForeground(TEXT);
        t.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return t;
    }

    // ---- a column that scrolls ------------------------------------------------------------------
    /**
     * A vertical column whose width tracks the viewport (so wrapping text reflows)
     * and whose height is its content's - the chat stream and settings column.
     */
    public static JPanel column() {
        JPanel p = new JPanel() {
            @Override public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                if (getParent() instanceof JViewport v) d.width = v.getWidth();
                return d;
            }
        };
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(BG);
        p.setOpaque(true);
        return p;
    }

    /** Left-aligned stretch inside a BoxLayout column. */
    public static JComponent stretch(JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        return c;
    }

    /** Vertical gap for BoxLayout columns. */
    public static Component gap(int px) { return Box.createVerticalStrut(px); }

    /** Spring for BoxLayout columns. */
    public static Component spring() { return Box.createVerticalGlue(); }

    // ---- row hover helper ------------------------------------------------------------------------
    /** Track pointer-in on any component for hover styling. */
    public static void onHover(JComponent c, java.util.function.Consumer<Boolean> fn) {
        c.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { fn.accept(true); }
            @Override public void mouseExited(MouseEvent e) { fn.accept(false); }
        });
    }

    // ---- an empty state --------------------------------------------------------------------------
    /** Centred welcome block: icon, greeting, sub-line, then whatever grid follows. */
    public static JComponent emptyState(Icon mark, String greeting, String sub) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(BG);
        p.setOpaque(true);
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0; g.gridy = 0; g.insets = new Insets(0, 0, 12, 0);
        JLabel icon = new JLabel(mark);
        icon.setHorizontalAlignment(SwingConstants.CENTER);
        p.add(icon, g);
        g.gridy = 1; g.insets = new Insets(0, 0, 6, 0);
        JLabel h = heading(greeting);
        p.add(h, g);
        g.gridy = 2; g.insets = new Insets(0, 0, 0, 0);
        JLabel s = muted(sub);
        p.add(s, g);
        return p;
    }

    // ---- time helpers ----------------------------------------------------------------------------
    /** Relative time: now, N min, N h, N d, N w, dd/mm. */
    public static String relativeTime(long ts) {
        long diff = System.currentTimeMillis() - ts;
        if (diff < 60_000) return Lang.t("now", "agora");
        long min = diff / 60_000;
        if (min < 60) return min + " min";
        long h = min / 60;
        if (h < 24) return h + " h";
        long d = h / 24;
        if (d < 7) return d + " d";
        long w = d / 7;
        if (w < 5) return w + Lang.t(" w", " sem");
        return new java.text.SimpleDateFormat("dd/MM").format(new java.util.Date(ts));
    }

    /**
     * Date group key: "Today" / "Yesterday" / "This week" / "Older". The keys
     * are English identifiers on purpose - AgentMissionsPanel#groupTitle
     * switches on them byte-identically and translates only the header it shows.
     */
    public static String groupOf(long ts) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        now.set(java.util.Calendar.HOUR_OF_DAY, 0);
        now.set(java.util.Calendar.MINUTE, 0);
        now.set(java.util.Calendar.SECOND, 0);
        now.set(java.util.Calendar.MILLISECOND, 0);
        long startToday = now.getTimeInMillis();
        if (ts >= startToday) return "Today";
        if (ts >= startToday - 86_400_000L) return "Yesterday";
        if (ts >= startToday - 7 * 86_400_000L) return "This week";
        return "Older";
    }

    /** Greeting by the hour. */
    public static String greeting() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (h < 6) return Lang.t("Up late, operator.", "Boa madrugada, operador.");
        if (h < 12) return Lang.t("Good morning, operator.", "Bom dia, operador.");
        if (h < 18) return Lang.t("Good afternoon, operator.", "Boa tarde, operador.");
        return Lang.t("Good evening, operator.", "Boa noite, operador.");
    }

    /**Thousands-separator formatting, pt-BR style (dots). */
    public static String number(long n) {
        return String.format(java.util.Locale.forLanguageTag("pt-BR"), "%,d", n).replace(',', '.');
    }

    /** Draw a right-pointing chevron with a Path2D (the collapse mark). */
    public static void chevron(Graphics2D g2, float x, float y, float w, float h, boolean right) {
        Path2D p = new Path2D.Float();
        if (right) {
            p.moveTo(x, y);
            p.lineTo(x + w, y + h / 2f);
            p.lineTo(x, y + h);
        } else {
            p.moveTo(x + w, y);
            p.lineTo(x, y + h / 2f);
            p.lineTo(x + w, y + h);
        }
        g2.draw(p);
    }
}
