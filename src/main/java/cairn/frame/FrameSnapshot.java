/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import cairn.view.CameraState;

/**
 * Everything the render thread needs for one frame, captured on the game's main thread.
 * The render thread never touches game objects; it only reads snapshots.
 *
 * Snapshots are pooled. The main thread fills one, hands it to the render thread with the
 * frame's draw commands, and the render thread returns it to the pool when done.
 */
public final class FrameSnapshot {

    public int playerIndex;

    /** Camera blend: from {@code camFrom} to {@code camTo}, {@code camBlend} in 0..1. */
    public CameraState camFrom;
    public CameraState camTo;
    public float camBlend;

    /** Static world geometry and bound models. Shared between frames until rebuilt. */
    public StaticBatch statics;

    /** Moving things (characters, vehicles), rebuilt every frame. */
    public final ActorList actors = new ActorList();

    /**
     * Doors swinging open or shut this frame, DOOR_STRIDE floats each: hinge x, floor y, hinge z, direction x, z
     * (unit, along the slab), length, height, half thickness, colour r g b (display), light r g b.
     */
    public static final int DOOR_STRIDE = 14;
    public float[] doors = new float[DOOR_STRIDE * 16];
    public int doorCount;

    public void addDoor(float hx, float y, float hz, float dx, float dz, float len, float h, float th,
                        float r, float g, float b, float lr, float lg, float lb) {
        if ((doorCount + 1) * DOOR_STRIDE > doors.length) doors = java.util.Arrays.copyOf(doors, doors.length * 2);
        int o = doorCount++ * DOOR_STRIDE;
        doors[o] = hx; doors[o + 1] = y; doors[o + 2] = hz; doors[o + 3] = dx; doors[o + 4] = dz; doors[o + 5] = len;
        doors[o + 6] = h; doors[o + 7] = th; doors[o + 8] = r; doors[o + 9] = g; doors[o + 10] = b;
        doors[o + 11] = lr; doors[o + 12] = lg; doors[o + 13] = lb;
    }

    /** Linear sky/fog color, and sun direction (toward the sun) in render space. */
    public final float[] sky = new float[3];
    public final float[] sunDir = new float[3];
    public float daylight;

    public float fogStart, fogEnd;

    // World state for ARF's uniforms.
    public float hour, rain, snow, fogAmount;
    /** Cloud cover (0..1) and wind strength, for the shadows clouds cast on the ground. */
    public float cloudCover, windSpeed;
    /** Share of the screen's width and height the world is drawn at (the rest is upscaled). */
    public float renderScale = 1f;
    /** DLSS: 1 off, 2 quality, 3 balanced, 4 performance, 5 ultra performance. */
    public int dlssMode = 1;
    /** Upscaling builds detail over several frames instead of from one. */
    public boolean temporalUpscale = true;
    /** The distant world in the perspective views too, not only in photo mode. */
    public boolean farLive;
    public int day;
    public boolean outdoors = true, thirdPerson;

    /** Skybox to draw behind the world in perspective views (null = plain sky colour). */
    public String skybox;
    /** 0..1 brightness of the skybox (night darkens it) and how much of it shows through fog. */
    public float skyBrightness = 1f;
    /** First person with mouse look: the renderer re-aims the camera with the newest mouse angles. */
    public boolean mouseLook;
    /** Third person on the mouse: the render thread turns the orbit camera to the newest mouse angles. */
    public boolean orbitLook;
    /** That orbit, as of this frame: pivot x, y, z, boom, shoulder, min y, max y, fov, far. */
    public final float[] orbit = new float[9];
    /** Draw the game's atlases from mipmapped copies (no sparkle at a distance). */
    public boolean smoothTextures = false;
    /** Filter minified game-atlas pixels in the shader (no mipmaps needed, no extra memory). */
    public boolean footprintFilter = true;
    /**
     * The game's own look (setting "vanillaLook"): every surface is its sprite times the game's
     * light, exactly as the game draws it: no sun shading, shadows, fog, lamp pools, grading or
     * occlusion, a black background. Set for the 3D iso view (any turn) and photo mode.
     */
    public boolean vanilla = false;
    /** Skip world chunks outside the view (Performance: on by default, costs nothing). */
    public boolean frustumCulling = true;
    /** Skip world chunks hidden behind buildings, perspective views only (experiment, off by default). */
    public boolean occlusionCulling = false;
    /** Room groups nobody can see into this frame (see GeometryBuilder.group): their sections and models are skipped. Null: draw all. */
    public java.util.BitSet hiddenGroups;
    /** Batched multi-draw of the world: one call per texture across all visible chunks. */
    public boolean fastDraw = true;
    /** Temporal smoothing in third and first person (sub-pixel camera nudge + history blend). */
    public boolean temporalAA = false;
    /** Shader packs and the distant LOD world may run (one shared state: player 1's view only). */
    public boolean extras = true;
    /** Run ARF in the 3D iso view too (through a long lens). */
    public boolean arfInIso = true;
    /** The iso view moves in whole pixels (no shimmer on thin lines). */
    public boolean isoPixelSnap = true;
    /** Let the game draw its own 3D models (characters, zombies, vehicles, items) into the view. */
    public boolean gameModels;
    /** First person: hide the player's own model, standing at (selfX, selfY, selfZ) in game coordinates. */
    public boolean hideSelf;
    public float selfX, selfY, selfZ;
    /** Minimal compass in a top corner (0 = right, 1 = left), turning with the camera. */
    public boolean compass = true;
    public int compassCorner;
    public float compassScale = 1f;
    /** Draw a small crosshair in the middle of the view. */
    public boolean crosshair;
    /** 3D outlines, 9 floats each (min xyz, max xyz in render space, rgb). */
    public final float[] outlineBoxes = new float[32 * 9];
    public int outlineCount;
    /** Experimental screen effects (bits, see ExtraFx.NAMES), player health 0..1, nearby-zombie danger 0..1. */
    public int fxMask;
    public float fxHealth = 1f, fxDanger;

    // Graphics quality (from the preset and the individual switches; defaults = High).
    /** Sun shadow map size in texels (0 = no sun shadows), filter taps, radius covered (tiles), softness. */
    public int shadowSize = 2048, shadowTaps = 12;
    public float shadowRange = 34f, shadowSoftness = 1.6f;
    /** Soft shadows on the ground under characters and vehicles. */
    public boolean contactShadows = true;
    /** Ambient occlusion: 0 off, 1 half resolution, 2 full resolution. */
    public int aoLevel = 1;
    /** Multisampling for edges, alpha to coverage for cut-out sprites (fences, leaves, wires). */
    public int msaa = 4;
    public boolean alphaToCoverage = true;
    public float anisotropy = 8f;
    /** Eye adaptation and the cinematic colour grade. */
    public boolean grading = true;
    /** Lamps lighting their surroundings (0 = off): how many of the nearest are used. */
    public int lampLimit = 24;
    /** Fine detail on ground, walls and roofs. */
    public boolean surfaceDetail = true;

    // ---- weather (1.10)
    /** Falling rain / snow drawn in 3D around the camera. */
    public boolean weatherFx = true;
    /** Most particles drawn at full rain or snow (the performance mode sets it). */
    public int particleBudget = 5000;
    /** 0..1: how wet the ground is (builds up in rain, dries afterwards) and how much snow lies. */
    public float wetness, snowCover;
    /** Wind (render units per second, x east and z south) that slants rain and drifts snow. */
    public float windX, windZ;
    /** Autumn leaves blowing in the wind, 0..1 (0 = none). */
    public float leaves;
    /** Seconds, for the falling particles. */
    public float time;
    /** Where the falling particles are centred (render space): the camera's subject. */
    public float weatherX, weatherY, weatherZ;

    // ---- light cones (1.10): flashlights, headlights; and the vehicles' small lights
    public static final int MAX_SPOTS = 8, SPOT_STRIDE = 12;
    /** Per spot: position (3), reach, direction (3), cos of the outer cone (-1 = all round), colour (3), cos of the inner cone. */
    public final float[] spots = new float[MAX_SPOTS * SPOT_STRIDE];
    public int spotCount;
    /** Light cones and vehicle lights on (option). */
    public boolean lightCones = true;

    /** Photo mode: no compass, no crosshair, free camera. */
    public boolean photo;

    /** Adds a light cone; returns false when the list is full. */
    public boolean addSpot(float x, float y, float z, float reach, float dx, float dy, float dz, float cosOuter,
                           float r, float g, float b, float cosInner) {
        if (spotCount >= MAX_SPOTS) return false;
        float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (l < 1e-5f) { dx = 0; dy = -1; dz = 0; l = 1; }
        int o = spotCount++ * SPOT_STRIDE;
        spots[o] = x; spots[o + 1] = y; spots[o + 2] = z; spots[o + 3] = reach;
        spots[o + 4] = dx / l; spots[o + 5] = dy / l; spots[o + 6] = dz / l; spots[o + 7] = cosOuter;
        spots[o + 8] = r; spots[o + 9] = g; spots[o + 10] = b; spots[o + 11] = cosInner;
        return true;
    }

    /** Full-detail radius in tiles; the LOD world starts just inside it. */
    public int viewRadius = 22;

    public void clear() {
        camFrom = camTo = null;
        camBlend = 1f;
        statics = null;
        hiddenGroups = null;   // pooled snapshots must not inherit the previous frame's culling
        actors.clear();
        doorCount = 0;
        spotCount = 0;
    }
}
