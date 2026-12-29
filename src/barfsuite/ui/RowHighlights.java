package barfsuite.ui;

import java.awt.Color;
import java.util.Map;

/**
 * The row highlight colours the history context menu offers, by the name an
 * entry stores ({@code red}, {@code orange}, {@code yellow}, {@code green},
 * {@code cyan}, {@code blue}, {@code pink}, {@code magenta}, {@code grey}).
 * The names are what the menu writes and the "highlighted only" filter reads;
 * the palette is the one painted on the menu's own items.
 */
public final class RowHighlights {

    private RowHighlights() {}

    private static final Map<String, Color> BY_NAME = Map.of(
            "red", new Color(0xFF6B6B), "orange", new Color(0xFFA94D), "yellow", new Color(0xFFE066),
            "green", new Color(0x8CE99A), "cyan", new Color(0x66D9E8), "blue", new Color(0x74C0FC),
            "pink", new Color(0xFAA2C1), "magenta", new Color(0xE599F7), "grey", new Color(0xCED4DA));

    /** The colour a highlight name paints, or null when the row carries none. */
    public static Color of(String name) {
        if (name == null || name.isBlank()) return null;
        return BY_NAME.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * The ink that reads over a highlight band: every offered colour is a light
     * pastel, so the text on it stays dark whatever the theme says.
     */
    public static final Color INK = new Color(0x1F, 0x24, 0x2B);
}
