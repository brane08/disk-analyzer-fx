package dev.diskanalyzer.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;

/**
 * Finds duplicate files in a scanned tree: size groups, then a head/middle/tail sample hash,
 * then a full hash. Each stage only touches files that survived the previous one.
 * Use one instance per run; {@link #cancel()} is one-shot.
 */
public final class DuplicateFinder {
    private record Cand(Path path, String rel, long size, long mtimeNs) { }

    private record Key(long size, ByteBuffer hash) { }

    private final DuplicateOptions options;
    private final HashStore store;
    private volatile boolean cancelled;

    public DuplicateFinder(DuplicateOptions options) {
        this(options, null);
    }

    public DuplicateFinder(DuplicateOptions options, HashStore store) {
        this.options = options;
        this.store = store;
    }

    public void cancel() {
        cancelled = true;
    }

    /** Byte-for-byte check; run it right before deleting a file on the strength of a hash match. */
    public static boolean identical(Path a, Path b) throws IOException {
        return Files.mismatch(a, b) == -1L;
    }

    public List<DuplicateGroup> find(FileNode root) {
        return find(root, new DuplicateListener() { });
    }

    /** Groups ordered by reclaimable bytes, largest first; empty when cancelled. */
    public List<DuplicateGroup> find(FileNode root, DuplicateListener listener) {
        Path rootPath = root.path().toAbsolutePath().normalize();
        ExecutorService pool = Executors.newFixedThreadPool(options.threads());
        try {
            List<List<Cand>> groups = statGroups(collect(root), rootPath);
            if (cancelled) {
                return List.of();
            }
            groups = hashStage(groups, false, rootPath, listener, pool);
            if (cancelled) {
                return List.of();
            }
            List<List<Cand>> done = new ArrayList<>();
            List<List<Cand>> needFull = new ArrayList<>();
            for (List<Cand> g : groups) {
                (g.get(0).size() <= FileHasher.SPAN ? done : needFull).add(g);
            }
            done.addAll(hashStage(needFull, true, rootPath, listener, pool));
            if (cancelled) {
                return List.of();
            }
            return toResult(done);
        } finally {
            pool.shutdownNow();
            flushStore();
        }
    }

    private Map<Long, List<FileNode>> collect(FileNode root) {
        Map<Long, List<FileNode>> bySize = new HashMap<>();
        Deque<FileNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            FileNode n = stack.pop();
            if (n.isDir()) {
                n.children().forEach(stack::push);
            } else if (n.size() >= options.minSize()) {
                bySize.computeIfAbsent(n.size(), k -> new ArrayList<>()).add(n);
            }
        }
        return bySize;
    }

    private List<List<Cand>> statGroups(Map<Long, List<FileNode>> bySize, Path rootPath) {
        List<List<Cand>> out = new ArrayList<>();
        for (List<FileNode> nodes : bySize.values()) {
            if (cancelled) {
                break;
            }
            if (nodes.size() < 2) {
                continue;
            }
            List<Cand> cands = new ArrayList<>();
            Set<Object> fileKeys = new HashSet<>();
            for (FileNode n : nodes) {
                try {
                    BasicFileAttributes a = Files.readAttributes(n.path(), BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (!a.isRegularFile() || a.size() != n.size()) {
                        continue;
                    }
                    Object id = a.fileKey();
                    if (id != null) {
                        if (!fileKeys.add(id)) {
                            continue;
                        }
                    } else if (isHardLinkOfAny(n.path(), cands)) {
                        continue;
                    }
                    String rel = rootPath.relativize(n.path().toAbsolutePath().normalize()).toString();
                    cands.add(new Cand(n.path(), rel, a.size(), a.lastModifiedTime().to(TimeUnit.NANOSECONDS)));
                } catch (IOException | RuntimeException e) {
                    // vanished, unreadable or outside the root: not a candidate
                }
            }
            if (cands.size() >= 2) {
                out.add(cands);
            }
        }
        return out;
    }

    /** Fallback for platforms where fileKey() is null (e.g. Windows): compare against kept candidates. */
    private static boolean isHardLinkOfAny(Path p, List<Cand> kept) {
        for (Cand c : kept) {
            try {
                if (Files.isSameFile(p, c.path())) {
                    return true;
                }
            } catch (IOException e) {
                // can't tell: treat as distinct
            }
        }
        return false;
    }

    private List<List<Cand>> hashStage(List<List<Cand>> groups, boolean full, Path rootPath,
                                       DuplicateListener listener, ExecutorService pool) {
        if (groups.isEmpty()) {
            return List.of();
        }
        DuplicateProgress.Stage stage = full ? DuplicateProgress.Stage.FULL : DuplicateProgress.Stage.SAMPLE;
        long totalFiles = groups.stream().mapToLong(List::size).sum();
        long totalBytes = groups.stream()
                .mapToLong(g -> g.size() * (full ? g.get(0).size() : Math.min(g.get(0).size(), FileHasher.SPAN)))
                .sum();
        AtomicLong filesDone = new AtomicLong();
        AtomicLong bytesDone = new AtomicLong();
        Runnable report = () -> listener.onProgress(
                new DuplicateProgress(stage, filesDone.get(), totalFiles, bytesDone.get(), totalBytes));

        List<Callable<Map.Entry<Cand, byte[]>>> tasks = new ArrayList<>();
        for (List<Cand> g : groups) {
            for (Cand c : g) {
                tasks.add(() -> {
                    byte[] h = hashOne(c, full, rootPath, n -> {
                        bytesDone.addAndGet(n);
                        report.run();
                    });
                    filesDone.incrementAndGet();
                    report.run();
                    return h == null ? null : Map.entry(c, h);
                });
            }
        }
        Map<Key, List<Cand>> next = new LinkedHashMap<>();
        try {
            for (Future<Map.Entry<Cand, byte[]>> f : pool.invokeAll(tasks)) {
                Map.Entry<Cand, byte[]> e = f.get();
                if (e != null) {
                    next.computeIfAbsent(new Key(e.getKey().size(), ByteBuffer.wrap(e.getValue())),
                            k -> new ArrayList<>()).add(e.getKey());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancelled = true;
            return List.of();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
        return next.values().stream().filter(g -> g.size() >= 2).toList();
    }

    /** Null when the file cannot be hashed (vanished, shrank) or the run was cancelled. */
    private byte[] hashOne(Cand c, boolean full, Path rootPath, LongConsumer onBytes) {
        if (cancelled) {
            return null;
        }
        HashStore.Hashes cached = lookup(rootPath, c);
        byte[] hit = cached == null ? null : (full ? cached.full() : cached.sample());
        if (hit != null) {
            onBytes.accept(full ? c.size() : Math.min(c.size(), FileHasher.SPAN));
            return hit;
        }
        byte[] h;
        try {
            h = full ? FileHasher.full(c.path(), () -> cancelled, onBytes) : FileHasher.sample(c.path(), c.size());
        } catch (IOException e) {
            return null;
        }
        if (h == null) {
            return null;
        }
        if (!full) {
            onBytes.accept(Math.min(c.size(), FileHasher.SPAN));
        }
        remember(rootPath, c, full
                ? new HashStore.Hashes(cached == null ? null : cached.sample(), h)
                : new HashStore.Hashes(h, null));
        return h;
    }

    private HashStore.Hashes lookup(Path rootPath, Cand c) {
        if (store == null) {
            return null;
        }
        try {
            return store.get(rootPath, c.rel(), c.size(), c.mtimeNs());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void remember(Path rootPath, Cand c, HashStore.Hashes hashes) {
        if (store == null) {
            return;
        }
        try {
            store.put(rootPath, c.rel(), c.size(), c.mtimeNs(), hashes);
        } catch (RuntimeException e) {
            // the cache is an optimisation; a failing store must not fail the run
        }
    }

    private void flushStore() {
        if (store == null) {
            return;
        }
        try {
            store.flush();
        } catch (RuntimeException e) {
            // see remember()
        }
    }

    private static List<DuplicateGroup> toResult(List<List<Cand>> groups) {
        List<DuplicateGroup> result = new ArrayList<>();
        for (List<Cand> g : groups) {
            result.add(new DuplicateGroup(g.get(0).size(), g.stream().map(Cand::path).sorted().toList()));
        }
        result.sort(Comparator.comparingLong(DuplicateGroup::reclaimableBytes).reversed()
                .thenComparing(dg -> dg.paths().get(0)));
        return result;
    }
}
