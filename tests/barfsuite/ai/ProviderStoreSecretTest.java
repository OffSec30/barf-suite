package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * The API key exists in one file alone: {home}/ai.json, closed to everyone
 * but its owner. The recovery backup holds no key, backups from earlier
 * builds that still carry one are removed, and a corrupted file is set aside
 * with its keys blanked.
 */
public final class ProviderStoreSecretTest {

    private static final String KEY = "sk-test-0123456789abcdef";

    private static ProviderStore store(Path home) {
        return new ProviderStore(home);
    }

    private static void saveKey(ProviderStore st) {
        st.save(List.of(new AiTypes.Provider("glm", "GLM", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                "https://api.example.test/v1", KEY, "glm-4", "glm-embedding", true)), "glm");
    }

    private static Path home() {
        try { return Files.createTempDirectory("barfsuite-ai-secret-"); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private static void wipe(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    public void run() {
        Harness.suite("ai provider store keeps the key in one file");

        Harness.test("the store carries the key and its recovery backup does not", () -> {
            Path home = home();
            try {
                ProviderStore st = store(home);
                saveKey(st);   // the first save has no previous copy to back up
                saveKey(st);   // the second sets the previous copy aside, keyless
                String main = Files.readString(home.resolve("ai.json"), StandardCharsets.UTF_8);
                Expect.isTrue(main.contains(KEY), "ai.json holds the key, as the only copy");
                Path bak = home.resolve("ai.json.bak");
                Expect.isTrue(Files.isRegularFile(bak), "a recovery backup is kept");
                String backup = Files.readString(bak, StandardCharsets.UTF_8);
                Expect.isFalse(backup.contains(KEY), "the backup holds no key");
                Expect.isTrue(backup.contains("\"apiKey\":\"\""), "the key is blanked in the backup");
            } catch (IOException e) { throw new RuntimeException(e); } finally { wipe(home); }
        });

        Harness.test("backups from earlier builds that still hold a key are removed on load", () -> {
            Path home = home();
            try {
                Files.createDirectories(home);
                Files.writeString(home.resolve("ai.json.bak"),
                        "{\"version\":1,\"providers\":[{\"id\":\"glm\",\"apiKey\":\"" + KEY + "\"}]}",
                        StandardCharsets.UTF_8);
                Files.writeString(home.resolve("ai.json.bak-20990101-000000-ff"),
                        "{\"version\":1,\"providers\":[{\"id\":\"glm\",\"apiKey\":\"" + KEY + "\"}]}",
                        StandardCharsets.UTF_8);
                store(home);
                Expect.isFalse(Files.exists(home.resolve("ai.json.bak")), "the plain backup with a key is gone");
                try (var s = Files.list(home)) {
                    Expect.isFalse(s.anyMatch(p -> p.getFileName().toString().startsWith("ai.json.bak-")),
                            "the timestamped backup with a key is gone");
                }
            } catch (IOException e) { throw new RuntimeException(e); } finally { wipe(home); }
        });

        Harness.test("a backup without keys stays as the recovery copy it is", () -> {
            Path home = home();
            try {
                Files.createDirectories(home);
                Files.writeString(home.resolve("ai.json.bak"),
                        "{\"version\":1,\"providers\":[{\"id\":\"glm\",\"apiKey\":\"\"}]}", StandardCharsets.UTF_8);
                store(home);
                Expect.isTrue(Files.exists(home.resolve("ai.json.bak")), "the keyless backup is kept");
            } catch (IOException e) { throw new RuntimeException(e); } finally { wipe(home); }
        });

        Harness.test("a corrupted file is set aside with its keys blanked, never left as it was", () -> {
            Path home = home();
            try {
                Files.createDirectories(home);
                Files.writeString(home.resolve("ai.json"),
                        "{\"version\":1,\"providers\":[{\"id\":\"glm\",\"apiKey\":\"" + KEY + "\"}",  // no closing brace
                        StandardCharsets.UTF_8);
                store(home);
                Expect.isFalse(Files.exists(home.resolve("ai.json")), "the corrupted file is gone");
                List<Path> kept;
                try (var s = Files.list(home)) {
                    kept = s.filter(p -> p.getFileName().toString().startsWith("ai.json.bak-")).toList();
                }
                Expect.equal(kept.size(), 1, "one scrubbed copy is kept for inspection");
                Expect.isFalse(Files.readString(kept.get(0), StandardCharsets.UTF_8).contains(KEY),
                        "the kept copy holds no key");
            } catch (IOException e) { throw new RuntimeException(e); } finally { wipe(home); }
        });

        Harness.test("the file is closed to everyone but its owner where the system allows it", () -> {
            Path home = home();
            try {
                saveKey(store(home));
                Path main = home.resolve("ai.json");
                if (Files.getFileAttributeView(main, java.nio.file.attribute.PosixFileAttributeView.class) == null) {
                    return;   // Windows and other file systems without a POSIX view are hardened by ACL instead
                }
                String perms = java.nio.file.attribute.PosixFilePermissions.toString(
                        Files.getPosixFilePermissions(main));
                Expect.equal(perms, "rw-------", "owner-only permissions");
            } catch (IOException e) { throw new RuntimeException(e); } finally { wipe(home); }
        });

        Harness.test("saving still answers the masked key with the stored one", () -> {
            Path home = home();
            try {
                ProviderStore st = store(home);
                saveKey(st);
                // the UI sends the mask back: the stored key must survive
                st.save(List.of(new AiTypes.Provider("glm", "GLM", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                        "", ProviderPresets.API_KEY_MASK, "", "", true)), "glm");
                Expect.isTrue(st.byId("glm").orElseThrow().apiKey().equals(KEY), "the key survives the mask");
            } finally { wipe(home); }
        });
    }
}
