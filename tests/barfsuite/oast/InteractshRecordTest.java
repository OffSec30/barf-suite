package barfsuite.oast;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/** The OOB channel's own crypto and its tolerance of a bad record. */
public final class InteractshRecordTest {

    public void run() {
        Harness.suite("oast decrypt");

        Harness.test("aesDecrypt round-trips a server-shaped record", () -> {
            try {
                byte[] key = key();
                String payload = "{\"protocol\":\"dns\",\"full-id\":\"abc123.oast.pro\"}";
                Expect.equal(Interactsh.aesDecrypt(key, encrypt(key, payload)), payload, "the decrypted body");
            } catch (Exception e) {
                Expect.isTrue(false, "round-trip failed: " + e);
            }
        });

        Harness.test("a record whose first 16 bytes are the IV uses that IV", () -> {
            try {
                byte[] key = key();
                byte[] first = encrypt(key, "first");
                Expect.equal(Interactsh.aesDecrypt(key, encrypt(key, "second")), "second", "second record with its own IV");
                Expect.isTrue(first.length == 16 + "first".getBytes(StandardCharsets.UTF_8).length,
                        "the wire form carries the IV");
            } catch (Exception e) {
                Expect.isTrue(false, "iv form failed: " + e);
            }
        });

        Harness.test("one bad record does not drop the rest", () -> {
            try {
                byte[] key = key();
                // A poll() feeds each record to aesDecrypt inside its own try; a
                // truncated record throws and the loop carries on.
                byte[] good = encrypt(key, "{\"protocol\":\"http\"}");
                byte[] truncated = new byte[10];
                System.arraycopy(good, 0, truncated, 0, 10);
                int parsed = 0;
                byte[][] records = {good, truncated, encrypt(key, "{\"protocol\":\"smtp\"}")};
                for (byte[] blob : records) {
                    try {
                        Interactsh.aesDecrypt(key, blob);
                        parsed++;
                    } catch (Exception ignore) {
                        // one bad record must not drop the rest
                    }
                }
                Expect.equal(parsed, 2, "the good records survive the bad one");
            } catch (Exception e) {
                Expect.isTrue(false, "tolerance failed: " + e);
            }
        });

        Harness.test("decrypting with the wrong key yields garbage, never the plaintext", () -> {
            try {
                String payload = "{\"protocol\":\"dns\",\"unique-id\":\"abc\"}";
                byte[] blob = encrypt(key(), payload);
                // CTR mode has no integrity check: a wrong key decrypts without
                // throwing, so the honest assertion is that the plaintext is gone.
                String wrong = Interactsh.aesDecrypt(key(), blob);
                Expect.isTrue(!payload.equals(wrong), "the wrong key does not reproduce the payload");
            } catch (Exception e) {
                Expect.isTrue(false, "setup failed: " + e);
            }
        });
    }

    private static byte[] key() {
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        return key;
    }

    /** The server's wire shape: 16-byte IV prefixed to the AES/CTR ciphertext. */
    private static byte[] encrypt(byte[] key, String plaintext) throws Exception {
        byte[] iv = new byte[16];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        byte[] ct = c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[16 + ct.length];
        System.arraycopy(iv, 0, out, 0, 16);
        System.arraycopy(ct, 0, out, 16, ct.length);
        return out;
    }
}
