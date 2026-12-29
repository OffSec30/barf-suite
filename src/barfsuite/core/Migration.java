package barfsuite.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.prefs.Preferences;

/**
 * Carries a user's data over from the product's former name. The settings
 * folder and the saved preferences were both kept under that name; the first
 * start under the new one moves the folder and copies the preferences, so
 * nothing a user had set up (certificate, projects list, settings) is lost.
 */
public final class Migration {

    /** The former name, kept only here so old data can be found. */
    static final String OLD = "open" + "suite";
    /** The name before that; a user may be arriving from either. */
    static final String OLDER = "open" + "trap";

    private Migration() {}

    /** Run once at startup, before anything reads a setting. */
    public static void run() {
        try {
            Path home = Path.of(System.getProperty("user.home", "."));
            Path to = home.resolve(".barfsuite");
            moveFolder(home.resolve("." + OLD), to);   // the newer home is tried first
            moveFolder(home.resolve("." + OLDER), to);
        } catch (Exception ignored) {}
        try {
            Preferences root = Preferences.userRoot();
            if (root.nodeExists(OLD + ".v1")) copyPreferences(root.node(OLD + ".v1"), root.node("barfsuite.v1"));
            else if (root.nodeExists(OLDER + ".v1")) copyPreferences(root.node(OLDER + ".v1"), root.node("barfsuite.v1"));
        } catch (Exception ignored) {}
    }

    /** Move the old folder to the new place, unless the new one is already there. Returns whether it moved. */
    static boolean moveFolder(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from) || Files.exists(to)) return false;
        Files.move(from, to);
        return true;
    }

    /** Copy every key and child node, unless the new node already holds settings. Returns whether it copied. */
    static boolean copyPreferences(Preferences from, Preferences to) throws java.util.prefs.BackingStoreException {
        if (to.keys().length > 0 || to.childrenNames().length > 0) return false;
        copyNode(from, to);
        to.flush();
        return true;
    }

    private static void copyNode(Preferences from, Preferences to) throws java.util.prefs.BackingStoreException {
        for (String k : from.keys()) {
            // The former product shipped Portuguese by default; this one
            // speaks English unless the user picks Portuguese, so the old
            // node's language choice is left behind on purpose.
            if ("ui.lang".equals(k)) continue;
            String v = from.get(k, null);
            if (v != null) to.put(k, v);
        }
        for (String child : from.childrenNames()) copyNode(from.node(child), to.node(child));
    }
}
