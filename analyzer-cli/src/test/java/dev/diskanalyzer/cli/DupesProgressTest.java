package dev.diskanalyzer.cli;

import dev.diskanalyzer.core.DuplicateListener;
import dev.diskanalyzer.core.DuplicateProgress;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DupesProgressTest {
    private static final DuplicateProgress P = new DuplicateProgress(DuplicateProgress.Stage.FULL, 3, 10, 2048, 4096);

    @Test
    void printsStageCountsAndSizes() {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DuplicateListener l = DupesCommand.throttled(new PrintStream(buf, true, StandardCharsets.UTF_8), () -> 0L);
        l.onProgress(P);
        String out = buf.toString(StandardCharsets.UTF_8);
        assertTrue(out.startsWith("\r"));
        assertTrue(out.contains("Hashing (full) 3/10 files, 2.0 KB/4.0 KB"), out);
    }

    @Test
    void dropsUpdatesCloserThan100Milliseconds() {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        AtomicLong clock = new AtomicLong(0);
        DuplicateListener l = DupesCommand.throttled(new PrintStream(buf, true, StandardCharsets.UTF_8), clock::get);
        l.onProgress(P);
        clock.set(50_000_000L);
        l.onProgress(P);
        assertEquals(1, buf.toString(StandardCharsets.UTF_8).split("\r", -1).length - 1);
        clock.set(150_000_000L);
        l.onProgress(P);
        assertEquals(2, buf.toString(StandardCharsets.UTF_8).split("\r", -1).length - 1);
    }
}
