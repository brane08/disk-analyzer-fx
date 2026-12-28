package dev.diskanalyzer.core;

public record DuplicateProgress(Stage stage, long filesDone, long filesTotal, long bytesDone, long bytesTotal) {
    public enum Stage { INVENTORY, SAMPLE, FULL }
}
