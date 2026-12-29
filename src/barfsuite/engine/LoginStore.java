package barfsuite.engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Application logins a scan can use: username/password credentials, and
 * recorded login sequences (a script of steps). Saved to
 * {@code ~/.barfsuite/library/login/<label>.txt} so they can be reused across
 * scans and projects. Passwords are stored as typed, so keep the folder private.
 */
public final class LoginStore {
    private LoginStore() {}

    public static final class Credentials implements java.io.Serializable {
    public static final long serialVersionUID = -6246498928942191045L;
        public String label = "", username = "", password = "";
        public Credentials() {}
        public Credentials(String label, String username, String password) { this.label = label; this.username = username; this.password = password; }
    }

    public static final class RecordedLogin implements java.io.Serializable {
    public static final long serialVersionUID = -6250884569557794142L;
        public String label = "", script = "", statusUrl = "", confirmationText = "";
        public RecordedLogin() {}
    }

    private static Path dir() { return Path.of(System.getProperty("user.home", "."), ".barfsuite", "library", "login"); }

    public static void save(Credentials c) throws IOException {
        Properties p = new Properties();
        p.setProperty("kind", "credentials");
        p.setProperty("label", c.label);
        p.setProperty("username", c.username);
        p.setProperty("password", c.password);
        write(c.label, p);
    }

    public static void save(RecordedLogin r) throws IOException {
        Properties p = new Properties();
        p.setProperty("kind", "recorded");
        p.setProperty("label", r.label);
        p.setProperty("script", r.script);
        p.setProperty("statusUrl", r.statusUrl);
        p.setProperty("confirmationText", r.confirmationText);
        write(r.label, p);
    }

    private static void write(String label, Properties p) throws IOException {
        Path d = dir();
        Files.createDirectories(d);
        restrict(d, true);
        // Plain text holds real passwords, so the file never exists readable
        // by anyone else: the temporary copy is born owner-only and moves over
        // the old file atomically, the way the secrets store is written. Files
        // written by earlier builds keep whatever they have until they are
        // saved again.
        Path f = d.resolve(safe(label) + ".txt");
        Path tmp = f.resolveSibling(f.getFileName() + ".saving-" + java.util.UUID.randomUUID());
        try {
            try {
                Files.createFile(tmp, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
            } catch (UnsupportedOperationException | IllegalArgumentException nonPosix) {
                Files.createFile(tmp);
            }
            try (var w = Files.newBufferedWriter(tmp)) { p.store(w, "Barf Suite application login"); }
            try {
                Files.move(tmp, f, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception atomic) {
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
        }
        restrict(f, false);
    }

    /**
     * Leave a file or folder readable and writable by its owner alone, in
     * whichever way this system's files are protected - POSIX permissions,
     * else a one-entry Windows ACL, the pattern the proxy's CA keystore uses.
     * A failure is reported, not swallowed, and never keeps the store from
     * working.
     */
    private static void restrict(Path file, boolean directory) throws IOException {
        try {
            if (Files.getFileAttributeView(file, java.nio.file.attribute.PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(file,
                        java.nio.file.attribute.PosixFilePermissions.fromString(directory ? "rwx------" : "rw-------"));
                return;
            }
            java.nio.file.attribute.AclFileAttributeView acl =
                    Files.getFileAttributeView(file, java.nio.file.attribute.AclFileAttributeView.class);
            if (acl != null) {
                // Windows: one entry, the owner with full access. Setting the list drops what the folder passed down.
                acl.setAcl(java.util.List.of(java.nio.file.attribute.AclEntry.newBuilder()
                        .setType(java.nio.file.attribute.AclEntryType.ALLOW)
                        .setPrincipal(Files.getOwner(file))
                        .setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission.class))
                        .build()));
                return;
            }
            barfsuite.core.Debug.error("could not restrict permissions of " + file
                    + ": this file system offers neither POSIX permissions nor ACLs", null);
        } catch (Exception e) {
            barfsuite.core.Debug.error("could not restrict permissions of " + file
                    + " to its owner; saved logins may be readable by other local users", e);
        }
    }

    public static List<String> names() {
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(dir())) return out;
        try (var ds = Files.newDirectoryStream(dir(), "*.txt")) {
            for (Path f : ds) out.add(f.getFileName().toString().replaceAll("\\.txt$", ""));
        } catch (IOException ignore) { }
        java.util.Collections.sort(out);
        return out;
    }

    /** Load by name: a Credentials or a RecordedLogin, or null. */
    public static Object load(String name) {
        Path f = dir().resolve(safe(name) + ".txt");
        if (!Files.isRegularFile(f)) return null;
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(f)) { p.load(r); } catch (IOException e) { return null; }
        if ("recorded".equals(p.getProperty("kind"))) {
            RecordedLogin rl = new RecordedLogin();
            rl.label = p.getProperty("label", name); rl.script = p.getProperty("script", "");
            rl.statusUrl = p.getProperty("statusUrl", ""); rl.confirmationText = p.getProperty("confirmationText", "");
            return rl;
        }
        return new Credentials(p.getProperty("label", name), p.getProperty("username", ""), p.getProperty("password", ""));
    }

    private static String safe(String s) { return s.replaceAll("[^A-Za-z0-9 _.-]", "_"); }
}
