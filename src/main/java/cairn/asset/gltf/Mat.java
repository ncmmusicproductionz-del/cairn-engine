/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.gltf;

/** Minimal column-major 4x4 matrix helpers used while flattening glTF scenes. */
final class Mat {
    private Mat() {}

    static float[] identity() {
        return new float[]{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    }

    static float[] mul(float[] a, float[] b) {
        float[] r = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int row = 0; row < 4; row++) {
                float s = 0;
                for (int k = 0; k < 4; k++) s += a[k * 4 + row] * b[c * 4 + k];
                r[c * 4 + row] = s;
            }
        }
        return r;
    }

    /** Translation * Rotation(quaternion xyzw) * Scale. */
    static float[] trs(float[] t, float[] q, float[] s) {
        float x = q[0], y = q[1], z = q[2], w = q[3];
        float xx = x * x, yy = y * y, zz = z * z;
        float xy = x * y, xz = x * z, yz = y * z, wx = w * x, wy = w * y, wz = w * z;
        return new float[]{
                (1 - 2 * (yy + zz)) * s[0], (2 * (xy + wz)) * s[0], (2 * (xz - wy)) * s[0], 0,
                (2 * (xy - wz)) * s[1], (1 - 2 * (xx + zz)) * s[1], (2 * (yz + wx)) * s[1], 0,
                (2 * (xz + wy)) * s[2], (2 * (yz - wx)) * s[2], (1 - 2 * (xx + yy)) * s[2], 0,
                t[0], t[1], t[2], 1
        };
    }

    static void transformPoint(float[] m, float x, float y, float z, float[] out) {
        out[0] = m[0] * x + m[4] * y + m[8] * z + m[12];
        out[1] = m[1] * x + m[5] * y + m[9] * z + m[13];
        out[2] = m[2] * x + m[6] * y + m[10] * z + m[14];
    }

    static void transformDirAffine(float[] m, float x, float y, float z, float[] out) {
        out[0] = m[0] * x + m[4] * y + m[8] * z;
        out[1] = m[1] * x + m[5] * y + m[9] * z;
        out[2] = m[2] * x + m[6] * y + m[10] * z;
    }

    /** Applies a 3x3 column-major matrix. */
    static void transformDir3(float[] n, float x, float y, float z, float[] out) {
        out[0] = n[0] * x + n[3] * y + n[6] * z;
        out[1] = n[1] * x + n[4] * y + n[7] * z;
        out[2] = n[2] * x + n[5] * y + n[8] * z;
    }

    static float det3(float[] m) {
        return m[0] * (m[5] * m[10] - m[9] * m[6])
                - m[4] * (m[1] * m[10] - m[9] * m[2])
                + m[8] * (m[1] * m[6] - m[5] * m[2]);
    }

    /** Inverse-transpose of the upper 3x3, as a 3x3 column-major matrix (correct for non-uniform scale). */
    static float[] normalMatrix(float[] m) {
        float a = m[0], b = m[4], c = m[8];
        float d = m[1], e = m[5], f = m[9];
        float g = m[2], h = m[6], i = m[10];
        float det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (Math.abs(det) < 1e-12f) return new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
        float inv = 1f / det;
        // Cofactor matrix / det == inverse-transpose. Stored column-major.
        return new float[]{
                (e * i - f * h) * inv, -(b * i - c * h) * inv, (b * f - c * e) * inv,
                -(d * i - f * g) * inv, (a * i - c * g) * inv, -(a * f - c * d) * inv,
                (d * h - e * g) * inv, -(a * h - b * g) * inv, (a * e - b * d) * inv
        };
    }
}
