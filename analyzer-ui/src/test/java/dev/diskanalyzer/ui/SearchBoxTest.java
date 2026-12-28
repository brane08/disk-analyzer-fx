package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.FileNode;
import dev.diskanalyzer.core.SearchIndex;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.stage.Popup;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchBoxTest {
    @BeforeAll
    static void toolkit() {
        Fx.start();
    }

    private static boolean popupShowing() {
        return Window.getWindows().stream().anyMatch(w -> w instanceof Popup && w.isShowing());
    }

    private static KeyEvent key(KeyCode code) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false);
    }

    @Test
    void typingShowsMatchesAndEnterPicksTheSelectedOne() {
        FileNode root = new FileNode("root", Path.of("/r"), true, null, 0);
        root.addChild(new FileNode("report.txt", Path.of("/r/report.txt"), false, root, 50));
        root.addChild(new FileNode("other.bin", Path.of("/r/other.bin"), false, root, 10));
        AtomicReference<FileNode> picked = new AtomicReference<>();
        SearchBox box = Fx.call(() -> {
            SearchBox b = new SearchBox();
            b.setOnPick(picked::set);
            Stage stage = new Stage();
            stage.setScene(new Scene(new StackPane(b), 400, 200));
            stage.show();
            b.setIndex(SearchIndex.of(root));
            return b;
        });
        Fx.run(() -> box.setText("report"));
        assertTrue(Fx.await(SearchBoxTest::popupShowing), "popup should open with matches");

        Popup popup = Fx.call(() -> (Popup) Window.getWindows().stream()
                .filter(w -> w instanceof Popup && w.isShowing()).findFirst().orElseThrow());
        @SuppressWarnings("unchecked")
        ListView<FileNode> results = (ListView<FileNode>) popup.getContent().get(0);
        assertEquals(1, Fx.call(() -> results.getItems().size()));

        Fx.run(() -> {
            results.getSelectionModel().select(0);
            results.getOnKeyPressed().handle(key(KeyCode.ENTER));
        });
        assertEquals("report.txt", picked.get().name());
        assertTrue(Fx.await(() -> !popupShowing()));
    }

    @Test
    void noMatchOrEscapeKeepsThePopupClosed() {
        FileNode root = new FileNode("root", Path.of("/r"), true, null, 0);
        root.addChild(new FileNode("a.txt", Path.of("/r/a.txt"), false, root, 1));
        SearchBox box = Fx.call(() -> {
            SearchBox b = new SearchBox();
            Stage stage = new Stage();
            stage.setScene(new Scene(new StackPane(b), 400, 200));
            stage.show();
            b.setIndex(SearchIndex.of(root));
            return b;
        });
        Fx.run(() -> box.setText("zzz-no-such-file"));
        try {
            Thread.sleep(400);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertTrue(!Fx.call(SearchBoxTest::popupShowing));
        Fx.run(() -> box.getOnKeyPressed().handle(key(KeyCode.ESCAPE)));
        Fx.run(() -> box.setIndex(null));
        assertTrue(!Fx.call(SearchBoxTest::popupShowing));
    }
}
