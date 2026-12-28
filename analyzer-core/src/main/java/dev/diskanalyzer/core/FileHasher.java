package dev.diskanalyzer.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

final class FileHasher {
    static final int SAMPLE = 64 * 1024;
    /** Files up to this size are read completely by {@link #sample}, so their sample hash is a full hash. */
    static final long SPAN = 3L * SAMPLE;
    private static final int CHUNK = 1 << 20;
    private static final int HASH_BYTES = 16;
    private static final ThreadLocal<ByteBuffer> BUFFER = ThreadLocal.withInitial(() -> ByteBuffer.allocateDirect(CHUNK));

    private FileHasher() { }

    static byte[] sample(Path path, long size) throws IOException {
        MessageDigest md = digest();
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            if (size <= SPAN) {
                feedRange(ch, md, 0, size);
            } else {
                feedRange(ch, md, 0, SAMPLE);
                feedRange(ch, md, size / 2 - SAMPLE / 2, SAMPLE);
                feedRange(ch, md, size - SAMPLE, SAMPLE);
            }
        }
        md.update(ByteBuffer.allocate(Long.BYTES).putLong(size).flip());
        return Arrays.copyOf(md.digest(), HASH_BYTES);
    }

    /** Returns null when cancelled. */
    static byte[] full(Path path, BooleanSupplier cancelled, LongConsumer onBytes) throws IOException {
        MessageDigest md = digest();
        ByteBuffer buf = BUFFER.get();
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            while (true) {
                if (cancelled.getAsBoolean()) {
                    return null;
                }
                buf.clear();
                int n = ch.read(buf);
                if (n < 0) {
                    break;
                }
                buf.flip();
                md.update(buf);
                onBytes.accept(n);
            }
        }
        return Arrays.copyOf(md.digest(), HASH_BYTES);
    }

    private static void feedRange(FileChannel ch, MessageDigest md, long position, long length) throws IOException {
        ByteBuffer buf = BUFFER.get();
        long pos = position;
        long remaining = length;
        while (remaining > 0) {
            buf.clear().limit((int) Math.min(buf.capacity(), remaining));
            int n = ch.read(buf, pos);
            if (n < 0) {
                throw new IOException("file shrank while hashing: short read");
            }
            buf.flip();
            md.update(buf);
            pos += n;
            remaining -= n;
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
