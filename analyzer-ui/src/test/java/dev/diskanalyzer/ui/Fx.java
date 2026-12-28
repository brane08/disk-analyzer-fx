package dev.diskanalyzer.ui;

import javafx.application.Platform;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Starts the JavaFX toolkit once (headless via Monocle) and runs code on the FX thread. */
final class Fx {
    private static boolean started;

    private Fx() {}

    static synchronized void start() {
        if (started) return;
        CountDownLatch up = new CountDownLatch(1);
        try {
            Platform.startup(up::countDown);
        } catch (IllegalStateException alreadyRunning) {
            up.countDown();
        }
        try {
            if (!up.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("JavaFX toolkit did not start");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        Platform.setImplicitExit(false);
        started = true;
    }

    static <T> T call(Supplier<T> action) {
        start();
        AtomicReference<T> out = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                out.set(action.get());
            } catch (Throwable t) {
                err.set(t);
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("FX thread did not respond");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        if (err.get() != null) throw new IllegalStateException(err.get());
        return out.get();
    }

    static void run(Runnable action) {
        call(() -> {
            action.run();
            return null;
        });
    }

    /** First descendant of {@code type} (depth-first), or null. */
    static <T extends javafx.scene.Node> T first(javafx.scene.Parent parent, Class<T> type) {
        for (javafx.scene.Node n : parent.getChildrenUnmodifiable()) {
            if (type.isInstance(n)) return type.cast(n);
            if (n instanceof javafx.scene.Parent p) {
                T found = first(p, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** The button whose text equals {@code text}, or null. */
    static javafx.scene.control.Button button(javafx.scene.Parent parent, String text) {
        for (javafx.scene.Node n : parent.getChildrenUnmodifiable()) {
            if (n instanceof javafx.scene.control.Button b && text.equals(b.getText())) return b;
            if (n instanceof javafx.scene.Parent p) {
                javafx.scene.control.Button found = button(p, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Polls a condition evaluated on the FX thread until true or the timeout passes. */
    static boolean await(BooleanSupplier condition) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (call(condition::getAsBoolean)) return true;
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
