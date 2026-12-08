/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.data;

import java.util.List;

/**
 * Decoded CPU-side mesh in one interleaved vertex buffer plus one index buffer.
 *
 * Vertex layout (STRIDE floats):
 *   position.xyz | normal.xyz | uv.xy | tangent.xyzw
 *
 * Each {@link SubMesh} is a draw range bound to one material slot.
 */
public final class MeshData {

    public static final int STRIDE = 12;
    public static final int OFF_POS = 0, OFF_NRM = 3, OFF_UV = 6, OFF_TAN = 8;

    public final float[] vertices;
    public final int[] indices;
    public final List<SubMesh> subMeshes;
    public final float[] boundsMin;
    public final float[] boundsMax;

    public MeshData(float[] vertices, int[] indices, List<SubMesh> subMeshes, float[] boundsMin, float[] boundsMax) {
        if (vertices.length % STRIDE != 0) throw new IllegalArgumentException("vertex array not a multiple of stride");
        this.vertices = vertices;
        this.indices = indices;
        this.subMeshes = List.copyOf(subMeshes);
        this.boundsMin = boundsMin;
        this.boundsMax = boundsMax;
    }

    public int vertexCount() { return vertices.length / STRIDE; }

    public long gpuBytes() { return (long) vertices.length * 4 + (long) indices.length * 4; }

    /** A contiguous index range drawn with one material slot. */
    public record SubMesh(int slot, int firstIndex, int indexCount) {}
}
