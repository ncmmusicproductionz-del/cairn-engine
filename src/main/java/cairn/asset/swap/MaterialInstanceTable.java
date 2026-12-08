/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetRegistry;
import cairn.asset.Handle;
import cairn.asset.def.TextureChannel;
import cairn.asset.def.TextureDef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Hash-consed, reference-counted store of {@link MaterialInstance}s with dense int ids.
 * Interning an instance acquires its textures (so they start streaming); dropping the last
 * reference releases them. Ids of freed instances are reused.
 *
 * Render thread only.
 */
public final class MaterialInstanceTable {

    /** Texture streaming priority for material textures (lower = sooner). */
    public static final int TEXTURE_PRIORITY = 10;

    private final AssetRegistry registry;
    private final Map<MaterialInstance, MaterialInstance> interned = new HashMap<>();
    private final List<MaterialInstance> byId = new ArrayList<>();
    private final ArrayList<Integer> freeIds = new ArrayList<>();
    private int dirtyStamp; // bumped whenever an id's contents change; render layer uses it to refresh its UBO

    MaterialInstanceTable(AssetRegistry registry) { this.registry = registry; }

    /** Returns the canonical instance with its reference count incremented. */
    MaterialInstance acquire(MaterialInstance candidate) {
        MaterialInstance m = interned.get(candidate);
        if (m == null) {
            m = candidate;
            m.id = freeIds.isEmpty() ? byId.size() : freeIds.remove(freeIds.size() - 1);
            if (m.id == byId.size()) byId.add(m); else byId.set(m.id, m);
            for (TextureChannel c : TextureChannel.values()) {
                if (m.textureKeys[c.ordinal()] == null) continue;
                Handle<TextureDef> h = registry.texture(m.textureKeys[c.ordinal()]);
                m.textures[c.ordinal()] = h;
                registry.acquireTexture(h, TEXTURE_PRIORITY);
            }
            interned.put(m, m);
            dirtyStamp++;
        }
        m.refs++;
        return m;
    }

    void release(MaterialInstance m) {
        if (--m.refs > 0) return;
        for (Handle<TextureDef> h : m.textures) if (h != null) registry.releaseTexture(h);
        interned.remove(m);
        byId.set(m.id, null);
        freeIds.add(m.id);
        dirtyStamp++;
    }

    /** The canonical instance equal to {@code probe}, or null. Does not change ref counts. */
    MaterialInstance find(MaterialInstance probe) { return interned.get(probe); }

    public MaterialInstance get(int id) {
        return id >= 0 && id < byId.size() ? byId.get(id) : null;
    }

    /** Upper bound for ids (for sizing GPU tables). */
    public int capacity() { return byId.size(); }

    public int liveCount() { return interned.size(); }

    public int dirtyStamp() { return dirtyStamp; }
}
