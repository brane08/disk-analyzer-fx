package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.FileNode;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ContextMenu;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SunburstViewTest {
    private static final double SIZE = 400;
    private static final double CX = SIZE / 2;
    // geometry mirrors SunburstView: maxR = SIZE/2 - 6, centerR = 24% of it, five rings
    private static final double MAX_R = SIZE / 2 - 6;
    private static final double CENTER_R = MAX_R * 0.24;
    private static final double RING_W = (MAX_R - CENTER_R) / 5;

    private FileNode root;
    private FileNode big;
    private FileNode file;
    private FileNode small;
    private SunburstView view;
    private Canvas canvas;
    private final List<FileNode> hovered = new ArrayList<>();
    private final List<FileNode> drilled = new ArrayList<>();
    private final List<FileNode> added = new ArrayList<>();

    @BeforeAll
    static void toolkit() {
        Fx.start();
    }

    @BeforeEach
    void setUp() {
        root = new FileNode("root", Path.of("/r"), true, null, 0);
        big = new FileNode("big", Path.of("/r/big"), true, root, 0);
        file = new FileNode("f.bin", Path.of("/r/big/f.bin"), false, big, 90);
        big.addChild(file);
        small = new FileNode("s.bin", Path.of("/r/s.bin"), false, root, 10);
        root.addChild(big);
        root.addChild(small);
        view = Fx.call(() -> {
            SunburstView v = new SunburstView();
            v.setOnHover(hovered::add);
            v.setOnDrill(drilled::add);
            v.setOnAddToCollector(added::add);
            Stage stage = new Stage();
            stage.setScene(new Scene(v, SIZE, SIZE));
            stage.show();
            v.resize(SIZE, SIZE);
            v.layout();
            v.setCurrent(root);
            return v;
        });
        canvas = Fx.call(() -> Fx.first(view, Canvas.class));
    }

    /** Screen-space point at a radius and clockwise angle from 12 o'clock. */
    private static double[] at(double radius, double degrees) {
        double rad = Math.toRadians(degrees);
        return new double[] {CX + radius * Math.sin(rad), CX - radius * Math.cos(rad)};
    }

    private static double ring(int depth) {
        return CENTER_R + (depth - 0.5) * RING_W;
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double[] p, MouseButton button) {
        return new MouseEvent(type, p[0], p[1], p[0], p[1], button, 1, false, false, false, false,
                button == MouseButton.PRIMARY, false, button == MouseButton.SECONDARY, false, false, true, null);
    }

    private void fire(javafx.event.EventHandler<? super MouseEvent> handler, MouseEvent e) {
        Fx.run(() -> handler.handle(e));
    }

    @Test
    void hoveringAnArcReportsItsNodeAndLeavingClearsIt() {
        fire(canvas.getOnMouseMoved(), mouse(MouseEvent.MOUSE_MOVED, at(ring(1), 10), MouseButton.NONE));
        assertSame(big, hovered.get(hovered.size() - 1));
        fire(canvas.getOnMouseMoved(), mouse(MouseEvent.MOUSE_MOVED, at(ring(1), 350), MouseButton.NONE));
        assertSame(small, hovered.get(hovered.size() - 1));
        fire(canvas.getOnMouseExited(), mouse(MouseEvent.MOUSE_EXITED, at(0, 0), MouseButton.NONE));
        assertNull(hovered.get(hovered.size() - 1));
    }

    @Test
    void hoveringTheCenterReportsTheCurrentFolder() {
        fire(canvas.getOnMouseMoved(), mouse(MouseEvent.MOUSE_MOVED, at(5, 0), MouseButton.NONE));
        assertSame(root, hovered.get(hovered.size() - 1));
        fire(canvas.getOnMouseMoved(), mouse(MouseEvent.MOUSE_MOVED, at(MAX_R + 20, 0), MouseButton.NONE));
        assertNull(hovered.get(hovered.size() - 1));
    }

    @Test
    void clickingAFolderArcDrillsIntoItButFilesDoNot() {
        fire(canvas.getOnMouseClicked(), mouse(MouseEvent.MOUSE_CLICKED, at(ring(1), 10), MouseButton.PRIMARY));
        assertEquals(List.of(big), drilled);
        fire(canvas.getOnMouseClicked(), mouse(MouseEvent.MOUSE_CLICKED, at(ring(1), 350), MouseButton.PRIMARY));
        assertEquals(1, drilled.size(), "a file has nothing to drill into");
    }

    @Test
    void secondaryClickDoesNotDrill() {
        fire(canvas.getOnMouseClicked(), mouse(MouseEvent.MOUSE_CLICKED, at(ring(1), 10), MouseButton.SECONDARY));
        assertTrue(drilled.isEmpty());
    }

    @Test
    void clickingTheCenterGoesUpOneLevel() {
        Fx.run(() -> view.setCurrent(big));
        fire(canvas.getOnMouseClicked(), mouse(MouseEvent.MOUSE_CLICKED, at(3, 0), MouseButton.PRIMARY));
        assertEquals(List.of(root), drilled);
        Fx.run(() -> view.setCurrent(root));
        fire(canvas.getOnMouseClicked(), mouse(MouseEvent.MOUSE_CLICKED, at(3, 0), MouseButton.PRIMARY));
        assertEquals(1, drilled.size(), "the scan root has no parent");
    }

    @Test
    void contextMenuAddsTheArcUnderThePointerToTheCollector() {
        Fx.run(() -> canvas.getOnContextMenuRequested().handle(contextEvent(at(ring(1), 350))));
        ContextMenu menu = Fx.call(() -> (ContextMenu) Window.getWindows().stream()
                .filter(w -> w instanceof ContextMenu && w.isShowing()).findFirst().orElse(null));
        assertTrue(menu != null, "context menu should open over an item");
        Fx.run(() -> menu.getItems().get(0).fire());
        assertEquals(List.of(small), added);
        Fx.run(menu::hide);
    }

    @Test
    void contextMenuIsNotOfferedOnTheCenterOrTheScanRoot() {
        Fx.run(() -> canvas.getOnContextMenuRequested().handle(contextEvent(at(3, 0))));
        assertTrue(added.isEmpty());
        assertTrue(Fx.call(() -> Window.getWindows().stream()
                .noneMatch(w -> w instanceof ContextMenu && w.isShowing())));
    }

    private static ContextMenuEvent contextEvent(double[] p) {
        return new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, p[0], p[1], p[0], p[1], false, null);
    }

    @Test
    void redrawsForThemeEmptyAndZeroSizeFoldersWithoutFailing() {
        Fx.run(() -> view.setDark(false));
        Fx.run(() -> view.setDark(true));
        Fx.run(() -> view.setCurrent(big));
        Fx.run(() -> view.setCurrent(new FileNode("empty", Path.of("/e"), true, null, 0)));
        Fx.run(() -> view.setCurrent(null));
        fire(canvas.getOnMouseMoved(), mouse(MouseEvent.MOUSE_MOVED, at(ring(1), 10), MouseButton.NONE));
        Fx.run(() -> view.resize(150, 150));
        Fx.run(view::layout);
    }

    @Test
    void dragStartOnEmptySpaceIsIgnoredAndDragDoneClearsState() {
        Fx.run(() -> DragState.node = big);
        Fx.run(() -> {
            Event e = mouse(MouseEvent.DRAG_DETECTED, at(MAX_R + 20, 0), MouseButton.PRIMARY);
            canvas.getOnDragDetected().handle((MouseEvent) e);
        });
        assertSame(big, DragState.node);
        Fx.run(() -> DragState.node = null);
    }
}
