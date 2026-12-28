package dev.diskanalyzer.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DuplicateCleanupTest {
    @TempDir Path dir;

    private Path file(String name, String content) throws IOException {
        return Files.writeString(dir.resolve(name), content);
    }

    @Test
    void selectExtrasKeepsFirstOfEachGroup() throws IOException {
        Path a = file("a", "x"), b = file("b", "x"), c = file("c", "y"), d = file("d", "y");
        Set<Path> sel = DuplicateCleanup.selectExtras(List.of(
                new DuplicateGroup(1, List.of(a, b)), new DuplicateGroup(1, List.of(c, d))));
        assertEquals(Set.of(b, d), sel);
    }

    @Test
    void identicalSelectionBecomesVictims() throws IOException {
        Path a = file("a", "same"), b = file("b", "same");
        var plan = DuplicateCleanup.plan(List.of(new DuplicateGroup(4, List.of(a, b))), Set.of(b));
        assertEquals(List.of(b), plan.victims());
        assertTrue(plan.refused().isEmpty());
    }

    @Test
    void selectingEveryCopyIsRefused() throws IOException {
        Path a = file("a", "same"), b = file("b", "same");
        var plan = DuplicateCleanup.plan(List.of(new DuplicateGroup(4, List.of(a, b))), Set.of(a, b));
        assertTrue(plan.victims().isEmpty());
        assertEquals(Set.of(a, b), plan.refused().keySet());
    }

    @Test
    void fileChangedSinceScanIsRefused() throws IOException {
        Path a = file("a", "same"), b = file("b", "same");
        Files.writeString(b, "different");
        var plan = DuplicateCleanup.plan(List.of(new DuplicateGroup(4, List.of(a, b))), Set.of(b));
        assertTrue(plan.victims().isEmpty());
        assertTrue(plan.refused().get(b).contains("no longer identical"));
    }

    @Test
    void missingFileIsRefused() throws IOException {
        Path a = file("a", "same");
        Path gone = dir.resolve("gone");
        var plan = DuplicateCleanup.plan(List.of(new DuplicateGroup(4, List.of(a, gone))), Set.of(gone));
        assertTrue(plan.victims().isEmpty());
        assertTrue(plan.refused().get(gone).startsWith("cannot verify"));
    }
}
