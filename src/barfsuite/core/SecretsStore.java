package barfsuite.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Machine-local secrets - upstream proxy, platform authentication, SOCKS and
 * client-certificate passwords - in one owner-only file under the suite home,
 * so plaintext credentials never sit in the preferences store (a plain XML
 * tree any local process of the user can read) or travel inside a project
 * file. The preferences keep everything except the secret; the file carries
 * only {@code key → base64(value)} lines and is written atomically.
 *
 * <p>Under the test settings backend the store is memory-only: nothing a test
 * saves here reaches the disk of whoever runs the suite.
 */
public final class SecretsStore {

    private SecretsStore() {}

    private static final Map<String, String> CACHE = new LinkedHashMap<>();
    private static boolean loaded;
    private static Path path;

    // ---- canonical secret keys ----
    // Every writer and reader of a secret builds its key here, so the settings
    // tables and the runtime cannot drift apart (they did once: the table wrote
    // "auth.platform.rows|host|user" while the runtime read "auth|host|user",
    // and the secrets of migrated rows went unread). Each component is
    // URL-encoded, which keeps "|" out of the components - a pipe inside a host
    // or pattern could otherwise collide two identities into one key.

    /** URL-encode one key component. UTF-8 is always present, so this never fails. */
    private static String enc(String value) {
        try { return java.net.URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }

    /** Where a platform-authentication password lives: host, then username. */
    public static String authKey(String host, String user) { return "auth|" + enc(host) + "|" + enc(user); }

    /** Where a client-certificate keystore password lives: host, then certificate file. */
    public static String tlsClientKey(String host, String file) { return "tlsclient|" + enc(host) + "|" + enc(file); }

    /** Where the SOCKS proxy's own password lives. */
    public static String socksKey() { return "socks"; }

    /** Where an upstream-proxy rule's credentials live: type, address, host pattern; the user/pass role is appended by the caller. */
    public static String upstreamKey(String type, String host, int port, String pattern) {
        return "upstream|" + enc(type) + "|" + enc(host + ":" + port) + "|" + enc(pattern);
    }

    /** The secret for {@code key}, or null when there is none. */
    public static synchronized String get(String key) {
        load();
        return CACHE.get(key);
    }

    /** Store the secret (null or empty removes it) and persist at once. */
    public static synchronized void set(String key, String value) {
        set(key, value, false);
    }

    /**
     * As above, with the write held back: a migration of many entries at once
     * passes {@code deferPersist} for each and then calls {@link #persistNow()}
     * once, so the whole batch costs a single write of the file.
     */
    public static synchronized void set(String key, String value, boolean deferPersist) {
        load();
        if (value == null || value.isEmpty()) CACHE.remove(key);
        else CACHE.put(key, value);
        if (!deferPersist) persist();
    }

    /** Write the cache out now: the closing half of a deferred batch. */
    public static synchronized void persistNow() {
        persist();
    }

    public static synchronized void remove(String key) {
        set(key, null);
    }

    /**
     * Remove every secret whose key starts with {@code prefix}, except those in
     * {@code keep}, and persist once: the sweep that clears the entries of rows
     * deleted or renamed since, without touching the rows that remain. Returns
     * how many were removed.
     */
    public static synchronized int removeByPrefix(String prefix, Set<String> keep) {
        load();
        java.util.List<String> gone = new java.util.ArrayList<>();
        for (String key : CACHE.keySet()) {
            if (key.startsWith(prefix) && !keep.contains(key)) gone.add(key);
        }
        for (String key : gone) CACHE.remove(key);
        if (!gone.isEmpty()) persist();
        return gone.size();
    }

    /** As {@link #removeByPrefix(String, Set)} with nothing kept. */
    public static synchronized int removeByPrefix(String prefix) {
        return removeByPrefix(prefix, Set.of());
    }

    /** Row keys an older build filed its secrets under, before the canonical constructors above. */
    private static final String LEGACY_AUTH_PREFIX = "auth.platform.rows|", LEGACY_TLS_PREFIX = "tls.client.rows|";
    /** The canonical prefixes, which one round wrote with raw, unencoded components. */
    private static final String RAW_AUTH_PREFIX = "auth|", RAW_TLS_PREFIX = "tlsclient|";

    /**
     * The canonical key for an entry written under the canonical prefixes but
     * with raw, unencoded components - an older round built
     * {@code auth|<host>|<user>} straight from the row's cells, so a host or a
     * .p12 path carrying a space, a percent sign, a pipe or non-ASCII
     * characters made a key the runtime (which reads the encoded canonical
     * form) never looked up. A component that already round-trips through the
     * codec is canonical (the {@code +} a space was encoded as included) and
     * is left alone: re-filing it would corrupt the key. A component the codec
     * does not round-trip is raw and is re-filed encoded. A component that
     * itself carries a pipe splits into the wrong number of parts - where the
     * identity divides cannot be known - so {@code ambiguousOut} is set and
     * the entry is left exactly where it is: never re-filed under a guessed
     * key, where the next sweep would destroy the secret.
     */
    private static String reencodeRaw(String key, boolean[] ambiguousOut) {
        String prefix = key.startsWith(RAW_AUTH_PREFIX) ? RAW_AUTH_PREFIX
                : key.startsWith(RAW_TLS_PREFIX) ? RAW_TLS_PREFIX : null;
        if (prefix == null) return null;
        String rest = key.substring(prefix.length());
        String[] parts = rest.split("\\|", -1);
        if (parts.length != 2) {
            if (parts.length > 2) ambiguousOut[0] = true;
            return null;
        }
        if (isCanonicalComponent(parts[0]) && isCanonicalComponent(parts[1])) return null;
        return prefix + enc(parts[0]) + "|" + enc(parts[1]);
    }

    /** True when encoding the component's decoded self gives the component back: it is already in canonical form. */
    private static boolean isCanonicalComponent(String component) {
        try {
            return enc(java.net.URLDecoder.decode(component, StandardCharsets.UTF_8)).equals(component);
        } catch (Exception e) {
            return false;   // not decodable, so it cannot be a canonical encoding: it is raw
        }
    }

    /**
     * Best effort, one pass: the canonical key for an entry an older build
     * wrote under the settings row's own name, or null when the key is already
     * canonical. The first pipe after the prefix separates the two identity
     * cells; anything the split cannot read stays where it is.
     */
    private static String migrateKey(String key) {
        String prefix = key.startsWith(LEGACY_AUTH_PREFIX) ? LEGACY_AUTH_PREFIX
                : key.startsWith(LEGACY_TLS_PREFIX) ? LEGACY_TLS_PREFIX : null;
        if (prefix == null) return null;
        String rest = key.substring(prefix.length());
        int split = rest.indexOf('|');
        if (split < 0) return null;
        return prefix == LEGACY_AUTH_PREFIX
                ? authKey(rest.substring(0, split), rest.substring(split + 1))
                : tlsClientKey(rest.substring(0, split), rest.substring(split + 1));
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        if (Settings.usingTestStore()) return;
        boolean moved = false;
        int ambiguous = 0;
        try {
            Path f = file();
            sweepSavingLeftovers(f);
            if (!Files.exists(f)) return;
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                try {
                    String key = line.substring(0, tab);
                    String value = new String(Base64.getDecoder().decode(line.substring(tab + 1)), StandardCharsets.UTF_8);
                    String canonical = migrateKey(key);
                    if (canonical == null) {
                        // Keys under the canonical prefixes that one round wrote
                        // with raw, unencoded components are re-filed encoded,
                        // so the runtime reads them.
                        boolean[] ambiguousOut = { false };
                        canonical = reencodeRaw(key, ambiguousOut);
                        if (canonical == null) {
                            if (ambiguousOut[0]) {
                                // Ambiguous: keep the old line rather than guess
                                // where the identity divides and send the secret
                                // to the wrong key (the sweep would then remove
                                // the real one).
                                CACHE.put(key, value);
                                ambiguous++;
                            } else {
                                CACHE.put(key, value);
                            }
                            continue;
                        }
                    }
                    // An entry of an older build moves to its canonical key; the old line is not kept.
                    CACHE.put(canonical, value);
                    moved = true;
                } catch (Exception ignored) {
                    // One malformed line must not cost the rest of the store.
                }
            }
        } catch (Exception e) {
            Debug.error("secrets store could not be read", e);
        }
        if (ambiguous > 0) Debug.error(ambiguous + " ambiguous legacy credentials kept; re-enter them", null);
        // One write at most brings a store written by an older build onto the canonical keys.
        if (moved) persist();
    }

    /** Delete the interrupted writes an older build left behind: a ".saving-" file is never read, only moved over the store. */
    private static void sweepSavingLeftovers(Path f) {
        try (java.nio.file.DirectoryStream<java.nio.file.Path> leftovers =
                     Files.newDirectoryStream(f.getParent(), f.getFileName() + ".saving-*")) {
            for (java.nio.file.Path p : leftovers) {
                try { Files.deleteIfExists(p); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) {
            // The directory may not exist yet; there is nothing to sweep then.
        }
    }

    private static synchronized void persist() {
        if (Settings.usingTestStore()) return;
        Path tmp = null;
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            harden(f.getParent());
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : CACHE.entrySet()) {
                sb.append(e.getKey()).append('\t')
                  .append(Base64.getEncoder().encodeToString(e.getValue().getBytes(StandardCharsets.UTF_8)))
                  .append('\n');
            }
            tmp = f.resolveSibling(f.getFileName() + ".saving-" + java.util.UUID.randomUUID());
            try {
                // Born owner-only, so the plaintext never exists readable by anyone else.
                Files.createFile(tmp, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
            } catch (UnsupportedOperationException | IllegalArgumentException nonPosix) {
                Files.createFile(tmp);
            }
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            harden(tmp);
            try {
                Files.move(tmp, f, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                tmp = null;
            } catch (Exception atomic) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
                tmp = null;
            }
        } catch (Exception e) {
            if (tmp != null) { try { Files.deleteIfExists(tmp); } catch (Exception ignored) { } }
            Debug.error("secrets store could not be written", e);
        }
    }

    /** Owner-only on POSIX; on Windows the ACL of the user profile already confines the folder. */
    private static void harden(Path p) {
        try {
            java.nio.file.attribute.FileAttribute<Set<java.nio.file.attribute.PosixFilePermission>> attrs =
                    java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                            java.nio.file.attribute.PosixFilePermissions.fromString(p.toFile().isDirectory()
                                    ? "rwx------" : "rw-------"));
            Files.setAttribute(p, "posix:permissions", attrs.value());
        } catch (Exception e) {
            // Non-POSIX filesystem: the best available confinement is the profile directory itself.
            Debug.log("secrets store permissions not applied: " + e);
        }
    }

    private static Path file() {
        if (path == null) path = Path.of(System.getProperty("user.home"), ".barfsuite", "secrets");
        return path;
    }
}
