package dev.diskanalyzer.core;

import java.nio.file.Path;

public interface HashStore extends AutoCloseable {
    record Hashes(byte[] sample, byte[] full) { }

    /** Cached hashes, or null when absent or the file's size/mtime no longer match. */
    Hashes get(Path root, String rel, long size, long mtimeNs);

    void put(Path root, String rel, long size, long mtimeNs, Hashes hashes);

    void flush();

    @Override
    void close();
}
