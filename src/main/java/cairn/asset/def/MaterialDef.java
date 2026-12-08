/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.def;

import cairn.asset.AssetKey;

import java.util.Arrays;

/**
 * PBR metal/rough material definition. Texture slots are indexed by {@link TextureChannel#ordinal()};
 * a null entry means "no texture, factors only".
 */
public record MaterialDef(
        AssetKey key,
        float[] baseColor,      // RGBA linear multiplier
        float metallic,
        float roughness,
        float[] emissive,       // RGB linear
        float emissiveStrength,
        float normalScale,
        float occlusionStrength,
        AlphaMode alphaMode,
        float alphaCutoff,
        boolean doubleSided,
        AssetKey[] textures     // length TextureChannel.COUNT
) {
    public MaterialDef {
        if (baseColor.length != 4) throw new IllegalArgumentException("baseColor must have 4 components");
        if (emissive.length != 3) throw new IllegalArgumentException("emissive must have 3 components");
        if (textures.length != TextureChannel.COUNT) throw new IllegalArgumentException("textures length");
        baseColor = baseColor.clone();
        emissive = emissive.clone();
        textures = textures.clone();
    }

    public AssetKey texture(TextureChannel c) { return textures[c.ordinal()]; }

    public static MaterialDef defaults(AssetKey key) {
        return new MaterialDef(key, new float[]{1, 1, 1, 1}, 0f, 0.8f, new float[]{0, 0, 0}, 1f, 1f, 1f,
                AlphaMode.OPAQUE, 0.5f, false, new AssetKey[TextureChannel.COUNT]);
    }

    @Override public float[] baseColor() { return baseColor.clone(); }
    @Override public float[] emissive() { return emissive.clone(); }
    @Override public AssetKey[] textures() { return textures.clone(); }

    @Override public String toString() {
        return "MaterialDef[" + key + ", base=" + Arrays.toString(baseColor) + ", m=" + metallic + ", r=" + roughness
                + ", tex=" + Arrays.toString(textures) + "]";
    }
}
