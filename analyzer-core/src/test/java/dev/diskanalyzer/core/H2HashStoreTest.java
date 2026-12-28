package dev.diskanalyzer.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class H2HashStoreTest {
    private static final byte[] S = new byte[16];
    private static final byte[] F = new byte[16];

    static {
        S[0] = 1;
        F[0] = 2;
    }

    @TempDir
    Path dir;

    @Test
    void roundTripSurvivesReopen() throws Exception {
        Path root = Path.of("/data");
        Path db = dir.resolve("cache");
        try (H2HashStore store = H2HashStore.open(db)) {
            store.put(root, "a/b.bin", 10, 20, new HashStore.Hashes(S, null));
            store.flush();
        }
        try (H2HashStore store = H2HashStore.open(db)) {
            HashStore.Hashes h = store.get(root, "a/b.bin", 10, 20);
            assertNotNull(h);
            assertArrayEquals(S, h.sample());
            assertNull(h.full());
        }
    }

    @Test
    void staleSizeOrMtimeIsAMissAndPutOverwrites() throws Exception {
        Path root = Path.of("/data");
        try (H2HashStore store = H2HashStore.inMemory()) {
            store.put(root, "x", 10, 20, new HashStore.Hashes(S, F));
            assertNull(store.get(root, "x", 11, 20));
            assertNull(store.get(root, "x", 10, 21));
            assertNull(store.get(root, "missing", 10, 20));

            store.put(root, "x", 11, 21, new HashStore.Hashes(F, null));
            HashStore.Hashes h = store.get(root, "x", 11, 21);
            assertNotNull(h);
            assertArrayEquals(F, h.sample());
        }
    }

    @Test
    void rootsAreIndependent() throws Exception {
        try (H2HashStore store = H2HashStore.inMemory()) {
            store.put(Path.of("/one"), "x", 1, 1, new HashStore.Hashes(S, null));
            assertNull(store.get(Path.of("/two"), "x", 1, 1));
            assertNotNull(store.get(Path.of("/one"), "x", 1, 1));
        }
    }

    @Test
    void largeBatchFlushesAutomatically() throws Exception {
        Path root = Path.of("/data");
        try (H2HashStore store = H2HashStore.inMemory()) {
            for (int i = 0; i < 5_100; i++) {
                store.put(root, "f" + i, i, i, new HashStore.Hashes(S, null));
            }
            assertNotNull(store.get(root, "f5099", 5099, 5099));
            store.close();
            store.close();
        }
    }
}
