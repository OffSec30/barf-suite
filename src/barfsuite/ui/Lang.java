package barfsuite.ui;

import java.util.prefs.Preferences;

/**
 * The suite speaks two languages: English, its base, and Portuguese. A string
 * carries both wordings side by side at the call site - {@code t("New mission",
 * "Nova missão")} - so the translation is never far from what it translates.
 * The choice is a preference, read once when the app starts; changing it
 * restarts the application, exactly like the theme change does.
 */
public final class Lang {

    private static final boolean PT = load();

    private Lang() {}

    private static boolean load() {
        // A launch flag wins, then the preference; English unless one says otherwise.
        String flag = System.getProperty("barfsuite.lang");
        if (flag != null) return flag.equalsIgnoreCase("pt");
        try {
            return "pt".equalsIgnoreCase(Preferences.userRoot().node("barfsuite.v1").get("ui.lang", "en"));
        } catch (Exception e) {
            return false;
        }
    }

    /** True when the interface should speak Portuguese. */
    public static boolean pt() { return PT; }

    /** The wording in the chosen language: English first, Portuguese second. */
    public static String t(String en, String pt) { return PT ? pt : en; }

    /**
     * A tool tab's display label. The identifiers are lowercase and stable
     * (they key glyphs, lookups and settings), so the display wording is
     * decided here: the agent reads Agent in English and Agente in Portuguese,
     * every other tool gains a leading capital.
     */
    public static String toolLabel(String id) {
        if ("agente".equals(id)) return t("Agent", "Agente");
        return id == null || id.isEmpty() ? id
                : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }
}
