package dev.diskanalyzer.core;

public interface DuplicateListener {
    /** May be called from worker threads. */
    default void onProgress(DuplicateProgress progress) { }
}
