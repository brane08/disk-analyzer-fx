package dev.diskanalyzer.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DuplicateFinderTest {
    private static final DuplicateOptions OPTS = new DuplicateOptions(1024, 2);

    @TempDir
    Path dir;

    private static byte[] bytes(int size, long seed) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        return b;
    }

    private Path write(String name, byte[] content) throws IOException {
        Path p = dir.resolve(name);
        Files.createDirectories(p.getParent());
        Files.write(p, content);
        return p;
    }

    private FileNode scan() {
        return new DiskScanner(dir, new ScanListener() { }).scan().orElseThrow();
    }

    @Test
    void findsSmallAndLargeDuplicatesAndIgnoresTheRest() throws IOException {
        byte[] small = bytes(5_000, 1);
        byte[] large = bytes(400_000, 2);
        Path s1 = write("a/small1.bin", small);
        Path s2 = write("b/small2.bin", small);
        Path l1 = write("a/large1.bin", large);
        Path l2 = write("b/large2.bin", large);
        Path l3 = write("c/large3.bin", large);
        write("a/other.bin", bytes(5_000, 99));
        write("a/unique.bin", bytes(7_777, 3));
        write("a/tiny1.bin", new byte[10]);
        write("b/tiny2.bin", new byte[10]);
        write("a/empty1.bin", new byte[0]);
        write("b/empty2.bin", new byte[0]);

        List<DuplicateGroup> groups = new DuplicateFinder(OPTS).find(scan());

        assertEquals(2, groups.size());
        assertEquals(400_000, groups.get(0).size());
        assertEquals(List.of(l1, l2, l3), groups.get(0).paths());
        assertEquals(800_000, groups.get(0).reclaimableBytes());
        assertEquals(List.of(s1, s2), groups.get(1).paths());
        assertEquals(5_000, groups.get(1).reclaimableBytes());
    }

    @Test
    void sameSizeAndSampledRegionsButDifferentElsewhereIsNotADuplicate() throws IOException {
        byte[] a = bytes(300_000, 5);
        byte[] b = a.clone();
        b[100_000] ^= 0x7f;
        write("a.bin", a);
        write("b.bin", b);

        assertTrue(new DuplicateFinder(OPTS).find(scan()).isEmpty());
    }

    @Test
    void minSizeFiltersSmallFiles() throws IOException {
        byte[] content = bytes(5_000, 7);
        write("a.bin", content);
        write("b.bin", content);

        assertTrue(new DuplicateFinder(new DuplicateOptions(10_000, 1)).find(scan()).isEmpty());
        assertEquals(1, new DuplicateFinder(new DuplicateOptions(5_000, 1)).find(scan()).size());
    }

    @Test
    void hardLinksAreNotReportedAsDuplicates() throws IOException {
        Path a = write("a.bin", bytes(5_000, 8));
        try {
            Files.createLink(dir.resolve("b.bin"), a);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("hard links unsupported here");
        }

        assertTrue(new DuplicateFinder(OPTS).find(scan()).isEmpty());
    }

    @Test
    void filesVanishingAfterTheScanAreSkipped() throws IOException {
        byte[] content = bytes(5_000, 9);
        write("a.bin", content);
        write("b.bin", content);
        Path c = write("c.bin", content);
        FileNode tree = scan();
        Files.delete(c);

        List<DuplicateGroup> groups = new DuplicateFinder(OPTS).find(tree);

        assertEquals(1, groups.size());
        assertEquals(2, groups.get(0).paths().size());
    }

    @Test
    void cancelBeforeRunReturnsNothing() throws IOException {
        byte[] content = bytes(5_000, 10);
        write("a.bin", content);
        write("b.bin", content);
        DuplicateFinder finder = new DuplicateFinder(OPTS);
        finder.cancel();

        assertTrue(finder.find(scan()).isEmpty());
    }

    @Test
    void reportsProgressForBothHashStages() throws IOException {
        byte[] large = bytes(400_000, 11);
        write("a.bin", large);
        write("b.bin", large);
        List<DuplicateProgress> seen = new CopyOnWriteArrayList<>();

        new DuplicateFinder(OPTS).find(scan(), new DuplicateListener() {
            @Override
            public void onProgress(DuplicateProgress progress) {
                seen.add(progress);
            }
        });

        assertTrue(seen.stream().anyMatch(p -> p.stage() == DuplicateProgress.Stage.SAMPLE));
        DuplicateProgress last = seen.stream().filter(p -> p.stage() == DuplicateProgress.Stage.FULL)
                .reduce((x, y) -> y).orElseThrow();
        assertEquals(2, last.filesTotal());
        assertEquals(800_000, last.bytesTotal());
    }

    @Test
    void cacheIsUsedAndInvalidatedWhenAFileChanges() throws Exception {
        byte[] large = bytes(400_000, 12);
        write("a.bin", large);
        Path b = write("b.bin", large);
        try (H2HashStore store = H2HashStore.inMemory()) {
            FileNode tree = scan();
            assertEquals(1, new DuplicateFinder(OPTS, store).find(tree).size());
            Path rootPath = dir.toAbsolutePath().normalize();
            long mtime = Files.getLastModifiedTime(b).to(java.util.concurrent.TimeUnit.NANOSECONDS);
            HashStore.Hashes cached = store.get(rootPath, "b.bin", 400_000, mtime);
            assertNotNull(cached);
            assertNotNull(cached.sample());
            assertNotNull(cached.full());

            assertEquals(1, new DuplicateFinder(OPTS, store).find(tree).size());

            byte[] changed = large.clone();
            changed[1] ^= 0x01;
            Files.write(b, changed);
            Files.setLastModifiedTime(b, FileTime.fromMillis(Files.getLastModifiedTime(b).toMillis() + 5_000));
            assertTrue(new DuplicateFinder(OPTS, store).find(scan()).isEmpty());
        }
    }

    @Test
    void aFailingStoreDoesNotFailTheRun() throws IOException {
        byte[] large = bytes(400_000, 13);
        write("a.bin", large);
        write("b.bin", large);
        HashStore broken = new HashStore() {
            public Hashes get(Path root, String rel, long size, long mtimeNs) {
                throw new IllegalStateException("boom");
            }

            public void put(Path root, String rel, long size, long mtimeNs, Hashes hashes) {
                throw new IllegalStateException("boom");
            }

            public void flush() {
                throw new IllegalStateException("boom");
            }

            public void close() { }
        };

        assertEquals(1, new DuplicateFinder(OPTS, broken).find(scan()).size());
    }

    @Test
    void identicalComparesBytes() throws IOException {
        byte[] a = bytes(5_000, 14);
        byte[] b = a.clone();
        b[4_999] ^= 0x01;
        Path p1 = write("a.bin", a);
        Path p2 = write("b.bin", a);
        Path p3 = write("c.bin", b);

        assertTrue(DuplicateFinder.identical(p1, p2));
        assertFalse(DuplicateFinder.identical(p1, p3));
    }

    @Test
    void optionsClampAndDefault() {
        DuplicateOptions o = new DuplicateOptions(-5, 0);
        assertEquals(1, o.minSize());
        assertEquals(1, o.threads());
        assertEquals(DuplicateOptions.DEFAULT_MIN_SIZE, DuplicateOptions.defaults().minSize());
        assertTrue(DuplicateOptions.defaults().threads() >= 1);
    }

    @Test
    void duplicateGroupReclaimableBytes() {
        assertEquals(0, new DuplicateGroup(100, List.of(Path.of("x"))).reclaimableBytes());
        assertEquals(200, new DuplicateGroup(100, new ArrayList<>(List.of(Path.of("x"), Path.of("y"), Path.of("z"))))
                .reclaimableBytes());
    }
}
