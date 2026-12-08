/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.def;

/**
 * Material texture channels. Layout matches glTF 2.0 metal/rough so glTF models import
 * without repacking:
 *   METAL_ROUGH: G = roughness, B = metallic
 *   OCCLUSION:   R = ambient occlusion
 * A packed ORM texture can be assigned to both METAL_ROUGH and OCCLUSION ("orm" in JSON).
 */
public enum TextureChannel {
    ALBEDO("albedo", ColorSpace.SRGB, Fallback.WHITE),
    NORMAL("normal", ColorSpace.LINEAR, Fallback.FLAT_NORMAL),
    METAL_ROUGH("metalRough", ColorSpace.LINEAR, Fallback.WHITE),
    OCCLUSION("occlusion", ColorSpace.LINEAR, Fallback.WHITE),
    EMISSIVE("emissive", ColorSpace.SRGB, Fallback.WHITE);

    public static final int COUNT = values().length;

    public final String jsonName;
    public final ColorSpace defaultColorSpace;
    /** Texture bound when the channel is empty or not yet loaded. Factors still apply on top. */
    public final Fallback fallback;

    TextureChannel(String jsonName, ColorSpace cs, Fallback fb) {
        this.jsonName = jsonName;
        this.defaultColorSpace = cs;
        this.fallback = fb;
    }

    public static TextureChannel fromJson(String name) {
        for (TextureChannel c : values()) if (c.jsonName.equalsIgnoreCase(name)) return c;
        return null;
    }

    public enum Fallback { WHITE, BLACK, FLAT_NORMAL, MISSING }
}
