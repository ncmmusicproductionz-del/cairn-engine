/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import java.util.Arrays;

/**
 * Moving things drawn as simple shapes this milestone (characters, animals, vehicles).
 * Structure-of-arrays so a frame's worth of actors is a handful of float arrays, not objects.
 */
public final class ActorList {

    public static final int CHARACTER = 0, VEHICLE = 1;

    public int count;
    public int[] kind = new int[64];
    public float[] x = new float[64], y = new float[64], z = new float[64], yaw = new float[64];
    public float[] sx = new float[64], sy = new float[64], sz = new float[64];
    public float[] r = new float[64], g = new float[64], b = new float[64];
    public float[] lr = new float[64], lg = new float[64], lb = new float[64];
    /** Actor index that is the camera's own body (hidden in first person), or -1. */
    public int self = -1;
    /** Zombies the native renderer can draw: clip + phase (0 walk, 1 idle, 2 on the floor); -1 = not one. */
    public float[] anim = new float[64];

    public void clear() { count = 0; self = -1; }

    public int add(int k, float px, float py, float pz, float yawRad, float w, float h, float d,
                   float cr, float cg, float cb, float l0, float l1, float l2) {
        if (count == kind.length) grow();
        int i = count++;
        kind[i] = k; x[i] = px; y[i] = py; z[i] = pz; yaw[i] = yawRad;
        sx[i] = w; sy[i] = h; sz[i] = d;
        r[i] = cr; g[i] = cg; b[i] = cb;
        lr[i] = l0; lg[i] = l1; lb[i] = l2;
        anim[i] = -1f;
        return i;
    }

    private void grow() {
        int n = kind.length * 2;
        kind = Arrays.copyOf(kind, n);
        x = Arrays.copyOf(x, n); y = Arrays.copyOf(y, n); z = Arrays.copyOf(z, n); yaw = Arrays.copyOf(yaw, n);
        sx = Arrays.copyOf(sx, n); sy = Arrays.copyOf(sy, n); sz = Arrays.copyOf(sz, n);
        r = Arrays.copyOf(r, n); g = Arrays.copyOf(g, n); b = Arrays.copyOf(b, n);
        lr = Arrays.copyOf(lr, n); lg = Arrays.copyOf(lg, n); lb = Arrays.copyOf(lb, n);
        anim = Arrays.copyOf(anim, n);
    }
}
