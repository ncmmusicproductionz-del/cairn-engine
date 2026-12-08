/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetKey;
import cairn.asset.Handle;
import cairn.asset.def.AlphaMode;
import cairn.asset.def.MaterialDef;
import cairn.asset.def.TextureChannel;
import cairn.asset.def.TextureDef;

import java.util.Arrays;

/**
 * A fully resolved material: base material values with all swap overrides applied.
 * Instances are hash-consed by value in {@link MaterialInstanceTable}, so every entity that
 * ends up with the same look shares one instance (and one row in the GPU material table).
 */
public final class MaterialInstance {

    public final AssetKey baseMaterial;
    final AssetKey[] textureKeys;
    final float[] baseColor;
    public final float metallic;
    public final float roughness;
    final float[] emissive;
    public final float emissiveStrength;
    public final float normalScale;
    public final float occlusionStrength;
    public final AlphaMode alphaMode;
    public final float alphaCutoff;
    public final boolean doubleSided;
    private final int hash;

    // Filled in by MaterialInstanceTable when the instance is interned.
    int id = -1;
    int refs;
    @SuppressWarnings("unchecked")
    final Handle<TextureDef>[] textures = new Handle[TextureChannel.COUNT];

    MaterialInstance(MaterialDef base, AssetKey[] textureKeys, float[] baseColor, float metallic, float roughness,
                     float[] emissive, float emissiveStrength) {
        this.baseMaterial = base.key();
        this.textureKeys = textureKeys.clone();
        this.baseColor = baseColor.clone();
        this.metallic = metallic;
        this.roughness = roughness;
        this.emissive = emissive.clone();
        this.emissiveStrength = emissiveStrength;
        this.normalScale = base.normalScale();
        this.occlusionStrength = base.occlusionStrength();
        this.alphaMode = base.alphaMode();
        this.alphaCutoff = base.alphaCutoff();
        this.doubleSided = base.doubleSided();
        this.hash = computeHash();
    }

    public int id() { return id; }
    public AssetKey textureKey(TextureChannel c) { return textureKeys[c.ordinal()]; }
    /** Texture handle for a channel, or null if the channel has no texture. */
    public Handle<TextureDef> texture(TextureChannel c) { return textures[c.ordinal()]; }
    public float[] baseColor() { return baseColor.clone(); }
    public float[] emissive() { return emissive.clone(); }

    private int computeHash() {
        int h = baseMaterial.hashCode();
        h = 31 * h + Arrays.hashCode(textureKeys);
        h = 31 * h + Arrays.hashCode(baseColor);
        h = 31 * h + Float.hashCode(metallic);
        h = 31 * h + Float.hashCode(roughness);
        h = 31 * h + Arrays.hashCode(emissive);
        h = 31 * h + Float.hashCode(emissiveStrength);
        return h;
    }

    @Override public int hashCode() { return hash; }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MaterialInstance m)) return false;
        return hash == m.hash && baseMaterial == m.baseMaterial
                && Arrays.equals(textureKeys, m.textureKeys) && Arrays.equals(baseColor, m.baseColor)
                && Float.compare(metallic, m.metallic) == 0 && Float.compare(roughness, m.roughness) == 0
                && Arrays.equals(emissive, m.emissive) && Float.compare(emissiveStrength, m.emissiveStrength) == 0;
    }

    @Override public String toString() {
        StringBuilder sb = new StringBuilder("MaterialInstance#").append(id).append('{').append(baseMaterial);
        for (TextureChannel c : TextureChannel.values()) {
            if (textureKeys[c.ordinal()] != null) sb.append(' ').append(c.jsonName).append('=').append(textureKeys[c.ordinal()]);
        }
        sb.append(" base=").append(Arrays.toString(baseColor)).append(" m=").append(metallic).append(" r=").append(roughness);
        return sb.append('}').toString();
    }
}
