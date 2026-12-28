package dev.diskanalyzer.cli;

import dev.diskanalyzer.core.DuplicateFinder;
import dev.diskanalyzer.core.DuplicateGroup;
import dev.diskanalyzer.core.DuplicateListener;
import dev.diskanalyzer.core.DuplicateOptions;
import dev.diskanalyzer.core.DuplicateProgress;
import dev.diskanalyzer.core.FileNode;
import dev.diskanalyzer.core.H2HashStore;
import dev.diskanalyzer.core.HashStore;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

@Command(name = "dupes", description = "Find duplicate files under a path (size, then sample hash, then full hash).")
public final class DupesCommand extends BaseCommand {
    static final int EXIT_FAILED = 1;

    @Parameters(index = "0", description = "Folder to analyze.")
    Path path;

    @Option(names = "--min-size", defaultValue = "1M",
            description = "Ignore files smaller than this, e.g. 64K, 1M, 2G (default: ${DEFAULT-VALUE}).")
    String minSize;

    @Option(names = "-n", defaultValue = "20",
            description = "Show at most this many groups, 0 for all (default: ${DEFAULT-VALUE}).")
    int limit;

    @Option(names = "--threads", defaultValue = "0", description = "Hashing threads, 0 for automatic.")
    int threads;

    @Option(names = "--cache", description = "H2 database file (path without the .mv.db suffix) that remembers "
            + "file hashes between runs.")
    Path cache;

    @Override
    public Integer call() {
        if (limit < 0) {
            err().println("analyzer: -n must not be negative");
            return EXIT_BAD_PATH;
        }
        long min;
        try {
            min = parseSize(minSize);
        } catch (NumberFormatException e) {
            err().println("analyzer: invalid --min-size: " + minSize);
            return EXIT_BAD_PATH;
        }
        FileNode root = scan(path);
        if (root == null) return EXIT_BAD_PATH;

        HashStore store = null;
        if (cache != null) {
            try {
                store = H2HashStore.open(cache);
            } catch (SQLException e) {
                err().println("analyzer: cannot open cache " + cache + ": " + e.getMessage());
                return EXIT_FAILED;
            }
        }
        int pool = threads > 0 ? threads : DuplicateOptions.defaults().threads();
        List<DuplicateGroup> groups;
        try (HashStore s = store) {
            groups = new DuplicateFinder(new DuplicateOptions(min, pool), s).find(root, progress());
        }
        if (System.console() != null) System.err.print("\r\033[K");
        out().print(Render.dupes(root, groups, limit, ansi()));
        out().flush();
        return 0;
    }

    private DuplicateListener progress() {
        if (System.console() == null) return new DuplicateListener() { };
        return throttled(System.err, System::nanoTime);
    }

    /** Prints a progress line to {@code to} at most every 100 ms of {@code clock} time. */
    static DuplicateListener throttled(java.io.PrintStream to, java.util.function.LongSupplier clock) {
        AtomicLong last = new AtomicLong(Long.MIN_VALUE / 2);
        return new DuplicateListener() {
            @Override
            public void onProgress(DuplicateProgress p) {
                long now = clock.getAsLong();
                long prev = last.get();
                if (now - prev < 100_000_000L || !last.compareAndSet(prev, now)) return;
                to.print("\rHashing (" + p.stage().name().toLowerCase(Locale.ROOT) + ") "
                        + p.filesDone() + "/" + p.filesTotal() + " files, "
                        + FileNode.human(p.bytesDone()) + "/" + FileNode.human(p.bytesTotal()));
            }
        };
    }

    /** Plain bytes or a K/M/G/T suffix (powers of 1024), optionally followed by B: {@code 64K}, {@code 1MB}. */
    static long parseSize(String text) {
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.endsWith("B")) t = t.substring(0, t.length() - 1);
        long mult = 1;
        if (!t.isEmpty()) {
            switch (t.charAt(t.length() - 1)) {
                case 'K' -> mult = 1L << 10;
                case 'M' -> mult = 1L << 20;
                case 'G' -> mult = 1L << 30;
                case 'T' -> mult = 1L << 40;
                default -> { }
            }
            if (mult != 1) t = t.substring(0, t.length() - 1);
        }
        long value = Long.parseLong(t.trim());
        if (value < 0) throw new NumberFormatException("negative size");
        return Math.multiplyExact(value, mult);
    }
}
