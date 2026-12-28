package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.CacheCatalog;
import dev.diskanalyzer.core.Cleaner;
import dev.diskanalyzer.core.Collector;
import dev.diskanalyzer.core.FileNode;
import dev.diskanalyzer.core.ProtectedPaths;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CleanupPanesTest {
    @TempDir Path dir;
    @TempDir Path home;

    private final List<Path> trashed = new CopyOnWriteArrayList<>();
    private final List<String> shown = new CopyOnWriteArrayList<>();
    private final AtomicInteger cleaned = new AtomicInteger();
    private boolean accept = true;
    private Path victim;
    private FileNode node;
    private CollectorPane pane;

    @BeforeAll
    static void toolkit() {
        Fx.start();
    }

    @BeforeEach
    void setUp() throws IOException {
        victim = Files.write(dir.resolve("big.bin"), new byte[4096]);
        node = new FileNode("big.bin", victim, false, null, 4096);
        Cleaner cleaner = new Cleaner(new ProtectedPaths(home), p -> {
            trashed.add(p);
            Files.delete(p);
            return true;
        });
        pane = Fx.call(() -> {
            CollectorPane p = new CollectorPane(new Collector(), cleaner, cleaned::incrementAndGet);
            p.dialogs = new Dialogs() {
                @Override
                public boolean confirm(String header, String text) {
                    shown.add("confirm:" + header + ":" + text);
                    return accept;
                }

                @Override
                public void result(boolean warning, String header, String text) {
                    shown.add((warning ? "warn:" : "info:") + header + ":" + text);
                }
            };
            return p;
        });
    }

    /** Reads the summary label; call from inside {@code Fx.call}, never nest it. */
    private Label summary() {
        for (javafx.scene.Node n : pane.getChildren()) {
            if (n instanceof Label l && !l.isWrapText()) return l;
        }
        return null;
    }

    @Test
    void emptyCollectorDisablesCleaning() {
        assertTrue(Fx.call(() -> Fx.button(pane, "Move to Trash").isDisable()));
        assertEquals("Nothing to reclaim", Fx.call(() -> summary().getText()));
    }

    @Test
    void addedItemShowsSizeAndEnablesCleaning() {
        Fx.run(() -> pane.add(node));
        assertFalse(Fx.call(() -> Fx.button(pane, "Move to Trash").isDisable()));
        assertTrue(Fx.call(() -> summary().getText()).contains("4.0 KB"));
    }

    @Test
    void trashingCollectedItemRemovesItAndReportsFreedSpace() {
        Fx.run(() -> pane.add(node));
        Fx.run(Fx.button(pane, "Move to Trash")::fire);
        assertTrue(Fx.await(() -> cleaned.get() == 1));
        assertEquals(List.of(victim), trashed);
        assertTrue(shown.stream().anyMatch(s -> s.startsWith("info:Moved to Trash:Freed 4.0 KB")));
        assertTrue(Fx.call(() -> summary().getText()).equals("Nothing to reclaim"));
    }

    @Test
    void permanentDeleteWarnsInTheConfirmation() {
        Fx.run(() -> pane.add(node));
        Fx.run(Fx.button(pane, "Delete Permanently")::fire);
        assertTrue(Fx.await(() -> cleaned.get() == 1));
        assertTrue(shown.get(0).contains("This cannot be undone."));
        assertFalse(Files.exists(victim));
    }

    @Test
    void decliningTheConfirmationKeepsEverything() {
        accept = false;
        Fx.run(() -> pane.add(node));
        Fx.run(Fx.button(pane, "Move to Trash")::fire);
        assertTrue(trashed.isEmpty());
        assertTrue(Files.exists(victim));
        assertEquals(0, cleaned.get());
    }

    @Test
    void protectedPathStaysCollectedAndIsReported() {
        FileNode homeNode = new FileNode(home.getFileName().toString(), home, true, null, 10);
        Fx.run(() -> pane.add(homeNode));
        Fx.run(Fx.button(pane, "Move to Trash")::fire);
        assertTrue(Fx.await(() -> cleaned.get() == 1));
        assertTrue(shown.stream().anyMatch(s -> s.startsWith("warn:") && s.contains("Not removed")));
        assertFalse(Fx.call(() -> Fx.button(pane, "Clear").isDisable()));
    }

    @Test
    void clearEmptiesTheCollector() {
        Fx.run(() -> pane.add(node));
        Fx.run(Fx.button(pane, "Clear")::fire);
        assertEquals("Nothing to reclaim", Fx.call(() -> summary().getText()));
    }

    @Test
    void retargetDropsItemsThatVanishedFromTheNewScan() {
        Fx.run(() -> pane.add(node));
        FileNode newRoot = new FileNode("root", dir, true, null, 0);
        Fx.run(() -> pane.retarget(newRoot));
        assertEquals("Nothing to reclaim", Fx.call(() -> summary().getText()));
    }

    @Test
    void deleteKeyRemovesTheSelectedItem() {
        Fx.run(() -> pane.add(node));
        ListView<?> list = Fx.call(() -> Fx.first(pane, ListView.class));
        Fx.run(() -> {
            list.getSelectionModel().select(0);
            list.getOnKeyPressed().handle(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "", "", javafx.scene.input.KeyCode.DELETE, false, false, false, false));
        });
        assertEquals("Nothing to reclaim", Fx.call(() -> summary().getText()));
    }

    @Test
    void cachesPaneFindsExistingCacheAndAddsItToTheCollector() throws IOException {
        Path cache = Files.createDirectories(home.resolve(".m2/repository"));
        Files.write(cache.resolve("lib.jar"), new byte[2048]);
        List<FileNode> collected = new CopyOnWriteArrayList<>();
        CachesPane caches = Fx.call(() -> new CachesPane(new CacheCatalog(home), collected::add));
        Button addAll = Fx.button(caches, "Add all to Collector");
        assertTrue(Fx.call(addAll::isDisable));
        Fx.run(Fx.button(caches, "Find caches")::fire);
        assertTrue(Fx.await(() -> !addAll.isDisable()));
        ListView<?> list = Fx.call(() -> Fx.first(caches, ListView.class));
        assertEquals(1, Fx.call(() -> list.getItems().size()));
        Fx.run(addAll::fire);
        assertEquals(1, collected.size());
        assertEquals(2048, collected.get(0).size());
        assertNotNull(Fx.call(() -> Fx.first(caches, Label.class)));
    }

    @Test
    void cachesPaneReportsWhenNoneExist() {
        CachesPane caches = Fx.call(() -> new CachesPane(new CacheCatalog(home), n -> { }));
        Fx.run(Fx.button(caches, "Find caches")::fire);
        assertTrue(Fx.await(() -> {
            for (javafx.scene.Node n : caches.getChildren()) {
                if (n instanceof Label l && "No caches found.".equals(l.getText())) return true;
            }
            return false;
        }));
        assertTrue(Fx.call(() -> Fx.button(caches, "Add all to Collector").isDisable()));
    }
}
