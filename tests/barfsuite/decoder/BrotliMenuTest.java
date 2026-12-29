package barfsuite.decoder;

import barfsuite.core.Bytes;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * Tests the brotli split: the vendored org.brotli.dec carries a decoder only,
 * so brotli stays in the decode menu (and the decode is real, checked against a
 * known brotli stream) while the encode menu no longer offers it.
 */
public final class BrotliMenuTest {

    /** brotli-compressed "hello hello hello world" (23 bytes), as hex. */
    private static final String FIXTURE = "1b1600f88d946ede445586966c206f35483c7540098923";

    private static byte[] fixture() {
        byte[] out = new byte[FIXTURE.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(FIXTURE.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private static boolean offered(String[] items, String name) {
        for (String item : items) if (item.trim().equals(name)) return true;
        return false;
    }

    private static byte[] decode(String name, byte[] data) {
        try { return Transforms.decode(name, data); } catch (Exception e) { throw new RuntimeException(e); }
    }

    public void run() {
        Harness.suite("brotli decode-only");

        Harness.test("brotli is on the decode menu and off the encode menu", () -> {
            Expect.isTrue(offered(Transforms.decodeItems(), "brotli"), "decode offers brotli");
            Expect.isFalse(offered(Transforms.encodeItems(), "brotli"), "encode does not offer brotli");
            Expect.equal(Transforms.encodeItems().length, Transforms.decodeItems().length - 1,
                    "the encode menu is the decode menu minus brotli");
            // The rest of the menus survived the split.
            Expect.isTrue(offered(Transforms.encodeItems(), "gzip"), "encode still offers gzip");
            Expect.isTrue(offered(Transforms.encodeItems(), "base64"), "encode still offers base64");
            Expect.isTrue(offered(Transforms.decodeItems(), "gzip"), "decode still offers gzip");
        });

        Harness.test("brotli decode is real: a known stream decodes", () -> {
            byte[] out = decode("brotli", fixture());
            Expect.equal(Bytes.str(out), "hello hello hello world", "the stream's text");
        });

        Harness.test("brotli decode refuses data that is not brotli", () -> {
            boolean threw = false;
            try { Transforms.decode("brotli", Bytes.bytes("this is not a brotli stream")); }
            catch (Exception e) { threw = true; }
            Expect.isTrue(threw, "invalid brotli refused");
        });

        Harness.test("brotli encode stays refused for anyone calling the transform directly", () -> {
            boolean threw = false;
            try { Transforms.encode("brotli", Bytes.bytes("x")); }
            catch (Exception e) { threw = true; }
            Expect.isTrue(threw, "brotli encode refused");
        });
    }
}
