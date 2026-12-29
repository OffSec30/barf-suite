package barfsuite.core;

import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Holds the upstream-proxy rules and resolves which (if any) applies to a given
 * destination. The routing persists in settings, so it travels with the project
 * and across restarts; the credentials persist in the {@link SecretsStore},
 * machine-local, and a project file never carries them. Installed as the
 * {@link HttpClient.ProxyProvider}.
 */
public final class UpstreamProxyManager implements HttpClient.ProxyProvider {

    /** The settings key the rules persist under; project files carry it without the credentials. */
    public static final String KEY = "upstream.proxies";

    private final Settings settings;
    private final List<UpstreamProxy> rules = new CopyOnWriteArrayList<>();

    public UpstreamProxyManager(Settings settings) {
        this.settings = settings;
        load();
    }

    public List<UpstreamProxy> rules() { return rules; }

    @Override public UpstreamProxy proxyFor(HttpService svc) {
        for (UpstreamProxy p : rules) if (p.matches(svc)) return p;
        return null;
    }

    public void load() {
        rules.clear();
        String raw = settings.get(KEY, "");
        if (raw == null || raw.isEmpty()) return;
        boolean migrated = false;
        for (String line : raw.split("\n")) {
            if (line.isBlank()) continue;
            String[] f = line.split("\t", -1);
            if (f.length < 7) continue;
            try {
                UpstreamProxy p = new UpstreamProxy();
                p.enabled = Boolean.parseBoolean(f[0]);
                p.type = UpstreamProxy.Type.valueOf(f[1]);
                p.host = f[2];
                p.port = Integer.parseInt(f[3]);
                p.user = dec(f[4]);
                p.pass = dec(f[5]);
                p.hostPattern = f[6];
                if (!p.user.isEmpty() || !p.pass.isEmpty()) {
                    // One-time migration: the credentials move to the secrets
                    // file and the preference keeps only the routing. The writes
                    // of the batch are held back, so the load costs one write.
                    SecretsStore.set(secretKey(p) + "|user", p.user, true);
                    SecretsStore.set(secretKey(p) + "|pass", p.pass, true);
                    f[4] = "";
                    f[5] = "";
                    migrated = true;
                } else {
                    p.user = SecretsStore.get(secretKey(p) + "|user");
                    p.pass = SecretsStore.get(secretKey(p) + "|pass");
                }
                rules.add(p);
            } catch (Exception ignored) {}
        }
        if (migrated) {
            SecretsStore.persistNow();
            save();
        }
    }

    public void save() {
        StringBuilder sb = new StringBuilder();
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (UpstreamProxy p : rules) {
            // The credentials live in the secrets file, keyed by the rule's
            // identity; the preference carries only the routing. The writes of
            // the whole batch are held back, so a save costs a single write of
            // the secrets file, as its load already does.
            String key = secretKey(p);
            SecretsStore.set(key + "|user", p.user, true);
            SecretsStore.set(key + "|pass", p.pass, true);
            keep.add(key + "|user");
            keep.add(key + "|pass");
            sb.append(p.enabled).append('\t').append(p.type).append('\t').append(p.host).append('\t')
              .append(p.port).append('\t').append("").append('\t').append("").append('\t')
              .append(p.hostPattern == null ? "" : p.hostPattern).append('\n');
        }
        // A rule deleted or renamed leaves its credentials behind forever,
        // since no row names them any more: sweep the prefix, keeping the keys
        // the current rules still carry, the same way the settings tables do.
        // The sweep persists when it removes anything, and that one write
        // already carries the deferred writes above, so persisting now is
        // needed only when nothing was swept.
        int swept = SecretsStore.removeByPrefix("upstream|", keep);
        settings.set(KEY, sb.toString());
        if (swept == 0) SecretsStore.persistNow();
    }

    /** A rule's identity in the secrets file: type, host, port and the host pattern it is for. Built by SecretsStore, so the manager and any other reader cannot drift apart. */
    private static String secretKey(UpstreamProxy p) {
        return SecretsStore.upstreamKey(p.type == null ? "" : p.type.name(), p.host, p.port, p.hostPattern);
    }

    /**
     * The saved rules with their credential fields emptied, for writing a
     * project file: the routing travels, the user and password never do. Only
     * well-formed rows change - a line the loader would refuse anyway is kept
     * as it is - and empty fields load back as no credentials, which the
     * parser already accepts.
     */
    public static String withoutCredentials(String raw) {
        if (raw == null || raw.isEmpty()) return raw;
        StringBuilder out = new StringBuilder();
        for (String line : raw.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length >= 7) { f[4] = ""; f[5] = ""; line = String.join("\t", f); }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    // Base64 the credentials so a tab or newline in them cannot corrupt the record.
    private static String dec(String s) {
        if (s == null || s.isEmpty()) return "";
        try { return new String(Base64.getDecoder().decode(s), java.nio.charset.StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }
}
