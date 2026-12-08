/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.def;

import cairn.asset.AssetKey;

import java.util.List;

/**
 * A renderable model: an LOD chain of meshes plus named material slots.
 *
 * Slots come from LOD 0's glTF material names. {@code defaultMaterials[i]} is the material
 * used for {@code slots.get(i)} when no swap overrides it.
 */
public record ModelDef(
        AssetKey key,
        List<LodLevel> lods,
        List<String> slots,
        AssetKey[] defaultMaterials,
        List<String> tags,
        List<SpriteBind> bindSprites,
        int bindPriority
) {
    public ModelDef {
        lods = List.copyOf(lods);
        slots = List.copyOf(slots);
        tags = List.copyOf(tags);
        bindSprites = List.copyOf(bindSprites);
        defaultMaterials = defaultMaterials.clone();
        if (defaultMaterials.length != slots.size()) throw new IllegalArgumentException("defaultMaterials/slots mismatch");
        if (lods.isEmpty()) throw new IllegalArgumentException("model needs at least one LOD");
    }

    public int slotIndex(String slot) { return slots.indexOf(slot); }

    /**
     * A game sprite (or sprite glob) rendered with this model.
     * {@code yaw} rotates the model (degrees, counter-clockwise seen from above) so one model
     * can serve every facing of a piece of furniture, since the game uses one sprite per facing.
     */
    /**
     * @param scale uniform size (1 = as modelled); @param lift raise above the floor, in tiles;
     * @param ox,oz move it east / south of the tile centre, in tiles (after turning it)
     */
    public record SpriteBind(String pattern, float yaw, float scale, float lift, float ox, float oz) {
        public SpriteBind(String pattern, float yaw) { this(pattern, yaw, 1f, 0f, 0f, 0f); }
        public SpriteBind(String pattern, float yaw, float scale, float lift) { this(pattern, yaw, scale, lift, 0f, 0f); }
    }

    @Override public AssetKey[] defaultMaterials() { return defaultMaterials.clone(); }

    public AssetKey defaultMaterial(int slot) { return defaultMaterials[slot]; }

    /**
     * One step of the LOD chain. A level is used while camera distance is below
     * {@code maxDistance} (scaled by the quality profile's LOD bias); beyond the last level
     * the model is handed to far-field rendering or culled.
     */
    public record LodLevel(AssetKey mesh, float maxDistance, int[] slotRemap) {
        /** {@code slotRemap[meshSlot]} gives the model slot index for a submesh of this LOD's mesh. */
        public LodLevel {
            slotRemap = slotRemap.clone();
        }

        public int modelSlot(int meshSlot) { return slotRemap[meshSlot]; }

        @Override public int[] slotRemap() { return slotRemap.clone(); }
    }
}
