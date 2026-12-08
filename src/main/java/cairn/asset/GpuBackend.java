/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

import cairn.asset.data.MeshData;
import cairn.asset.data.TextureData;
import cairn.asset.def.TextureDef;

/**
 * The asset layer's only view of the GPU. Implemented by cairn.render (GL 3.3 / 4.3 devices);
 * the asset layer never calls GL itself. All methods are called on the render thread.
 *
 * Returned objects are opaque to the asset layer (typically a small record holding GL names).
 */
public interface GpuBackend {

    Object createTexture(TextureData data, TextureDef def);

    Object createMesh(MeshData data);

    void destroy(Object gpuResource);

    /** Headless backend for tests and tools: "uploads" succeed and hold nothing. */
    GpuBackend NULL = new GpuBackend() {
        @Override public Object createTexture(TextureData d, TextureDef def) { return "tex:" + (def == null ? "fallback" : def.key()); }
        @Override public Object createMesh(MeshData d) { return "mesh:" + d.vertexCount(); }
        @Override public void destroy(Object r) {}
    };
}
