package dev.diskanalyzer.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns a user's selection of duplicates into a safe delete list: always keeps one verified identical copy per group. */
public final class DuplicateCleanup {
    /** Files safe to remove, and selected files that were refused with the reason. */
    public record Plan(List<Path> victims, Map<Path, String> refused) {}

    private DuplicateCleanup() {}

    /** Default selection: every copy except the first in each group. */
    public static Set<Path> selectExtras(List<DuplicateGroup> groups) {
        Set<Path> out = new java.util.LinkedHashSet<>();
        for (DuplicateGroup g : groups) {
            out.addAll(g.paths().subList(1, g.paths().size()));
        }
        return out;
    }

    /**
     * Compares each selected file byte-for-byte with the first unselected file of its group.
     * A group with every copy selected, or a copy that differs or cannot be read, is refused.
     */
    public static Plan plan(List<DuplicateGroup> groups, Set<Path> selected) {
        List<Path> victims = new ArrayList<>();
        Map<Path, String> refused = new LinkedHashMap<>();
        for (DuplicateGroup g : groups) {
            Path keeper = null;
            for (Path p : g.paths()) {
                if (!selected.contains(p)) {
                    keeper = p;
                    break;
                }
            }
            for (Path p : g.paths()) {
                if (!selected.contains(p)) continue;
                if (keeper == null) {
                    refused.put(p, "every copy is selected; keep at least one");
                    continue;
                }
                try {
                    if (DuplicateFinder.identical(keeper, p)) victims.add(p);
                    else refused.put(p, "no longer identical to " + keeper.getFileName());
                } catch (IOException e) {
                    refused.put(p, "cannot verify: " + e.getMessage());
                }
            }
        }
        return new Plan(victims, refused);
    }
}
