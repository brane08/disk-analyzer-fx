package dev.diskanalyzer.ui;

import dev.diskanalyzer.core.CleanResult;
import dev.diskanalyzer.core.Cleaner;
import dev.diskanalyzer.core.DuplicateCleanup;
import dev.diskanalyzer.core.DuplicateFinder;
import dev.diskanalyzer.core.DuplicateGroup;
import dev.diskanalyzer.core.DuplicateListener;
import dev.diskanalyzer.core.DuplicateOptions;
import dev.diskanalyzer.core.DuplicateProgress;
import dev.diskanalyzer.core.FileNode;
import dev.diskanalyzer.core.H2HashStore;
import dev.diskanalyzer.core.HashStore;
import dev.diskanalyzer.core.Mode;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBoxTreeItem;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.cell.CheckBoxTreeCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Finds duplicate files under the scanned root and moves the chosen extra copies to the Trash. */
public final class DuplicatesPane extends VBox {
    private static final Map<String, Long> MIN_SIZES = new LinkedHashMap<>();
    static {
        MIN_SIZES.put("Any size", 1L);
        MIN_SIZES.put("≥ 64 KB", 64L << 10);
        MIN_SIZES.put("≥ 1 MB", 1L << 20);
        MIN_SIZES.put("≥ 10 MB", 10L << 20);
    }

    private final Supplier<FileNode> root;
    private final Cleaner cleaner;
    private final Path cacheFile;
    private final Runnable onCleaned;
    final ChoiceBox<String> minSize = new ChoiceBox<>();
    final Button findBtn = new Button("Find", Icons.of("mdi2c-content-copy"));
    final Button cancelBtn = new Button("Cancel", Icons.of("mdi2c-close-circle-outline"));
    final Button extrasBtn = new Button("Select extras");
    final Button clearBtn = new Button("Clear selection");
    final Button trashBtn = new Button("Move selected to Trash", Icons.of("mdi2t-trash-can-outline"));
    final Label summary = new Label("Scan a folder, then press Find.");
    final TreeView<String> tree = new TreeView<>();
    final Map<CheckBoxTreeItem<String>, Path> rows = new LinkedHashMap<>();
    /** Asks whether to proceed; replaceable so tests need no modal dialog. */
    Predicate<String> confirmer = DuplicatesPane::askConfirm;
    /** Shows the outcome (warning flag, text); replaceable so tests need no modal dialog. */
    BiConsumer<Boolean, String> notifier = DuplicatesPane::showResult;
    private List<DuplicateGroup> groups = List.of();
    private DuplicateFinder running;
    private boolean busy;

    public DuplicatesPane(Supplier<FileNode> root, Cleaner cleaner, Path cacheFile, Runnable onCleaned) {
        this.root = root;
        this.cleaner = cleaner;
        this.cacheFile = cacheFile;
        this.onCleaned = onCleaned;
        setSpacing(8);
        setPadding(new Insets(8));

        minSize.getItems().addAll(MIN_SIZES.keySet());
        minSize.setValue("≥ 1 MB");
        summary.setWrapText(true);

        tree.setShowRoot(false);
        tree.setCellFactory(CheckBoxTreeCell.forTreeView());
        VBox.setVgrow(tree, Priority.ALWAYS);

        findBtn.setOnAction(e -> find());
        cancelBtn.setOnAction(e -> {
            DuplicateFinder f = running;
            if (f != null) f.cancel();
        });
        extrasBtn.setOnAction(e -> selectExtras());
        clearBtn.setOnAction(e -> setSelected(Set.of()));
        trashBtn.setOnAction(e -> trash());
        for (Button b : List.of(findBtn, cancelBtn, extrasBtn, clearBtn, trashBtn)) b.setMaxWidth(Double.MAX_VALUE);

        HBox top = new HBox(8, minSize, findBtn, cancelBtn);
        HBox pick = new HBox(8, extrasBtn, clearBtn);
        HBox.setHgrow(findBtn, Priority.ALWAYS);
        HBox.setHgrow(extrasBtn, Priority.ALWAYS);
        HBox.setHgrow(clearBtn, Priority.ALWAYS);
        getChildren().addAll(top, tree, summary, pick, trashBtn);
        updateButtons();
    }

    /** Drops results when the scan they came from is gone. */
    public void reset() {
        if (busy) return;
        show(List.of());
        summary.setText("Scan a folder, then press Find.");
    }

    private void updateButtons() {
        boolean has = !groups.isEmpty();
        findBtn.setDisable(busy);
        cancelBtn.setDisable(!busy || running == null);
        extrasBtn.setDisable(busy || !has);
        clearBtn.setDisable(busy || !has);
        trashBtn.setDisable(busy || !has);
    }

    private void find() {
        FileNode scanned = root.get();
        if (busy) return;
        if (scanned == null) {
            summary.setText("Scan a folder first.");
            return;
        }
        long min = MIN_SIZES.get(minSize.getValue());
        busy = true;
        show(List.of());
        summary.setText("Finding duplicates…");
        Thread.ofVirtual().name("dupes-find").start(() -> {
            HashStore store = openStore();
            DuplicateFinder finder = new DuplicateFinder(
                    new DuplicateOptions(min, DuplicateOptions.defaults().threads()), store);
            Platform.runLater(() -> {
                running = finder;
                updateButtons();
            });
            List<DuplicateGroup> found;
            try {
                found = finder.find(scanned, new DuplicateListener() {
                    @Override
                    public void onProgress(DuplicateProgress p) {
                        Platform.runLater(() -> summary.setText(describe(p)));
                    }
                });
            } catch (RuntimeException e) {
                found = List.of();
                String msg = String.valueOf(e.getMessage());
                Platform.runLater(() -> summary.setText("Duplicate search failed: " + msg));
            } finally {
                if (store != null) store.close();
            }
            List<DuplicateGroup> result = found;
            Platform.runLater(() -> {
                running = null;
                busy = false;
                show(result);
                if (!result.isEmpty() || !summary.getText().startsWith("Duplicate search failed")) {
                    long reclaim = result.stream().mapToLong(DuplicateGroup::reclaimableBytes).sum();
                    summary.setText(result.isEmpty() ? "No duplicates found."
                            : result.size() + " groups, " + FileNode.human(reclaim) + " reclaimable");
                }
                updateButtons();
            });
        });
        updateButtons();
    }

    private HashStore openStore() {
        try {
            Path parent = cacheFile.getParent();
            if (parent != null) Files.createDirectories(parent);
            return H2HashStore.open(cacheFile);
        } catch (Exception e) {
            return null; // the cache is an optimisation only
        }
    }

    private static String describe(DuplicateProgress p) {
        String what = switch (p.stage()) {
            case INVENTORY -> "Comparing sizes";
            case SAMPLE -> "Sampling";
            case FULL -> "Hashing";
        };
        return p.filesTotal() > 0 ? what + " " + p.filesDone() + " / " + p.filesTotal() : what + "…";
    }

    private void show(List<DuplicateGroup> found) {
        groups = found;
        rows.clear();
        TreeItem<String> top = new TreeItem<>("duplicates");
        Path base = root.get() == null ? null : root.get().path();
        for (DuplicateGroup g : found) {
            TreeItem<String> gi = new TreeItem<>(g.paths().size() + " × " + FileNode.human(g.size())
                    + "  —  reclaim " + FileNode.human(g.reclaimableBytes()));
            for (Path p : g.paths()) {
                Path shown = base != null && p.startsWith(base) ? base.relativize(p) : p;
                CheckBoxTreeItem<String> row = new CheckBoxTreeItem<>(shown.toString());
                rows.put(row, p);
                gi.getChildren().add(row);
            }
            gi.setExpanded(found.size() <= 30);
            top.getChildren().add(gi);
        }
        top.setExpanded(true);
        tree.setRoot(top);
        updateButtons();
    }

    private void selectExtras() {
        setSelected(DuplicateCleanup.selectExtras(groups));
    }

    private void setSelected(Set<Path> selected) {
        rows.forEach((item, path) -> item.setSelected(selected.contains(path)));
    }

    private Set<Path> selected() {
        Set<Path> out = new LinkedHashSet<>();
        rows.forEach((item, path) -> {
            if (item.isSelected()) out.add(path);
        });
        return out;
    }

    private void trash() {
        if (busy) return;
        Set<Path> chosen = selected();
        if (chosen.isEmpty()) {
            summary.setText("Nothing selected. Use Select extras or tick files.");
            return;
        }
        Map<Path, Long> sizes = new LinkedHashMap<>();
        for (DuplicateGroup g : groups) for (Path p : g.paths()) if (chosen.contains(p)) sizes.put(p, g.size());
        long bytes = sizes.values().stream().mapToLong(Long::longValue).sum();
        if (!confirmer.test("Move " + chosen.size() + " duplicate file(s) (" + FileNode.human(bytes)
                + ") to the Trash? Each is first compared byte-for-byte with a copy you keep.")) return;

        List<DuplicateGroup> snapshot = groups;
        busy = true;
        summary.setText("Verifying and moving to Trash…");
        updateButtons();
        Thread.ofVirtual().name("dupes-clean").start(() -> {
            DuplicateCleanup.Plan plan = DuplicateCleanup.plan(snapshot, chosen);
            List<FileNode> nodes = new ArrayList<>();
            for (Path p : plan.victims()) nodes.add(new FileNode(p.getFileName().toString(), p, false, null, sizes.get(p)));
            CleanResult result;
            try {
                result = cleaner.clean(nodes, Mode.TRASH);
            } catch (RuntimeException e) {
                Map<Path, String> failed = new LinkedHashMap<>();
                for (Path p : plan.victims()) failed.put(p, String.valueOf(e.getMessage()));
                result = new CleanResult(List.of(), failed, 0);
            }
            CleanResult finished = result;
            Platform.runLater(() -> finish(plan, finished));
        });
    }

    private void finish(DuplicateCleanup.Plan plan, CleanResult result) {
        busy = false;
        Set<Path> gone = new LinkedHashSet<>(result.removed());
        List<DuplicateGroup> left = new ArrayList<>();
        for (DuplicateGroup g : groups) {
            List<Path> kept = g.paths().stream().filter(p -> !gone.contains(p)).toList();
            if (kept.size() > 1) left.add(new DuplicateGroup(g.size(), kept));
        }
        show(left);

        StringBuilder msg = new StringBuilder("Freed " + FileNode.human(result.freedBytes())
                + " (" + result.removed().size() + " file(s)).");
        Map<Path, String> problems = new LinkedHashMap<>(plan.refused());
        problems.putAll(result.failed());
        if (!problems.isEmpty()) {
            msg.append("\n\nNot removed:");
            problems.forEach((p, why) -> msg.append("\n• ").append(p).append(" — ").append(why));
        }
        summary.setText("Freed " + FileNode.human(result.freedBytes()));
        notifier.accept(!problems.isEmpty(), msg.toString());
        onCleaned.run();
    }

    private static boolean askConfirm(String text) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText("Move duplicates to Trash");
        javafx.scene.Node graphic = Icons.dialog("mdi2h-help-circle-outline");
        if (graphic != null) confirm.setGraphic(graphic);
        return confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private static void showResult(boolean warning, String text) {
        Alert done = new Alert(warning ? Alert.AlertType.WARNING : Alert.AlertType.INFORMATION, text, ButtonType.OK);
        done.setHeaderText("Moved to Trash");
        done.showAndWait();
    }
}
