package barfsuite.ui;

import barfsuite.ui.theme.*;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.FontUIResource;
import javax.swing.plaf.metal.DefaultMetalTheme;
import javax.swing.plaf.metal.MetalLookAndFeel;
import java.awt.*;
import java.awt.event.InputEvent;

/**
 * The suite's visual theme: a flat interface in the Barf Suite identity - the
 * dark room (near-black, terminal green) by default, and a claro twin (paper
 * surfaces, ink text, the same green deepened for white) as the option. Both
 * palettes speak the same accent, so the suite reads as one product either way.
 *
 * <p>Everything here is plain Swing. The cross-platform look and feel is the
 * base, so the interface is identical on every desktop, and the parts of it
 * that look dated (bevelled buttons, boxed tabs, chunky scrollbars) are
 * replaced with flat delegates from {@code barfsuite.ui.theme}. Colours and
 * fonts live in this one class so the whole interface changes together.
 */
public final class Theme {
    private Theme() {}

    // ---- palette ----
    // Not final: the dark variant is chosen at install() time (before any UI is
    // built) and configure() then re-points the shared colour copies in Ui, via
    // Ui.sync(), so call sites read the theme's values however late the Ui class
    // was first loaded. A theme change relaunches the app, exactly as a scale
    // change does.
    /** Page background: a shade off white, so tables, editors and fields stand out on it. */
    public static Color BG         = new Color(0xFB, 0xFB, 0xFB);
    /** Content surfaces that sit on the page: tables, trees, lists, editors, combo boxes. */
    public static Color CONTENT    = new Color(0xFF, 0xFF, 0xFF);
    /** Label and text colour of a disabled control: dimmed, but still easy to read. */
    public static Color DISABLED_TEXT = new Color(0x4B, 0x4B, 0x4B);
    /** Raised surfaces: toolbars, table headers, cards, the status bar. */
    public static Color SURFACE    = new Color(0xEE, 0xEE, 0xEE);
    /** Hover and pressed state of surfaces and secondary buttons. */
    public static Color SURFACE_2  = new Color(0xE4, 0xE4, 0xE4);
    public static Color SURFACE_3  = new Color(0xD8, 0xD8, 0xD8);
    /** Hairlines and outlines. */
    public static Color BORDER     = new Color(0xDF, 0xDF, 0xDF);
    public static Color TEXT       = new Color(0x2B, 0x2B, 0x2B);
    public static Color MUTED      = new Color(0x6B, 0x6B, 0x6B);
    /**
     * The accent, used on primary buttons, links and the active tab: the
     * terminal green of the dark room, deepened to hold contrast on the claro
     * paper.
     */
    public static Color ACCENT       = new Color(0xDB, 0x61, 0x2F);
    public static Color ACCENT_DARK  = new Color(0xC0, 0x4E, 0x20);
    /** Row selection: a light blue selection that stays legible against the orange accent. */
    public static Color ACCENT_LIGHT = new Color(0xCA, 0xDA, 0xF0);
    /**
     * The colour of switched-on controls: check marks, radio dots, toggles,
     * filter chips, selection bars. Sampled from the reference frames, where it
     * is by far the most common saturated blue.
     */
    public static Color CONTROL      = new Color(0x26, 0x63, 0x9C);
    /** The tint behind a selected card or list row, sampled from the same frames. */
    public static Color CONTROL_TINT = new Color(0xEA, 0xEF, 0xF5);
    /** The fill of an unselected segment in a segmented control. */
    public static Color SEGMENT_OFF  = new Color(0xDF, 0xDF, 0xDF);
    /**
     * Tab titles. The reference keeps an unselected tab near-black rather than
     * greying it out: the selected tab is marked by its underline, not by the
     * others fading. Both values are sampled from the reference frames.
     */
    public static Color TAB_TEXT     = new Color(0x2B, 0x2B, 0x2B);
    public static Color TAB_TEXT_ON  = new Color(0x00, 0x00, 0x00);
    public static Color ACCENT_FAINT = new Color(0xFA, 0xFA, 0xFA);
    /** Softer inner rules: hairlines inside a card, under list rows. */
    public static Color BORDER_SOFT = new Color(0xE9, 0xE9, 0xE9);
    /** Tertiary text: timestamps, footnotes, the quietest labels. */
    public static Color FAINT = new Color(0xA0, 0xA0, 0xA0);
    /**
     * The colour of text drawn on an accent fill: dark against the bright
     * green of the dark theme, white against the deepened claro green.
     * Keep in sync with AgentTheme.ON_ACCENT.
     */
    public static Color ON_ACCENT = new Color(0x2B, 0x14, 0x08);
    /** A translucent halo of the accent, for glow rings around primary controls. */
    public static Color GLOW        = new Color(0xDB, 0x61, 0x2F, 0x2E);
    /** The stronger ring of the pair, for the control that has the focus. */
    public static Color GLOW_STRONG = new Color(0xDB, 0x61, 0x2F, 0x55);

    // ---- the rest of the palette: everything a tool used to hard-code ----
    /** Cards and other raised panels that sit on the page. */
    public static Color CARD        = new Color(0xFF, 0xFF, 0xFF);
    /** Table headers. */
    public static Color HEADER      = new Color(0xEE, 0xEE, 0xEE);
    /** Strokes of small drawn icons (play, pause, dots, section glyphs). */
    public static Color ICON        = new Color(0x55, 0x55, 0x55);
    /** The track of a switched-off toggle. */
    public static Color TOGGLE_OFF  = new Color(0xB8, 0xBC, 0xC2);
    public static Color SCROLL_THUMB       = new Color(0xDF, 0xDF, 0xDF);
    public static Color SCROLL_THUMB_HOVER = new Color(0xC9, 0xC9, 0xC9);
    /** Success: a finished task, a running service. */
    public static Color OK          = new Color(0x3A, 0x9A, 0x4B);
    /** Warning tone: a caution that is not yet a failure. */
    public static Color WARN        = new Color(0xE0, 0x8A, 0x1E);
    /** Error tone: rejected input, a broken response. */
    public static Color ERROR       = new Color(0xCC, 0x00, 0x00);
    /** The search-match highlight in message views. */
    public static Color HIGHLIGHT   = new Color(0xFF, 0xF1, 0x76);
    /** Message syntax colouring: header names and markup tags, the start line, JSON keys, strings, numbers. */
    public static Color CODE_NAME   = new Color(0x00, 0x00, 0x75);
    /** Message text that carries no syntax colour. */
    public static Color CODE_TEXT    = new Color(0x14, 0x14, 0x14);
    /** Parameter, cookie and attribute names. */
    public static Color CODE_PARAM   = new Color(0x00, 0x00, 0xC0);
    /** Parameter, cookie and attribute values. */
    public static Color CODE_VALUE   = new Color(0xA0, 0x10, 0x10);
    /** Markup tag names. */
    public static Color CODE_TAG     = new Color(0xB0, 0x00, 0xC0);
    /** Declarations and comments in markup. */
    public static Color CODE_COMMENT = new Color(0x00, 0x5A, 0x00);
    /** The band behind the line the caret is on. */
    public static Color CURRENT_LINE = new Color(0xF0, 0xF0, 0xF0);
    public static Color CODE_START  = new Color(0x8A, 0x1F, 0x1F);
    public static Color CODE_KEY    = new Color(0x9A, 0x4A, 0x0A);
    public static Color CODE_STRING = new Color(0x00, 0x5A, 0x00);
    public static Color CODE_NUMBER = new Color(0x0B, 0x72, 0x85);
    /** Hex view: the offset column and the text column. */
    public static Color HEX_OFFSET  = new Color(0x88, 0x88, 0x88);
    public static Color HEX_ASCII   = new Color(0x33, 0x55, 0x88);
    /** Line gutter: the line numbers and the rule that sets the gutter off from the text. */
    public static Color GUTTER_TEXT = new Color(0x6B, 0x6B, 0x6B);
    public static Color GUTTER_RULE = new Color(0xDF, 0xDF, 0xDF);
    /** The hairline edge of a notice dialog, a step brighter than the border in the dark room. */
    public static Color NOTICE_EDGE = new Color(0xDF, 0xDF, 0xDF);
    /** The pale band of the out-of-scope banner. */
    public static Color BANNER_WASH = new Color(0xFA, 0xFA, 0xFA);
    /** The outline of the message editor's search field: kept light in the dark room, as drawn. */
    public static Color SEARCH_BORDER = new Color(0xC9, 0xC9, 0xC9);
    /** The colour a finding's evidence is marked with in the message views. */
    public static Color EVIDENCE_MARK = new Color(0xDB, 0x61, 0x2F, 120);
    /** Comparer: backgrounds of deleted, added and modified runs. */
    public static Color DIFF_DELETED  = new Color(0xF7, 0xC9, 0xC9);
    public static Color DIFF_ADDED    = new Color(0xCB, 0xE8, 0xCB);
    public static Color DIFF_MODIFIED = new Color(0xC7, 0xDC, 0xF5);

    /**
     * The severity scale, one language across the dashboard badges, the issue
     * tree and the console's findings. The dark values are the agent console's
     * SEV_* tokens; keep them in sync with barfsuite.agent.ui.AgentTheme.
     */
    public static Color SEV_CRITICAL = new Color(0xCC, 0x00, 0x00);
    public static Color SEV_HIGH     = new Color(0xD5, 0x1F, 0x3D);
    public static Color SEV_MEDIUM   = new Color(0xFF, 0x66, 0x33);
    public static Color SEV_LOW      = new Color(0x26, 0x64, 0x9D);
    public static Color SEV_INFO     = new Color(0xB0, 0xAF, 0xAF);
    /** The console's chat hues: the operator, the model's thoughts, tool output. */
    public static Color USER_BUBBLE  = new Color(0x47, 0x56, 0xE6);
    public static Color THOUGHT      = new Color(0x0E, 0x9F, 0x6E);
    public static Color TOOL         = new Color(0x1F, 0x7F, 0xB8);

    /** Fill of text inputs and combo boxes: a shade off the page, as in the reference. */
    public static Color FIELD        = new Color(0xFB, 0xFB, 0xFB);
    /** Outline of text inputs and combo boxes. */
    public static Color FIELD_BORDER = new Color(0xC9, 0xC9, 0xC9);
    /** The fill of an input that can be typed in or chosen from: a shade off the content white. */
    public static Color FIELD_BG = new Color(0xFB, 0xFB, 0xFB);
    /** Outline of an ordinary (grey) button. */
    public static Color BUTTON_BORDER = new Color(0xDF, 0xDF, 0xDF);
    /** Window chrome: the menu bar, the status bar and secondary panels. */
    public static Color CHROME       = new Color(0xFB, 0xFB, 0xFB);

    /** Whether the dark palette is active (set by {@link #configure}). */
    public static boolean dark = false;

    /**
     * Read the saved theme preference (system property wins, then prefs). Barf
     * Suite's identity is the dark room, so when neither the flag nor a saved
     * preference says otherwise, the dark palette is what opens; an explicit
     * light choice keeps working.
     */
    public static boolean darkPreferred() {
        String flag = System.getProperty("barfsuite.theme");
        if (flag == null) flag = System.getProperty(("open" + "suite") + ".theme");   // a launcher under the former name
        if (flag != null) return flag.equalsIgnoreCase("dark");
        try { return "dark".equalsIgnoreCase(
                java.util.prefs.Preferences.userRoot().node("barfsuite.v1").get("ui.theme", "dark")); }
        catch (Exception e) { return true; }
    }

    /** Point the palette at the light or dark colours. Call before install(). */
    public static void configure(boolean darkMode) {
        dark = darkMode;
        if (darkMode) {
            // Dark palette = the agent console's tokens; keep in sync with
            // barfsuite.agent.ui.AgentTheme. Charcoal surfaces with a cold
            // cast - lifted another shade so long sessions read easier, with
            // soft body text that never glares (BG 212129 → PANEL 26272F →
            // CARD 2B2C35 → RAISED 32333E).
            BG           = new Color(0x21, 0x21, 0x29);
            CONTENT      = new Color(0x2B, 0x2C, 0x35);   // AgentTheme.CARD
            DISABLED_TEXT = new Color(0x94, 0x9A, 0xA8);
            SURFACE      = new Color(0x26, 0x27, 0x2F);   // AgentTheme.PANEL
            SURFACE_2    = new Color(0x32, 0x33, 0x3E);   // AgentTheme.RAISED
            SURFACE_3    = new Color(0x3C, 0x3D, 0x48);
            BORDER       = new Color(0x45, 0x46, 0x4F);   // AgentTheme.BORDER
            TEXT         = new Color(0xC9, 0xCE, 0xDA);
            MUTED        = new Color(0x99, 0xA1, 0xB2);
            ACCENT       = new Color(0x3F, 0xE0, 0x7F);   // AgentTheme.ACCENT, terminal green
            ACCENT_DARK  = new Color(0x2A, 0xA8, 0x5C);   // AgentTheme.ACCENT_DIM
            ACCENT_LIGHT = new Color(0x2B, 0x5F, 0x49);   // selection: the accent drowned in the card colour
            ACCENT_FAINT = new Color(0x31, 0x32, 0x3D);   // zebra stripe: a hair above the content surface
            CARD         = new Color(0x2B, 0x2C, 0x35);   // AgentTheme.CARD
            HEADER       = new Color(0x26, 0x27, 0x2F);   // AgentTheme.PANEL
            ICON         = new Color(0xBC, 0xC2, 0xCE);
            TOGGLE_OFF   = new Color(0x45, 0x46, 0x4F);   // the console's off-track: the border hairline
            SCROLL_THUMB       = new Color(0x45, 0x46, 0x4F);
            SCROLL_THUMB_HOVER = new Color(0x50, 0x51, 0x5B);
            OK           = new Color(0x3F, 0xE0, 0x7F);   // AgentTheme.OK
            HIGHLIGHT    = new Color(0x7A, 0x60, 0x00);
            CODE_NAME    = new Color(0x8F, 0xA8, 0xFF);
            CODE_START   = new Color(0xFF, 0x8A, 0x80);
            CODE_KEY     = new Color(0xE8, 0x95, 0x4A);
            CODE_STRING  = new Color(0xE0, 0xC0, 0x6E);
            CODE_NUMBER  = new Color(0x7F, 0xB8, 0xE8);
            HEX_OFFSET   = new Color(0x7A, 0x7A, 0x7A);
            HEX_ASCII    = new Color(0x8F, 0xB0, 0xE0);
            DIFF_DELETED  = new Color(0x6B, 0x2B, 0x2B);
            DIFF_ADDED    = new Color(0x2B, 0x5B, 0x2B);
            DIFF_MODIFIED = new Color(0x2B, 0x45, 0x66);
            CONTROL       = new Color(0x2A, 0xA8, 0x5C);  // switched-on controls: the accent, dimmed so light marks still read
            CONTROL_TINT  = new Color(0x25, 0x49, 0x3A);
            SEGMENT_OFF   = new Color(0x32, 0x33, 0x3E);  // AgentTheme.RAISED
            TAB_TEXT      = new Color(0xC9, 0xCE, 0xDA);
            TAB_TEXT_ON   = new Color(0xFF, 0xFF, 0xFF);
            BORDER_SOFT   = new Color(0x38, 0x39, 0x44);  // AgentTheme.BORDER_SOFT
            FAINT         = new Color(0x71, 0x77, 0x87);  // AgentTheme.FAINT
            GUTTER_TEXT   = new Color(0x8A, 0x8A, 0x8A);
            GUTTER_RULE   = new Color(0x4A, 0x4A, 0x4A);
            NOTICE_EDGE   = new Color(0x55, 0x55, 0x55);
            BANNER_WASH   = new Color(0x2C, 0x35, 0x40);
            SEARCH_BORDER = FIELD_BORDER;   // the search outline follows the field, like the light theme
            EVIDENCE_MARK = new Color(0xEC, 0x67, 0x3A, 120);
        } else {
            // Claro palette = the dark room's daylight twin (the "Padrão
            // (claro)" option): paper surfaces with a green cast, ink text,
            // and the terminal green deepened so it holds contrast on white.
            // The same ramp the console reads at (BG F3F4F1 → PANEL ECEEE9 →
            // CARD FAFBF9 → RAISED E2E5DE).
            BG           = new Color(0xF3, 0xF4, 0xF1);   // AgentTheme claro BG, paper
            CONTENT      = new Color(0xFA, 0xFB, 0xF9);   // AgentTheme claro CARD
            DISABLED_TEXT = new Color(0x9B, 0xA1, 0x9A);
            SURFACE      = new Color(0xEC, 0xEE, 0xE9);   // AgentTheme claro PANEL
            SURFACE_2    = new Color(0xE2, 0xE5, 0xDE);   // AgentTheme claro RAISED
            SURFACE_3    = new Color(0xD8, 0xDC, 0xD3);
            BORDER       = new Color(0xD5, 0xD9, 0xD0);   // AgentTheme claro BORDER
            TEXT         = new Color(0x19, 0x1D, 0x1A);   // ink
            MUTED        = new Color(0x5A, 0x61, 0x5C);   // AgentTheme claro MUTED
            ACCENT       = new Color(0x0C, 0x9E, 0x58);   // AgentTheme claro ACCENT, the green for white
            ACCENT_DARK  = new Color(0x0B, 0x7D, 0x47);   // AgentTheme claro ACCENT_DIM
            ACCENT_LIGHT = new Color(0xD9, 0xF2, 0xE3);   // selection: the accent washed over white
            ACCENT_FAINT = new Color(0xE9, 0xF4, 0xEE);   // zebra stripe: a hair off the content surface
            CARD         = new Color(0xFA, 0xFB, 0xF9);   // AgentTheme claro CARD
            HEADER       = new Color(0xEC, 0xEE, 0xE9);   // AgentTheme claro PANEL
            ICON         = new Color(0x3A, 0x42, 0x3C);   // ink strokes for drawn icons
            TOGGLE_OFF   = new Color(0xC5, 0xCA, 0xC1);   // the claro off-track: the border hairline
            SCROLL_THUMB       = new Color(0xC7, 0xCC, 0xC3);
            SCROLL_THUMB_HOVER = new Color(0xB2, 0xB8, 0xAD);
            OK           = new Color(0x0C, 0x9E, 0x58);   // AgentTheme claro OK
            HIGHLIGHT    = new Color(0xFF, 0xF1, 0x76);
            CODE_NAME    = new Color(0x00, 0x00, 0x75);
            CODE_START   = new Color(0x8A, 0x1F, 0x1F);
            CODE_KEY     = new Color(0x9A, 0x4A, 0x0A);
            CODE_STRING  = new Color(0x00, 0x5A, 0x00);
            CODE_NUMBER  = new Color(0x0B, 0x72, 0x85);
            HEX_OFFSET   = new Color(0x88, 0x88, 0x88);
            HEX_ASCII    = new Color(0x33, 0x55, 0x88);
            DIFF_DELETED  = new Color(0xF7, 0xC9, 0xC9);
            DIFF_ADDED    = new Color(0xCB, 0xE8, 0xCB);
            DIFF_MODIFIED = new Color(0xC7, 0xDC, 0xF5);
            CONTROL       = new Color(0x0C, 0x9E, 0x58);  // switched-on controls: the claro accent itself
            CONTROL_TINT  = new Color(0xE3, 0xF3, 0xEA);
            SEGMENT_OFF   = new Color(0xE2, 0xE5, 0xDE);  // AgentTheme claro RAISED
            TAB_TEXT      = new Color(0x5A, 0x61, 0x5C);
            TAB_TEXT_ON   = new Color(0x0F, 0x1A, 0x12);
            BORDER_SOFT   = new Color(0xE2, 0xE5, 0xDE);  // AgentTheme claro BORDER_SOFT
            FAINT         = new Color(0x8B, 0x92, 0x8C);  // AgentTheme claro FAINT
            GUTTER_TEXT   = MUTED;
            GUTTER_RULE   = BORDER;
            NOTICE_EDGE   = BORDER;
            BANNER_WASH   = ACCENT_FAINT;
            SEARCH_BORDER = FIELD_BORDER;
            EVIDENCE_MARK = alpha(ACCENT, 120);
        }
        CODE_TEXT     = darkMode ? new Color(0xDE, 0xDE, 0xDE) : new Color(0x14, 0x14, 0x14);
        CODE_PARAM    = darkMode ? new Color(0x7F, 0xB0, 0xFF) : new Color(0x00, 0x00, 0xC0);
        CODE_VALUE    = darkMode ? new Color(0xFF, 0x8A, 0x80) : new Color(0xA0, 0x10, 0x10);
        CODE_TAG      = darkMode ? new Color(0xE0, 0x8C, 0xF0) : new Color(0xB0, 0x00, 0xC0);
        CODE_COMMENT  = darkMode ? new Color(0x7F, 0xCC, 0x7F) : new Color(0x00, 0x5A, 0x00);
        CURRENT_LINE  = darkMode ? new Color(0x32, 0x33, 0x3E) : new Color(0xF0, 0xF0, 0xF0);
        FIELD         = darkMode ? new Color(0x32, 0x33, 0x3E) : new Color(0xFA, 0xFB, 0xF9);
        FIELD_BORDER  = darkMode ? new Color(0x45, 0x46, 0x4F) : new Color(0xC5, 0xCA, 0xC1);
        FIELD_BG      = darkMode ? new Color(0x32, 0x33, 0x3E) : new Color(0xFA, 0xFB, 0xF9);
        BUTTON_BORDER = darkMode ? new Color(0x4F, 0x50, 0x5A) : new Color(0xC9, 0xCE, 0xC6);
        CHROME        = darkMode ? new Color(0x26, 0x27, 0x2F) : new Color(0xEC, 0xEE, 0xE9);
        // Status and severity: the console's tones in either palette. Keep the
        // values in sync with barfsuite.agent.ui.AgentTheme.sync.
        WARN          = darkMode ? new Color(0xFF, 0xB0, 0x20) : new Color(0xB4, 0x53, 0x09);
        ERROR         = darkMode ? new Color(0xFF, 0x3B, 0x4E) : new Color(0xD3, 0x26, 0x3F);
        SEV_CRITICAL  = darkMode ? new Color(0xFF, 0x3B, 0x4E) : new Color(0xD3, 0x26, 0x3F);
        SEV_HIGH      = darkMode ? new Color(0xFF, 0x6B, 0x4A) : new Color(0xE8, 0x59, 0x0C);
        SEV_MEDIUM    = darkMode ? new Color(0xFF, 0xB0, 0x20) : new Color(0xB9, 0x89, 0x00);
        SEV_LOW       = darkMode ? new Color(0x4F, 0xC3, 0xF7) : new Color(0x02, 0x84, 0xC7);
        SEV_INFO      = darkMode ? new Color(0x9F, 0xA8, 0xBC) : new Color(0x6E, 0x74, 0x80);
        ON_ACCENT     = darkMode ? new Color(0x05, 0x14, 0x0B) : new Color(0xFF, 0xFF, 0xFF);
        GLOW          = darkMode ? new Color(0x3F, 0xE0, 0x7F, 0x2E) : new Color(0x0C, 0x9E, 0x58, 0x2E);
        GLOW_STRONG   = darkMode ? new Color(0x3F, 0xE0, 0x7F, 0x55) : new Color(0x0C, 0x9E, 0x58, 0x55);
        USER_BUBBLE   = darkMode ? new Color(0x5B, 0x6B, 0xFF) : new Color(0x4F, 0x5B, 0xD5);
        THOUGHT       = darkMode ? new Color(0x57, 0xF2, 0x87) : new Color(0x0E, 0x9F, 0x6E);
        TOOL          = darkMode ? new Color(0x4F, 0xC3, 0xF7) : new Color(0x02, 0x84, 0xC7);
        // The console's tokens follow the same palette, so the agent wears
        // whichever skin the suite wears.
        barfsuite.agent.ui.AgentTheme.sync(darkMode);
        // The shared colour copies in Ui follow the theme however late the Ui
        // class was first loaded.
        Ui.sync();
    }

    /** The reference's default interface font size. */
    public static final int DEFAULT_FONT_SIZE = 11;

    /**
     * The interface font size: Settings > User interface > Display > Font size,
     * read once at startup (a change takes effect on the next launch, as a
     * scale or theme change does).
     */
    public static int baseFontSize() {
        int size = chosenFontSize();
        // macOS takes no fractional interface scale from Java, so there the scale enlarges the text.
        return barfsuite.core.Os.MAC ? Math.max(9, Math.min(32, (int) Math.round(size * UiScale.desired()))) : size;
    }

    private static int chosenFontSize() {
        String flag = System.getProperty("barfsuite.fontSize");
        try {
            String v = flag != null ? flag
                    : java.util.prefs.Preferences.userRoot().node("barfsuite.v1").get("ui.fontSize", null);
            if (v != null) return Math.max(9, Math.min(24, Integer.parseInt(v.trim())));
        } catch (Exception ignored) {}
        int desktop = desktopFontSize();
        return desktop > 0 ? desktop : DEFAULT_FONT_SIZE;
    }

    /**
     * The desktop's own interface font size in pixels, or 0 when the desktop
     * does not say. The reference follows it (a 10 point font at 96 dpi is 13
     * pixels), so on a real desktop both draw at the same size; only a bare
     * display with no desktop settings falls back to the smaller default.
     */
    static int desktopFontSize() {
        try {
            Toolkit tk = Toolkit.getDefaultToolkit();
            Object dpiValue = tk.getDesktopProperty("gnome.Xft/DPI");
            double dpi = dpiValue instanceof Integer i && i > 0 ? i / 1024.0 : 96.0;
            return pixelSize(String.valueOf(tk.getDesktopProperty("gnome.Gtk/FontName")), dpi);
        } catch (RuntimeException | Error e) {
            return 0;
        }
    }

    /** "Noto Sans 10" at 96 dpi is 13 pixels; 0 when the name carries no size. */
    static int pixelSize(String fontName, double dpi) {
        if (fontName == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*$").matcher(fontName.trim());
        if (!m.find()) return 0;
        double px = Double.parseDouble(m.group(1)) * dpi / 72.0;
        return px < 9 || px > 24 ? 0 : (int) Math.floor(px + 0.4);
    }

    public static final int FONT_SIZE = baseFontSize();
    public static final Font FONT      = new Font("Dialog", Font.PLAIN, FONT_SIZE);
    public static final Font FONT_BOLD = new Font("Dialog", Font.BOLD, FONT_SIZE);

    /** Corner radius shared by buttons, fields and cards. */
    public static final int RADIUS = 4;

    /** Client property that marks a button as the primary action of its panel. */
    public static final String PRIMARY = "barfsuite.primary";

    /** Install the theme. Call once, before any component is created. */
    /** How text is smoothed: what the desktop asks for (subpixel on an LCD), or plain smoothing when it does not say. */
    private static Object textAa = RenderingHints.VALUE_TEXT_ANTIALIAS_ON;
    private static Object lcdContrast;

    /**
     * Read the desktop's text smoothing, as the reference does. Forcing plain
     * greyscale instead made every label look lighter and thinner than the
     * reference on a desktop that uses subpixel rendering.
     * {@code -Dbarfsuite.textSmoothing=grey|lcd} overrides it.
     */
    static void readTextSmoothing() {
        Object aa = null;
        String flag = System.getProperty("barfsuite.textSmoothing", "");
        if (flag.equalsIgnoreCase("lcd")) aa = RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB;
        else if (flag.equalsIgnoreCase("grey") || flag.equalsIgnoreCase("gray")) aa = RenderingHints.VALUE_TEXT_ANTIALIAS_ON;
        else {
            try {
                if (Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints") instanceof java.util.Map<?, ?> hints) {
                    aa = hints.get(RenderingHints.KEY_TEXT_ANTIALIASING);
                    lcdContrast = hints.get(RenderingHints.KEY_TEXT_LCD_CONTRAST);
                }
            } catch (RuntimeException ignored) {}
        }
        if (aa == null || aa == RenderingHints.VALUE_TEXT_ANTIALIAS_OFF || aa == RenderingHints.VALUE_TEXT_ANTIALIAS_DEFAULT)
            aa = RenderingHints.VALUE_TEXT_ANTIALIAS_ON;
        textAa = aa;
    }

    /** Smooth text drawn by hand the way every label and field is smoothed. */
    public static void textSmoothing(Graphics g) {
        if (!(g instanceof Graphics2D g2)) return;
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, textAa);
        if (lcdContrast != null) g2.setRenderingHint(RenderingHints.KEY_TEXT_LCD_CONTRAST, lcdContrast);
    }

    /**
     * On a Mac, Command does whatever Control does in every field, list, table
     * and tree: the look and feel binds copy, paste, select all and the rest to
     * Control only. Control keeps its bindings.
     */
    static void commandKeys(UIDefaults d) {
        for (Object k : new java.util.ArrayList<>(d.keySet())) {
            if (!(k instanceof String key) || !key.endsWith("InputMap") || !(d.get(key) instanceof InputMap m) || m.keys() == null) continue;
            for (KeyStroke ks : m.keys()) {
                int mod = ks.getModifiers();
                if (ks.getKeyCode() == java.awt.event.KeyEvent.VK_UNDEFINED || (mod & InputEvent.CTRL_DOWN_MASK) == 0
                        || (mod & InputEvent.META_DOWN_MASK) != 0) continue;
                // 0x2 is the old-style Control bit, which a keystroke reports alongside the new one.
                KeyStroke cmd = KeyStroke.getKeyStroke(ks.getKeyCode(), (mod & ~(InputEvent.CTRL_DOWN_MASK | 0x2)) | InputEvent.META_DOWN_MASK, ks.isOnKeyRelease());
                if (m.get(cmd) == null) m.put(cmd, m.get(ks));
            }
        }
    }

    public static void install() {
        configure(darkPreferred());
        MetalLookAndFeel.setCurrentTheme(new Palette());
        try { UIManager.setLookAndFeel(new MetalLookAndFeel()); } catch (Exception ignored) {}
        if (barfsuite.core.Os.MAC) commandKeys(UIManager.getLookAndFeelDefaults());
        readTextSmoothing();
        UIManager.put(RenderingHints.KEY_TEXT_ANTIALIASING, textAa);
        if (lcdContrast != null) UIManager.put(RenderingHints.KEY_TEXT_LCD_CONTRAST, lcdContrast);

        UIDefaults d = UIManager.getDefaults();
        ColorUIResource bg = new ColorUIResource(BG), surface = new ColorUIResource(SURFACE),
                border = new ColorUIResource(BORDER), text = new ColorUIResource(TEXT),
                muted = new ColorUIResource(MUTED), sel = new ColorUIResource(ACCENT_LIGHT),
                content = new ColorUIResource(CONTENT), disabledText = new ColorUIResource(DISABLED_TEXT),
                // Menus wear the accent as a quiet wash over the page rather
                // than the solid selection block the rows use.
                menuSel = new ColorUIResource(wash(BG, ACCENT, 0x2E));
        FontUIResource font = new FontUIResource(FONT);

        // The option dialogs' buttons follow the language: set once here, every
        // JOptionPane in the suite (OK/Cancel forms and Yes/No questions) speaks it.
        d.put("OptionPane.okButtonText", Lang.t("OK", "OK"));
        d.put("OptionPane.cancelButtonText", Lang.t("Cancel", "Cancelar"));
        d.put("OptionPane.yesButtonText", Lang.t("Yes", "Sim"));
        d.put("OptionPane.noButtonText", Lang.t("No", "Não"));

        for (String k : new String[]{"Button.font", "ToggleButton.font", "Label.font", "CheckBox.font",
                "RadioButton.font", "ComboBox.font", "TextField.font", "TextArea.font", "TabbedPane.font",
                "Table.font", "TableHeader.font", "Tree.font", "List.font", "Menu.font", "MenuItem.font",
                "MenuBar.font", "ToolTip.font", "ProgressBar.font", "TitledBorder.font", "OptionPane.font",
                "CheckBoxMenuItem.font", "RadioButtonMenuItem.font", "PopupMenu.font", "Spinner.font",
                "PasswordField.font", "EditorPane.font", "TextPane.font", "FormattedTextField.font"}) {
            d.put(k, font);
        }

        // Surfaces
        d.put("Panel.background", bg);
        d.put("Viewport.background", content);
        d.put("ScrollPane.background", bg);
        d.put("SplitPane.background", bg);
        d.put("TabbedPane.background", bg);
        d.put("TabbedPane.contentAreaColor", bg);
        d.put("OptionPane.background", bg);
        d.put("Label.foreground", text);
        d.put("control", bg);

        // Tabs: text with an accent underline, no boxes.
        d.put("TabbedPaneUI", FlatTabbedPaneUI.class.getName());
        d.put("TabbedPane.foreground", muted);
        d.put("TabbedPane.selectedForeground", text);
        d.put("TabbedPane.tabInsets", new Insets(8, 15, 7, 15));
        d.put("TabbedPane.tabAreaInsets", new Insets(0, 0, 0, 0));
        d.put("TabbedPane.contentBorderInsets", new Insets(1, 0, 0, 0));
        d.put("TabbedPane.selectedTabPadInsets", new Insets(0, 0, 0, 0));
        d.put("TabbedPane.tabRunOverlay", 0);

        // Buttons: flat, rounded, with a filled accent variant.
        d.put("ButtonUI", FlatButtonUI.class.getName());
        d.put("ToggleButtonUI", FlatButtonUI.class.getName());
        d.put("Button.foreground", text);
        d.put("ToggleButton.foreground", text);
        d.put("Button.disabledText", disabledText);
        d.put("ToggleButton.disabledText", disabledText);
        // The padding lives in the border so the flat shape keeps its size.
        d.put("Button.border", new javax.swing.plaf.BorderUIResource.EmptyBorderUIResource(3, 21, 3, 21));
        d.put("ToggleButton.border", new javax.swing.plaf.BorderUIResource.EmptyBorderUIResource(3, 21, 3, 21));
        d.put("Button.font", new FontUIResource(FONT_BOLD));
        d.put("ToggleButton.font", new FontUIResource(FONT_BOLD));
        d.put("Button.margin", new Insets(0, 0, 0, 0));
        d.put("ToggleButton.margin", new Insets(0, 0, 0, 0));

        // Inputs
        Border fieldBorder = new RoundedBorder(FIELD_BORDER, CONTROL, RADIUS * 2, new Insets(3, 6, 3, 6));
        d.put("TextField.border", fieldBorder);
        d.put("PasswordField.border", fieldBorder);
        d.put("FormattedTextField.border", fieldBorder);
        // An input you can use is a shade off white with a firm outline; one
        // you cannot is white with the page's hairline.
        d.put("TextArea.background", content);
        d.put("TextField.selectionBackground", sel);
        d.put("TextArea.selectionBackground", sel);
        d.put("TextField.selectionForeground", text);
        d.put("TextArea.selectionForeground", text);
        d.put("TextField.caretForeground", text);
        // Every text component, including the styled panes the message views
        // and advisories use, takes the page colours; otherwise they keep the
        // look and feel's white, which the dark theme cannot carry.
        for (String k : new String[]{"TextPane", "EditorPane", "TextArea", "TextField",
                "PasswordField", "FormattedTextField"}) {
            d.put(k + ".background", content);
            d.put(k + ".foreground", text);
            d.put(k + ".caretForeground", text);
            d.put(k + ".selectionBackground", sel);
            d.put(k + ".selectionForeground", text);
            // A read-only viewer keeps the page colour: the request and
            // response editors are not editable, and the reference draws them
            // on white like any other page. Only a genuinely disabled field is
            // greyed, which is what disabledBackground covers.
            d.put(k + ".inactiveBackground", content);
            d.put(k + ".inactiveForeground", text);
            d.put(k + ".disabledBackground", surface);
        }
        for (String k : new String[]{"TextField", "PasswordField", "FormattedTextField"}) {
            d.put(k + ".background", new ColorUIResource(FIELD_BG));
            d.put(k + ".inactiveBackground", new ColorUIResource(FIELD));
            d.put(k + ".disabledBackground", content);
        }
        d.put("List.background", content);
        d.put("List.foreground", text);
        d.put("Tree.foreground", text);
        d.put("Tree.textForeground", text);
        d.put("Tree.textBackground", content);
        d.put("Table.focusCellForeground", text);
        d.put("Spinner.background", content);
        d.put("Spinner.foreground", text);
        // A menu item that cannot be chosen is a mid grey that still reads (78, 80, 83 as measured), not washed out.
        ColorUIResource menuOff = dark ? disabledText : new ColorUIResource(new Color(0x4E, 0x50, 0x53));
        for (String k : new String[]{ "MenuItem", "Menu", "CheckBoxMenuItem", "RadioButtonMenuItem" }) d.put(k + ".disabledForeground", menuOff);
        d.put("Label.disabledForeground", disabledText);
        d.put("ComboBox.disabledForeground", disabledText);
        d.put("CheckBox.disabledText", disabledText);
        d.put("RadioButton.disabledText", disabledText);
        d.put("ComboBoxUI", FlatComboBoxUI.class.getName());
        d.put("ComboBox.background", new ColorUIResource(FIELD_BG));
        d.put("ComboBox.disabledBackground", content);
        d.put("ComboBox.foreground", text);
        d.put("ComboBox.selectionBackground", sel);
        d.put("ComboBox.selectionForeground", text);
        d.put("ComboBox.border", new RoundedBorder(FIELD_BORDER, CONTROL, RADIUS * 2, new Insets(2, 6, 2, 2)));
        d.put("ComboBox.squareButton", Boolean.FALSE);
        d.put("ComboBox.padding", new Insets(0, 0, 0, 0));
        d.put("CheckBox.icon", new CheckIcon(false));
        d.put("RadioButton.icon", new CheckIcon(true));
        // A radio or tick box starts at its own left edge and is 22px tall, the
        // height of a field, so a row of either lines up with the controls beside it.
        d.put("RadioButton.margin", new javax.swing.plaf.InsetsUIResource(0, 0, 0, 0));
        d.put("CheckBox.margin", new javax.swing.plaf.InsetsUIResource(0, 0, 0, 0));
        d.put("RadioButton.border", new javax.swing.plaf.BorderUIResource.EmptyBorderUIResource(3, 0, 3, 0));
        d.put("CheckBox.border", new javax.swing.plaf.BorderUIResource.EmptyBorderUIResource(3, 0, 3, 0));
        d.put("CheckBox.foreground", text);
        d.put("RadioButton.foreground", text);

        // Scrollbars: thin, no arrow buttons.
        d.put("ScrollBarUI", FlatScrollBarUI.class.getName());
        d.put("ScrollBar.width", 10);
        d.put("ScrollBar.background", bg);
        d.put("ScrollBar.track", bg);

        // Tables and trees
        d.put("TableUI", barfsuite.ui.theme.FlatTableUI.class.getName());
        d.put("Table.background", content);
        d.put("Table.foreground", text);
        d.put("Table.gridColor", border);
        d.put("Table.selectionBackground", sel);
        d.put("Table.selectionForeground", text);
        // Zebra striping (Settings > Display > Table appearance), on by default as
        // in the reference: every standard cell renderer honours this colour.
        boolean zebra = true;
        try { zebra = !"off".equals(java.util.prefs.Preferences.userRoot().node("barfsuite.v1").get("ui.zebra", "on")); }
        catch (Exception ignored) {}
        if (zebra) d.put("Table.alternateRowColor", new ColorUIResource(ACCENT_FAINT));
        // Cells share the header's left padding, so a column's title and values line up.
        d.put("Table.focusCellHighlightBorder", BorderFactory.createEmptyBorder(1, 4, 1, 4));
        d.put("Table.cellNoFocusBorder", BorderFactory.createEmptyBorder(1, 4, 1, 4));
        d.put("Table.focusSelectedCellHighlightBorder", BorderFactory.createEmptyBorder(1, 4, 1, 4));
        // The sort mark is a thin chevron beside the title, not a filled triangle.
        boolean usual = FONT_SIZE > DEFAULT_FONT_SIZE;
        d.put("Table.ascendingSortIcon", usual ? Glyphs.sortMark(TEXT, true) : Glyphs.chevron(12, TEXT, 2, 1.2f));
        d.put("Table.descendingSortIcon", usual ? Glyphs.sortMark(TEXT, false) : Glyphs.chevron(12, TEXT, 1, 1.2f));
        d.put("TableHeader.background", new ColorUIResource(HEADER));
        d.put("TableHeader.foreground", text);
        d.put("TableHeader.cellBorder", BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 1, BORDER),
                // At the usual 13px a title stands 1px lower in its 25px than at the fallback size.
                FONT_SIZE > DEFAULT_FONT_SIZE ? BorderFactory.createEmptyBorder(5, 3, 3, 2) : BorderFactory.createEmptyBorder(4, 3, 4, 2)));
        d.put("TableHeader.font", font);
        d.put("Tree.background", content);
        d.put("Tree.selectionBackground", sel);
        d.put("Tree.selectionForeground", text);
        d.put("Tree.selectionBorderColor", sel);
        d.put("Tree.rowHeight", 20);
        d.put("Tree.expandedIcon", Glyphs.chevron(12, MUTED, 1));
        d.put("Tree.collapsedIcon", Glyphs.chevron(12, MUTED, 0));
        d.put("Tree.leftChildIndent", 10);
        d.put("Tree.rightChildIndent", 12);
        d.put("Tree.paintLines", Boolean.FALSE);
        d.put("Tree.lineTypeDashed", Boolean.FALSE);
        d.put("List.selectionBackground", sel);
        d.put("List.selectionForeground", text);

        // Split panes: a plain hairline divider.
        d.put("SplitPaneUI", FlatSplitPaneUI.class.getName());
        d.put("SplitPane.dividerSize", 1);
        d.put("SplitPaneDivider.border", BorderFactory.createEmptyBorder());
        d.put("SplitPane.border", BorderFactory.createEmptyBorder());
        d.put("SplitPane.background", bg);

        // Menus
        d.put("MenuBar.gradient", null);
        d.put("MenuBar.background", new ColorUIResource(CHROME));
        d.put("MenuBar.border", BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER));
        d.put("Menu.background", new ColorUIResource(CHROME));
        d.put("Menu.foreground", text);
        d.put("Menu.selectionBackground", menuSel);
        d.put("Menu.selectionForeground", text);
        d.put("Menu.border", new MenuBorder());
        // Menu rows: 22px tall with a 28px gutter, shortcuts in the text colour
        // joined by a plus, and a thin chevron on rows that open a submenu.
        for (String k : new String[]{"MenuItem", "CheckBoxMenuItem", "RadioButtonMenuItem", "Menu"}) {
            d.put(k + ".acceleratorForeground", text);
            d.put(k + ".acceleratorSelectionForeground", text);
            d.put(k + ".acceleratorDelimiter", "+");
            d.put(k + ".acceleratorFont", font);
            // Swing rounds a row's height up to an odd number unless told not to; the reference's rows are 22px.
            d.put(k + ".evenHeight", Boolean.TRUE);
        }
        d.put("Menu.arrowIcon", new MenuChevron());
        d.put("MenuItem.background", bg);
        d.put("MenuItem.selectionBackground", menuSel);
        d.put("MenuItem.selectionForeground", text);
        d.put("MenuItem.border", BorderFactory.createEmptyBorder(4, 24, 4, 0));
        // A ticked row shows a bare tick in the gutter and its text on the same edge as every other row.
        d.put("CheckBoxMenuItem.border", BorderFactory.createEmptyBorder(4, 24, 4, 0));
        d.put("RadioButtonMenuItem.border", BorderFactory.createEmptyBorder(4, 24, 4, 0));
        d.put("PopupMenuSeparatorUI", MenuRule.class.getName());
        d.put("CheckBoxMenuItem.checkIcon", new MenuTick());
        d.put("RadioButtonMenuItem.checkIcon", new MenuTick());
        d.put("CheckBoxMenuItem.background", bg);
        d.put("RadioButtonMenuItem.background", bg);
        d.put("CheckBoxMenuItem.selectionBackground", menuSel);
        d.put("RadioButtonMenuItem.selectionBackground", menuSel);
        d.put("CheckBoxMenuItem.selectionForeground", text);
        d.put("RadioButtonMenuItem.selectionForeground", text);
        d.put("PopupMenu.background", bg);
        d.put("PopupMenu.border", new PopFrame());
        d.put("Separator.foreground", border);
        d.put("Separator.background", bg);

        // Progress, tooltips, dialogs
        d.put("ProgressBarUI", "javax.swing.plaf.basic.BasicProgressBarUI");
        d.put("ProgressBar.foreground", new ColorUIResource(ACCENT));
        d.put("ProgressBar.background", new ColorUIResource(SURFACE_2));
        d.put("ProgressBar.selectionForeground", bg);
        d.put("ProgressBar.selectionBackground", text);
        d.put("ProgressBar.border", BorderFactory.createEmptyBorder());
        d.put("ToolTip.background", new ColorUIResource(TEXT));
        d.put("ToolTip.foreground", bg);
        d.put("ToolTip.border", BorderFactory.createEmptyBorder(5, 8, 5, 8));
        d.put("OptionPane.messageForeground", text);
        // Every message and question window alike: its content clear of the frame,
        // its buttons one size, together at the right with the answer that goes ahead last.
        d.put("OptionPane.border", BorderFactory.createEmptyBorder(Ui.em(14), Ui.em(16), Ui.em(12), Ui.em(16)));
        d.put("OptionPane.buttonAreaBorder", BorderFactory.createEmptyBorder(Ui.em(14), 0, 0, 0));
        d.put("OptionPane.buttonOrientation", SwingConstants.RIGHT);
        d.put("OptionPane.sameSizeButtons", Boolean.TRUE);
        d.put("OptionPane.buttonMinimumWidth", Ui.em(84));
        d.put("OptionPane.isYesLast", Boolean.TRUE);
        fitOptionWindows();
        d.put("OptionPane.informationIcon", new DialogIcon(DialogIcon.Kind.INFO));
        d.put("OptionPane.questionIcon", new DialogIcon(DialogIcon.Kind.QUESTION));
        d.put("OptionPane.warningIcon", new DialogIcon(DialogIcon.Kind.WARNING));
        d.put("OptionPane.errorIcon", new DialogIcon(DialogIcon.Kind.ERROR));
        d.put("TitledBorder.titleColor", text);
        d.put("TabbedPane.focus", new Color(0, 0, 0, 0));
        // The last of the stock chrome, closed out in the suite's own language.
        BarfKit.install(d);
    }

    /** The tint colour blended over a base at the given alpha - a wash, not a block. */
    private static Color wash(Color base, Color tint, int alpha) {
        return new Color((tint.getRed() * alpha + base.getRed() * (255 - alpha)) / 255,
                (tint.getGreen() * alpha + base.getGreen() * (255 - alpha)) / 255,
                (tint.getBlue() * alpha + base.getBlue() * (255 - alpha)) / 255);
    }

    /**
     * The same colour at another opacity: a translucent wash of a token, for
     * glows, scrims and tints drawn over the palette. Call sites read this
     * instead of rebuilding a colour from {@code getRed()/getGreen()/getBlue()},
     * so the base always stays a token and follows the theme.
     */
    public static Color alpha(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
    }

    /**
     * An HTML editor kit whose page colours follow the theme. A plain
     * {@code JEditorPane} renders HTML in black on white whatever the look and
     * feel says, which the dark theme cannot carry; every HTML pane (the
     * response render, advisories, issue definitions) takes this kit. A page
     * that brings its own styles still overrides these, as a render should.
     */
    public static javax.swing.text.html.HTMLEditorKit htmlKit() {
        javax.swing.text.html.HTMLEditorKit kit = new javax.swing.text.html.HTMLEditorKit();
        javax.swing.text.html.StyleSheet ss = new javax.swing.text.html.StyleSheet();
        ss.addStyleSheet(kit.getStyleSheet());
        ss.addRule(String.format("body { color: #%06X; background-color: #%06X; font-family: sans-serif; }",
                TEXT.getRGB() & 0xFFFFFF, BG.getRGB() & 0xFFFFFF));
        ss.addRule(String.format("a { color: #%06X; }", ACCENT.getRGB() & 0xFFFFFF));
        ss.addRule(String.format("pre, code { color: #%06X; }", TEXT.getRGB() & 0xFFFFFF));
        kit.setStyleSheet(ss);
        return kit;
    }

    /** A rounded hairline border for cards and grouped content. */
    public static Border cardBorder() {
        return new RoundedBorder(BORDER, null, RADIUS + 2, new Insets(10, 12, 10, 12));
    }

    /** Mark a button as the panel's primary action: filled with the accent. */
    public static <B extends AbstractButton> B primary(B b) {
        b.putClientProperty(PRIMARY, Boolean.TRUE);
        return b;
    }

    /**
     * Padding of a menu title. On the menu bar it is a compact label; inside a
     * popup (a row that opens a submenu) it takes the same gutter and height as
     * an ordinary item, so every row of a menu starts on one edge.
     */
    /** The rule between groups of menu rows: one pixel, with no space of its own, as the reference draws it. */
    public static final class MenuRule extends javax.swing.plaf.basic.BasicPopupMenuSeparatorUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new MenuRule(); }
        @Override public Dimension getPreferredSize(JComponent c) { return new Dimension(0, 1); }
        @Override public void paint(Graphics g, JComponent c) {
            g.setColor(BORDER);
            g.fillRect(0, 0, c.getWidth(), 1);
        }
    }

    /** The chevron on a row that opens a submenu: 6 by 10, standing 7px in from the menu's right edge. */
    private static final class MenuChevron implements Icon, javax.swing.plaf.UIResource {
        @Override public int getIconWidth() { return 11; }
        @Override public int getIconHeight() { return 10; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            // The armed row's chevron lights in the accent, like the tick does.
            g2.setColor(armed(c) ? ACCENT : c.isEnabled() ? TEXT : MUTED);
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            java.awt.geom.Path2D.Float p = new java.awt.geom.Path2D.Float();
            p.moveTo(x + 4.8f, y + 0.6f);
            p.lineTo(x + 9.4f, y + 5f);
            p.lineTo(x + 4.8f, y + 9.4f);
            g2.draw(p);
            g2.dispose();
        }
    }

    /** The mark on a ticked menu row: no box, drawn in the gutter to the left of where the icon would sit. */
    private static final class MenuTick implements Icon, javax.swing.plaf.UIResource {
        @Override public int getIconWidth() { return 0; }
        @Override public int getIconHeight() { return 9; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            if (!(c instanceof AbstractButton b) || !b.isSelected()) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setColor(armed(c) ? ACCENT : c.isEnabled() ? TEXT : MUTED);
            g2.setStroke(new BasicStroke(1.9f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            int left = x - 18, top = y;
            java.awt.geom.Path2D.Float tick = new java.awt.geom.Path2D.Float();
            tick.moveTo(left + 0.8f, top + 4.6f);
            tick.lineTo(left + 3.6f, top + 7.6f);
            tick.lineTo(left + 9.2f, top + 0.8f);
            g2.draw(tick);
            g2.dispose();
        }
    }

    /** Whether a menu row is the one under the pointer - the lit state. */
    private static boolean armed(Component c) {
        return c instanceof JMenuItem mi && mi.isArmed() && c.isEnabled();
    }

    private static final class MenuBorder extends javax.swing.border.AbstractBorder implements javax.swing.plaf.UIResource {
    public static final long serialVersionUID = 1791229532971798321L;
        @Override public Insets getBorderInsets(Component c, Insets in) {
            boolean top = !(c instanceof JMenu m) || m.isTopLevelMenu();
            // In the title bar a menu's name is lit over the bar's whole height, as the reference's is.
            boolean inTitle = top && SwingUtilities.getAncestorOfClass(TitleBar.class, c) != null;
            if (inTitle) in.set(9, 8, 9, 8); else if (top) in.set(4, 8, 4, 8); else in.set(3, 24, 3, 0);
            return in;
        }
        @Override public Insets getBorderInsets(Component c) { return getBorderInsets(c, new Insets(0, 0, 0, 0)); }
    }

    /** Popup frame: hairline ring, breathing room, and the suite's gradient
     *  hairline fading across the top edge - the popups' signature finish
     *  (the same line the agent strip wears). */
    private static final class PopFrame extends javax.swing.border.AbstractBorder implements javax.swing.plaf.UIResource {
    public static final long serialVersionUID = 1791229532971798322L;
        @Override public Insets getBorderInsets(Component c, Insets in) {
            in.set(7, 2, 6, 2);
            return in;
        }
        @Override public Insets getBorderInsets(Component c) { return getBorderInsets(c, new Insets(0, 0, 0, 0)); }
        @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(BORDER);
            g2.drawRect(x, y, w - 1, h - 1);
            // the accent→violet hairline across the top, fading right
            g2.setPaint(new GradientPaint(x + w * 0.1f, y + 1f, Theme.ACCENT,
                    x + Math.max(1, w * 0.9f), y + 1f, Theme.USER_BUBBLE));
            g2.setComposite(AlphaComposite.SrcOver.derive(0.5f));
            g2.drawLine(x + 1, y + 1, x + w - 2, y + 1);
            g2.dispose();
        }
    }

    /** The base colours the look and feel falls back to for anything not styled here. */
    private static final class Palette extends DefaultMetalTheme {
        private final ColorUIResource p1 = new ColorUIResource(ACCENT_DARK);
        private final ColorUIResource p2 = new ColorUIResource(ACCENT);
        private final ColorUIResource p3 = new ColorUIResource(ACCENT_LIGHT);
        private final ColorUIResource s1 = new ColorUIResource(BORDER);
        private final ColorUIResource s2 = new ColorUIResource(SURFACE_2);
        private final ColorUIResource s3 = new ColorUIResource(BG);
        private final ColorUIResource black = new ColorUIResource(TEXT);
        private final FontUIResource font = new FontUIResource(FONT);
        @Override public String getName() { return "Barf Suite"; }
        @Override protected ColorUIResource getPrimary1() { return p1; }
        @Override protected ColorUIResource getPrimary2() { return p2; }
        @Override protected ColorUIResource getPrimary3() { return p3; }
        @Override protected ColorUIResource getSecondary1() { return s1; }
        @Override protected ColorUIResource getSecondary2() { return s2; }
        @Override protected ColorUIResource getSecondary3() { return s3; }
        @Override protected ColorUIResource getBlack() { return black; }
        @Override public FontUIResource getControlTextFont() { return font; }
        @Override public FontUIResource getSystemTextFont() { return font; }
        @Override public FontUIResource getUserTextFont() { return font; }
        @Override public FontUIResource getMenuTextFont() { return font; }
        @Override public FontUIResource getWindowTitleFont() { return font; }
        @Override public FontUIResource getSubTextFont() { return font; }
    }

    private static boolean fittingOptionWindows;

    private static void raise(Dialog d) {
        if (!d.isShowing()) return;
        d.toFront();
        d.requestFocus();
    }

    /** Bring forward the waiting question that holds {@code w} up, if there is one. */
    private static void raiseQuestionsOver(Window w) {
        for (Window o : Window.getWindows()) {
            if (!(o instanceof Dialog d) || !d.isModal() || !d.isShowing()) continue;
            // The question belongs to this window, or to one this window belongs to.
            for (Window up = d.getOwner(); up != null; up = up.getOwner()) {
                if (up == w) { raise(d); return; }
            }
        }
    }

    /**
     * Give every message and question window the room its content asks for.
     * A window is sized before the desktop adds its title bar, and on many Linux
     * desktops the bar then comes out of the content, leaving it a bar's height
     * short. A form laid out on a grid answers any shortfall by dropping every
     * input to its smallest size, a few pixels wide. Once the window is open
     * its real room is known, so it is grown by whatever is missing.
     */
    private static synchronized void fitOptionWindows() {
        if (fittingOptionWindows || GraphicsEnvironment.isHeadless()) return;
        fittingOptionWindows = true;
        // A question that waits for an answer must be seen. Some desktops open it
        // under the window it belongs to, or let that window be raised over it,
        // and the window then takes no clicks and looks frozen. So a question is
        // brought to the front when it opens, and again whenever a window it is
        // holding up is clicked or comes forward.
        Toolkit.getDefaultToolkit().addAWTEventListener(ev -> {
            int id = ev.getID();
            if (id == java.awt.event.WindowEvent.WINDOW_OPENED && ev.getSource() instanceof Dialog d && d.isModal()) {
                SwingUtilities.invokeLater(() -> raise(d));
            } else if ((id == java.awt.event.WindowEvent.WINDOW_ACTIVATED || id == java.awt.event.WindowEvent.WINDOW_GAINED_FOCUS)
                    && ev.getSource() instanceof Window w && !(w instanceof Dialog dd && dd.isModal())) {
                SwingUtilities.invokeLater(() -> raiseQuestionsOver(w));
            }
        }, AWTEvent.WINDOW_EVENT_MASK | AWTEvent.WINDOW_FOCUS_EVENT_MASK);
        Toolkit.getDefaultToolkit().addAWTEventListener(ev -> {
            if (ev.getID() != java.awt.event.WindowEvent.WINDOW_OPENED || !(ev.getSource() instanceof JDialog dlg)) return;
            Container content = dlg.getContentPane();
            if (content.getComponentCount() == 0 || !(content.getComponent(0) instanceof JOptionPane)) return;
            SwingUtilities.invokeLater(() -> {
                if (!dlg.isShowing()) return;
                Dimension want = content.getPreferredSize(), has = content.getSize();
                int dw = Math.max(0, want.width - has.width), dh = Math.max(0, want.height - has.height);
                if (dw == 0 && dh == 0) return;
                dlg.setSize(dlg.getWidth() + dw, dlg.getHeight() + dh);
                dlg.validate();
            });
        }, AWTEvent.WINDOW_EVENT_MASK);
        // Every window of the application carries its icon. One opened without
        // any would show the desktop's own placeholder in its title bar.
        Toolkit.getDefaultToolkit().addAWTEventListener(ev -> {
            if (ev.getID() != java.awt.event.WindowEvent.WINDOW_OPENED) return;
            if (!(ev.getSource() instanceof Window w) || !(w instanceof Frame || w instanceof Dialog)) return;
            if (w.getIconImages().isEmpty()) w.setIconImages(AppIcon.images());
        }, AWTEvent.WINDOW_EVENT_MASK);
    }
}
