package barfsuite.core;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * A project file written by a newer suite must be refused intact, never
 * opened destructively.
 */
public final class ProjectStoreFutureVersionTest {

    public void run() {
        Harness.suite("project store future version");

        Harness.test("a future-version file is refused with a clear error", () -> {
            Path file = null;
            try {
                Path dir = Files.createTempDirectory("bsuite-fv");
                file = dir.resolve("future.bsuite");
                try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
                    ByteBuffer h = ByteBuffer.allocate(8);
                    h.putInt(0x4F545231).putInt(99);
                    h.flip();
                    raf.getChannel().write(h);
                    raf.writeUTF("session payload that must survive");
                }
                long size = Files.size(file);
                String error = null;
                try (ProjectStore ignored = new ProjectStore(file, 0)) {
                    error = "a future-version file must not open";
                } catch (java.io.IOException e) {
                    error = e.getMessage();
                }
                Expect.notNull(error, "an error was thrown");
                Expect.isTrue(error != null && error.contains("newer Barf Suite"), "the error names the version problem");
                Expect.equal(Files.size(file), size, "the file was left intact, not truncated");
            } catch (Exception e) {
                Expect.isTrue(false, "the refusal scenario failed: " + e);
            } finally {
                if (file != null) try { Files.walk(file.getParent()).sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); } catch (Exception ignored) { }
            }
        });

        Harness.test("the current version still opens", () -> {
            Path dir = null;
            try {
                dir = Files.createTempDirectory("bsuite-cv");
                Path file = dir.resolve("current.bsuite");
                try (ProjectStore s = new ProjectStore(file, 0)) {
                    s.append((byte) 1, "hello".getBytes(StandardCharsets.UTF_8));
                }
                Expect.isTrue(Files.size(file) > 8, "the record was written to a current-version file");
            } catch (Exception e) {
                Expect.isTrue(false, "the current-version scenario failed: " + e);
            } finally {
                if (dir != null) try { Files.walk(dir).sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); } catch (Exception ignored) { }
            }
        });
    }
}
