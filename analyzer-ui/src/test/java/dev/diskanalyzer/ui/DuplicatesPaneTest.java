package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.Cleaner;
import dev.diskanalyzer.core.FileNode;
import dev.diskanalyzer.core.ProtectedPaths;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DuplicatesPaneTest {
    @TempDir Path dir;
    @TempDir Path fakeHome;

    private final List<Path> trashed = new CopyOnWriteArrayList<>();
    private final List<String> messages = new CopyOnWriteArrayList<>();
    private final AtomicInteger cleaned = new AtomicInteger();
    private FileNode root;
    private DuplicatesPane pane;
    private Path a;
    private Path b;
    private Path lone;

    @BeforeAll
    static void toolkit() {
        Fx.start();
    }

    @BeforeEach
    void setUp() throws IOException {
        a = Files.writeString(dir.resolve("a.txt"), "duplicate content");
        b = Files.writeString(dir.resolve("b.txt"), "duplicate content");
        lone = Files.writeString(dir.resolve("lone.txt"), "something else!!!");
        root = new FileNode("root", dir, true, null, 0);
        for (Path p : List.of(a, b, lone)) {
            root.addChild(new FileNode(p.getFileName().toString(), p, false, root, Files.size(p)));
        }
        Cleaner cleaner = new Cleaner(new ProtectedPaths(fakeHome), p -> {
            trashed.add(p);
            Files.delete(p);
            return true;
        });
        pane = Fx.call(() -> {
            DuplicatesPane created = new DuplicatesPane(() -> root, cleaner, fakeHome.resolve("hashes"),
                    cleaned::incrementAndGet);
            created.confirmer = text -> {
                messages.add("confirm: " + text);
                return true;
            };
            created.notifier = (warn, text) -> messages.add((warn ? "warn: " : "info: ") + text);
            created.minSize.setValue("Any size");
            return created;
        });
    }

    private void find() {
        Fx.run(pane.findBtn::fire);
        assertTrue(Fx.await(() -> !pane.rows.isEmpty() || pane.summary.getText().startsWith("No duplicates")),
                "find did not finish");
    }

    @Test
    void findListsDuplicateGroupWithOneRowPerCopy() {
        find();
        assertEquals(2, pane.rows.size());
        assertEquals(List.of(a, b), new ArrayList<>(pane.rows.values()));
        assertTrue(Fx.call(() -> pane.summary.getText()).contains("1 groups"));
        assertFalse(Fx.call(pane.trashBtn::isDisable));
    }

    @Test
    void findWithNoScanAsksForOne() {
        DuplicatesPane empty = Fx.call(() -> new DuplicatesPane(() -> null, new Cleaner(new ProtectedPaths(fakeHome)),
                dir.resolve("x"), () -> { }));
        Fx.run(empty.findBtn::fire);
        assertEquals("Scan a folder first.", Fx.call(() -> empty.summary.getText()));
    }

    @Test
    void reportsWhenNothingIsDuplicated() throws IOException {
        Files.writeString(b, "now different!!!!");
        Fx.run(pane.findBtn::fire);
        assertTrue(Fx.await(() -> pane.summary.getText().startsWith("No duplicates")));
        assertTrue(Fx.call(pane.trashBtn::isDisable));
    }

    @Test
    void selectExtrasTicksAllButFirstAndClearUnticks() {
        find();
        Fx.run(pane.extrasBtn::fire);
        List<Boolean> ticks = Fx.call(() -> pane.rows.keySet().stream().map(i -> i.isSelected()).toList());
        assertEquals(List.of(false, true), ticks);
        Fx.run(pane.clearBtn::fire);
        assertEquals(List.of(false, false), Fx.call(() -> pane.rows.keySet().stream().map(i -> i.isSelected()).toList()));
    }

    @Test
    void trashRemovesSelectedExtraAndKeepsTheOriginal() {
        find();
        Fx.run(pane.extrasBtn::fire);
        Fx.run(pane.trashBtn::fire);
        assertTrue(Fx.await(() -> cleaned.get() == 1), "cleanup did not finish");
        assertEquals(List.of(b), trashed);
        assertTrue(Files.exists(a));
        assertFalse(Files.exists(b));
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("info: Freed")));
        assertTrue(Fx.call(() -> pane.rows.isEmpty()), "resolved group should disappear");
    }

    @Test
    void declinedConfirmationDeletesNothing() {
        find();
        Fx.run(() -> pane.confirmer = text -> false);
        Fx.run(pane.extrasBtn::fire);
        Fx.run(pane.trashBtn::fire);
        assertTrue(trashed.isEmpty());
        assertTrue(Files.exists(b));
        assertEquals(0, cleaned.get());
    }

    @Test
    void trashWithNothingSelectedExplainsAndDeletesNothing() {
        find();
        Fx.run(pane.trashBtn::fire);
        assertTrue(Fx.call(() -> pane.summary.getText()).startsWith("Nothing selected"));
        assertTrue(trashed.isEmpty());
    }

    @Test
    void tickingEveryCopyIsRefusedAndNothingIsTrashed() {
        find();
        Fx.run(() -> pane.rows.keySet().forEach(i -> i.setSelected(true)));
        Fx.run(pane.trashBtn::fire);
        assertTrue(Fx.await(() -> cleaned.get() == 1));
        assertTrue(trashed.isEmpty());
        assertTrue(Files.exists(a) && Files.exists(b));
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("warn:") && m.contains("keep at least one")));
    }

    @Test
    void fileChangedAfterFindIsRefused() throws IOException {
        find();
        Fx.run(pane.extrasBtn::fire);
        Files.writeString(b, "changed since the scan");
        Fx.run(pane.trashBtn::fire);
        assertTrue(Fx.await(() -> cleaned.get() == 1));
        assertTrue(trashed.isEmpty());
        assertTrue(Files.exists(b));
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("warn:") && m.contains("no longer identical")));
    }

    @Test
    void resetClearsResults() {
        find();
        Fx.run(pane::reset);
        assertTrue(Fx.call(() -> pane.rows.isEmpty()));
        assertTrue(Fx.call(() -> pane.summary.getText()).startsWith("Scan a folder"));
    }

    @Test
    void cancelButtonIsDisabledWhenIdle() {
        assertTrue(Fx.call(pane.cancelBtn::isDisable));
        assertTrue(lone.toFile().exists());
    }
}
