package cairn.render;

import cairn.frame.StaticBatch;
import cairn.view.CameraState;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which rooms anybody can see into. Each connected block of rooms on one level is a group; the
 * world builder puts its floors, ceilings and furniture in their own draw sections. From outside,
 * a room's contents only show through its openings (windows, doors, gaps in the wall), so a group
 * is left out unless the camera stands on the outside of at least one of its openings, or the
 * camera or player is inside its bounds. Cheap, and errs on the side of drawing.
 */
final class RoomSight {
    /** One connected block of rooms on one level: its bounds and its openings (x, z, outward nx, nz each). */
    static final class Group {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z;
        float[] open = new float[16];
        int n;
        void add(float ox, float oz, float nx, float nz) {
            if (n + 4 > open.length) open = java.util.Arrays.copyOf(open, open.length * 2);
            open[n++] = ox; open[n++] = oz; open[n++] = nx; open[n++] = nz;
        }
    }

    /** A batch's groups (index = group id; 0 unused) and whether culling applies to it at all. */
    record Data(List<Group> groups, boolean usable) {}

    static boolean enabled() {
        return cairn.host.CairnSettings.flag("roomCulling", true) && System.getProperty("cairn.noRoomCulling") == null;
    }

    /** Finds the room groups within {@code near} of (px, py) up to level top, and tags each room tile with its group. */
    static Data find(RiverMap map, int px, int py, int near, int top, Map<Long, Integer> groupOfTile) {
        List<Group> groups = new ArrayList<>();
        groups.add(null);
        int W = 2 * near + 1;
        int[] stack = new int[W * W];
        for (int z = 0; z <= top; z++) {
            int[] id = new int[W * W];
            for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                int c0 = j * W + i;
                int x = px - near + i, y = py - near + j;
                if (id[c0] != 0 || !map.room(x, y, z)) continue;
                Group g = new Group();
                g.z = z;
                groups.add(g);
                int gid = groups.size() - 1;
                int sp = 0;
                stack[sp++] = c0; id[c0] = gid;
                while (sp > 0) {
                    int c = stack[--sp];
                    int ci = c % W, cj = c / W, cx = px - near + ci, cy = py - near + cj;
                    g.x0 = Math.min(g.x0, cx); g.x1 = Math.max(g.x1, cx); g.y0 = Math.min(g.y0, cy); g.y1 = Math.max(g.y1, cy);
                    groupOfTile.put(RiverMap.cornerKey(cx, cy, z), gid);
                    int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                    for (int[] d : nb) {
                        int ni = ci + d[0], nj = cj + d[1];
                        if (ni < 0 || nj < 0 || ni >= W || nj >= W) continue;
                        int nc = nj * W + ni;
                        if (id[nc] != 0 || !map.room(cx + d[0], cy + d[1], z)) continue;
                        id[nc] = gid;
                        stack[sp++] = nc;
                    }
                }
            }
            // openings: every edge from a group's room to anywhere else that isn't a solid wall
            for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                int gid = id[j * W + i];
                if (gid == 0) continue;
                Group g = groups.get(gid);
                int x = px - near + i, y = py - near + j;
                // north edge belongs to (x, y); south edge is (x, y + 1)'s north; west edge is (x, y)'s; east is (x + 1, y)'s west
                if (outside(id, W, i, j - 1, gid) && !map.solidEdge(x, y, z, true)) g.add(x + 0.5f, y, 0f, -1f);
                if (outside(id, W, i, j + 1, gid) && !map.solidEdge(x, y + 1, z, true)) g.add(x + 0.5f, y + 1, 0f, 1f);
                if (outside(id, W, i - 1, j, gid) && !map.solidEdge(x, y, z, false)) g.add(x, y + 0.5f, -1f, 0f);
                if (outside(id, W, i + 1, j, gid) && !map.solidEdge(x + 1, y, z, false)) g.add(x + 1, y + 0.5f, 1f, 0f);
            }
        }
        return new Data(groups, true);
    }

    private static boolean outside(int[] id, int W, int i, int j, int gid) {
        return i < 0 || j < 0 || i >= W || j >= W || id[j * W + i] != gid;
    }

    private static final BitSet hidden = new BitSet();
    static int lastHidden, lastGroups;

    /** The groups nobody can see into from this camera, or null to draw everything. Render thread. */
    static BitSet hidden(StaticBatch world, CameraState cam, float blend, float playerX, float playerZ) {
        lastHidden = 0; lastGroups = 0;
        if (world == null || !(world.roomData instanceof Data d) || !d.usable() || blend < 1f || !enabled()) return null;
        if (cam.ortho()) return null;      // the flat views look down on roofs from far off: nothing to gain
        float ex = cam.eyeX(), ez = cam.eyeZ();
        float dx = cam.targetX() - ex, dz = cam.targetZ() - ez, len = (float) Math.hypot(dx, dz);
        boolean down = len < 0.15f * Math.abs(cam.targetY() - cam.eyeY());      // looking nearly straight down: no facing to go by
        float fx = len < 1e-4f ? 0f : dx / len, fz = len < 1e-4f ? 0f : dz / len;
        // half the view's width, plus a margin for turning and the opening's own size
        float halfY = (float) Math.toRadians(cam.fovYDeg() * 0.5f);
        float cosEdge = (float) Math.cos(Math.min(Math.PI * 0.95, Math.atan(Math.tan(halfY) * 16f / 9f) + Math.toRadians(20)));
        float reach = cairn.host.CairnSettings.number("roomSightDistance", 40f, 16f, 200f), reach2 = reach * reach;
        hidden.clear();
        List<Group> gs = d.groups();
        for (int k = 1; k < gs.size(); k++) {
            Group g = gs.get(k);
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
            if (!seen) { hidden.set(k); lastHidden++; }
        }
        return hidden;
    }

    private static boolean inside(Group g, float x, float z) {
        return x >= g.x0 - 1f && x <= g.x1 + 2f && z >= g.y0 - 1f && z <= g.y1 + 2f;
    }

    private RoomSight() {}
}
