package dev.diskanalyzer.cli;

import dev.diskanalyzer.core.DiskScanner;
import dev.diskanalyzer.core.FileNode;
import dev.diskanalyzer.core.ScanListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Help.Ansi;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliTest {

    private record Result(int code, String out, String err) { }

    private static Result run(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cl = new CommandLine(new Main());
        cl.setOut(new PrintWriter(out, true));
        cl.setErr(new PrintWriter(err, true));
        int code = cl.execute(args);
        return new Result(code, out.toString(), err.toString());
    }

    private static void write(Path file, int bytes) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[bytes]);
    }

    @Test
    void scanPrintsTreeWithSizesLargestFirst(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("small/f"), 10);
        write(tmp.resolve("big/f"), 20);

        Result r = run("scan", tmp.toString(), "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("20 B"), r.out());
        assertTrue(r.out().indexOf("big/") < r.out().indexOf("small/"), r.out());
        assertTrue(r.out().contains("█"), "expected a size bar: " + r.out());
    }

    @Test
    void scanRespectsDepth(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("a/deepfile"), 10);

        assertFalse(run("scan", tmp.toString(), "--depth", "1", "--no-color").out().contains("deepfile"));
        assertTrue(run("scan", tmp.toString(), "--depth", "2", "--no-color").out().contains("deepfile"));
    }

    @Test
    void topListsLargestFilesFirst(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("one"), 1);
        write(tmp.resolve("d/three"), 3);
        write(tmp.resolve("two"), 2);

        Result r = run("top", tmp.toString(), "-n", "2", "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().indexOf("three") < r.out().indexOf("two"), r.out());
        assertFalse(r.out().contains("one"), r.out());
    }

    @Test
    void topFilesFlagMatchesDefaultAndRejectsBadCombos(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("d/three"), 3);

        Result files = run("top", tmp.toString(), "--files", "--no-color");
        Result both = run("top", tmp.toString(), "--files", "--dirs", "--no-color");
        Result negative = run("top", tmp.toString(), "-n", "-1", "--no-color");

        assertEquals(0, files.code(), files.err());
        assertTrue(files.out().contains("three"), files.out());
        assertEquals(2, both.code());
        assertEquals(2, negative.code());
    }

    @Test
    void searchFindsByName(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("docs/Report.pdf"), 100);
        write(tmp.resolve("other.txt"), 1);

        Result r = run("search", tmp.toString(), "report", "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("Report.pdf"));
        assertFalse(r.out().contains("other.txt"));
    }

    @Test
    void cachesListsExistingLocationsOfGivenHome(@TempDir Path home) throws IOException {
        write(home.resolve(".m2/repository/pkg"), 50); // same location on every OS

        Result r = run("caches", "--home", home.toString(), "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("Maven"), r.out());
        assertTrue(r.out().contains("50 B"), r.out());
    }

    @Test
    void cachesWithMissingHomeExitsTwo(@TempDir Path tmp) {
        Result r = run("caches", "--home", tmp.resolve("nope").toString(), "--no-color");

        assertEquals(2, r.code());
        assertTrue(r.err().contains("not found"), r.err());
    }

    @Test
    @org.junit.jupiter.api.condition.DisabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void scanWarnsWhenFoldersCannotBeRead(@TempDir Path tmp) throws IOException {
        Path locked = tmp.resolve("locked");
        Files.createDirectories(locked);
        write(tmp.resolve("ok"), 4);
        Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("---------"));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isReadable(locked), "privileges ignore permission bits");

            Result r = run("scan", tmp.toString(), "--no-color");

            assertEquals(0, r.code(), r.err());
            assertTrue(r.err().contains("1 folder(s) could not be read"), r.err());
        } finally {
            Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void badPathExitsTwo(@TempDir Path tmp) {
        Result r = run("scan", tmp.resolve("nope").toString(), "--no-color");

        assertEquals(2, r.code());
        assertTrue(r.err().contains("nope"));
    }

    private static void writeBytes(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    @Test
    void dupesListsGroupsWithReclaimableSpace(@TempDir Path tmp) throws IOException {
        byte[] same = new byte[5_000];
        same[0] = 7;
        writeBytes(tmp.resolve("a/one.bin"), same);
        writeBytes(tmp.resolve("b/two.bin"), same);
        byte[] other = new byte[5_000];
        other[0] = 9;
        writeBytes(tmp.resolve("c/three.bin"), other);

        Result r = run("dupes", tmp.toString(), "--min-size", "1K", "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("2 × 4.9 KB"), r.out());
        assertTrue(r.out().contains("reclaim 4.9 KB"), r.out());
        assertTrue(r.out().contains("one.bin") && r.out().contains("two.bin"), r.out());
        assertFalse(r.out().contains("three.bin"), r.out());
        assertTrue(r.out().contains("1 duplicate groups"), r.out());
    }

    @Test
    void dupesRespectsMinSizeAndReportsNone(@TempDir Path tmp) throws IOException {
        byte[] same = new byte[5_000];
        writeBytes(tmp.resolve("a.bin"), same);
        writeBytes(tmp.resolve("b.bin"), same);

        Result r = run("dupes", tmp.toString(), "--min-size", "1M", "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("No duplicates found."), r.out());
    }

    @Test
    void dupesLimitsGroupsShown(@TempDir Path tmp) throws IOException {
        for (int g = 0; g < 3; g++) {
            byte[] content = new byte[2_000 + g];
            writeBytes(tmp.resolve("g" + g + "/a.bin"), content);
            writeBytes(tmp.resolve("g" + g + "/b.bin"), content);
        }

        Result r = run("dupes", tmp.toString(), "--min-size", "1K", "-n", "1", "--threads", "2", "--no-color");

        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("and 2 more groups"), r.out());
        assertTrue(r.out().contains("3 duplicate groups"), r.out());
    }

    @Test
    void dupesWithCacheWorksTwice(@TempDir Path tmp) throws IOException {
        byte[] same = new byte[5_000];
        writeBytes(tmp.resolve("data/a.bin"), same);
        writeBytes(tmp.resolve("data/b.bin"), same);
        String cache = tmp.resolve("cache/hashes").toString();

        Result first = run("dupes", tmp.resolve("data").toString(), "--min-size", "1K", "--cache", cache,
                "--no-color");
        Result second = run("dupes", tmp.resolve("data").toString(), "--min-size", "1K", "--cache", cache,
                "--no-color");

        assertEquals(0, first.code(), first.err());
        assertEquals(first.out(), second.out());
        assertTrue(second.out().contains("1 duplicate groups"), second.out());
    }

    @Test
    void dupesWithUnusableCacheExitsOne(@TempDir Path tmp) throws IOException {
        writeBytes(tmp.resolve("data/a.bin"), new byte[10]);
        Path blocker = tmp.resolve("file");
        Files.writeString(blocker, "x");

        Result r = run("dupes", tmp.resolve("data").toString(), "--cache", blocker.resolve("db").toString(),
                "--no-color");

        assertEquals(1, r.code());
        assertTrue(r.err().contains("cannot open cache"), r.err());
    }

    @Test
    void dupesRejectsBadArguments(@TempDir Path tmp) {
        assertEquals(2, run("dupes", tmp.toString(), "--min-size", "lots", "--no-color").code());
        assertEquals(2, run("dupes", tmp.toString(), "--min-size", "-5", "--no-color").code());
        assertEquals(2, run("dupes", tmp.toString(), "-n", "-1", "--no-color").code());
        assertEquals(2, run("dupes", tmp.resolve("nope").toString(), "--no-color").code());
    }

    @Test
    void parseSizeUnderstandsSuffixes() {
        assertEquals(10, DupesCommand.parseSize("10"));
        assertEquals(10, DupesCommand.parseSize("10B"));
        assertEquals(1024, DupesCommand.parseSize("1k"));
        assertEquals(64 * 1024, DupesCommand.parseSize(" 64KB "));
        assertEquals(1L << 20, DupesCommand.parseSize("1M"));
        assertEquals(2L << 30, DupesCommand.parseSize("2G"));
        assertEquals(1L << 40, DupesCommand.parseSize("1T"));
        assertEquals(0, DupesCommand.parseSize("0"));
    }

    @Test
    void noColorHasNoEscapeCodes(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("a/f"), 10);

        assertFalse(run("scan", tmp.toString(), "--no-color").out().contains("\u001b"));
    }

    @Test
    void colorEnabledEmitsEscapeCodes(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("a/f"), 10);
        FileNode root = new DiskScanner(tmp, new ScanListener() { }).scan().orElseThrow();

        assertTrue(Render.tree(root, 2, 10, Ansi.ON).contains("\u001b["));
    }
}
