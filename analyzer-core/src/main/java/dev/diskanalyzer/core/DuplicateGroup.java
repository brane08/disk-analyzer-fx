package dev.diskanalyzer.core;

import java.nio.file.Path;
import java.util.List;

public record DuplicateGroup(long size, List<Path> paths) {
    public long reclaimableBytes() {
        return size * (paths.size() - 1L);
    }
}
