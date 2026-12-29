package barfsuite.core;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/** String-keyed settings with typed accessors, persisted to java.util.prefs. */
public class Settings implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final String NODE = "barfsuite.v1";
    // The macOS preferences backend ignores java.util.prefs.userRoot, so tests
    // need an explicit process-local store rather than touching a user's settings.
    private static final boolean TEST_STORE = Boolean.getBoolean("barfsuite.test.inMemorySettings");
    private static final Map<String, String> TEST_VALUES = TEST_STORE ? new java.util.concurrent.ConcurrentHashMap<>() : null;

    private final Map<String, String> values = new LinkedHashMap<>();
    private transient Preferences prefs;
    // Told the key each time a value changes, so a control elsewhere (the proxy
    // server, a banner) can follow a setting without polling it.
    private transient volatile List<Consumer<String>> listeners = new CopyOnWriteArrayList<>();

    public Settings() {
        if (!TEST_STORE) {
            try { prefs = Preferences.userRoot().node(NODE); } catch (Exception ignored) {}
        }
    }

    static boolean usingTestStore() { return TEST_STORE; }

    public synchronized String get(String key, String def) {
        String v = values.get(key);
        if (v != null) return v;
        if (TEST_STORE) {
            v = TEST_VALUES.get(key);
            if (v != null) { values.put(key, v); return v; }
        }
        if (prefs != null) {
            try {
                String p = prefs.get(key, null);
                if (p != null) {
                    if ((p.isEmpty() || p.startsWith("#")) && prefs.get(key + CHUNK_SUFFIX + 0, null) != null) {
                        int parts = p.startsWith("#") ? Integer.parseInt(p.substring(1)) : -1;
                        p = joinChunks(key, parts);
                        if (p == null) return def;   // a piece is gone: the value is gone
                    }
                    values.put(key, p);
                    return p;
                }
            } catch (Exception ignored) {}
        }
        return def;
    }

    public void set(String key, String value) {
        synchronized (this) {
            values.put(key, value);
            if (TEST_STORE) TEST_VALUES.put(key, value);
            else if (prefs != null) {
                try {
                    if (value != null && value.length() > PREF_CHUNK) {
                        int parts = (value.length() + PREF_CHUNK - 1) / PREF_CHUNK;
                        for (int i = 0; i < parts; i++) {
                            prefs.put(key + CHUNK_SUFFIX + i,
                                    value.substring(i * PREF_CHUNK, Math.min(value.length(), (i + 1) * PREF_CHUNK)));
                        }
                        prefs.put(key, "#" + parts);              // the marker names the piece count
                        clearChunks(key, parts);
                    } else {
                        prefs.put(key, value);
                        clearChunks(key, 0);
                    }
                    prefs.flush();
                } catch (Exception e) {
                    // A backend that cannot write (a full disk, a broken
                    // registry) must not fail in silence: the user believes
                    // the change was kept.
                    Debug.error("could not persist setting '" + key + "'", e);
                }
            }
        }
        for (Consumer<String> l : listeners()) l.accept(key);
    }

    /** The backend refuses values over 8192 characters: long ones are kept in pieces under their own keys. */
    private static final int PREF_CHUNK = 7500;
    private static final String CHUNK_SUFFIX = ".chunk.";

    private void clearChunks(String key, int from) {
        for (int i = from; prefs.get(key + CHUNK_SUFFIX + i, null) != null; i++) prefs.remove(key + CHUNK_SUFFIX + i);
    }

    /** The whole value from its pieces; a known piece count makes a missing
     *  piece stand out (null) instead of quietly returning a truncated value.
     *  A marker without a count (a value written by an earlier build) joins to
     *  the first missing piece as before. */
    private String joinChunks(String key, int parts) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; parts < 0 || i < parts; i++) {
            String piece = prefs.get(key + CHUNK_SUFFIX + i, null);
            if (piece == null) return parts >= 0 ? null : (b.length() == 0 ? null : b.toString());
            b.append(piece);
        }
        return b.toString();
    }

    /** Forget a key so reads fall back to the default again. */
    public void remove(String key) {
        synchronized (this) {
            values.remove(key);
            if (TEST_STORE) TEST_VALUES.remove(key);
            else if (prefs != null) {
                try {
                    prefs.remove(key);
                    clearChunks(key, 0);
                    prefs.flush();
                } catch (Exception e) { Debug.error("could not persist removal of setting '" + key + "'", e); }
            }
        }
        for (Consumer<String> l : listeners()) l.accept(key);
    }

    /** Every key currently set, including those only in the preferences store. The
     *  chunk pieces of a long value stay out: the user reads and writes the whole. */
    public synchronized java.util.Set<String> keys() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(values.keySet());
        if (TEST_STORE) out.addAll(TEST_VALUES.keySet());
        else if (prefs != null) {
            try {
                for (String k : prefs.keys()) if (!k.contains(CHUNK_SUFFIX)) out.add(k);
            } catch (Exception ignored) {}
        }
        return out;
    }

    public boolean getBool(String k, boolean def) { return Boolean.parseBoolean(get(k, String.valueOf(def))); }
    public void setBool(String k, boolean v)      { set(k, String.valueOf(v)); }

    public int getInt(String k, int def) {
        try { return Integer.parseInt(get(k, String.valueOf(def))); } catch (Exception e) { return def; }
    }
    public void setInt(String k, int v) { set(k, String.valueOf(v)); }

    public synchronized Map<String, String> snapshot() { return new LinkedHashMap<>(values); }

    public void restore(Map<String, String> m) {
        if (m == null) return;
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            set(e.getKey(), e.getValue());
        }
    }

    /** Be told the key whenever a value is set, on the thread that set it. A listener registered by an extension is not kept raw: a stand-in is kept that offers each key to the extension's own thread. */
    public void addListener(Consumer<String> l) { listeners().add(ExtensionCaller.admit(listeners(), Consumer.class, l)); }

    /** Stop being told. A listener registered by a short-lived component must
     *  be removed when that component goes, or Settings retains it forever. */
    public void removeListener(Consumer<String> l) {
        if (listeners != null) ExtensionCaller.withdraw(listeners(), l);
    }

    private List<Consumer<String>> listeners() {
        if (listeners == null) listeners = new CopyOnWriteArrayList<>();
        return listeners;
    }
}
