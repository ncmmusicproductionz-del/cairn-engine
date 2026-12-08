/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.pack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.stream.Stream;

/**
 * Finds and orders packs.
 *
 * Layout: each enabled mod may contain any number of pack folders under
 * {@code <mod>/media/cairn/}, each with a cairn-pack.json (searched up to 3 levels deep).
 *
 * Packs are returned in dependency order (a pack after everything it requires), ties broken
 * by priority then id so the order is deterministic. Broken packs are skipped and reported;
 * they never stop other packs from loading.
 */
public final class PackDiscovery {

    public static final String PACK_ROOT = "media/cairn";
    private static final int MAX_DEPTH = 3;

    private PackDiscovery() {}

    public record Result(List<PackManifest> packs, List<String> errors, List<String> warnings) {}

    /** @param modRoots root folders of enabled mods (supplied by the host layer) */
    public static Result discover(List<Path> modRoots) {
        List<Path> dirs = new ArrayList<>();
        for (Path mod : modRoots) {
            Path root = mod.resolve(PACK_ROOT);
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> s = Files.walk(root, MAX_DEPTH)) {
                // Cairn packs (cairn-pack.json) and PZ Voxel Studio / Viewpoint packages (package.properties)
                s.filter(p -> p.getFileName().toString().equals(PackManifest.FILE_NAME) || SimplePack.isPackageFile(p))
                        .map(Path::getParent)
                        .distinct()
                        .sorted()
                        .forEach(dirs::add);
            } catch (IOException e) {
                // Unreadable mod folder: report through the normal error path.
                dirs.add(root.resolve("<unreadable: " + e.getMessage() + ">"));
            }
        }
        return load(dirs);
    }

    /** Parse and order an explicit list of pack folders. */
    public static Result load(List<Path> packDirs) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<String, PackManifest> byId = new LinkedHashMap<>();
        for (Path d : packDirs) {
            try {
                PackManifest m = Files.isRegularFile(d.resolve(PackManifest.FILE_NAME)) ? PackParser.parse(d) : SimplePack.parse(d);
                PackManifest dup = byId.get(m.id());
                if (dup != null) {
                    errors.add("Pack id \"" + m.id() + "\" is declared twice: " + dup.dir() + " and " + m.dir()
                            + ". Keeping the first.");
                    continue;
                }
                byId.put(m.id(), m);
                warnings.addAll(m.warnings());
            } catch (RuntimeException e) {
                errors.add("Skipped pack " + d + ": " + e.getMessage());
            }
        }
        return new Result(order(byId, errors), errors, warnings);
    }

    private static List<PackManifest> order(Map<String, PackManifest> byId, List<String> errors) {
        // Drop packs with missing dependencies (transitively).
        boolean changed = true;
        while (changed) {
            changed = false;
            for (PackManifest m : List.copyOf(byId.values())) {
                for (String req : m.requires()) {
                    if (!byId.containsKey(req)) {
                        errors.add("Skipped pack \"" + m.id() + "\": requires missing pack \"" + req + "\"");
                        byId.remove(m.id());
                        changed = true;
                        break;
                    }
                }
            }
        }
        // Kahn's algorithm with a priority-ordered ready set.
        Comparator<PackManifest> cmp = Comparator.comparingInt(PackManifest::priority).thenComparing(PackManifest::id);
        Map<String, Integer> indeg = new HashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();
        for (PackManifest m : byId.values()) {
            indeg.put(m.id(), m.requires().size());
            for (String r : m.requires()) dependents.computeIfAbsent(r, k -> new ArrayList<>()).add(m.id());
        }
        java.util.PriorityQueue<PackManifest> ready = new java.util.PriorityQueue<>(cmp);
        for (PackManifest m : byId.values()) if (indeg.get(m.id()) == 0) ready.add(m);
        List<PackManifest> out = new ArrayList<>();
        while (!ready.isEmpty()) {
            PackManifest m = ready.poll();
            out.add(m);
            for (String d : dependents.getOrDefault(m.id(), List.of())) {
                if (indeg.merge(d, -1, Integer::sum) == 0) ready.add(byId.get(d));
            }
        }
        if (out.size() < byId.size()) {
            Set<String> placed = new HashSet<>();
            for (PackManifest m : out) placed.add(m.id());
            Deque<String> cyc = new ArrayDeque<>();
            for (String id : byId.keySet()) if (!placed.contains(id)) cyc.add(id);
            errors.add("Skipped packs with circular \"requires\": " + cyc);
        }
        return out;
    }
}
