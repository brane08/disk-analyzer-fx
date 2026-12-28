package dev.diskanalyzer.core;

public record DuplicateOptions(long minSize, int threads) {
    public static final long DEFAULT_MIN_SIZE = 1L << 20;

    public DuplicateOptions {
        minSize = Math.max(1, minSize);
        threads = Math.max(1, threads);
    }

    public static DuplicateOptions defaults() {
        return new DuplicateOptions(DEFAULT_MIN_SIZE, Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
    }
}
