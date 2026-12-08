/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.host.CairnSettings;

/**
 * The player's own picture finishing (the menu's Look tab): exposure, contrast, saturation,
 * warmth, the tone curve, bloom, sharpening, film grain, lens fringe, vignette and the strength
 * of ambient occlusion. Stored as "look.*" keys in Cairn's settings, so changing one never
 * rebuilds the 3D world; read again only when one of them changes.
 *
 * Render thread.
 */
final class LookSettings {

    float exposure;          // EV, -2..2
    float contrast = 1f;     // 0.5..1.6
    float saturation = 1f;   // 0..2
    float warmth;            // -1 cool .. 1 warm
    float tint;              // -1 green .. 1 magenta
    float vignette = 1f;     // 0..2, 1 = Cairn's own
    float bloom = 0.5f;      // 0..2
    float sharpen = 0.3f;    // 0..1
    float grain;             // 0..1
    float fringe;            // 0..1, chromatic aberration toward the edges
    float aoStrength = 1f;   // 0..2
    int tonemap = 1;         // 1 Cairn soft shoulder, 2 filmic (ACES), 3 neutral (keeps colours)
    float shafts = 0.4f;     // 0..1.5 sun shafts (perspective views, facing the sun)
    float volumetric = 0.5f; // 0..1.5 sunlight in the air, blocked by the shadow map
    float mist = 0.25f;      // 0..1 low mist that gathers near the ground, more in fog and rain
    float wet = 0.7f;        // 0..1 rain on the ground mirrors the world (iso view)
    float panini = 0.5f;     // 0..1 first person: truer shapes at the edges of a wide view
    float lampHaze = 0.6f;   // 0..1.5 lamp light glowing in the air
    float cloudShadow = 0.5f; // 0..1 shadows of passing clouds on the ground
    float dof;               // 0..1 depth of field: tilt-shift in the iso view, focus on the middle elsewhere
    boolean compare;         // left half of the screen without the Look settings

    private int seen = -1;

    /** Reads the settings again if any changed. */
    void refresh() {
        int v = CairnSettings.lookVersion();
        if (v == seen) return;
        seen = v;
        exposure = CairnSettings.number("look.exposure", 0f, -2f, 2f);
        contrast = CairnSettings.number("look.contrast", 1f, 0.5f, 1.6f);
        saturation = CairnSettings.number("look.saturation", 1f, 0f, 2f);
        warmth = CairnSettings.number("look.warmth", 0f, -1f, 1f);
        tint = CairnSettings.number("look.tint", 0f, -1f, 1f);
        vignette = CairnSettings.number("look.vignette", 1f, 0f, 2f);
        bloom = CairnSettings.number("look.bloom", 0.5f, 0f, 2f);
        sharpen = CairnSettings.number("look.sharpen", 0.3f, 0f, 1f);
        grain = CairnSettings.number("look.grain", 0f, 0f, 1f);
        fringe = CairnSettings.number("look.fringe", 0f, 0f, 1f);
        aoStrength = CairnSettings.number("look.aoStrength", 1f, 0f, 2f);
        tonemap = Math.round(CairnSettings.number("look.tonemap", 1f, 1f, 3f));
        shafts = CairnSettings.number("look.shafts", 0.4f, 0f, 1.5f);
        dof = CairnSettings.number("look.dof", 0f, 0f, 1f);
        wet = CairnSettings.number("look.wet", 0.7f, 0f, 1f);
        panini = CairnSettings.number("look.panini", 0.5f, 0f, 1f);
        lampHaze = CairnSettings.number("look.lampHaze", 0.6f, 0f, 1.5f);
        cloudShadow = CairnSettings.number("look.cloudShadow", 0.5f, 0f, 1f);
        volumetric = CairnSettings.number("look.volumetric", 0.5f, 0f, 1.5f);
        mist = CairnSettings.number("look.mist", 0.25f, 0f, 1f);
        compare = CairnSettings.flag("look.compare", false);
    }
}
