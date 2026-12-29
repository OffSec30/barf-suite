package barfsuite.ai;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The embeddings endpoint needs an embeddings model - sending the chat model
 * there 400s, which made the RAG KB seed fail silently forever. The provider
 * now carries its own {@code embeddingModel} (empty falls back to the chat
 * model for hosts that accept both).
 */
public final class ProviderEmbedModelTest {

    public void run() {
        Harness.suite("provider embedding model");

        Harness.test("embedModel falls back to the chat model when unset", () -> {
            AiTypes.Provider p = new AiTypes.Provider("x", "X", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://x/v1", "k", "chat-model", true);
            Expect.equal(p.embeddingModel(), "", "7-arg constructor leaves it empty");
            Expect.equal(p.embedModel(), "chat-model", "fallback to the chat model");
        });

        Harness.test("embedModel wins when set", () -> {
            AiTypes.Provider p = new AiTypes.Provider("x", "X", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://x/v1", "k", "chat-model", "emb-model", true);
            Expect.equal(p.embedModel(), "emb-model", "embeddings model used for /embeddings");
            Expect.equal(p.withKey("k2").embeddingModel(), "emb-model", "withKey preserves it");
            Expect.equal(p.withEnabled(false).embeddingModel(), "emb-model", "withEnabled preserves it");
        });

        Harness.test("together preset ships a multilingual embeddings model", () -> {
            AiTypes.Provider together = ProviderPresets.all().stream()
                    .filter(p -> p.id().equals("together")).findFirst().orElse(null);
            Expect.isTrue(together != null && together.embeddingModel().contains("bge"),
                    "preset carries an embeddings model");
        });

        Harness.test("provider store round-trips the field (and merge keeps it from presets)", () -> {
            Path home = tempDir();
            ProviderStore store = new ProviderStore(home);
            // like a legacy ai.json: together enabled, no embeddingModel on disk
            AiTypes.Provider together = store.byId("together").orElseThrow();
            store.save(List.of(together.withKey("k").withEnabled(true)), "together");

            ProviderStore reloaded = new ProviderStore(home);
            AiTypes.Provider back = reloaded.byId("together").orElseThrow();
            Expect.isTrue(back.enabled(), "still enabled");
            Expect.isTrue(back.embeddingModel().contains("bge"), "preset value survived the round-trip");
        });
    }

    private static Path tempDir() {
        try {
            Path p = Files.createTempDirectory("barf-emb-test");
            p.toFile().deleteOnExit();
            return p;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
