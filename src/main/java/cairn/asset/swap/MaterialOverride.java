/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetKey;
import cairn.asset.def.TextureChannel;

import java.util.Arrays;

/**
 * What a swap rule changes on a material slot. Applied in layer-priority order:
 *
 *  1. {@code material}: replaces the slot's base material and discards texture/factor
 *     overrides from lower-priority rules (a clean slate).
 *  2. {@code textures}: per-channel texture replacement; null entries leave the channel alone.
 *  3. factors: each non-null/non-NaN value replaces the base value.
 *
 * Immutable. Build with {@link #builder()}.
 */
public final class MaterialOverride {

    final AssetKey material;
    final AssetKey[] textures;      // length TextureChannel.COUNT, null = unchanged
    final float[] baseColor;        // null = unchanged
    final float metallic;           // NaN = unchanged
    final float roughness;          // NaN = unchanged
    final float[] emissive;         // null = unchanged
    final float emissiveStrength;   // NaN = unchanged

    private MaterialOverride(Builder b) {
        this.material = b.material;
        this.textures = b.textures.clone();
        this.baseColor = b.baseColor == null ? null : b.baseColor.clone();
        this.metallic = b.metallic;
        this.roughness = b.roughness;
        this.emissive = b.emissive == null ? null : b.emissive.clone();
        this.emissiveStrength = b.emissiveStrength;
    }

    public static Builder builder() { return new Builder(); }

    public static MaterialOverride material(AssetKey m) { return builder().material(m).build(); }

    public static MaterialOverride texture(TextureChannel c, AssetKey tex) { return builder().texture(c, tex).build(); }

    public AssetKey material() { return material; }
    public AssetKey texture(TextureChannel c) { return textures[c.ordinal()]; }

    public boolean isEmpty() {
        if (material != null || baseColor != null || emissive != null) return false;
        if (!Float.isNaN(metallic) || !Float.isNaN(roughness) || !Float.isNaN(emissiveStrength)) return false;
        for (AssetKey t : textures) if (t != null) return false;
        return true;
    }

    public static final class Builder {
        private AssetKey material;
        private final AssetKey[] textures = new AssetKey[TextureChannel.COUNT];
        private float[] baseColor;
        private float metallic = Float.NaN, roughness = Float.NaN, emissiveStrength = Float.NaN;
        private float[] emissive;

        public Builder material(AssetKey m) { this.material = m; return this; }
        public Builder texture(TextureChannel c, AssetKey t) { textures[c.ordinal()] = t; return this; }
        public Builder baseColor(float r, float g, float b, float a) { baseColor = new float[]{r, g, b, a}; return this; }
        public Builder metallic(float v) { metallic = clamp01(v); return this; }
        public Builder roughness(float v) { roughness = clamp01(v); return this; }
        public Builder emissive(float r, float g, float b) { emissive = new float[]{r, g, b}; return this; }
        public Builder emissiveStrength(float v) { emissiveStrength = Math.max(0, v); return this; }

        public MaterialOverride build() { return new MaterialOverride(this); }

        private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
    }

    @Override public String toString() {
        StringBuilder sb = new StringBuilder("Override{");
        if (material != null) sb.append("material=").append(material).append(' ');
        for (TextureChannel c : TextureChannel.values()) {
            if (textures[c.ordinal()] != null) sb.append(c.jsonName).append('=').append(textures[c.ordinal()]).append(' ');
        }
        if (baseColor != null) sb.append("baseColor=").append(Arrays.toString(baseColor)).append(' ');
        if (!Float.isNaN(metallic)) sb.append("metallic=").append(metallic).append(' ');
        if (!Float.isNaN(roughness)) sb.append("roughness=").append(roughness).append(' ');
        return sb.toString().trim() + "}";
    }
}
