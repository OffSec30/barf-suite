package barfsuite.decoder;

import barfsuite.core.Bytes;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.Arrays;

/**
 * Tests the decoder transforms added for wider coverage: gzip/deflate round
 * trips, gzip recognition by smart-decode, and the expanded set of named HTML
 * entities. Assertions use byte values so the source stays ASCII-only.
 */
public final class DecoderTransformsTest {

    private static byte[] dec(String name, String in) {
        try { return Transforms.decode(name, Bytes.bytes(in)); } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static byte[] dec(String name, byte[] in) {
        try { return Transforms.decode(name, in); } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static byte[] enc(String name, byte[] in) {
        try { return Transforms.encode(name, in); } catch (Exception e) { throw new RuntimeException(e); }
    }

    public void run() {
        Harness.suite("decoder transforms");

        Harness.test("gzip and deflate round-trip", () -> {
            byte[] data = Bytes.bytes("hello hello hello world world");
            Expect.isTrue(Arrays.equals(data, dec("gzip", enc("gzip", data))), "gzip");
            Expect.isTrue(Arrays.equals(data, dec("deflate", enc("deflate", data))), "deflate");
        });

        Harness.test("smart-decode recognises gzip by its magic number", () -> {
            byte[] gz = enc("gzip", Bytes.bytes("some compressible text text text"));
            Expect.equal(Transforms.guess(gz), " gzip", "guess gzip");
        });

        Harness.test("expanded named HTML entities decode to UTF-8 bytes", () -> {
            // Every decoded entity leaves as UTF-8, so one output never mixes encodings.
            byte[] copy = dec("html", "&copy;");
            Expect.equal(copy.length, 2, "copyright is the UTF-8 pair");
            Expect.equal(copy[0] & 0xff, 0xC2, "copyright lead byte");
            Expect.equal(copy[1] & 0xff, 0xA9, "copyright tail byte");
            byte[] guil = dec("html", "&laquo;x&raquo;");
            Expect.equal(guil.length, 5, "two guillemets around x");
            Expect.equal(guil[0] & 0xff, 0xC2, "laquo lead byte");
            Expect.equal(guil[1] & 0xff, 0xAB, "laquo tail byte");
            Expect.equal(guil[2] & 0xff, 120, "the x between them");
            Expect.equal(guil[4] & 0xff, 0xBB, "raquo tail byte");
            Expect.isTrue(dec("html", "&euro;").length > 0, "euro decodes to something");
        });

        Harness.test("brotli encode is reported as unsupported", () -> {
            boolean threw = false;
            try { Transforms.encode("brotli", Bytes.bytes("x")); } catch (Exception e) { threw = true; }
            Expect.isTrue(threw, "brotli encode refused");
        });
    }
}
