/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.gltf;

/** Normal/tangent generation for meshes exported without them. */
final class MeshMath {
    private MeshMath() {}

    static void normalize(float[] v) {
        float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (l > 1e-20f) { v[0] /= l; v[1] /= l; v[2] /= l; }
        else { v[0] = 0; v[1] = 1; v[2] = 0; }
    }

    /** Area-weighted smooth normals over shared indices. */
    static float[] generateNormals(float[] pos, int[] idx) {
        float[] n = new float[pos.length];
        for (int t = 0; t < idx.length; t += 3) {
            int a = idx[t] * 3, b = idx[t + 1] * 3, c = idx[t + 2] * 3;
            float e1x = pos[b] - pos[a], e1y = pos[b + 1] - pos[a + 1], e1z = pos[b + 2] - pos[a + 2];
            float e2x = pos[c] - pos[a], e2y = pos[c + 1] - pos[a + 1], e2z = pos[c + 2] - pos[a + 2];
            float nx = e1y * e2z - e1z * e2y, ny = e1z * e2x - e1x * e2z, nz = e1x * e2y - e1y * e2x;
            for (int v : new int[]{a, b, c}) { n[v] += nx; n[v + 1] += ny; n[v + 2] += nz; }
        }
        float[] tmp = new float[3];
        for (int i = 0; i < n.length; i += 3) {
            tmp[0] = n[i]; tmp[1] = n[i + 1]; tmp[2] = n[i + 2];
            normalize(tmp);
            n[i] = tmp[0]; n[i + 1] = tmp[1]; n[i + 2] = tmp[2];
        }
        return n;
    }

    /** Per-vertex tangents (xyz + handedness w) from UV derivatives, Gram-Schmidt against the normal. */
    static float[] generateTangents(float[] pos, float[] nrm, float[] uv, int[] idx) {
        int vc = pos.length / 3;
        float[] tan = new float[vc * 3];
        float[] bit = new float[vc * 3];
        for (int t = 0; t < idx.length; t += 3) {
            int i0 = idx[t], i1 = idx[t + 1], i2 = idx[t + 2];
            float x1 = pos[i1 * 3] - pos[i0 * 3], y1 = pos[i1 * 3 + 1] - pos[i0 * 3 + 1], z1 = pos[i1 * 3 + 2] - pos[i0 * 3 + 2];
            float x2 = pos[i2 * 3] - pos[i0 * 3], y2 = pos[i2 * 3 + 1] - pos[i0 * 3 + 1], z2 = pos[i2 * 3 + 2] - pos[i0 * 3 + 2];
            float s1 = uv[i1 * 2] - uv[i0 * 2], t1 = uv[i1 * 2 + 1] - uv[i0 * 2 + 1];
            float s2 = uv[i2 * 2] - uv[i0 * 2], t2 = uv[i2 * 2 + 1] - uv[i0 * 2 + 1];
            float d = s1 * t2 - s2 * t1;
            if (Math.abs(d) < 1e-20f) continue;
            float r = 1f / d;
            float tx = (t2 * x1 - t1 * x2) * r, ty = (t2 * y1 - t1 * y2) * r, tz = (t2 * z1 - t1 * z2) * r;
            float bx = (s1 * x2 - s2 * x1) * r, by = (s1 * y2 - s2 * y1) * r, bz = (s1 * z2 - s2 * z1) * r;
            for (int v : new int[]{i0, i1, i2}) {
                tan[v * 3] += tx; tan[v * 3 + 1] += ty; tan[v * 3 + 2] += tz;
                bit[v * 3] += bx; bit[v * 3 + 1] += by; bit[v * 3 + 2] += bz;
            }
        }
        float[] out = new float[vc * 4];
        float[] tmp = new float[3];
        for (int v = 0; v < vc; v++) {
            float nx = nrm[v * 3], ny = nrm[v * 3 + 1], nz = nrm[v * 3 + 2];
            float tx = tan[v * 3], ty = tan[v * 3 + 1], tz = tan[v * 3 + 2];
            float dot = nx * tx + ny * ty + nz * tz;
            tmp[0] = tx - nx * dot; tmp[1] = ty - ny * dot; tmp[2] = tz - nz * dot;
            if (tmp[0] * tmp[0] + tmp[1] * tmp[1] + tmp[2] * tmp[2] < 1e-20f) {
                // Degenerate UVs: pick any vector perpendicular to the normal.
                if (Math.abs(nx) < 0.9f) { tmp[0] = 0; tmp[1] = -nz; tmp[2] = ny; }
                else { tmp[0] = nz; tmp[1] = 0; tmp[2] = -nx; }
            }
            normalize(tmp);
            // Handedness: sign of dot(cross(n, t), bitangent).
            float cx = ny * tmp[2] - nz * tmp[1], cy = nz * tmp[0] - nx * tmp[2], cz = nx * tmp[1] - ny * tmp[0];
            float w = (cx * bit[v * 3] + cy * bit[v * 3 + 1] + cz * bit[v * 3 + 2]) < 0 ? -1f : 1f;
            out[v * 4] = tmp[0]; out[v * 4 + 1] = tmp[1]; out[v * 4 + 2] = tmp[2]; out[v * 4 + 3] = w;
        }
        return out;
    }
}
