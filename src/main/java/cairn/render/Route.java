package cairn.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A walker's way round walls to a goal on its own floor: a search over the map's tiles (what the zombies' canWalk
 * allows), then straightened wherever the line ahead is clear. Used by squad people and by orders that walk you.
 */
final class Route {
    static final boolean DEBUG = Boolean.getBoolean("cairn.routedebug");
    List<float[]> path;
    float goalX = Float.NaN, goalZ, again;

    /** The point to head for now on the way to (gx, gz), or null to walk straight at the goal. */
    float[] next(float x, float z, int level, float gx, float gz, float dt) {
        RiverMap map = TestArea.map;
        if (map == null) return null;
        again -= dt;
        boolean moved = Float.isNaN(goalX) || Math.hypot(gx - goalX, gz - goalZ) > 1.2f;
        if (moved || again <= 0f) {
            goalX = gx; goalZ = gz;
            if (clear(x, z, gx, gz, level)) { path = null; again = 0.6f; return null; }
            path = find(x, z, level, gx, gz);
            if (DEBUG) System.out.printf("ROUTE from %.1f,%.1f to %.1f,%.1f level %d: %s%n", x, z, gx, gz, level, path == null ? "none" : path.size() + " points");
            again = 1.5f;
        }
        if (path == null || path.isEmpty()) return null;
        while (path.size() > 1 && (Math.hypot(path.get(0)[0] - x, path.get(0)[1] - z) < 0.45f || clear(x, z, path.get(1)[0], path.get(1)[1], level))) path.remove(0);
        // a closed door between here and the next tile: open it, as a person would
        float[] w = path.get(0);
        int cx = (int) Math.floor(x), cy = (int) Math.floor(z), wx = (int) Math.floor(w[0]), wy = (int) Math.floor(w[1]);
        if (Math.abs(wx - cx) + Math.abs(wy - cy) == 1) {
            String k = map.doorBetween(cx, cy, level, wx - cx, wy - cy);
            if (k != null) TestArea.openDoorFor(k, cx, cy, level, wx - cx, wy - cy);
        }
        return w;
    }

    void reset() { path = null; goalX = Float.NaN; }

    /** Can a body walk straight from one point to the other? */
    static boolean clear(float x0, float z0, float x1, float z1, int level) {
        float d = (float) Math.hypot(x1 - x0, z1 - z0);
        int n = Math.max(1, (int) (d / 0.25f));
        for (int i = 1; i <= n; i++) {
            float t = i / (float) n;
            if (TestArea.map.blockedAt(x0 + (x1 - x0) * t, z0 + (z1 - z0) * t, 0.2f, level)) return false;
        }
        return true;
    }

    static final int R = 48, W = 2 * R + 1;
    static final int[] DX = {1, -1, 0, 0}, DY = {0, 0, 1, -1};

    /** Tile centres from here to the goal (the goal itself last), or null when there's no way within reach. */
    static List<float[]> find(float x0, float z0, int level, float x1, float z1) {
        RiverMap map = TestArea.map;
        int sx = (int) Math.floor(x0), sy = (int) Math.floor(z0), tx = (int) Math.floor(x1), ty = (int) Math.floor(z1);
        if (Math.abs(tx - sx) > R || Math.abs(ty - sy) > R || (sx == tx && sy == ty)) return null;
        int[] prev = new int[W * W];
        Arrays.fill(prev, -2);
        int[] queue = new int[W * W];
        int head = 0, tail = 0, start = R + R * W, goal = (tx - sx + R) + (ty - sy + R) * W;
        prev[start] = -1;
        queue[tail++] = start;
        boolean found = false;
        while (head < tail) {
            int c = queue[head++];
            if (c == goal) { found = true; break; }
            int cx = c % W - R + sx, cy = c / W - R + sy;
            for (int k = 0; k < 4; k++) {
                int nx = cx + DX[k], ny = cy + DY[k], ix = nx - sx + R, iy = ny - sy + R;
                if (ix < 0 || iy < 0 || ix >= W || iy >= W) continue;
                int ni = ix + iy * W;
                if (prev[ni] != -2) continue;
                if (map.canWalk(cx, cy, level, DX[k], DY[k]) != level) continue;
                String door = map.doorBetween(cx, cy, level, DX[k], DY[k]);
                if (door != null && (map.lockedDoors.contains(door) || map.barricades.containsKey(door) || map.brokenDoors.contains(door))) continue;
                prev[ni] = c;
                queue[tail++] = ni;
            }
        }
        if (!found) return null;
        List<float[]> out = new ArrayList<>();
        out.add(new float[]{x1, z1});
        for (int c = prev[goal]; c >= 0 && c != start; c = prev[c]) out.add(0, new float[]{c % W - R + sx + 0.5f, c / W - R + sy + 0.5f});
        return out;
    }
}
