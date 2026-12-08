/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.StaticBatch;
import cairn.view.CameraState;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which buildings' insides anybody can see (ported from the standalone engine's RoomSight).
 * The world scanner puts the floors and furniture of each building level in a group of its own;
 * from outside, a building's contents only show through its openings (windows, doors, gaps in
 * the wall), so a group is left out unless the camera stands on the outside of at least one of
 * its openings, near enough and with it in view, or the camera or player is inside its bounds.
 * Perspective views only (first person): the iso view is orthographic and keeps everything.
 * Cheap, and errs on the side of drawing.
 */
final class RoomCulling {
    /** One building level: its bounds (tiles) and its openings (x, z, outward nx, nz each). */
    static final class Group {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z;
        float[] open = new float[16];
        int n;
        void tile(int x, int y) {
            if (x < x0) x0 = x;
            if (x > x1) x1 = x;
            if (y < y0) y0 = y;
            if (y > y1) y1 = y;
        }
        void add(float ox, float oz, float nx, float nz) {
            if (n + 4 > open.length) open = java.util.Arrays.copyOf(open, open.length * 2);
            open[n++] = ox; open[n++] = oz; open[n++] = nx; open[n++] = nz;
        }
    }

    /** A batch's groups (index = group id; 0 unused). Kept on {@link StaticBatch#roomData}. */
    record Data(List<Group> groups) {}

    static boolean enabled() {
        return CairnSettings.flag("roomCulling", true) && System.getProperty("cairn.noRoomCulling") == null;
    }

    // ------------------------------------------------------------------ building side (main thread, during a scan)

    private final List<Group> groups = new ArrayList<>();
    private final Map<Object, Integer>[] ids;

    @SuppressWarnings("unchecked")
    RoomCulling() {
        ids = new Map[64];
        groups.add(null);
    }

    /** The group of a building level (created on first use), 1..; 0 when there are too many. */
    int groupOf(Object building, int z) {
        int lz = z + 32;
        if (building == null || lz < 0 || lz >= ids.length) return 0;
        Map<Object, Integer> m = ids[lz];
        if (m == null) ids[lz] = m = new IdentityHashMap<>();
        Integer g = m.get(building);
        if (g != null) return g;
        if (groups.size() >= 0x3FFFFF) return 0;
        Group gr = new Group();
        gr.z = z;
        groups.add(gr);
        m.put(building, groups.size() - 1);
        return groups.size() - 1;
    }

    Group group(int id) { return id <= 0 || id >= groups.size() ? null : groups.get(id); }

    boolean isEmpty() { return groups.size() <= 1; }

    /** Hands the groups over to the batch being finished (the builder starts afresh next scan). */
    Data finish() { return new Data(new ArrayList<>(groups)); }

    // ------------------------------------------------------------------ per frame

    static int lastHidden, lastGroups;

    /** The groups nobody can see into from this camera, or null to draw everything. */
    static BitSet hidden(StaticBatch world, CameraState cam, float blend, float playerX, float playerZ) {
        lastHidden = 0; lastGroups = 0;
        if (world == null || !(world.roomData instanceof Data d) || blend < 1f || cam == null || cam.ortho() || !enabled()) return null;
        float ex = cam.eyeX(), ez = cam.eyeZ();
        float dx = cam.targetX() - ex, dz = cam.targetZ() - ez, len = (float) Math.hypot(dx, dz);
        boolean down = len < 0.15f * Math.abs(cam.targetY() - cam.eyeY());      // nearly straight down: no facing to go by
        float fx = len < 1e-4f ? 0f : dx / len, fz = len < 1e-4f ? 0f : dz / len;
        // half the view's width, plus a margin for turning and the opening's own size
        float halfY = (float) Math.toRadians(cam.fovYDeg() * 0.5f);
        float cosEdge = (float) Math.cos(Math.min(Math.PI * 0.95, Math.atan(Math.tan(halfY) * 16f / 9f) + Math.toRadians(20)));
        float reach = CairnSettings.number("roomSightDistance", 40f, 16f, 200f), reach2 = reach * reach;
        // a fresh set each frame: the renderer may still be drawing the last one
        BitSet hidden = null;
        List<Group> gs = d.groups();
        for (int k = 1; k < gs.size(); k++) {
            Group g = gs.get(k);
            if (g == null || g.x0 > g.x1) continue;
            lastGroups++;
            if (inside(g, ex, ez) || inside(g, playerX, playerZ)) continue;
            boolean seen = false;
            for (int o = 0; o < g.n && !seen; o += 4) {
                float ox = g.open[o] - ex, oz = g.open[o + 1] - ez;
                // the camera must be on the outside of the opening...
                if (-ox * g.open[o + 2] - oz * g.open[o + 3] <= 0.02f) continue;
                // ...near enough to make out a room through it...
                float d2 = ox * ox + oz * oz;
                if (d2 > reach2) continue;
                // ...and the opening must be in view
                if (!down && d2 > 4f && (ox * fx + oz * fz) < cosEdge * (float) Math.sqrt(d2)) continue;
                seen = true;
            }
            if (!seen) {
                if (hidden == null) hidden = new BitSet(gs.size());
                hidden.set(k);
                lastHidden++;
            }
        }
        return hidden;
    }

    private static boolean inside(Group g, float x, float z) {
        return x >= g.x0 - 1f && x <= g.x1 + 2f && z >= g.y0 - 1f && z <= g.y1 + 2f;
    }
}
