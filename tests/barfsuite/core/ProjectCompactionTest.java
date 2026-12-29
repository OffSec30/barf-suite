package barfsuite.core;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * The compaction of a churning project file, exercised through the store it
 * reads its figures from. Every save of a bound project appends the mutable
 * session state as a new snapshot, leaving the one before it as dead space,
 * and StateIO.save judges the store by the same figures measured here - the
 * dead space is worth rewriting away once it is past 8MB and more than a
 * quarter of the file.
 *
 * <p>The rewrite itself (StateIO.bindNew) needs a full SuiteContext - a whole
 * session with stores and settings, not constructible from a test - so that
 * step is not exercised here; what is: the replaced snapshot really is dead
 * space in the figures the trigger reads, the file does grow past the trigger
 * when a big session state is replaced, and the newest snapshot is the one
 * that reads back when the file is opened again - the state a compaction
 * rewrites into a fresh file.
 */
public final class ProjectCompactionTest {

    /** A session-state snapshot the size compaction exists for: 9MB that does not deflate. */
    private static byte[] bigSnapshot(byte fill) {
        byte[] snap = new byte[9 * 1024 * 1024];
        new Random(42).nextBytes(snap);
        snap[0] = fill;
        return snap;
    }

    public void run() {
        Harness.suite("project file compaction");
        try {
            go();
        } catch (Exception e) {
            Harness.test("a churning project file can be measured", () -> { throw new RuntimeException(e); });
        }
    }

    private void go() throws Exception {
        Path dir = Files.createTempDirectory("compact");
        try {
            Path file = dir.resolve("p.bsuite");
            byte[] first = bigSnapshot((byte) 1), second = bigSnapshot((byte) 2);
            long dead, size;
            try (ProjectStore s = new ProjectStore(file, 0)) {
                Expect.isTrue(s.appendSnapshot(first), "the first save writes its snapshot");
                Expect.isFalse(s.appendSnapshot(first.clone()), "an unchanged session state is not written again");
                Expect.equal(s.deadSnapshotBytes(), 0L, "so nothing is dead yet");
                Expect.isTrue(s.appendSnapshot(second), "a changed session state is written");
                dead = s.deadSnapshotBytes();
                size = s.size();
                s.sync();
            }
            final long d = dead, sz = size;
            Harness.test("a replaced snapshot is dead space the save trigger acts on", () -> {
                Expect.isTrue(d > 8L * 1024 * 1024, "the replaced 9MB snapshot is dead (" + d + " bytes)");
                Expect.isTrue(d > sz / 4, "and more than a quarter of the " + sz + "-byte file");
            });
            Harness.test("the file is past the trigger only because the session state churned", () -> {
                Expect.isTrue(sz > 2L * 8 * 1024 * 1024, "the file holds both snapshots (" + sz + " bytes)");
            });
            try (ProjectStore s = new ProjectStore(file, 0)) {
                final byte[][] lastSnap = { null };
                s.scan((type, off, data) -> { if (type == ProjectStore.SNAPSHOT || type == ProjectStore.SNAPSHOT_Z) lastSnap[0] = data; });
                Harness.test("the newest snapshot reads back as the state a compaction would carry over", () -> {
                    Expect.isTrue(java.util.Arrays.equals(lastSnap[0], second), "the second snapshot, byte for byte");
                });
            }
        } finally {
            try (var w = Files.walk(dir)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }
}
