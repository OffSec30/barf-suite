package barfsuite.proxy;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.math.BigInteger;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/**
 * A leaf serial is random and positive. The wall clock plus the host's hash
 * code it replaced could repeat - and a CA that signs two certificates under
 * one serial is a CA whose certificates a chain builder may confuse.
 */
public final class CertificateAuthoritySerialTest {

    public void run() {
        Harness.suite("certificate authority serials");

        Harness.test("serials are positive, short, and do not repeat", () -> {
            java.nio.file.Path dir = null;
            CertificateAuthority ca = null;
            try {
                dir = Files.createTempDirectory("barfsuite-ca-serial-");
                ca = new CertificateAuthority(dir);
            } catch (Exception e) {
                throw new AssertionError("could not build an authority: " + e, e);
            }
            try {
                Set<BigInteger> seen = new HashSet<>();
                for (int i = 0; i < 10_000; i++) {
                    BigInteger n = ca.serialNumber();
                    Expect.isTrue(n.signum() > 0, "serial " + n + " is positive");
                    Expect.isTrue(n.bitLength() <= 63, "serial " + n + " fits the 20 octets X.509 allows");
                    Expect.isFalse(seen.contains(n), "serial " + n + " is new");
                    seen.add(n);
                }
            } finally {
                if (dir != null) {
                    try (var walk = Files.walk(dir)) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                            try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                        });
                    } catch (Exception ignored) {}
                }
            }
        });
    }
}
