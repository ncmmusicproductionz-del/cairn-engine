/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.gltf;

import cairn.asset.CairnAssetException;
import cairn.asset.data.MeshData;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wavefront .obj reader (with its .mtl materials), so models exported from Blockbench, Blender,
 * MagicaVoxel or anything else work without converting them to glTF.
 *
 * Supported: v / vt / vn / f (triangles, quads and n-gons, negative indices), usemtl, mtllib;
 * in the .mtl: Kd (colour), d / Tr (opacity), map_Kd (picture, may carry transparency).
 * Material groups become slots, named like the .mtl materials (faces before any usemtl go to
 * "default"). OBJ texture coordinates start at the bottom; they are flipped to glTF's top-left.
 */
public final class ObjLoader {

    private ObjLoader() {}

    /** One .mtl material. {@code texture} is null when the material has no picture. */
    public record ObjMaterial(String name, float[] color, float opacity, Path texture) {}

    /** Slots in mesh order and their materials (a material missing from the .mtl is plain white). */
    public record ObjHeader(Path path, List<String> slots, List<ObjMaterial> materials) {}

    public static boolean isObj(Path p) {
        return p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".obj");
    }

    // ------------------------------------------------------------------ header

    public static ObjHeader readHeader(Path path) {
        HeaderCache c = cache;
        if (c == null) return readHeaderFresh(path, null);
        ObjHeader h = c.get(path);
        if (h != null) return h;
        List<Path> deps = new ArrayList<>();
        h = readHeaderFresh(path, deps);
        c.put(path, h, deps);
        return h;
    }

    // ------------------------------------------------------------------ header cache

    private static volatile HeaderCache cache;

    /**
     * Keeps what {@link #readHeader} learns in {@code file}, so the next start skips reading thousands
     * of model files again: an entry is used only while the .obj, its .mtl files and pictures still
     * have the same size and time. Call {@link #saveHeaderCache} once the packs are read.
     */
    public static synchronized void useHeaderCache(Path file) {
        if (cache != null && cache.file.equals(file)) return;
        cache = HeaderCache.load(file);
    }

    /** Writes the cache if anything changed, and keeps only the entries used since it was loaded. */
    public static synchronized void saveHeaderCache() {
        HeaderCache c = cache;
        if (c != null) c.save();
    }

    private static final class HeaderCache {
        record Dep(String path, long size, long time) {}
        record Entry(long size, long time, List<Dep> deps, ObjHeader header) {}

        final Path file;
        final java.util.concurrent.ConcurrentHashMap<String, Entry> old = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<String, Entry> used = new java.util.concurrent.ConcurrentHashMap<>();
        volatile boolean changed;

        private HeaderCache(Path file) { this.file = file; }

        static long[] stat(Path p) {
            try {
                java.nio.file.attribute.BasicFileAttributes a = Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes.class);
                return new long[]{a.size(), a.lastModifiedTime().toMillis()};
            } catch (IOException | RuntimeException e) {
                return new long[]{-1, -1};
            }
        }

        ObjHeader get(Path p) {
            String k = p.toAbsolutePath().normalize().toString();
            Entry e = old.get(k);
            if (e == null) e = used.get(k);
            if (e == null) return null;
            long[] st = stat(p);
            if (st[0] != e.size || st[1] != e.time) return null;
            for (Dep d : e.deps) {
                long[] ds = stat(Path.of(d.path));
                if (ds[0] != d.size || ds[1] != d.time) return null;
            }
            used.put(k, e);
            // the header names the path it was asked for, as a fresh read would
            return e.header.path().equals(p) ? e.header : new ObjHeader(p, e.header.slots(), e.header.materials());
        }

        void put(Path p, ObjHeader h, List<Path> depPaths) {
            long[] st = stat(p);
            if (st[0] < 0) return;
            java.util.LinkedHashSet<Path> all = new java.util.LinkedHashSet<>(depPaths);
            for (ObjMaterial m : h.materials()) if (m.texture() != null) all.add(m.texture());
            List<Dep> deps = new ArrayList<>();
            for (Path d : all) { long[] ds = stat(d); deps.add(new Dep(d.toAbsolutePath().normalize().toString(), ds[0], ds[1])); }
            used.put(p.toAbsolutePath().normalize().toString(), new Entry(st[0], st[1], List.copyOf(deps), h));
            changed = true;
        }

        static HeaderCache load(Path file) {
            HeaderCache c = new HeaderCache(file);
            if (!Files.isRegularFile(file)) return c;
            try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(file), 1 << 16))) {
                if (in.readInt() != 0x4F424A31) return c;   // "OBJ1"
                int n = in.readInt();
                for (int i = 0; i < n; i++) {
                    String k = in.readUTF();
                    long size = in.readLong(), time = in.readLong();
                    int nd = in.readInt();
                    List<Dep> deps = new ArrayList<>(nd);
                    for (int j = 0; j < nd; j++) deps.add(new Dep(in.readUTF(), in.readLong(), in.readLong()));
                    int ns = in.readInt();
                    List<String> slots = new ArrayList<>(ns);
                    for (int j = 0; j < ns; j++) slots.add(in.readUTF());
                    int nm = in.readInt();
                    List<ObjMaterial> mats = new ArrayList<>(nm);
                    for (int j = 0; j < nm; j++) {
                        String name = in.readUTF();
                        float[] col = {in.readFloat(), in.readFloat(), in.readFloat()};
                        float op = in.readFloat();
                        String tex = in.readUTF();
                        mats.add(new ObjMaterial(name, col, op, tex.isEmpty() ? null : Path.of(tex)));
                    }
                    c.old.put(k, new Entry(size, time, List.copyOf(deps), new ObjHeader(Path.of(k), List.copyOf(slots), List.copyOf(mats))));
                }
            } catch (IOException | RuntimeException e) {
                c.old.clear();   // a broken cache is only slower, never wrong
            }
            return c;
        }

        void save() {
            if (!changed && used.size() == old.size()) return;
            try {
                Files.createDirectories(file.getParent());
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                try (java.io.DataOutputStream out = new java.io.DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16))) {
                    out.writeInt(0x4F424A31);
                    out.writeInt(used.size());
                    for (Map.Entry<String, Entry> me : used.entrySet()) {
                        Entry e = me.getValue();
                        out.writeUTF(me.getKey());
                        out.writeLong(e.size); out.writeLong(e.time);
                        out.writeInt(e.deps.size());
                        for (Dep d : e.deps) { out.writeUTF(d.path); out.writeLong(d.size); out.writeLong(d.time); }
                        out.writeInt(e.header.slots().size());
                        for (String s : e.header.slots()) out.writeUTF(s);
                        out.writeInt(e.header.materials().size());
                        for (ObjMaterial m : e.header.materials()) {
                            out.writeUTF(m.name());
                            out.writeFloat(m.color()[0]); out.writeFloat(m.color()[1]); out.writeFloat(m.color()[2]);
                            out.writeFloat(m.opacity());
                            out.writeUTF(m.texture() == null ? "" : m.texture().toAbsolutePath().normalize().toString());
                        }
                    }
                }
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                old.clear(); old.putAll(used);
                changed = false;
            } catch (IOException | RuntimeException ignored) {
                // no cache next time: only slower
            }
        }
    }

    private static ObjHeader readHeaderFresh(Path path, List<Path> deps) {
        Map<String, ObjMaterial> mtl = new HashMap<>();
        List<String> slots = new ArrayList<>();
        String current = MeshDefaults.DEFAULT_SLOT;
        boolean faceInCurrent = false;
        // Streamed and cheap: packs can hold thousands of models and this runs for each one at
        // load time. Vertex lines (most of a file) are skipped on their first letter; a run of faces
        // only matters for its first line.
        try (java.io.BufferedReader in = Files.newBufferedReader(path, StandardCharsets.ISO_8859_1)) {
            for (String raw; (raw = in.readLine()) != null; ) {
                if (raw.isEmpty()) continue;
                char c0 = raw.charAt(0);
                if (c0 == 'v' || c0 == '#' || (c0 == 'f' && faceInCurrent)) continue;
                headerLine(raw.trim(), path, mtl, slots, current, faceInCurrent, deps);
                String l = raw.trim();
                if (l.startsWith("usemtl ")) { current = l.substring(7).trim(); faceInCurrent = false; }
                else if (l.startsWith("f ")) faceInCurrent = true;
            }
        } catch (IOException e) {
            throw new CairnAssetException("Cannot read " + path + ": " + e.getMessage(), e);
        }
        List<ObjMaterial> mats = new ArrayList<>();
        for (String s : slots) mats.add(mtl.getOrDefault(s, new ObjMaterial(s, new float[]{1, 1, 1}, 1f, null)));
        return new ObjHeader(path, List.copyOf(slots), List.copyOf(mats));
    }

    private static void headerLine(String l, Path path, Map<String, ObjMaterial> mtl, List<String> slots, String current, boolean faceInCurrent, List<Path> deps) {
        if (l.startsWith("mtllib ")) {
            for (String f : l.substring(7).trim().split("\\s+")) {
                Path m = path.resolveSibling(f);
                if (deps != null) deps.add(m);
                mtl.putAll(readMtl(m));
            }
        } else if (l.startsWith("f ") && !faceInCurrent) {
            if (!slots.contains(current)) slots.add(current);
        }
    }

    /** The old whole-file header reader (kept for comparison in tests). */
    static ObjHeader readHeaderSlow(Path path) {
        List<String> lines = read(path);
        Map<String, ObjMaterial> mtl = new HashMap<>();
        List<String> slots = new ArrayList<>();
        String current = MeshDefaults.DEFAULT_SLOT;
        boolean faceInCurrent = false;
        for (String raw : lines) {
            String l = raw.trim();
            if (l.startsWith("mtllib ")) {
                for (String f : l.substring(7).trim().split("\\s+")) mtl.putAll(readMtl(path.resolveSibling(f)));
            } else if (l.startsWith("usemtl ")) {
                current = l.substring(7).trim();
                faceInCurrent = false;
            } else if (l.startsWith("f ") && !faceInCurrent) {
                faceInCurrent = true;
                if (!slots.contains(current)) slots.add(current);
            }
        }
        List<ObjMaterial> mats = new ArrayList<>();
        for (String s : slots) mats.add(mtl.getOrDefault(s, new ObjMaterial(s, new float[]{1, 1, 1}, 1f, null)));
        return new ObjHeader(path, List.copyOf(slots), List.copyOf(mats));
    }

    private static Map<String, ObjMaterial> readMtl(Path f) {
        Map<String, ObjMaterial> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(f)) return out;
        String name = null;
        float[] kd = {1, 1, 1};
        float d = 1f;
        Path tex = null;
        for (String raw : read(f)) {
            String l = raw.trim();
            String low = l.toLowerCase(Locale.ROOT);
            if (low.startsWith("newmtl ")) {
                if (name != null) out.put(name, new ObjMaterial(name, kd, d, tex));
                name = l.substring(7).trim();
                kd = new float[]{1, 1, 1};
                d = 1f;
                tex = null;
            } else if (low.startsWith("kd ")) {
                String[] p = l.substring(3).trim().split("\\s+");
                try { kd = new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])}; } catch (RuntimeException ignored) { }
            } else if (low.startsWith("d ")) {
                try { d = Float.parseFloat(l.substring(2).trim().split("\\s+")[0]); } catch (RuntimeException ignored) { }
            } else if (low.startsWith("tr ")) {
                try { d = 1f - Float.parseFloat(l.substring(3).trim().split("\\s+")[0]); } catch (RuntimeException ignored) { }
            } else if (low.startsWith("map_kd ")) {
                // options like "-s 1 1 1" may come first; the file name is the last word
                String[] p = l.substring(7).trim().split("\\s+");
                Path t = f.resolveSibling(p[p.length - 1].replace('\\', '/'));
                if (Files.isRegularFile(t)) tex = t;
            }
        }
        if (name != null) out.put(name, new ObjMaterial(name, kd, d, tex));
        return out;
    }

    // ------------------------------------------------------------------ mesh

    public static MeshData loadMesh(Path path) {
        ObjHeader header = readHeader(path);
        List<String> lines = read(path);
        List<float[]> pos = new ArrayList<>(), tex = new ArrayList<>(), nrm = new ArrayList<>();
        int slotCount = Math.max(1, header.slots().size());
        // per slot: vertex keys -> index, and the triangles
        List<Map<String, Integer>> keyMaps = new ArrayList<>();
        List<List<int[]>> verts = new ArrayList<>();   // {p, t, n} per vertex
        List<List<Integer>> tris = new ArrayList<>();
        for (int i = 0; i < slotCount; i++) { keyMaps.add(new HashMap<>()); verts.add(new ArrayList<>()); tris.add(new ArrayList<>()); }
        int slot = Math.max(0, header.slots().indexOf(MeshDefaults.DEFAULT_SLOT));
        boolean zUp = zUp(lines) || inPackage(path);
        for (String raw : lines) {
            String l = raw.trim();
            if (l.startsWith("v ")) pos.add(zUp ? yUp(floats(l.substring(2), 3)) : floats(l.substring(2), 3));
            else if (l.startsWith("vt ")) tex.add(floats(l.substring(3), 2));
            else if (l.startsWith("vn ")) nrm.add(zUp ? yUp(floats(l.substring(3), 3)) : floats(l.substring(3), 3));
            else if (l.startsWith("usemtl ")) { int s = header.slots().indexOf(l.substring(7).trim()); slot = Math.max(0, s); }
            else if (l.startsWith("f ")) {
                String[] w = l.substring(2).trim().split("\\s+");
                if (w.length < 3) continue;
                int[] idx = new int[w.length];
                for (int i = 0; i < w.length; i++) {
                    String[] c = w[i].split("/", -1);
                    int p = ref(c[0], pos.size());
                    int t = c.length > 1 && !c[1].isEmpty() ? ref(c[1], tex.size()) : -1;
                    int n = c.length > 2 && !c[2].isEmpty() ? ref(c[2], nrm.size()) : -1;
                    String key = p + "/" + t + "/" + n;
                    Map<String, Integer> km = keyMaps.get(slot);
                    Integer at = km.get(key);
                    if (at == null) {
                        at = verts.get(slot).size();
                        verts.get(slot).add(new int[]{p, t, n});
                        km.put(key, at);
                    }
                    idx[i] = at;
                }
                for (int i = 1; i + 1 < idx.length; i++) {        // fan: n-gons to triangles
                    // relabelling the axes of a Z-up file mirrors it: its triangles turn the other way
                    tris.get(slot).add(idx[0]);
                    tris.get(slot).add(zUp ? idx[i + 1] : idx[i]);
                    tris.get(slot).add(zUp ? idx[i] : idx[i + 1]);
                }
            }
        }
        if (pos.isEmpty()) throw new CairnAssetException(path + ": no vertices");

        List<Float> all = new ArrayList<>();
        List<Integer> allIdx = new ArrayList<>();
        List<MeshData.SubMesh> subs = new ArrayList<>();
        float[] mn = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE}, mx = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int s = 0; s < slotCount; s++) {
            List<int[]> vs = verts.get(s);
            List<Integer> ts = tris.get(s);
            int vc = vs.size();
            float[] p = new float[vc * 3], n = new float[vc * 3], uv = new float[vc * 2];
            int[] idx = new int[ts.size()];
            for (int i = 0; i < idx.length; i++) idx[i] = ts.get(i);
            boolean needNormals = false;
            for (int i = 0; i < vc; i++) {
                int[] v = vs.get(i);
                float[] pp = pos.get(v[0]);
                p[i * 3] = pp[0]; p[i * 3 + 1] = pp[1]; p[i * 3 + 2] = pp[2];
                for (int k = 0; k < 3; k++) { mn[k] = Math.min(mn[k], pp[k]); mx[k] = Math.max(mx[k], pp[k]); }
                if (v[1] >= 0) { float[] t = tex.get(v[1]); uv[i * 2] = t[0]; uv[i * 2 + 1] = 1f - t[1]; }
                if (v[2] >= 0) { float[] nn = nrm.get(v[2]); n[i * 3] = nn[0]; n[i * 3 + 1] = nn[1]; n[i * 3 + 2] = nn[2]; }
                else needNormals = true;
            }
            if (needNormals && vc > 0) n = MeshMath.generateNormals(p, idx);
            float[] tan = vc > 0 ? MeshMath.generateTangents(p, n, uv, idx) : new float[0];
            int base = all.size() / MeshData.STRIDE, first = allIdx.size();
            for (int i = 0; i < vc; i++) {
                all.add(p[i * 3]); all.add(p[i * 3 + 1]); all.add(p[i * 3 + 2]);
                all.add(n[i * 3]); all.add(n[i * 3 + 1]); all.add(n[i * 3 + 2]);
                all.add(uv[i * 2]); all.add(uv[i * 2 + 1]);
                all.add(tan[i * 4]); all.add(tan[i * 4 + 1]); all.add(tan[i * 4 + 2]); all.add(tan[i * 4 + 3]);
            }
            for (int i : idx) allIdx.add(i + base);
            if (idx.length > 0) subs.add(new MeshData.SubMesh(s, first, idx.length));
        }
        float[] v = new float[all.size()];
        for (int i = 0; i < v.length; i++) v[i] = all.get(i);
        int[] ix = new int[allIdx.size()];
        for (int i = 0; i < ix.length; i++) ix[i] = allIdx.get(i);
        return new MeshData(v, ix, subs, mn, mx);
    }

    /**
     * Z-up files: PZ Voxel Studio and Project Viewpoint's model packs say so in their first
     * comment lines ("Z up" / "Z oben"); their x runs east, y south, z up, 1 = a tile.
     */
    static boolean zUp(List<String> lines) {
        for (int i = 0; i < Math.min(6, lines.size()); i++) {
            String l = lines.get(i).trim();
            if (!l.startsWith("#")) continue;
            String low = l.toLowerCase(Locale.ROOT);
            if (low.contains("z up") || low.contains("z oben") || low.contains("z-up")) return true;
        }
        return false;
    }

    private static final Map<Path, Boolean> PACKAGE_DIRS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A model inside a PZ Voxel Studio / Project Viewpoint package (a folder above it holds a
     * package.properties): all of those are Z up, whatever their first line says.
     */
    static boolean inPackage(Path file) {
        Path d = file.toAbsolutePath().getParent();
        for (int i = 0; i < 5 && d != null; i++, d = d.getParent()) {
            Boolean known = PACKAGE_DIRS.get(d);
            if (known == null) {
                known = false;
                try (java.util.stream.Stream<Path> s = Files.list(d)) {
                    known = s.anyMatch(f -> { String n = f.getFileName().toString(); return n.startsWith("package") && n.endsWith(".properties"); });
                } catch (IOException ignored) { }
                PACKAGE_DIRS.put(d, known);
            }
            if (known) return true;
        }
        return false;
    }

    /** (east, south, up) -> Cairn's (east, up, south): the same directions, relabelled. */
    private static float[] yUp(float[] v) { return new float[]{v[0], v[2], v[1]}; }

    private static int ref(String s, int count) {
        int i = Integer.parseInt(s.trim());
        int r = i < 0 ? count + i : i - 1;
        if (r < 0 || r >= count) throw new CairnAssetException("obj index " + i + " out of range (" + count + ")");
        return r;
    }

    private static float[] floats(String s, int n) {
        String[] p = s.trim().split("\\s+");
        float[] out = new float[n];
        for (int i = 0; i < n && i < p.length; i++) out[i] = Float.parseFloat(p[i]);
        return out;
    }

    private static List<String> read(Path p) {
        try {
            return Files.readAllLines(p, StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new CairnAssetException("Cannot read " + p + ": " + e.getMessage(), e);
        }
    }

    /** Shared names. */
    static final class MeshDefaults {
        static final String DEFAULT_SLOT = GltfLoader.DEFAULT_SLOT;
    }
}
