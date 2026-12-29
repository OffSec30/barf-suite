package barfsuite.core;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/** The machine-local secrets the preferences no longer carry. */
public final class SecretsStoreTest {

    public void run() {
        Harness.suite("secrets store");

        Harness.test("a secret round-trips and overwrites", () -> {
            SecretsStore.set("test|a", "s3cret");
            Expect.equal(SecretsStore.get("test|a"), "s3cret", "the stored value");
            SecretsStore.set("test|a", "n3w");
            Expect.equal(SecretsStore.get("test|a"), "n3w", "the overwritten value");
        });

        Harness.test("a missing secret is null, and removing one makes it null", () -> {
            Expect.isTrue(SecretsStore.get("test|none") == null, "no such secret");
            SecretsStore.set("test|gone", "x");
            Expect.equal(SecretsStore.get("test|gone"), "x", "stored first");
            SecretsStore.remove("test|gone");
            Expect.isTrue(SecretsStore.get("test|gone") == null, "removed");
            SecretsStore.set("test|empty", "");
            Expect.isTrue(SecretsStore.get("test|empty") == null, "storing nothing removes it");
        });

        Harness.test("keys are independent", () -> {
            SecretsStore.set("test|k1", "one");
            SecretsStore.set("test|k2", "two");
            Expect.equal(SecretsStore.get("test|k1"), "one", "first key");
            Expect.equal(SecretsStore.get("test|k2"), "two", "second key");
            SecretsStore.remove("test|k1");
            SecretsStore.remove("test|k2");
            Expect.isTrue(SecretsStore.get("test|k1") == null && SecretsStore.get("test|k2") == null, "both cleaned");
        });

        Harness.test("the canonical auth key encodes its components - a raw + is never the key", () -> {
            // An older build filed "auth|<host>|<user>" straight from the row's
            // cells; the runtime reads the encoded canonical form, so the two
            // can never collide. A raw "a+b" is exactly the dangerous case: a
            // space encodes as +, which is why the raw key was ambiguous.
            Expect.isFalse(SecretsStore.authKey("a+b", "u").equals("auth|a+b|u"),
                    "the canonical key differs from the raw one");
            Expect.equal(SecretsStore.authKey("a+b", "u"), "auth|a%2Bb|u", "the + is percent-encoded");
            Expect.equal(SecretsStore.authKey("my host", "ana"), "auth|my+host|ana", "a space encodes as +");
            // The raw-to-canonical re-filing itself (reencodeRaw) is private
            // and runs on the disk load, which the memory-only test store never
            // takes: what is pinned here is the identity that re-filing must
            // land on.
        });
    }
}
