package barfsuite.ai;

import barfsuite.agent.AgentJson;
import barfsuite.core.Debug;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * AI provider persistence:
 * stored in the file {home}/ai.json,
 * structure {"version":1,"providers":[…],"defaultProviderId":"glm"}.
 * API keys live on the user's local disk; they never appear in logs.
 *
 * <p>Because a key is a secret, it exists in exactly one file: the store is
 * written atomically (unique tmp + rename) with owner-only permissions
 * (POSIX where available, a Windows ACL otherwise), the recovery backup
 * {home}/ai.json.bak has every key blanked, and backups from earlier builds
 * that still carry keys are removed on load.
 */
public final class ProviderStore {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path home;
    private final Path file;
    private List<AiTypes.Provider> providers;
    private String defaultProviderId;

    public ProviderStore(Path home) {
        this.home = home;
        this.file = home.resolve("ai.json");
        load();
    }

    private void load() {
        AiTypes.Provider[] presetArray = ProviderPresets.all().toArray(new AiTypes.Provider[0]);
        List<AiTypes.Provider> base = new ArrayList<>(List.of(presetArray));
        String defId = ProviderPresets.defaultProviderId();
        if (!Files.exists(file)) {
            purgeLegacyBaks();
            providers = base;
            defaultProviderId = defId;
            return;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Object> root = AgentJson.parseObject(raw);
            // items come from JSON on disk - validate BEFORE touching fields
            // (a corrupted file must not take the whole load down).
            if (root == null) throw new IllegalStateException("root is not a JSON object");
            if (root.get("providers") instanceof List<?> incoming) {
                for (Object item : incoming) {
                    if (!(item instanceof Map<?, ?> m)) continue;
                    String id = str(m.get("id"));
                    if (id == null) continue;
                    AiTypes.Provider existing = null;
                    for (AiTypes.Provider p : base) if (p.id().equals(id)) { existing = p; break; }
                    if (existing != null) {
                        // new presets gain an entry; existing fields are preserved.
                        // label and kind stay from the preset. Any string
                        // from disk counts - including "", which clears a key on purpose.
                        String baseUrl = string(m.get("baseUrl"));
                        String apiKey = string(m.get("apiKey"));
                        String model = string(m.get("model"));
                        String embeddingModel = string(m.get("embeddingModel"));
                        Boolean enabled = bool(m.get("enabled"));
                        base.set(indexOf(base, id), new AiTypes.Provider(existing.id(), existing.label(),
                                existing.kind(),
                                baseUrl != null ? baseUrl : existing.baseUrl(),
                                apiKey != null ? apiKey : existing.apiKey(),
                                model != null ? model : existing.model(),
                                embeddingModel != null ? embeddingModel : existing.embeddingModel(),
                                enabled != null ? enabled : existing.enabled()));
                    } else {
                        // custom (non-preset) provider: loaded as stored in the file.
                        String label = string(m.get("label"));
                        String baseUrl = string(m.get("baseUrl"));
                        String apiKey = string(m.get("apiKey"));
                        String model = string(m.get("model"));
                        String embeddingModel = string(m.get("embeddingModel"));
                        base.add(new AiTypes.Provider(id,
                                label != null ? label : id,
                                kindOf(m.get("kind")),
                                baseUrl != null ? baseUrl : "",
                                apiKey != null ? apiKey : "",
                                model != null ? model : "",
                                embeddingModel != null ? embeddingModel : "",
                                Boolean.TRUE.equals(bool(m.get("enabled")))));
                    }
                }
            }
            String stored = str(root.get("defaultProviderId"));
            if (stored != null && !stored.isBlank()) defId = stored;
        } catch (IOException | RuntimeException e) {
            // corrupted file: set it aside (with the keys blanked) and start
            // from defaults.
            Debug.error("ai settings file corrupted, starting from defaults: " + file, e);
            setAsideCorrupt();
            base = new ArrayList<>(List.of(presetArray));
            defId = ProviderPresets.defaultProviderId();
        }
        purgeLegacyBaks();
        providers = base;
        defaultProviderId = defId;
    }

    /** current state (copy). Real keys - internal/engines only. */
    public synchronized List<AiTypes.Provider> all() { return new ArrayList<>(providers); }

    public synchronized Optional<AiTypes.Provider> byId(String id) {
        if (id == null) return Optional.empty();
        for (AiTypes.Provider p : providers) if (p.id().equals(id)) return Optional.of(p);
        return Optional.empty();
    }

    public synchronized List<AiTypes.Provider> enabled() {
        List<AiTypes.Provider> out = new ArrayList<>();
        for (AiTypes.Provider p : providers) if (p.enabled()) out.add(p);
        return out;
    }

    public synchronized String defaultProviderId() { return defaultProviderId; }

    /**
     * Saves from the UI: a key that arrived
     * masked/empty keeps the stored one; baseUrl/model only change when non-empty;
     * label/kind stay from the current record. New (custom) providers are stored
     * as sent. The error propagates: the caller must know that it did NOT save.
     */
    public synchronized void save(List<AiTypes.Provider> incoming, String defaultId) {
        LinkedHashMap<String, AiTypes.Provider> current = new LinkedHashMap<>();
        for (AiTypes.Provider p : providers) current.put(p.id(), p);
        if (incoming != null) {
            for (AiTypes.Provider p : incoming) {
                if (p == null || p.id() == null) continue;
                AiTypes.Provider cur = current.get(p.id());
                if (cur != null) {
                    String apiKey = p.apiKey() == null || p.apiKey().isEmpty()
                            || ProviderPresets.API_KEY_MASK.equals(p.apiKey()) ? cur.apiKey() : p.apiKey();
                    String baseUrl = p.baseUrl() != null && !p.baseUrl().isEmpty() ? p.baseUrl() : cur.baseUrl();
                    String model = p.model() != null && !p.model().isEmpty() ? p.model() : cur.model();
                    String embeddingModel = p.embeddingModel() != null && !p.embeddingModel().isEmpty()
                            ? p.embeddingModel() : cur.embeddingModel();
                    current.put(cur.id(), new AiTypes.Provider(cur.id(), cur.label(), cur.kind(),
                            baseUrl, apiKey, model, embeddingModel, p.enabled()));
                } else {
                    // new custom: a masked key stands for nothing stored → empty.
                    String apiKey = ProviderPresets.API_KEY_MASK.equals(p.apiKey()) || p.apiKey() == null
                            ? "" : p.apiKey();
                    current.put(p.id(), new AiTypes.Provider(p.id(),
                            p.label() == null || p.label().isEmpty() ? p.id() : p.label(),
                            p.kind() != null ? p.kind() : AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                            p.baseUrl() != null ? p.baseUrl() : "",
                            apiKey,
                            p.model() != null ? p.model() : "",
                            p.embeddingModel() != null ? p.embeddingModel() : "",
                            p.enabled()));
                }
            }
        }
        if (defaultId != null && !defaultId.isBlank()) defaultProviderId = defaultId;
        providers = new ArrayList<>(current.values());
        write();
    }

    private void write() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (AiTypes.Provider p : providers) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("label", p.label());
            m.put("kind", p.kind().name());
            m.put("baseUrl", p.baseUrl());
            m.put("apiKey", p.apiKey());
            m.put("model", p.model());
            m.put("embeddingModel", p.embeddingModel());
            m.put("enabled", p.enabled());
            list.add(m);
        }
        String json = AgentJson.obj("version", 1, "providers", list, "defaultProviderId", defaultProviderId);
        try {
            Files.createDirectories(home);
            // unique tmp name: pid + random
            Path tmp = home.resolve("ai.json.tmp." + ProcessHandle.current().pid() + "."
                    + Long.toHexString(ThreadLocalRandom.current().nextLong()));
            try {
                Files.writeString(tmp, json, StandardCharsets.UTF_8);
                // the key must never sit in a world-readable file: close the tmp
                // to everyone but the owner before the rename, and the renamed
                // file again after it (a rename keeps the ACL; this is the
                // belt to the suspenders).
                harden(tmp);
                // the previous copy becomes the recovery backup - without keys
                backupKeyless();
                try {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
                harden(file);
            } finally {
                try { Files.deleteIfExists(tmp); } catch (IOException ignore) { /* already moved */ }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save the AI settings: " + e.getMessage(), e);
        }
        pruneBaks();
    }

    /**
     * The previous copy of {home}/ai.json is set aside as {home}/ai.json.bak,
     * the recovery backup for a save that goes wrong - with every API key
     * blanked, because a key must exist in one file only. A backup that cannot
     * be scrubbed (the previous copy is not valid JSON) is not written at all,
     * and a failure to write it is traced, not raised: the save itself must go
     * on.
     */
    private void backupKeyless() {
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Object> root = AgentJson.parseObject(raw);
            if (root == null) return;
            if (root.get("providers") instanceof List<?> list) {
                for (Object o : list) {
                    if (!(o instanceof Map<?, ?> m)) continue;
                    if (!(m.get("apiKey") instanceof String)) continue;
                    // unwrap() builds every parsed object as Map<String, Object>
                    @SuppressWarnings("unchecked") Map<String, Object> provider = (Map<String, Object>) m;
                    provider.put("apiKey", "");
                }
            }
            Path bak = home.resolve("ai.json.bak");
            Files.writeString(bak, AgentJson.value(root), StandardCharsets.UTF_8);
            harden(bak);
        } catch (IOException | RuntimeException e) {
            Debug.log("no keyless recovery backup of the AI settings was written: " + e);
        }
    }

    /**
     * Removes backups from earlier builds that still hold API keys in plain
     * text - a key must exist in {home}/ai.json alone. Backups this build made
     * (already keyless) are kept as the recovery copies they are.
     */
    private void purgeLegacyBaks() {
        List<Path> baks = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.list(home)) {
            s.filter(p -> {
                String n = p.getFileName().toString();
                return n.equals("ai.json.bak") || n.startsWith("ai.json.bak-");
            }).forEach(baks::add);
        } catch (IOException e) {
            return; // nothing to purge is reachable from here
        }
        for (Path p : baks) {
            if (!holdsKeys(p)) continue;
            try {
                Files.deleteIfExists(p);
                Debug.log("removed an AI settings backup that still held an API key: " + p.getFileName());
            } catch (IOException e) {
                Debug.error("could not remove the AI settings backup " + p.getFileName()
                        + " that still holds an API key", e);
            }
        }
    }

    /** True unless this backup can be shown to be key-free - when in doubt, it counts as holding keys. */
    private static boolean holdsKeys(Path p) {
        String raw;
        try { raw = Files.readString(p, StandardCharsets.UTF_8); }
        catch (IOException e) { return true; }
        Map<String, Object> root = AgentJson.parseObject(raw);
        if (root == null) return true; // not valid JSON: the text may still carry a key
        if (root.get("providers") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && m.get("apiKey") instanceof String k && !k.isEmpty()) return true;
            }
        }
        return false;
    }

    /**
     * A corrupted settings file may still hold the API keys as plain text, so
     * nothing that carries them is left behind: the copy set aside for manual
     * inspection has every key blanked first, and when even that fails the
     * file is deleted outright.
     */
    private void setAsideCorrupt() {
        Path aside = home.resolve("ai.json.bak-" + STAMP.format(LocalDateTime.now())
                + "-" + Long.toHexString(ThreadLocalRandom.current().nextLong()));
        try {
            Files.writeString(aside, scrubbedCopy(
                    Files.readString(file, StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
            harden(aside);
        } catch (IOException | RuntimeException e) {
            Debug.log("no scrubbed copy of the corrupted AI settings file was kept: " + e);
            try { Files.deleteIfExists(aside); } catch (IOException ignore) { }
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            Debug.error("the corrupted AI settings file could not be removed: " + file, e);
        }
    }

    /** Every provider's key blanked - works on JSON that no longer parses, too. */
    private static final Pattern KEY_IN_JSON = Pattern.compile("\"apiKey\"\\s*:\\s*\"(?:[^\"\\\\]|\\\\.)*\"?");

    private static String scrubKeys(String raw) {
        return KEY_IN_JSON.matcher(raw == null ? "" : raw).replaceAll("\"apiKey\":\"\"");
    }

    /**
     * The recovery copy: the raw text with every key blanked. It must parse as
     * JSON, or the backup purge will treat it as one that may still hold a key
     * and remove it - a text too corrupt to parse is kept verbatim (still
     * keyless) inside a JSON envelope instead.
     */
    private static String scrubbedCopy(String raw) {
        String scrubbed = scrubKeys(raw);
        return AgentJson.parseObject(scrubbed) != null ? scrubbed : corruptEnvelope(scrubbed);
    }

    private static String corruptEnvelope(String scrubbed) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("corrupt", true);
        env.put("scrubbed", scrubbed);
        return AgentJson.of(env);
    }

    /**
     * Leaves a file readable and writable by its owner alone, in whichever way
     * this system's files are protected: POSIX permissions where they exist,
     * a Windows ACL (one ALLOW entry for the owner, inherited access dropped)
     * otherwise - the same pattern as {@code CertificateAuthority.ownerOnly},
     * duplicated here to keep that file untouched.
     *
     * <p>A failure is never silent: a key file left open to other local users
     * is reported on the loud channel (Debug has no warn level, so this is
     * {@code Debug.error}), but it does not stop the save - an unhardened
     * file is still better than no file at all.
     */
    private static void harden(Path target) {
        try {
            if (Files.getFileAttributeView(target, java.nio.file.attribute.PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(target,
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
                return;
            }
            java.nio.file.attribute.AclFileAttributeView acl =
                    Files.getFileAttributeView(target, java.nio.file.attribute.AclFileAttributeView.class);
            if (acl == null) {
                Debug.error("could not restrict permissions of " + target
                        + ": this file system offers neither POSIX permissions nor ACLs", null);
                return;
            }
            // Windows: one entry, the owner with full access. Setting the list
            // drops what the folder passed down.
            acl.setAcl(java.util.List.of(java.nio.file.attribute.AclEntry.newBuilder()
                    .setType(java.nio.file.attribute.AclEntryType.ALLOW)
                    .setPrincipal(Files.getOwner(target))
                    .setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission.class))
                    .build()));
        } catch (Exception e) {
            Debug.error("could not restrict permissions of " + target
                    + " to its owner; the AI API keys may be readable by other local users", e);
        }
    }

    /** Keeps only the newest 3 timestamped ai.json.bak-* copies (best-effort). */
    private void pruneBaks() {
        List<Path> baks = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.list(home)) {
            s.filter(p -> {
                java.nio.file.Path name = p.getFileName();
                return name != null && name.toString().startsWith("ai.json.bak-");
            }).forEach(baks::add);
        } catch (IOException ignore) {
            return; // pruning is best-effort
        }
        baks.sort((a, b) -> Long.compare(lastModified(b), lastModified(a))); // newest first
        for (int i = 3; i < baks.size(); i++) {
            try {
                Files.deleteIfExists(baks.get(i));
            } catch (IOException ignore) {
                // a locked backup stays for the next save to prune
            }
        }
    }

    private static long lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static int indexOf(List<AiTypes.Provider> list, String id) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).id().equals(id)) return i;
        return -1;
    }

    /** "anthropic" (preset style) or "ANTHROPIC" (enum) → ANTHROPIC; the rest is OpenAI-compatible. */
    private static AiTypes.ProviderKind kindOf(Object v) {
        String s = str(v);
        return s != null && s.equalsIgnoreCase("anthropic")
                ? AiTypes.ProviderKind.ANTHROPIC : AiTypes.ProviderKind.OPENAI_COMPATIBLE;
    }

    /** Any JSON string, "" included (a hand-cleared key must stay cleared). */
    private static String string(Object v) { return v instanceof String s ? s : null; }

    private static String str(Object v) { return v instanceof String s && !s.isEmpty() ? s : null; }

    private static Boolean bool(Object v) { return v instanceof Boolean b ? b : null; }
}
