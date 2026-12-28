package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.FileNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmallViewsTest {
    @BeforeAll
    static void toolkit() {
        Fx.start();
    }

    private static FileNode tree() {
        FileNode root = new FileNode("root", Path.of("/r"), true, null, 0);
        FileNode dir = new FileNode("d", Path.of("/r/d"), true, root, 0);
        dir.addChild(new FileNode("f", Path.of("/r/d/f"), false, dir, 10));
        root.addChild(dir);
        root.addChild(new FileNode("empty", Path.of("/r/empty"), true, root, 0));
        return root;
    }

    @Test
    void treeItemLoadsChildrenLazilyAndKnowsLeaves() {
        FileNode root = tree();
        FileTreeItem item = new FileTreeItem(root);
        assertFalse(item.isLeaf());
        assertEquals(2, item.getChildren().size());
        FileTreeItem emptyDir = (FileTreeItem) item.getChildren().get(1);
        assertTrue(emptyDir.isLeaf());
        FileTreeItem dir = (FileTreeItem) item.getChildren().get(0);
        assertEquals(1, dir.getChildren().size());
        assertTrue(dir.getChildren().get(0).isLeaf());
    }

    @Test
    void iconsAlwaysYieldAGraphic() {
        assertNotNull(Fx.call(() -> Icons.of("mdi2f-folder-search-outline")));
        assertNotNull(Fx.call(() -> Icons.of("not-a-real-icon")));
        assertTrue(Icons.sizeFor(13) > 0);
    }
}
