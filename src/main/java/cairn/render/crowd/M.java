package cairn.render.crowd;

/** 4x4 matrices as float[16], m[r * 4 + c], column-vector convention (like Odin's matrix[4,4]f32). Quaternions {w, x, y, z}. */
final class M {
    private M() {}

    static float[] identity() { float[] m = new float[16]; m[0] = m[5] = m[10] = m[15] = 1; return m; }

    static float[] mul(float[] a, float[] b) {
        float[] o = new float[16];
        for (int r = 0; r < 4; r++)
            for (int c = 0; c < 4; c++) {
                float s = 0;
                for (int k = 0; k < 4; k++) s += a[r * 4 + k] * b[k * 4 + c];
                o[r * 4 + c] = s;
            }
        return o;
    }

    static float[] translate(float x, float y, float z) { float[] m = identity(); m[3] = x; m[7] = y; m[11] = z; return m; }

    static float[] scale(float x, float y, float z) { float[] m = identity(); m[0] = x; m[5] = y; m[10] = z; return m; }

    /** Rotation matrix of a unit quaternion {w, x, y, z}. */
    static float[] fromQuat(float w, float x, float y, float z) {
        float[] m = identity();
        float xx = x * x, yy = y * y, zz = z * z, xy = x * y, xz = x * z, yz = y * z, wx = w * x, wy = w * y, wz = w * z;
        m[0] = 1 - 2 * (yy + zz); m[1] = 2 * (xy - wz);     m[2] = 2 * (xz + wy);
        m[4] = 2 * (xy + wz);     m[5] = 1 - 2 * (xx + zz); m[6] = 2 * (yz - wx);
        m[8] = 2 * (xz - wy);     m[9] = 2 * (yz + wx);     m[10] = 1 - 2 * (xx + yy);
        return m;
    }

    /** Unit quaternion {w, x, y, z} of a 3x3 rotation (given as r[row][col]). */
    static float[] quatOf(float[][] r) {
        float tr = r[0][0] + r[1][1] + r[2][2];
        float w, x, y, z;
        if (tr > 0) {
            float s = (float) Math.sqrt(tr + 1) * 2;
            w = 0.25f * s; x = (r[2][1] - r[1][2]) / s; y = (r[0][2] - r[2][0]) / s; z = (r[1][0] - r[0][1]) / s;
        } else if (r[0][0] > r[1][1] && r[0][0] > r[2][2]) {
            float s = (float) Math.sqrt(1 + r[0][0] - r[1][1] - r[2][2]) * 2;
            w = (r[2][1] - r[1][2]) / s; x = 0.25f * s; y = (r[0][1] + r[1][0]) / s; z = (r[0][2] + r[2][0]) / s;
        } else if (r[1][1] > r[2][2]) {
            float s = (float) Math.sqrt(1 + r[1][1] - r[0][0] - r[2][2]) * 2;
            w = (r[0][2] - r[2][0]) / s; x = (r[0][1] + r[1][0]) / s; y = 0.25f * s; z = (r[1][2] + r[2][1]) / s;
        } else {
            float s = (float) Math.sqrt(1 + r[2][2] - r[0][0] - r[1][1]) * 2;
            w = (r[1][0] - r[0][1]) / s; x = (r[0][2] + r[2][0]) / s; y = (r[1][2] + r[2][1]) / s; z = 0.25f * s;
        }
        return new float[]{w, x, y, z};
    }

    /** Translation, rotation (w x y z), scale of a matrix. */
    static float[][] decompose(float[] m) {
        float[] t = {m[3], m[7], m[11]};
        float[] c0 = {m[0], m[4], m[8]}, c1 = {m[1], m[5], m[9]}, c2 = {m[2], m[6], m[10]};
        float sx = len(c0), sy = len(c1), sz = len(c2);
        float[][] r = {
                {c0[0] / sx, c1[0] / sy, c2[0] / sz},
                {c0[1] / sx, c1[1] / sy, c2[1] / sz},
                {c0[2] / sx, c1[2] / sy, c2[2] / sz}};
        return new float[][]{t, quatOf(r), {sx, sy, sz}};
    }

    static float len(float[] v) { return (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); }

    static float[] normalize0(float[] v) {
        float l = len(v);
        return l > 0 ? new float[]{v[0] / l, v[1] / l, v[2] / l} : new float[]{0, 0, 0};
    }

    static float[] cross(float[] a, float[] b) {
        return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    /** m * (x, y, z, w) */
    static float[] apply(float[] m, float x, float y, float z, float w) {
        return new float[]{
                m[0] * x + m[1] * y + m[2] * z + m[3] * w,
                m[4] * x + m[5] * y + m[6] * z + m[7] * w,
                m[8] * x + m[9] * y + m[10] * z + m[11] * w,
                m[12] * x + m[13] * y + m[14] * z + m[15] * w};
    }

    /** Normalised lerp/slerp of {w, x, y, z} quaternions (shortest way). */
    static float[] slerp(float[] a, float[] b, float t) {
        float d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3];
        float[] bb = b;
        if (d < 0) { bb = new float[]{-b[0], -b[1], -b[2], -b[3]}; d = -d; }
        float wa, wb;
        if (d > 0.9995f) { wa = 1 - t; wb = t; }
        else {
            float th = (float) Math.acos(Math.min(1f, d)), s = (float) Math.sin(th);
            wa = (float) Math.sin((1 - t) * th) / s; wb = (float) Math.sin(t * th) / s;
        }
        float[] q = {a[0] * wa + bb[0] * wb, a[1] * wa + bb[1] * wb, a[2] * wa + bb[2] * wb, a[3] * wa + bb[3] * wb};
        float l = (float) Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        if (l > 0) for (int i = 0; i < 4; i++) q[i] /= l;
        return q;
    }
}
