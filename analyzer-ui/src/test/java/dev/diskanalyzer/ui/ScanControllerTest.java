package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.FileNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScanControllerTest {
    @TempDir Path dir;

    @BeforeAll
    static void toolkit() {
        Fx.start();
    }

    @Test
    void scanPublishesRootAndStopsRunning() throws IOException {
        Files.write(dir.resolve("a.bin"), new byte[2048]);
        Files.createDirectory(dir.resolve("sub"));
        Files.write(dir.resolve("sub/b.bin"), new byte[1024]);
        ScanController scan = Fx.call(ScanController::new);
        Fx.run(() -> scan.start(dir));
        assertTrue(Fx.await(() -> !scan.runningProperty().get() && scan.rootProperty().get() != null));
        FileNode root = Fx.call(() -> scan.rootProperty().get());
        assertEquals(3072, root.size());
        assertNull(Fx.call(() -> scan.errorProperty().get()));
    }

    @Test
    void missingPathReportsAnError() {
        ScanController scan = Fx.call(ScanController::new);
        Fx.run(() -> scan.start(dir.resolve("does-not-exist")));
        assertTrue(Fx.await(() -> scan.errorProperty().get() != null));
        assertFalse(Fx.call(() -> scan.runningProperty().get()));
        assertNull(Fx.call(() -> scan.rootProperty().get()));
    }

    @Test
    void cancelStopsAndAStaleResultIsIgnored() throws IOException {
        for (int i = 0; i < 50; i++) Files.write(dir.resolve("f" + i), new byte[16]);
        ScanController scan = Fx.call(ScanController::new);
        Fx.run(() -> {
            scan.start(dir);
            scan.cancel();
        });
        assertFalse(Fx.call(() -> scan.runningProperty().get()));
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertNull(Fx.call(() -> scan.rootProperty().get()), "cancelled scan must not publish a root");
    }

    @Test
    void restartingReplacesTheEarlierScan() throws IOException {
        Path other = Files.createDirectory(dir.resolve("other"));
        Files.write(other.resolve("x"), new byte[100]);
        ScanController scan = Fx.call(ScanController::new);
        Fx.run(() -> {
            scan.start(dir);
            scan.start(other);
        });
        assertTrue(Fx.await(() -> !scan.runningProperty().get() && scan.rootProperty().get() != null));
        assertEquals(other, Fx.call(() -> scan.rootProperty().get().path()));
        assertNotNull(Fx.call(() -> scan.progressProperty()));
    }
}
