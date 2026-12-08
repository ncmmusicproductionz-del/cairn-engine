/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.util.HashMap;

/** Compact per-square summary of one 256x256 map cell, all the LOD mesher needs. Index = ly * 256 + lx. */
final class CellData {
    static final int N = 256;
    static final int F_TREE = 1, F_CONIFER = 2, F_WALL = 4, F_ROOM = 8, F_ROOF = 16;

    final int cx, cy;
    final byte[] ground = new byte[N * N]; // TileClass.G_*
    final byte[] top = new byte[N * N];    // highest level (>=1) with any tile, 0 = ground level only
    final byte[] flags = new byte[N * N];
    // the real tiles (cell-local index into table, 0 = none): floor, wall and roof sprite per square
    final byte[] gTile = new byte[N * N], wTile = new byte[N * N], rTile = new byte[N * N];
    /** road marking sprite per square (painted lines), 0 = none */
    final byte[] mTile = new byte[N * N];
    int[] table = new int[256];            // local index -> TileColors global id
    int tableSize = 1;
    private HashMap<Integer, Integer> local;
    volatile int[] classRgb;
    volatile Boolean hasMarks;                 // any painted road line in this cell (lazy)               // per ground class average real colour (lazy, -1 = none)
    String source = "empty";

    CellData(int cx, int cy) { this.cx = cx; this.cy = cy; }

    int height(int i) {
        int t = top[i];
        if (t > 0) return t;
        return (flags[i] & (F_WALL | F_ROOM)) != 0 ? 1 : 0;
    }

    /** cell-local tile index for a global tile id (0 if the table is full) */
    byte localTile(int globalId) {
        if (globalId <= 0) return 0;
        if (local == null) local = new HashMap<>();
        Integer l = local.get(globalId);
        if (l != null) return (byte) (int) l;
        if (tableSize >= 256) return 0;
        table[tableSize] = globalId;
        local.put(globalId, tableSize);
        return (byte) tableSize++;
    }

    int rgbOf(byte localIdx) {
        int l = localIdx & 255;
        return l == 0 || l >= tableSize ? -1 : TileColors.rgb(table[l]);
    }
}
