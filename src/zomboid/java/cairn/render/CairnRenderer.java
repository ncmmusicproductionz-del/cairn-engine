/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetRegistry;
import cairn.asset.Handle;
import cairn.asset.LoadState;
import cairn.asset.def.AlphaMode;
import cairn.asset.def.MeshDef;
import cairn.asset.def.ModelDef;
import cairn.asset.def.TextureChannel;
import cairn.asset.stream.ResourceStreamer;
import cairn.asset.swap.MaterialInstance;
import cairn.asset.swap.OverrideSet;
import cairn.asset.swap.SwapService;
import cairn.asset.swap.SwapTarget;
import cairn.frame.ActorList;
import cairn.frame.BoundObject;
import cairn.frame.FrameSnapshot;
import cairn.frame.StaticBatch;
import cairn.render.gl.GlBackend;
import cairn.render.gl.GlStateGuard;
import cairn.render.gl.RenderTarget;
import cairn.render.gl.SceneTarget;
import cairn.render.ext.ArfLink;
import cairn.render.ext.LodLink;
import cairn.render.gl.ShaderProgram;
import cairn.view.CameraState;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Render-thread side of Cairn. Draws one {@link FrameSnapshot} into its own target and
 * copies the result over the game's world view (before the UI is drawn).
 *
 * Draw order: static batch (floors, walls, placeholder props) -> pack models with their
 * resolved (swappable) materials -> moving actors as simple shapes.
 */
public final class CairnRenderer {

    private final ShadowPass shadows = new ShadowPass();
    private final PostPass post = new PostPass();
    private final TemporalPass temporal = new TemporalPass();
    private final WeatherPass weather = new WeatherPass();
    private final float[] spPos = new float[FrameSnapshot.MAX_SPOTS * 4], spDir = new float[FrameSnapshot.MAX_SPOTS * 4],
            spCol = new float[FrameSnapshot.MAX_SPOTS * 4];
    private float fWet, fSnow;

    /** Particles drawn last frame (tests). */
    public int weatherDrawn() { return weather.lastDrawn; }
    public int weatherLeaves() { return weather.lastLeaves; }
    /** This frame's view-projection without the temporal sub-pixel nudge. */
    private final Matrix4f viewProjPlain = new Matrix4f();
    private boolean fTaa;
    private long taaUsed;
    private final Compass compass = new Compass();
    private final Outline3D outline3d = new Outline3D();

    private final ExtraFx extraFx = new ExtraFx();
    private ShaderProgram blob;
    private int quadVao, quadVbo;
    /** Texture unit the sun's shadow map is bound to while Cairn draws. */
    private static final int SHADOW_UNIT = 7, WAVES_UNIT = 8;
    private final WaterFft waves = new WaterFft();
    private final DeferredLights deferred = new DeferredLights();
    private final DlssBridge dlss = new DlssBridge();
    private boolean fDlss;
    private int fDlssMode;
    private boolean fDeferred;
    private int wavesTex;
    private static final int MAX_LAMPS = 32;
    private final float[] lampPos = new float[MAX_LAMPS * 4], lampCol = new float[MAX_LAMPS * 4];
    private final float[] lampDist = new float[MAX_LAMPS];
    /** Sun shadow strength this frame (0 = none: night, low sun, or switched off). */
    private float fShadow;

    private final AssetRegistry assets;
    private final SwapService swaps;
    private final GlStateGuard guard = new GlStateGuard();
    private final RenderTarget target = new RenderTarget();

    private boolean initialized;
    private ShaderProgram shader;
    /** Scene shader with ARF's PBR lighting (null if ARF is unavailable or failed to compile). */
    private ShaderProgram pbrShader;
    private boolean pbrTried;
    /** Program used for the current frame. */
    private ShaderProgram cur;
    private final SceneTarget scene = new SceneTarget();
    /** ARF's camera near plane: Cairn renders with it when ARF post-processing runs, so depth matches. */
    private static final float ARF_NEAR = 0.02f;
    private final SkyPass sky = new SkyPass();
    private final cairn.render.gl.AtlasMips mips = new cairn.render.gl.AtlasMips();
    private final DepthRemap depthRemap = new DepthRemap();
    private final cairn.render.ext.ArfGuard arfGuard = new cairn.render.ext.ArfGuard();
    /** Projection actually used this frame (after transitions / the iso long lens). */
    private float curFov = 60f, curNear = 0.1f, curFar = 100f;
    private int staticVao, staticVbo, staticVertexCount;
    private long staticVersion = -1;
    private int cubeVao, cubeVbo, cubeVertexCount;
    /** Linear filtering for the game's atlases without changing their own texture state. */
    private int tileSampler;
    /** The game's own look: texels exact when magnified or 1:1 (as the game draws its sprites), filtered when smaller. */
    private int crispSampler;
    private boolean vanillaFrame;
    private int errors;
    private volatile boolean worldResetRequested;

    // pack-model entities tracked across frames
    private final Map<Long, Tracked> tracked = new HashMap<>();
    private int nextEntity = 1;
    private long trackedVersion = -1;

    private final Matrix4f view = new Matrix4f(), projA = new Matrix4f(), projB = new Matrix4f();
    private final Matrix4f viewProj = new Matrix4f(), model = new Matrix4f();
    private final float[] m16 = new float[16];

    private static final class Tracked {
        int entity;
        ModelDef def;
        @SuppressWarnings("unchecked")
        Handle<MeshDef>[] lods;
        BoundObject obj;
        boolean seen;
        int cLod = -1, cSetId, cFrame = -1000;
        Object cGroupOf; int cGroup = -2;
        GlBackend.GlMesh cMesh; ResourceStreamer.MeshInfo cInfo; OverrideSet cSet;
    }
    private int trackedFrame;
    /** Rings on the water this frame, set by the game: x, z, age in seconds, strength, for up to 12. */
    public static volatile float[] ripples = new float[0];
    /** The pieces by 16-tile cell (they don't move): made again when the set of pieces changes. */
    private static final class GridCell { final float x0, z0; float y0 = Float.MAX_VALUE, y1 = -Float.MAX_VALUE; final java.util.ArrayList<Tracked> items = new java.util.ArrayList<>(); GridCell(float x0, float z0) { this.x0 = x0; this.z0 = z0; } }
    private final java.util.HashMap<Long, GridCell> grid = new java.util.HashMap<>();
    private int gridCount = -1, gridFrame;
    private static final boolean useGrid = !"false".equals(System.getProperty("cairn.grid"));
    private void buildGrid() {
        grid.clear();
        for (Tracked t : tracked.values()) {
            BoundObject o = t.obj;
            if (o == null) continue;
            float cs = useGrid ? 16f : 1e7f;      // -Dcairn.grid=false: one cell, every piece tested alone (the old way)
            int gx = (int) Math.floor(o.x() / cs), gz = (int) Math.floor(o.z() / cs);
            long k = ((long) gx << 32) | (gz & 0xffffffffL);
            k ^= k >>> 33; k *= 0xff51afd7ed558ccdL; k ^= k >>> 33;      // reversible scramble: one cell, one key
            GridCell c = grid.get(k);
            if (c == null) { c = new GridCell(gx * cs, gz * cs); grid.put(k, c); }
            c.items.add(t);
            c.y0 = Math.min(c.y0, o.y()); c.y1 = Math.max(c.y1, o.y() + 2.5f * Math.max(1f, o.scale()));
        }
        gridCount = tracked.size(); gridFrame = trackedFrame;
    }
    public static int lastTrackedAll, lastTrackedSeen;

    public CairnRenderer(AssetRegistry assets, SwapService swaps) {
        this.assets = assets;
        this.swaps = swaps;
    }

    public void requestWorldReset() { worldResetRequested = true; }

    /** Work the host needs done on the render thread at the start of the next frame (after a world reset). */
    public static final java.util.concurrent.ConcurrentLinkedQueue<Runnable> renderTasks = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Frames a render target may sit unused before its video memory is given back. */
    private static final long IDLE_FRAMES = 300;
    private long frameNo, targetUsed, sceneUsed;
    /** The frame the current world started loading (its models stream in at full speed for a while). */
    private long loadFrom;

    /**
     * The 3D view is off: give back the video memory of the frame buffers, the shadow map and the
     * smoothed atlas copies (render thread). Everything is made again the next time 3D is drawn.
     */
    public void releaseGpu() {
        if (!initialized) return;
        try {
            target.destroy();
            scene.destroy();
            shadows.release();
            mips.clear();
            post.releaseTargets();
            temporal.release();
            weather.release();
            // the 3D world and the pack models in it: rebuilt from scratch when 3D comes back
            untrackAll();
            int prevBuf = glGetInteger(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING);
            glBindBuffer(GL_ARRAY_BUFFER, staticVbo);
            glBufferData(GL_ARRAY_BUFFER, 0L, GL_STATIC_DRAW);
            glBindBuffer(GL_ARRAY_BUFFER, prevBuf);
            staticVertexCount = 0;
            staticVersion = -1;
            culler.release();
            RenderStatus.log("3D view off: video memory for the 3D world, frame buffers and shadows released");
        } catch (Throwable t) {
            RenderStatus.log("could not release video memory: " + t);
        }
    }

    /** Runs on the render thread at the start of every Cairn frame (first-person mouse capture). */
    public static volatile Runnable beforeFrame;

    /** Called on the render thread from {@link CairnDrawer}. */
    /** One-pass frame (no game models): begin and end back to back. Used by tests and as a fallback. */
    public void render(FrameSnapshot s) {
        if (begin(s)) end(s);
    }

    // State carried from begin() to end() (render thread).
    private boolean frameOpen, fTexScene, fArf;
    private int fvx, fvy, fvw, fvh, frw, frh;
    private final float[] fSky = new float[3];

    /**
     * Phase 1, queued at the start of the game's world drawing: sky, world, Cairn's models and
     * the distant LOD world into Cairn's own target. Leaves the target open for the game's 3D
     * models (see {@link ModelPass}); {@link #end} finishes the frame.
     */
    public boolean begin(FrameSnapshot s) {
        frameOpen = false;
        FrameRate.gpuEnd();   // a frame the game abandoned
        ModelPass.reset();
        if (RenderStatus.isDisabled() || s.camTo == null || s.statics == null) return false;
        guard.save();
        try {
            Runnable hook = beforeFrame;
            if (hook != null && s.playerIndex == 0) hook.run();
            if (s.mouseLook && s.camBlend >= 1f) s.camTo = reaim(s.camTo);
            if (s.orbitLook && s.camBlend >= 1f) {
                // the newest mouse angles around this frame's pivot (see FirstPersonControls.captureOrbit)
                float[] o = s.orbit;
                s.camTo = cairn.view.OrbitCamera.pose(o[0], o[1], o[2], cairn.view.MouseLook.yaw(), cairn.view.MouseLook.pitch(),
                        o[3], o[4], o[5], o[6], o[7], 0.1f, o[8]);
            }
            if (!initialized && !init()) return false;
            int vx = guard.viewport[0], vy = guard.viewport[1], vw = guard.viewport[2], vh = guard.viewport[3];
            if (vw <= 0 || vh <= 0) return false;
            if (worldResetRequested) { worldResetRequested = false; untrackAll(); mips.clear(); shadows.invalidate(); temporal.invalidate(); loadFrom = frameNo; }
            for (Runnable task; (task = renderTasks.poll()) != null; ) task.run();
            // a task that swapped the model packs asks for a reset too: do it before this frame draws, or the pieces
            // still hold the old packs' freed meshes (the instanced draw crashed in the graphics driver on a pack reload)
            if (worldResetRequested) { worldResetRequested = false; untrackAll(); instGroups.clear(); mips.clear(); shadows.invalidate(); temporal.invalidate(); loadFrom = frameNo; }
            mips.beginFrame();
            cairn.render.gl.Anisotropy.setLevel(s.anisotropy);

            swaps.flush();
            {
                // Models: the full upload budget while the world first loads (about 15 seconds) or
                // while a lot is waiting, so they are all there in moments instead of trickling in;
                // and as much of the card's memory as it can spare, so models aren't thrown out
                // and streamed in again as you walk.
                ResourceStreamer st = assets.streamer();
                long upload = frameNo - loadFrom < 900 || st.pending() > 48 ? 48L << 20 : 12L << 20;
                int vram = PcTier.vramMB();
                long budget = (vram > 0 ? Math.max(768L, Math.min(3072L, vram * 2L / 5L)) : 768L) << 20;
                st.limits(upload, budget);
            }
            assets.update();
            cairn.render.gl.FileTextures.INSTANCE.uploadPending(4);

            // ARF and the LOD world run once the camera has settled. ARF also runs in the 3D iso view:
            // there the camera becomes a very long lens (looks the same as the flat iso projection)
            // because ARF works from a perspective camera. The LOD world stays perspective-only.
            boolean settled = s.camBlend >= 1f;
            boolean persp = settled && !s.camTo.ortho();
            boolean isoArf = settled && s.camTo.ortho() && s.arfInIso;
            boolean arf = (persp || isoArf) && s.extras && ArfLink.wanted();   // packs are off until picked (F8); a picked pack runs in the vanilla look too
            // The distant LOD world needs a perspective camera: overview, first person and photo mode
            boolean lod = persp && s.extras && (s.photo || s.farLive) && LodLink.enabled();
            if (arf && !pbrTried) buildPbrShader();
            cur = arf && pbrShader != null ? pbrShader : shader;
            if (arf) ArfLink.worldFrame();
            probe("after-worldFrame");

            probe("frame-start");
            FrameRate.gpuBegin();
            uploadStatics(s.statics);
            sunShadows(s);
            probe("after-shadow-map");
            // ARF and the LOD world read the scene's colour and depth as textures.
            boolean texScene = arf || lod;
            // draw fewer pixels and upscale them in the finishing pass (ARF packs work at screen size)
            fDlss = !arf && s.dlssMode > 1 && !dlss.failed() && s.camBlend >= 1f;
            fDlssMode = s.dlssMode;
            float scale = arf ? 1f : fDlss ? DlssBridge.scaleOf(s.dlssMode) : s.renderScale;
            int rw = scale >= 0.999f ? vw : Math.max(16, Math.round(vw * scale));
            int rh = scale >= 0.999f ? vh : Math.max(16, Math.round(vh * scale));
            frameNo++;
            if (texScene) {
                scene.ensure(rw, rh);
                scene.bindForDrawing();
                sceneUsed = frameNo;
                // the multisampled target sits unused while ARF or the LOD world draw: give its memory back
                if (frameNo - targetUsed > IDLE_FRAMES && target.width() > 0) target.destroy();
            } else {
                target.ensure(rw, rh, Math.max(0, s.msaa));
                target.bindForDrawing();
                targetUsed = frameNo;
                if (frameNo - sceneUsed > IDLE_FRAMES && scene.width() > 0) scene.destroy();
            }
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_BLEND);
            glDisable(GL_ALPHA_TEST);
            glDisable(GL_STENCIL_TEST);
            glColorMask(true, true, true, true);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(true);
            glEnable(GL_CULL_FACE);
            glCullFace(GL_BACK);
            glFrontFace(GL_CCW);
            // the game's own look in the iso view: the void around the world is black, as in the game
            if (s.vanilla && s.camTo.ortho()) glClearColor(0f, 0f, 0f, 1f);
            else glClearColor(gamma(s.sky[0]), gamma(s.sky[1]), gamma(s.sky[2]), 1f);
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
            probe("after-clear");

            snapW = rw; snapH = rh;
            pixelSnap = s.isoPixelSnap;
            camera(s, (float) vw / vh, arf && s.camTo.ortho());
            // Temporal smoothing (third / first person, settled camera, Cairn's own finishing):
            // nudge the camera by a fraction of a pixel; TemporalPass blends the frames.
            // upscaling builds its detail this way, in the iso view too
            boolean wantTaa = fDlss || (s.temporalAA && !s.camTo.ortho()) || (rw != vw && s.temporalUpscale);
            boolean taa = wantTaa && settled && !arf && (fDlss || !temporal.failed());
            viewProjPlain.set(viewProj);
            if (taa) {
                float[] j = temporal.jitter();
                new Matrix4f().translation(2f * j[0] / rw, 2f * j[1] / rh, 0f).mul(projA, projA);
                projA.mul(view, viewProj);
                taaUsed = frameNo;
            } else {
                temporal.invalidate();
                if (frameNo - taaUsed > IDLE_FRAMES) temporal.release();
            }
            fTaa = taa;
            // Sky: the skybox in perspective views; distance fog then fades into its horizon colour.
            float[] skyLin = {s.sky[0], s.sky[1], s.sky[2]};
            if (s.skybox != null && !s.camTo.ortho()) {
                float[] fogDisp = {gamma(s.sky[0]), gamma(s.sky[1]), gamma(s.sky[2])};
                sky.clouds(cairn.host.CairnSettings.flag("skyClouds", true) ? s.cloudCover : -1f, s.windSpeed);
                if (sky.draw(s.skybox, viewProj, eye, s.skyBrightness, fogDisp, Math.min(0.85f, s.fogAmount))) {
                    float[] hz = sky.horizonColor();
                    if (hz != null) {
                        float k = Math.min(0.85f, s.fogAmount);
                        for (int i = 0; i < 3; i++) {
                            float disp = hz[i] * s.skyBrightness * (1 - k) + fogDisp[i] * k;
                            skyLin[i] = (float) Math.pow(disp, 2.2);
                        }
                    }
                }
                probe("after-sky");
            }
            glUseProgram(cur.id);
            cur.f("u_vanilla", s.vanilla ? 1f : 0f);
            cur.f("u_time", s.time);
            wavesTex = cairn.host.CairnSettings.flag("fftWater", true) ? waves.texture(s.time, s.windSpeed) : 0;
            glActiveTexture(GL_TEXTURE0 + WAVES_UNIT);
            glBindTexture(GL_TEXTURE_2D, wavesTex);
            glActiveTexture(GL_TEXTURE0);
            cur.i("u_waves", WAVES_UNIT);
            cur.f("u_wavesOn", wavesTex != 0 ? 1f : 0f);
            float[] rip = ripples;
            int rn = Math.min(12, rip.length / 4);
            cur.i("u_rippleCount", rn);
            if (rn > 0) cur.vec4v("u_ripples", rip, rn);
            vanillaFrame = s.vanilla;
            cur.mat4("u_viewProj", viewProj.get(m16));
            cur.vec3("u_sunDir", s.sunDir[0], s.sunDir[1], s.sunDir[2]);
            cur.f("u_daylight", s.daylight);
            cur.vec3("u_sky", skyLin[0], skyLin[1], skyLin[2]);
            cur.vec3("u_skyDisplay", gamma(skyLin[0]), gamma(skyLin[1]), gamma(skyLin[2]));
            cur.vec3("u_sunArf", s.sunDir[0], s.sunDir[2], s.sunDir[1]);
            cur.vec3("u_sunColor", 0.86f, 0.82f, 0.74f);
            cur.vec3("eye", eye[0], eye[2], eye[1]);
            cur.vec2("u_fogCenter", s.statics.centerX, s.statics.centerZ);
            // With the LOD world on, the real world runs to its edge and the LOD haze takes over.
            if (lod) cur.vec2("u_fog", 1e6f, 2e6f);
            else cur.vec2("u_fog", s.fogStart, s.fogEnd);
            cur.i("u_albedo", 0);
            fDeferred = !arf && !s.vanilla && s.grading && s.aoLevel > 0 && s.statics.lampCount > 0 && s.lampLimit > 0
                    && !deferred.failed() && !post.failed() && s.daylight < 0.98f
                    && cairn.host.CairnSettings.flag("deferredLamps", true);
            cur.f("u_plDeferred", fDeferred ? 1f : 0f);
            frameLighting(s);
            glActiveTexture(GL_TEXTURE0);

            frustumCull = s.frustumCulling;
            fastDraw = s.fastDraw;
            culler.hiddenRooms = s.hiddenGroups;
            occlusionCull = s.occlusionCulling && !s.camTo.ortho() && s.camBlend >= 1f;
            // iso view: building insides hidden under their roofs are skipped (occlusion queries per room)
            culler.roomOcclusion = s.camTo.ortho() && s.camBlend >= 1f && cairn.host.CairnSettings.flag("isoRoomOcclusion", true);
            if (fDeferred) {
                if (texScene) scene.gbuffer(true); else target.gbuffer(true);
            }
            seeX = s.selfX; seeY = s.selfY; seeZ = s.selfZ;
            drawStatics(s.statics, s.smoothTextures, !texScene && target.samples() > 0 && s.alphaToCoverage, s.surfaceDetail, s.footprintFilter);
            probe("after-statics");
            syncTracked(s.statics);
            drawTracked(s);
            if (cairn.api.CairnNature.nature() != null) { natureFrame.set(s, view, projA, eye, null, shadows, fShadow); cairn.api.CairnNature.draw(natureFrame, false); }
            if (fDeferred) {
                if (texScene) scene.gbuffer(false); else target.gbuffer(false);
            }
            probe("after-models");

            if (lod) {
                float dl = (float) Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
                // the LOD world leaves room for the real world where the real world is (its batch),
                // not around the camera: in photo mode the camera flies far from it
                LodLink.cut(s.statics.centerX, s.statics.centerZ);
                LodLink.render(eye[0], eye[2], eye[1], dir[0] / dl, dir[2] / dl, dir[1] / dl,
                        (float) Math.toRadians(curFov),
                        new float[]{gamma(skyLin[0]), gamma(skyLin[1]), gamma(skyLin[2])},
                        new float[]{s.sunDir[0], s.sunDir[2], s.sunDir[1]}, s.daylight, Math.max(8, (int) s.statics.radius - 1));
                probe("after-lod");
            }
            // open the window for the game's own models
            frameOpen = true;
            fTexScene = texScene; fArf = arf;
            fvx = vx; fvy = vy; fvw = vw; fvh = vh; frw = rw; frh = rh;
            fSky[0] = skyLin[0]; fSky[1] = skyLin[1]; fSky[2] = skyLin[2];
            ModelPass.fbo = texScene ? scene.fbo() : target.drawFbo();
            ModelPass.gameFbo = guard.previousDrawFramebuffer();
            ModelPass.width = rw;
            ModelPass.height = rh;
            ModelPass.view.set(view);
            ModelPass.proj.set(projA);
            ModelPass.hideX = s.hideSelf ? s.selfX : Float.NaN;
            ModelPass.hideY = s.selfY;
            ModelPass.hideZ = s.selfZ;
            ModelPass.open = s.gameModels;
            errors = 0;
            return true;
        } catch (Throwable t) {
            if (System.getProperty("cairn.trace") != null) t.printStackTrace();
            if (++errors >= 3) RenderStatus.disable("render thread", t);
            else RenderStatus.log("render error (frame skipped): " + t);
            return false;
        } finally {
            guard.restore();
        }
    }

    /**
     * Phase 2, queued at the end of the game's world drawing: stand-in shapes for anything the
     * game didn't draw as a model, ARF's post-processing, then the finished picture over the
     * game's view.
     */
    public void end(FrameSnapshot s) {
        boolean wasOpen = frameOpen;
        frameOpen = false;
        ModelPass.open = false;
        if (!wasOpen || RenderStatus.isDisabled()) return;
        guard.save();
        try {
            boolean arf = fArf, texScene = fTexScene;
            int vx = fvx, vy = fvy, vw = fvw, vh = fvh, rw = frw, rh = frh;
            float[] skyLin = fSky;
            if (texScene) scene.bindForDrawing(); else target.bindForDrawing();
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_BLEND);
            glDisable(GL_ALPHA_TEST);
            glDisable(GL_STENCIL_TEST);
            glColorMask(true, true, true, true);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(true);
            glDepthRange(0, 1);
            glEnable(GL_CULL_FACE);
            glCullFace(GL_BACK);
            glFrontFace(GL_CCW);
            glUseProgram(cur.id);
            bindShadowMap();
            glActiveTexture(GL_TEXTURE0);
            org.lwjgl.opengl.GL33.glBindSampler(0, 0);
            if (s.contactShadows) drawBlobs(s);
            probe("after-contact-shadows");
            glUseProgram(cur.id);
            drawActors(s.actors, s.gameModels);
            drawDoors(s);
            NativeCrowd.drawZombies(s, viewProj);
            NativeCrowd.draw(s, viewProj, a -> drawActors(a, false));
            unbindShadowMap();
            probe("after-actors");
            weather.draw(s, viewProj, eye, dir, s.camTo.ortho() && s.camBlend >= 1f);
            probe("after-weather");
            if (s.playerIndex == 0) {
                pointerPick(texScene, rw, rh);
                if (texScene) scene.bindForDrawing(); else target.bindForDrawing();
            }
            if (arf) {
                float dl = (float) Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
                float ox = (float) Math.floor(eye[0]), oy = (float) Math.floor(eye[2]);
                // ARF reconstructs positions with its own near plane: hand it re-encoded depth.
                glBindFramebuffer(GL_FRAMEBUFFER, scene.arfFbo());
                glViewport(0, 0, vw, vh);
                depthRemap.run(scene.depthTexture(), curNear, ARF_NEAR, curFar);
                probe("after-depth-remap");
                arfGuard.begin();
                ArfLink.post(scene.arfFbo(), vw, vh, eye[0] - ox, eye[2] - oy, eye[1], ox, oy, 0f,
                        dir[0] / dl, dir[2] / dl, dir[1] / dl, (float) Math.toRadians(curFov), curFar,
                        s.sunDir[0], s.sunDir[2], s.sunDir[1], s.hour, s.daylight,
                        gamma(skyLin[0]), gamma(skyLin[1]), gamma(skyLin[2]), s.thirdPerson,
                        s.rain, s.snow, s.fogAmount, s.outdoors, s.day);
                arfGuard.end();
                probe("after-arf");
            }
            int dest = guard.previousDrawFramebuffer();
            boolean ortho = s.camTo.ortho() && s.camBlend >= 1f;
            {
                // the sun on screen, for the sun shafts
                org.joml.Vector4f sp = new org.joml.Vector4f(eye[0] + s.sunDir[0] * 500f, eye[1] + s.sunDir[1] * 500f, eye[2] + s.sunDir[2] * 500f, 1f);
                viewProj.transform(sp);
                boolean up = sp.w > 0f && s.sunDir[1] > 0.02f && s.daylight > 0.1f;
                post.sun(up ? sp.x / sp.w * 0.5f + 0.5f : 0.5f, up ? sp.y / sp.w * 0.5f + 0.5f : 0.5f, up);
            }
            post.surface(s.outdoors ? s.rain : 0f, s.mouseLook);
            post.clouds(s.cloudCover, s.windSpeed);
            post.air(viewProjPlain, fShadow > 0f ? shadows.texture() : 0, shadows.shadowMat, fShadow,
                    Math.min(1f, s.fogAmount + s.rain * 0.5f), gamma(s.sky[0]), gamma(s.sky[1]), gamma(s.sky[2]));
            int lampLight = 0;
            if (fDeferred) {
                int alb, nor, dep;
                if (texScene) { alb = scene.albedoTexture(); nor = scene.normalTexture(); dep = scene.depthTexture(); }
                else { target.resolve(); target.resolveGBuffer(); alb = target.albedoTexture(); nor = target.normalTexture(); dep = target.depthTexture(); }
                lampLight = deferred.run(alb, nor, dep, rw, rh, viewProjPlain, s.statics.lamps, s.statics.lampCount,
                        StaticBatch.LAMP_STRIDE, 4, 1f - 0.8f * s.daylight, cairn.host.CairnSettings.flag("lampShadows", false));
                probe("after-deferred-lamps");
            }
            post.lampLight(lampLight);
            boolean upscaled = rw != vw || rh != vh;
            post.upscaled(upscaled, fTaa);
            int dlssResult = 0;
            if (fDlss) {
                float[] j = temporal.jitter();
                temporal.nextJitter();
                int col;
                if (texScene) col = scene.colorTexture();
                else col = resolved();
                dlssResult = dlss.upscale(col, texScene ? scene.depthTexture() : target.depthTexture(), rw, rh, vw, vh, fDlssMode,
                        viewProj, viewProjPlain, projA, j, curNear, curFar, (float) Math.toRadians(curFov), ortho);
                probe("after-dlss");
                post.upscaled(false, false);
            }
            boolean wantPost = !arf && (s.aoLevel > 0 || s.grading || upscaled) && !post.failed();
            if (dlssResult != 0) {
                // already screen-sized; the finishing pass goes on from the upscaled picture
                post.run(dlssResult, texScene ? scene.depthTexture() : target.depthTexture(), vw, vh, dest, vx, vy, vw, vh,
                        projA, ortho, s.aoLevel, s.grading, s.daylight);
            } else if (texScene) {
                // ARF does its own finishing. The LOD world keeps its own private depth, so the scene's
                // depth still holds only the real world: occlusion and the air work as without it
                int col = scene.colorTexture();
                boolean steadied = false;
                if (fTaa) {
                    int r = temporal.run(col, scene.depthTexture(), rw, rh, vw, vh, viewProj, viewProjPlain);
                    if (r != 0) { col = r; steadied = true; }
                }
                if (!(wantPost && (s.grading || upscaled) && post.run(col, scene.depthTexture(), steadied ? vw : rw, steadied ? vh : rh, dest, vx, vy, vw, vh,
                        projA, ortho, s.aoLevel, true, s.daylight))) {
                    if (steadied) temporal.present(dest, vx, vy, vw, vh);
                    else scene.present(dest, vx, vy, vw, vh);
                }
            } else if (fTaa && temporal.run(resolved(), target.depthTexture(), rw, rh, vw, vh, viewProj, viewProjPlain) != 0) {
                // the steadied picture goes on to the finishing pass, or straight to the screen
                if (!(wantPost && post.run(temporal.result(), target.depthTexture(), vw, vh, dest, vx, vy, vw, vh,
                        projA, ortho, s.aoLevel, s.grading, s.daylight)))
                    temporal.present(dest, vx, vy, vw, vh);
            } else if (wantPost) {
                target.resolve();
                if (!post.run(target.colorTexture(), target.depthTexture(), rw, rh, dest, vx, vy, vw, vh,
                        projA, ortho, s.aoLevel, s.grading, s.daylight))
                    target.present(dest, vx, vy, vw, vh);
            } else {
                target.present(dest, vx, vy, vw, vh);
            }
            probe("after-post");
            if (s.fxMask != 0) {
                extraFx.run(s.fxMask, dest, vx, vy, vw, vh, (System.nanoTime() % 1_000_000_000_000L) / 1e9f, s.fxHealth, s.fxDanger);
                probe("after-extra-fx");
            }
            if (!s.photo && s.outlineCount > 0) {
                int outlineDepth;
                if (texScene) outlineDepth = scene.depthTexture();
                else { target.resolve(); outlineDepth = target.depthTexture(); }
                outline3d.draw(outlineDepth, viewProj, s.outlineBoxes, s.outlineCount, dest, vx, vy, vw, vh);
            }
            if (s.crosshair && !s.photo) crosshair(vx, vy, vw, vh);
            if (s.compass && !s.photo) compass.draw(vx, vy, vw, vh, dir[0], dir[2], s.compassCorner, s.compassScale);
            probe("after-present");
            FrameRate.gpuEnd();
            FrameRate.frameDrawn();
            errors = 0;
        } catch (Throwable t) {
            if (System.getProperty("cairn.trace") != null) t.printStackTrace();
            if (++errors >= 3) RenderStatus.disable("render thread", t);
            else RenderStatus.log("render error (frame skipped): " + t);
        } finally {
            guard.restore();
        }
    }

    /** Resolves the multisampled frame and returns its colour texture. */
    private int resolved() {
        target.resolve();
        return target.colorTexture();
    }

    /** The first-person camera turned to the newest mouse-look angles (same eye). */
    private static CameraState reaim(CameraState c) {
        float yaw = cairn.view.MouseLook.yaw(), pitch = cairn.view.MouseLook.pitch();
        float cp = (float) Math.cos(pitch);
        float dx = (float) Math.sin(yaw) * cp, dy = (float) Math.sin(pitch), dz = (float) Math.cos(yaw) * cp;
        return new CameraState(false, c.eyeX(), c.eyeY(), c.eyeZ(), c.eyeX() + dx, c.eyeY() + dy, c.eyeZ() + dz,
                c.fovYDeg(), 0f, c.near(), c.far());
    }

    /** A small cross in the middle of the game view, drawn with scissored clears (no state to set up). */
    private static void crosshair(int vx, int vy, int vw, int vh) {
        int cx = vx + vw / 2, cy = vy + vh / 2;
        int len = Math.max(5, vh / 120), th = Math.max(1, vh / 540);
        glEnable(GL_SCISSOR_TEST);
        glColorMask(true, true, true, true);
        glClearColor(0f, 0f, 0f, 0.6f);
        glScissor(cx - len - 1, cy - th - 1, 2 * len + 2, 2 * th + 2); glClear(GL_COLOR_BUFFER_BIT);
        glScissor(cx - th - 1, cy - len - 1, 2 * th + 2, 2 * len + 2); glClear(GL_COLOR_BUFFER_BIT);
        glClearColor(1f, 1f, 1f, 0.9f);
        glScissor(cx - len, cy - th, 2 * len, 2 * th); glClear(GL_COLOR_BUFFER_BIT);
        glScissor(cx - th, cy - len, 2 * th, 2 * len); glClear(GL_COLOR_BUFFER_BIT);
        glDisable(GL_SCISSOR_TEST);
    }

    // ------------------------------------------------------------------ setup

    private boolean init() {
        GLCapabilities caps = GL.getCapabilities();
        if (!caps.OpenGL33) {
            RenderStatus.disable("startup", new IllegalStateException("OpenGL 3.3 is required for Cairn's 3D view"));
            return false;
        }
        PcTier.probeGl();
        shader = new ShaderProgram("cairn_forward", Shaders.VERTEX, Shaders.FRAGMENT);
        lightGridUnit(shader);

        staticVbo = glGenBuffers();
        buildStaticVao();

        crispSampler = org.lwjgl.opengl.GL33.glGenSamplers();
        org.lwjgl.opengl.GL33.glSamplerParameteri(crispSampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        org.lwjgl.opengl.GL33.glSamplerParameteri(crispSampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        org.lwjgl.opengl.GL33.glSamplerParameteri(crispSampler, GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        org.lwjgl.opengl.GL33.glSamplerParameteri(crispSampler, GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        tileSampler = org.lwjgl.opengl.GL33.glGenSamplers();
        org.lwjgl.opengl.GL33.glSamplerParameteri(tileSampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        org.lwjgl.opengl.GL33.glSamplerParameteri(tileSampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        org.lwjgl.opengl.GL33.glSamplerParameteri(tileSampler, GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        org.lwjgl.opengl.GL33.glSamplerParameteri(tileSampler, GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);

        float[] cube = unitCube();
        cubeVertexCount = cube.length / 6;
        cubeVao = glGenVertexArrays();
        glBindVertexArray(cubeVao);
        cubeVbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, cubeVbo);
        glBufferData(GL_ARRAY_BUFFER, cube, GL_STATIC_DRAW);
        glEnableVertexAttribArray(GlBackend.A_POS);
        glVertexAttribPointer(GlBackend.A_POS, 3, GL_FLOAT, false, 24, 0L);
        glEnableVertexAttribArray(GlBackend.A_NRM);
        glVertexAttribPointer(GlBackend.A_NRM, 3, GL_FLOAT, false, 24, 12L);
        // flat unit quad (x, z in -1..1, facing up) for contact shadows
        float[] quad = {-1, 0, -1, 0, 1, 0, -1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0,
                -1, 0, -1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, -1, 0, 1, 0};
        quadVao = glGenVertexArrays();
        glBindVertexArray(quadVao);
        quadVbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo);
        glBufferData(GL_ARRAY_BUFFER, quad, GL_STATIC_DRAW);
        glEnableVertexAttribArray(GlBackend.A_POS);
        glVertexAttribPointer(GlBackend.A_POS, 3, GL_FLOAT, false, 24, 0L);
        glBindVertexArray(0);
        try {
            blob = new ShaderProgram("cairn_contact_shadow", Shaders.BLOB_VERTEX, Shaders.BLOB_FRAGMENT);
        } catch (RuntimeException e) {
            blob = null;
            RenderStatus.log("contact shadows unavailable: " + e.getMessage());
        }

        initialized = true;
        RenderStatus.log("renderer ready: " + glGetString(GL_RENDERER) + " / OpenGL " + glGetString(GL_VERSION));
        return true;
    }

    private void buildPbrShader() {
        pbrTried = true;
        try {
            String lights = ArfLink.processLights(Shaders.LIGHTS);
            pbrShader = new ShaderProgram("cairn_arf", Shaders.VERTEX, Shaders.pbrFragment(lights));
            lightGridUnit(pbrShader);
            ArfLink.registerProgram(pbrShader.id);
            RenderStatus.log("ARF PBR lighting " + (ArfLink.pbrPatched(lights) ? "on" : "unavailable (using Cairn lighting under ARF)"));
        } catch (Throwable t) {
            pbrShader = null;
            RenderStatus.log("ARF scene shader failed, using Cairn's shader under ARF: " + t);
        }
    }

    // ------------------------------------------------------------------ camera

    /** Long-lens field of view used to stand in for the orthographic iso camera during transitions. */
    private static final float ISO_EQUIV_FOV = 4f;

    /** Eye position and view direction of the last camera() call (render space). */
    private final float[] eye = new float[3], dir = new float[3];
    private final NatureFrame natureFrame = new NatureFrame();

    /** The frame as the nature add-on API sees it (filled just before each call, render thread). */
    private static final class NatureFrame implements cairn.api.CairnNature.Frame {
        final float[] v = new float[16], p = new float[16], l = new float[16], e = new float[3], sun = new float[3];
        final float[] sm = new float[16], area = new float[3], self = new float[3];
        float day, wind, shStrength; boolean ortho; int shTex;
        void set(FrameSnapshot s, Matrix4f view, Matrix4f proj, float[] eye, Matrix4f light, ShadowPass sp, float strength) {
            shTex = 0; shStrength = 0f;
            if (sp != null && strength > 0f && sp.texture() != 0) {
                shTex = sp.texture(); shStrength = strength;
                sp.shadowMat.get(sm);
                area[0] = sp.centerX; area[1] = sp.centerZ; area[2] = Math.max(1f, sp.radius);
            }
            self[0] = s.selfX; self[1] = s.selfZ * cairn.view.CameraRig.LEVEL_HEIGHT; self[2] = s.selfY;
            view.get(v); proj.get(p);
            if (light != null) light.get(l);
            System.arraycopy(eye, 0, e, 0, 3);
            System.arraycopy(s.sunDir, 0, sun, 0, 3);
            day = s.daylight; wind = s.windSpeed; ortho = s.camTo.ortho();
        }
        public float[] view() { return v; }
        public float[] proj() { return p; }
        public float[] lightViewProj() { return l; }
        public float[] eye() { return e; }
        public float[] sunDir() { return sun; }
        public float daylight() { return day; }
        public float windSpeed() { return wind; }
        public double seconds() { return System.nanoTime() * 1e-9; }
        public boolean ortho() { return ortho; }
        public int shadowTexture() { return shTex; }
        public float[] shadowMat() { return sm; }
        public float[] shadowArea() { return area; }
        public float shadowStrength() { return shStrength; }
        public float[] player() { return self; }
    }
    /** The iso pixel snap: this frame's view size, and whether it is on (World tab). */
    private int snapW, snapH;
    private boolean pixelSnap = true;

    // ------------------------------------------------------------------ what the pointer is on

    /**
     * Main thread: where the mouse pointer is, in the view's -1..1 coordinates (NaN = no pick).
     * The render thread reads the depth under it each frame and leaves the 3D point it hits in
     * {@link #pickResult()} a frame or two later (read back without stalling the graphics card).
     */
    public static volatile float pickNx = Float.NaN, pickNy;
    private static volatile float[] picked;
    private final int[] pickPbo = new int[3];
    private final float[][] pickInv = new float[3][];
    private final float[][] pickAt = new float[3][];
    private final long[] pickFrame = new long[3];
    private int pickSlot;
    private final java.nio.ByteBuffer pickBytes = org.lwjgl.BufferUtils.createByteBuffer(4);

    /** The 3D point under the pointer: x, height, z (world), the pointer's nx, ny when read; or null. */
    public static float[] pickResult() { return picked; }

    private void pointerPick(boolean texScene, int vw, int vh) {
        float nx = pickNx, ny = pickNy;
        if (Float.isNaN(nx) || vw <= 0 || vh <= 0) { picked = null; return; }
        try {
            // 1. the oldest read that has had time to finish
            int old = (pickSlot + 1) % 3;
            if (pickPbo[old] != 0 && pickInv[old] != null && frameNo - pickFrame[old] >= 2) {
                glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, pickPbo[old]);
                pickBytes.clear();
                org.lwjgl.opengl.GL15.glGetBufferSubData(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0L, pickBytes);
                float d = pickBytes.getFloat(0);
                if (d > 0f && d < 0.99999f) {
                    float[] at = pickAt[old];
                    org.joml.Vector4f w = new org.joml.Vector4f(at[0], at[1], d * 2f - 1f, 1f);
                    new Matrix4f().set(pickInv[old]).transform(w);
                    picked = new float[]{w.x / w.w, w.y / w.w, w.z / w.w, at[0], at[1]};
                } else {
                    picked = null;
                }
                pickInv[old] = null;
            }
            // 2. ask for this frame's depth under the pointer
            int slot = pickSlot;
            if (pickPbo[slot] == 0) {
                pickPbo[slot] = glGenBuffers();
                glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, pickPbo[slot]);
                glBufferData(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 4L, org.lwjgl.opengl.GL15.GL_STREAM_READ);
            }
            int px = Math.max(0, Math.min(vw - 1, (int) ((nx * 0.5f + 0.5f) * vw)));
            int py = Math.max(0, Math.min(vh - 1, (int) ((ny * 0.5f + 0.5f) * vh)));
            if (texScene) glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, scene.fbo());
            else target.bindDepthPixel(px, py);
            glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, pickPbo[slot]);
            glReadPixels(px, py, 1, 1, GL_DEPTH_COMPONENT, GL_FLOAT, 0L);
            glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
            pickInv[slot] = new Matrix4f(viewProj).invert().get(new float[16]);
            pickAt[slot] = new float[]{(px + 0.5f) / vw * 2f - 1f, (py + 0.5f) / vh * 2f - 1f};
            pickFrame[slot] = frameNo;
            pickSlot = (pickSlot + 1) % 3;
        } catch (Throwable t) {
            pickNx = Float.NaN;
            picked = null;
            RenderStatus.log("pointer pick off: " + t);
        } finally {
            glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
        }
    }

    private void camera(FrameSnapshot s, float aspect, boolean isoLens) {
        CameraState a = s.camFrom == null ? s.camTo : s.camFrom;
        CameraState b = s.camTo;
        float t = s.camBlend;
        if (isoLens && b.ortho() && (t >= 1f || a == b)) {
            // The iso view through a long lens: same framing as the orthographic projection.
            float[] pb = asPerspective(b);
            float dist = pb[3];
            float ex = b.targetX() + pb[0] * dist, ey = b.targetY() + pb[1] * dist, ez = b.targetZ() + pb[2] * dist;
            curFov = pb[4];
            curNear = dist * 0.5f;
            curFar = dist + b.far();
            projA.setPerspective((float) Math.toRadians(curFov), aspect, curNear, curFar);
            view.setLookAt(ex, ey, ez, b.targetX(), b.targetY(), b.targetZ(), 0f, 1f, 0f);
            projA.mul(view, viewProj);
            eye[0] = ex; eye[1] = ey; eye[2] = ez;
            dir[0] = -pb[0]; dir[1] = -pb[1]; dir[2] = -pb[2];
            return;
        }
        if (t >= 1f || a == b) {
            projection(b, aspect, projA);
            curFov = b.ortho() ? ISO_EQUIV_FOV : b.fovYDeg();
            curNear = b.near();
            curFar = b.far();
            view.setLookAt(b.eyeX(), b.eyeY(), b.eyeZ(), b.targetX(), b.targetY(), b.targetZ(), 0f, 1f, 0f);
            projA.mul(view, viewProj);
            if (b.ortho() && pixelSnap && snapW > 0 && snapH > 0) {
                // The iso view, steady to the pixel: the camera glides after the character, so the
                // world would sit a fraction of a pixel off from one frame to the next and every
                // thin line (railings, wires, leaves, tile edges) would shimmer. Like the game's own
                // iso view, the picture moves in whole pixels: a fixed point of the world (on a
                // 64-tile grid, so it never jumps) is put exactly on a pixel.
                float ax = (float) Math.floor(b.targetX() / 64f) * 64f, az = (float) Math.floor(b.targetZ() / 64f) * 64f;
                org.joml.Vector4f p = new org.joml.Vector4f(ax, 0f, az, 1f);
                viewProj.transform(p);
                float px = (p.x / p.w * 0.5f + 0.5f) * snapW, py = (p.y / p.w * 0.5f + 0.5f) * snapH;
                float fx = px - Math.round(px), fy = py - Math.round(py);
                new Matrix4f().translation(-2f * fx / snapW, -2f * fy / snapH, 0f).mul(projA, projA);
                projA.mul(view, viewProj);
            }
            eye[0] = b.eyeX(); eye[1] = b.eyeY(); eye[2] = b.eyeZ();
            dir[0] = b.targetX() - b.eyeX(); dir[1] = b.targetY() - b.eyeY(); dir[2] = b.targetZ() - b.eyeZ();
            return;
        }
        // Dolly-zoom blend: treat both cameras as perspective (iso = long lens from far away),
        // then interpolate target, view direction, distance and field of view so the subject's
        // on-screen size changes smoothly instead of the matrices fighting each other.
        float[] pa = asPerspective(a), pb = asPerspective(b);
        float tx = lerp(a.targetX(), b.targetX(), t), ty = lerp(a.targetY(), b.targetY(), t), tz = lerp(a.targetZ(), b.targetZ(), t);
        float dx = lerp(pa[0], pb[0], t), dy = lerp(pa[1], pb[1], t), dz = lerp(pa[2], pb[2], t);
        float dl = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= dl; dy /= dl; dz /= dl;
        float dist = (float) Math.exp(lerp((float) Math.log(pa[3]), (float) Math.log(pb[3]), t));
        float fov = (float) Math.exp(lerp((float) Math.log(pa[4]), (float) Math.log(pb[4]), t));
        float near = Math.max(0.08f, dist * 0.05f);
        float far = dist + Math.max(a.far(), b.far());
        curFov = fov; curNear = near; curFar = far;
        projA.setPerspective((float) Math.toRadians(fov), aspect, near, far);
        view.setLookAt(tx + dx * dist, ty + dy * dist, tz + dz * dist, tx, ty, tz, 0f, 1f, 0f);
        projA.mul(view, viewProj);
        eye[0] = tx + dx * dist; eye[1] = ty + dy * dist; eye[2] = tz + dz * dist;
        dir[0] = -dx; dir[1] = -dy; dir[2] = -dz;
    }

    /** {dirX, dirY, dirZ (target->eye, unit), distance, fovYDeg} with iso converted to an equivalent long lens. */
    private static float[] asPerspective(CameraState c) {
        float dx = c.eyeX() - c.targetX(), dy = c.eyeY() - c.targetY(), dz = c.eyeZ() - c.targetZ();
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float fov, dist;
        if (c.ortho()) {
            fov = ISO_EQUIV_FOV;
            dist = c.orthoHalfHeight() / (float) Math.tan(Math.toRadians(fov * 0.5));
        } else {
            fov = c.fovYDeg();
            dist = len;
        }
        return new float[]{dx / len, dy / len, dz / len, dist, fov};
    }

    private static void projection(CameraState c, float aspect, Matrix4f out) {
        if (c.ortho()) {
            float hh = c.orthoHalfHeight();
            out.setOrtho(-hh * aspect, hh * aspect, -hh, hh, c.near(), c.far());
        } else {
            out.setPerspective((float) Math.toRadians(c.fovYDeg()), aspect, c.near(), c.far());
        }
    }

    // ------------------------------------------------------------------ static batch

    /** (Re)creates the world batch's vertex array: six attributes from staticVbo, every other one off. */
    private void buildStaticVao() {
        staticVao = glGenVertexArrays();
        glBindVertexArray(staticVao);
        glBindBuffer(GL_ARRAY_BUFFER, staticVbo);
        int stride = StaticBatch.STRIDE;   // 48 bytes: packed (see StaticBatch)
        int max = Math.max(8, Math.min(32, glGetInteger(org.lwjgl.opengl.GL20.GL_MAX_VERTEX_ATTRIBS)));
        for (int i = 0; i < max; i++) org.lwjgl.opengl.GL20.glDisableVertexAttribArray(i);
        glEnableVertexAttribArray(GlBackend.A_POS);
        glVertexAttribPointer(GlBackend.A_POS, 3, GL_FLOAT, false, stride, StaticBatch.OFF_POS);
        glEnableVertexAttribArray(GlBackend.A_NRM);
        glVertexAttribPointer(GlBackend.A_NRM, 3, GL_BYTE, true, stride, StaticBatch.OFF_NRM);
        glEnableVertexAttribArray(GlBackend.A_COL);
        glVertexAttribPointer(GlBackend.A_COL, 4, org.lwjgl.opengl.GL30.GL_HALF_FLOAT, false, stride, StaticBatch.OFF_COL);
        glEnableVertexAttribArray(GlBackend.A_LIGHT);
        glVertexAttribPointer(GlBackend.A_LIGHT, 4, org.lwjgl.opengl.GL30.GL_HALF_FLOAT, false, stride, StaticBatch.OFF_LIGHT);
        glEnableVertexAttribArray(GlBackend.A_UV);
        glVertexAttribPointer(GlBackend.A_UV, 2, GL_FLOAT, false, stride, StaticBatch.OFF_UV);
        glEnableVertexAttribArray(GlBackend.A_RECT);
        glVertexAttribPointer(GlBackend.A_RECT, 4, GL_UNSIGNED_SHORT, true, stride, StaticBatch.OFF_RECT);
        glBindVertexArray(0);
    }

    private int vaoChecks;

    /**
     * Binds the world batch's vertex array and makes sure it really is what Cairn set up: the VAO
     * bound, every enabled attribute reading from a buffer. Some NVIDIA drivers crashed in the first
     * world draw reading vertex data from address 0, which is what happens when an enabled
     * attribute has no buffer (the driver then reads "client memory"). If anything is off, the
     * state goes to console.txt once and the vertex array is rebuilt; if it still isn't right,
     * nothing is drawn (returns false) instead of crashing the game.
     * Checked for the first frames and after each world upload (the queries cost a little).
     */
    private int vaoFrames;

    private boolean bindStaticVao() {
        glBindVertexArray(staticVao);
        if (++vaoFrames % 240 == 0) vaoChecks = Math.max(vaoChecks, 1);   // and now and then, just in case
        if (vaoChecks <= 0) return true;
        vaoChecks--;
        String bad = staticVaoProblem();
        if (bad == null) return true;
        RenderStatus.log("world vertex array not as set up (" + bad + "): rebuilding it");
        buildStaticVao();
        glBindVertexArray(staticVao);
        String again = staticVaoProblem();
        if (again == null) return true;
        RenderStatus.log("world vertex array still wrong (" + again + "): the 3D world is not drawn this frame");
        glBindVertexArray(0);
        return false;
    }

    /** null when the bound VAO is staticVao with every enabled attribute on a buffer, else what's wrong. */
    private String staticVaoProblem() {
        while (glGetError() != GL_NO_ERROR) { if (++uploadErrors > 1_000_000) break; }
        int bound = glGetInteger(org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING);
        StringBuilder b = new StringBuilder();
        if (bound != staticVao) b.append("bound VAO ").append(bound).append(" instead of ").append(staticVao).append("; ");
        int max = Math.max(8, Math.min(32, glGetInteger(org.lwjgl.opengl.GL20.GL_MAX_VERTEX_ATTRIBS)));
        for (int i = 0; i < max; i++) {
            boolean on = org.lwjgl.opengl.GL20.glGetVertexAttribi(i, org.lwjgl.opengl.GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED) != 0;
            if (!on) continue;
            int buf = org.lwjgl.opengl.GL20.glGetVertexAttribi(i, org.lwjgl.opengl.GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
            boolean ours = i == GlBackend.A_POS || i == GlBackend.A_NRM || i == GlBackend.A_COL || i == GlBackend.A_LIGHT
                    || i == GlBackend.A_UV || i == GlBackend.A_RECT;
            if (buf == 0 || buf != staticVbo || !ours) b.append("attribute ").append(i).append(" on, buffer ").append(buf).append("; ");
        }
        int err = glGetError();
        if (err != GL_NO_ERROR) b.append("GL error 0x").append(Integer.toHexString(err)).append("; ");
        return b.length() == 0 ? null : b.toString();
    }

    /**
     * Uploads the world batch when it changed. GL_STATIC_DRAW keeps it in video memory: as
     * GL_DYNAMIC_DRAW the NVIDIA driver kept it in (pinned) system memory, and on a PC short of
     * memory that allocation failed silently and the next draw read from address 0 and crashed
     * the game. Now a failed upload is checked for: nothing is drawn from it, and the host is
     * asked for a smaller 3D world.
     */
    private void uploadStatics(StaticBatch b) {
        if (b.version == staticVersion && b == uploadedBatch) return;
        staticVersion = b.version;
        uploadedBatch = b;
        staticVertexCount = 0;
        if (b.vertexCount == 0) return;
        java.nio.ByteBuffer data = b.vertices;
        if (data == null) {
            // the CPU copy was let go after an earlier upload and the GPU copy is gone too
            // (window / context reset): the host builds the world again
            worldLost = true;
            RenderStatus.log("the 3D world has to be built again (its video memory copy was lost)");
            return;
        }
        for (int i = 0; i < 16 && glGetError() != GL_NO_ERROR; i++) { /* clear errors left by others */ }
        glBindBuffer(GL_ARRAY_BUFFER, staticVbo);
        java.nio.ByteBuffer up = data.duplicate().order(java.nio.ByteOrder.nativeOrder());
        up.position(0).limit(b.vertexCount * StaticBatch.STRIDE);
        glBufferData(GL_ARRAY_BUFFER, up, GL_STATIC_DRAW);
        int err = glGetError();
        long want = (long) b.vertexCount * StaticBatch.STRIDE;
        long got = org.lwjgl.opengl.GL15.glGetBufferParameteri(GL_ARRAY_BUFFER, org.lwjgl.opengl.GL15.GL_BUFFER_SIZE) & 0xFFFFFFFFL;
        int last = 0;
        for (StaticBatch.Section sec : b.sections) last = Math.max(last, sec.firstVertex() + sec.vertexCount());
        if (last > b.vertexCount) {
            RenderStatus.log("world batch parts reach vertex " + last + " of " + b.vertexCount + ": not drawn");
            return;
        }
        if (err != GL_NO_ERROR || got != want) {
            // drop the storage so nothing can read the half-made buffer, then ask for a smaller world
            glBufferData(GL_ARRAY_BUFFER, 0L, GL_STATIC_DRAW);
            while (glGetError() != GL_NO_ERROR) { if (++uploadErrors > 1_000_000) break; }
            memoryTrouble = true;
            RenderStatus.log("the 3D world (" + (want / (1024 * 1024)) + " MB) did not fit in memory (GL error 0x"
                    + Integer.toHexString(err) + ", got " + got + " bytes): not drawn this time, the 3D world radius is lowered");
            return;
        }
        staticVertexCount = b.vertexCount;
        vaoChecks = Math.max(vaoChecks, 3);
        uploadedBytes = want;
        // the GPU has it now: the Java copy is only dead weight (tens of MB on a big world)
        if (NativeWorld.wanted()) NativeWorld.upload(b);
        if (b.dropAfterUpload) b.vertices = null;
    }

    /** Set when the world must be rebuilt (its CPU copy was dropped and the GPU copy lost). */
    private static volatile boolean worldLost;
    /** Size of the uploaded world batch, bytes (for the memory readout). */
    private static volatile long uploadedBytes;

    public static long worldBytes() { return uploadedBytes; }

    /** Main thread: true once when the world has to be built again. */
    public static boolean takeWorldLost() {
        if (!worldLost) return false;
        worldLost = false;
        return true;
    }

    private final ChunkCuller culler = new ChunkCuller();
    /** The batch now in staticVbo (a new batch object is always uploaded, whatever its version). */
    private StaticBatch uploadedBatch;

    /** "n chunks drawn, n out of view, n hidden" for the debug readout. */
    public static volatile String cullStatus = "";

    private int uploadErrors;
    /** Set when the world batch couldn't be uploaded; the host lowers the radius and clears it. */
    private static volatile boolean memoryTrouble;

    /** Main thread: true once after a failed world upload. */
    public static boolean takeMemoryTrouble() {
        if (!memoryTrouble) return false;
        memoryTrouble = false;
        return true;
    }

    private boolean firstWorldDraw = true;

    /** The player (game x, y, level) for the trees' see-through circle. */
    private float seeX = Float.NaN, seeY, seeZ;
    private final org.joml.Vector4f seeTmp = new org.joml.Vector4f();
    private final int[] seeVp = new int[4];

    /** u_seeThrough: the player's chest on screen (pixels), its depth, and a circle about two tiles across. */
    private void seeThrough(ShaderProgram p) {
        if (!cairn.host.CairnSettings.flag("treeSeeThrough", true) || Float.isNaN(seeX)) { p.vec4("u_seeThrough", 0, 0, 0, 0); return; }
        glGetIntegerv(GL_VIEWPORT, seeVp);
        float H = cairn.view.CameraRig.LEVEL_HEIGHT;
        viewProj.transform(seeTmp.set(seeX, seeZ * H + 1.0f, seeY, 1f));
        if (seeTmp.w <= 0f) { p.vec4("u_seeThrough", 0, 0, 0, 0); return; }
        float nx = seeTmp.x / seeTmp.w, ny = seeTmp.y / seeTmp.w, nz = seeTmp.z / seeTmp.w;
        float px = seeVp[0] + (nx * 0.5f + 0.5f) * seeVp[2], py = seeVp[1] + (ny * 0.5f + 0.5f) * seeVp[3];
        viewProj.transform(seeTmp.set(seeX + 1.6f, seeZ * H + 1.0f, seeY - 1.6f, 1f));
        float ex = seeVp[0] + (seeTmp.x / seeTmp.w * 0.5f + 0.5f) * seeVp[2], ey = seeVp[1] + (seeTmp.y / seeTmp.w * 0.5f + 0.5f) * seeVp[3];
        float r = Math.max(40f, (float) Math.hypot(ex - px, ey - py));
        p.vec4("u_seeThrough", px, py, nz * 0.5f + 0.5f, r);
    }

    private void drawStatics(StaticBatch b, boolean smooth, boolean a2c, boolean detail, boolean footprint) {
        uploadStatics(b);
        if (staticVertexCount == 0) return;
        if (!bindStaticVao()) return;
        if (firstWorldDraw) {
            firstWorldDraw = false;
            RenderStatus.log("first world draw: " + staticVertexCount + " vertices in " + b.sections.size() + " parts, vertex array "
                    + staticVao + " / buffer " + staticVbo + " checked");
        }
        cur.f("u_a2c", a2c ? 1f : 0f);
        cur.f("u_detail", detail ? 1f : 0f);
        cur.vec4("u_weather", fWet, fSnow, cairn.view.CameraRig.LEVEL_HEIGHT, 1f);
        if (a2c) {
            // cut-out sprites (fences, leaves, wires) get smooth edges from the multisampling
            glEnable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
            glEnable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_ONE);
        }
        cur.vec4("u_baseColor", 1, 1, 1, 1);
        seeThrough(cur);
        cur.vec3("u_emissive", 0, 0, 0);
        cur.f("u_alphaCutoff", 0.5f);
        cur.f("u_texGamma", 1f);
        cur.vec4("u_arfSurface", 0.82f, 0f, 1f, 0f);
        cur.mat4("u_model", model.identity().get(m16));
        boolean lightGrid = lightGridOn();
        glBindVertexArray(staticVao);
        // Sprite planes (fences, billboards, roofs) are seen from both sides. Surfaces that carry
        // their own back face (floors with their undersides, the two faces of a wall) are culled,
        // so the hidden face never shows through the visible one.
        glDisable(GL_CULL_FACE);
        cullOn = false;
        resetSectionState();
        if (NativeWorld.wanted() && !occlusionCull && nativeWorldReady(b)) {
            // Phase 2a: Odin culls and multi-draws the world (room occlusion queries are not used here)
            NativeWorld.draw(viewProj, eye[0], eye[2], frustumCull, culler.hiddenRooms, (t, o) -> {
                if (t == 0) {
                    o[0] = ((GlBackend.GlTexture) assets.textureBinding(null, TextureChannel.ALBEDO)).id();
                    o[1] = 0; o[2] = 0; o[3] = 0;
                    return;
                }
                boolean own = cairn.render.gl.FileTextures.INSTANCE.owns(t);
                int copy = own || !smooth ? 0 : mips.copyOf(t);
                if (copy != 0) { o[0] = copy; o[1] = mips.sampler(); o[2] = Float.floatToIntBits(1f); o[3] = 0; }
                else {
                    o[0] = t; o[1] = own ? 0 : vanillaFrame ? crispSampler : tileSampler; o[2] = 0;
                    o[3] = Float.floatToIntBits(!own && footprint ? 1f : 0f);
                }
            }, cur.loc("u_premul"), cur.loc("u_ssaa"));
            cullStatus = NativeWorld.status();
        } else if (fastDraw && !occlusionCull) {
            long jt0 = System.nanoTime();
            // batched: one multi-draw per draw state across every visible chunk (on by default);
            // works with "Skip what's out of view" on or off
            culler.prepare(b);
            culler.drawBatched(viewProj, eye[0], eye[2], frustumCull, sec -> drawSection(sec, smooth, footprint), sec -> sectionState(sec, smooth, footprint));
            cullStatus = culler.status();
            javaDrawNs += System.nanoTime() - jt0;
            if (++javaDrawFrames % 300 == 0 && NativeCrowd.stats()) {
                RenderStatus.log(String.format("javaWorld: draw avg %.3f ms (300 frames); %s", javaDrawNs / 300 / 1e6, cullStatus));
                javaDrawNs = 0;
            }
        } else if (frustumCull) {
            culler.prepare(b);
            culler.draw(viewProj, eye[0], eye[1], eye[2], occlusionCull, sec -> drawSection(sec, smooth, footprint));
            cullStatus = culler.status();
        } else {
            for (StaticBatch.Section sec : b.sections) drawSection(sec, smooth, footprint);
            cullStatus = "all " + b.sections.size() + " pieces drawn, " + b.sections.size() + " draw calls";
        }
        glDisable(GL_POLYGON_OFFSET_FILL);
        glDisable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
        glDisable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_ONE);
        cur.f("u_a2c", 0f);
        cur.f("u_detail", 0f);
        cur.vec4("u_weather", fWet, fSnow, cairn.view.CameraRig.LEVEL_HEIGHT, 0f);
        cur.f("u_premul", 0f);
        cur.f("u_ssaa", 0f);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glEnable(GL_CULL_FACE);
        cur.f("u_texGamma", 0f);
        if (lightGrid) cur.f("u_lgOn", 0f);
        // Constant attributes for non-batch geometry: no uv rect clipping.
        glVertexAttrib4f(GlBackend.A_RECT, -1, -1, 2, 2);
    }

    // ------------------------------------------------------------------ light grid

    /** Texture unit of u_lightGrid (a 2D array sampler must never share unit 0 with u_albedo). */
    private static final int LIGHT_GRID_UNIT = 15;
    private int lightGridTex;
    private long lightGridVersion = -1;

    private static void lightGridUnit(ShaderProgram p) {
        int prev = glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
        glUseProgram(p.id);
        p.i("u_lightGrid", LIGHT_GRID_UNIT);
        p.f("u_lgOn", 0f);
        glUseProgram(prev);
    }

    /** Uploads the newest light grid and turns it on for the world draw; false = baked light only. */
    private boolean lightGridOn() {
        cairn.host.WorldScanner.LightGrid g = cairn.host.WorldScanner.lightGrid;
        if (g == null || !cairn.host.WorldScanner.lightGridOn()) return false;
        glActiveTexture(GL_TEXTURE0 + LIGHT_GRID_UNIT);
        if (lightGridTex == 0) lightGridTex = glGenTextures();
        glBindTexture(org.lwjgl.opengl.GL30.GL_TEXTURE_2D_ARRAY, lightGridTex);
        if (g.version() != lightGridVersion) {
            lightGridVersion = g.version();
            java.nio.FloatBuffer fb = org.lwjgl.system.MemoryUtil.memAllocFloat(g.rgb().length);
            fb.put(g.rgb()).flip();
            org.lwjgl.opengl.GL12.glTexImage3D(org.lwjgl.opengl.GL30.GL_TEXTURE_2D_ARRAY, 0, org.lwjgl.opengl.GL30.GL_RGB16F,
                    g.n(), g.n(), g.levels(), 0, GL_RGB, GL_FLOAT, fb);
            org.lwjgl.system.MemoryUtil.memFree(fb);
            int t = org.lwjgl.opengl.GL30.GL_TEXTURE_2D_ARRAY;
            glTexParameteri(t, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(t, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(t, GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            glTexParameteri(t, GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        }
        org.lwjgl.opengl.GL33.glBindSampler(LIGHT_GRID_UNIT, 0);
        glActiveTexture(GL_TEXTURE0);
        cur.i("u_lightGrid", LIGHT_GRID_UNIT);
        cur.vec4("u_lgArea", g.x0(), g.z0(), g.n(), g.zMin());
        cur.f("u_lgLevels", g.levels());
        cur.f("u_lgH", cairn.view.CameraRig.LEVEL_HEIGHT);
        cur.f("u_lgOn", 1f);
        return true;
    }

    private boolean cullOn, frustumCull = true, occlusionCull;
    private long javaDrawNs;
    private int javaDrawFrames;

    /** The batch is in Odin's hands; if its CPU copy is already gone, the world is built again. */
    private boolean nativeWorldReady(StaticBatch b) {
        if (NativeWorld.upload(b)) return true;
        if (b.vertices == null) worldLost = true;
        return false;
    }
    /** Batched multi-draw of the world (Performance, "Fast world drawing"; on by default). */
    private boolean fastDraw = true;

    // what the last section left bound, so unchanged state isn't sent again
    private int lastTex, lastSampler, lastLayer;
    private float lastPremul, lastSsaa;

    private void resetSectionState() {
        lastTex = lastSampler = lastLayer = Integer.MIN_VALUE;
        lastPremul = lastSsaa = Float.NaN;
    }

    private void drawSection(StaticBatch.Section sec, boolean smooth, boolean footprint) {
        sectionState(sec, smooth, footprint);
        glDrawArrays(GL_TRIANGLES, sec.firstVertex(), sec.vertexCount());
    }

    /** Sets the GL state a section draws with, skipping whatever is already set. */
    private void sectionState(StaticBatch.Section sec, boolean smooth, boolean footprint) {
        boolean culling = cullOn;
        if (sec.oneSided() != culling) {
            culling = cullOn = sec.oneSided();
            if (culling) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
        }
        if (sec.glTexture() == 0) {
            sampler(0);
            bindAlbedo(null);
            lastTex = Integer.MIN_VALUE;   // bindAlbedo binds on its own
        } else {
            // Game atlases: linear, clamped. Cairn's own files keep their mipmaps and wrap mode.
            boolean own = cairn.render.gl.FileTextures.INSTANCE.owns(sec.glTexture());
            int copy = own || !smooth ? 0 : mips.copyOf(sec.glTexture());
            if (copy != 0) {
                sampler(mips.sampler());
                texture(copy);
                premul(1f);
                ssaa(0f);
            } else {
                sampler(own ? 0 : vanillaFrame ? crispSampler : tileSampler);
                texture(sec.glTexture());
                premul(0f);
                // a game atlas without mipmaps: the shader filters minified pixels itself
                ssaa(!own && footprint ? 1f : 0f);
            }
        }
        // Decals (floor overlays, rugs, wallpaper) are pulled toward the camera by the depth
        // buffer's own resolution, so they stay on top of their surface at any distance.
        if (sec.layer() != lastLayer) {
            lastLayer = sec.layer();
            if (sec.layer() > 0) {
                glEnable(GL_POLYGON_OFFSET_FILL);
                glPolygonOffset(-1f * sec.layer(), -4f * sec.layer());
            } else {
                glDisable(GL_POLYGON_OFFSET_FILL);
            }
        }
    }

    private void sampler(int s) { if (s != lastSampler) { lastSampler = s; org.lwjgl.opengl.GL33.glBindSampler(0, s); } }
    private void texture(int t) { if (t != lastTex) { lastTex = t; glBindTexture(GL_TEXTURE_2D, t); } }
    private void premul(float v) { if (v != lastPremul) { lastPremul = v; cur.f("u_premul", v); } }
    private void ssaa(float v) { if (v != lastSsaa) { lastSsaa = v; cur.f("u_ssaa", v); } }

    // ------------------------------------------------------------------ sun shadows, lamps

    /** Draws the sun's shadow map when it is out of date (render thread, before the main pass). */
    private void sunShadows(FrameSnapshot s) {
        float sunUp = smooth(0.1f, 0.3f, s.sunDir[1]) * s.daylight;
        fShadow = s.shadowSize > 0 && sunUp > 0.01f && !shadows.failed() ? sunUp : 0f;
        if (fShadow <= 0f) return;
        ShaderProgram p = shadows.program();
        if (p == null) { fShadow = 0f; return; }
        float range = Math.min(s.shadowRange, s.statics.radius + 2f);
        if (!shadows.prepare(s.shadowSize, range, s.statics.centerX, s.statics.centerZ, s.sunDir, s.statics.version * 31 + tracked.size())) {
            if (shadows.texture() == 0) fShadow = 0f;
            return;
        }
        shadows.beginDraw();
        glUseProgram(p.id);
        p.mat4("u_lightViewProj", shadows.lightViewProj.get(m16));
        p.mat4("u_model", model.identity().get(m16));
        p.i("u_albedo", 0);
        glActiveTexture(GL_TEXTURE0);
        if (staticVertexCount > 0 && bindStaticVao()) {
            for (StaticBatch.Section sec : s.statics.sections) {
                if (sec.glTexture() == 0) {
                    org.lwjgl.opengl.GL33.glBindSampler(0, 0);
                    bindAlbedo(null);
                    p.f("u_alphaTest", 0f);
                } else {
                    boolean own = cairn.render.gl.FileTextures.INSTANCE.owns(sec.glTexture());
                    org.lwjgl.opengl.GL33.glBindSampler(0, own ? 0 : tileSampler);
                    glBindTexture(GL_TEXTURE_2D, sec.glTexture());
                    p.f("u_alphaTest", 1f);
                }
                glDrawArrays(GL_TRIANGLES, sec.firstVertex(), sec.vertexCount());
            }
        }
        // pack models cast too
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        bindAlbedo(null);
        p.f("u_alphaTest", 0f);
        glVertexAttrib4f(GlBackend.A_RECT, -1, -1, 2, 2);
        glVertexAttrib2f(GlBackend.A_UV, 0, 0);
        for (Tracked t : tracked.values()) {
            int lod = pickLod(t, dist(t.obj, s.statics));
            if (lod < 0) continue;
            GlBackend.GlMesh mesh = (GlBackend.GlMesh) assets.meshBinding(t.lods[lod]);
            ResourceStreamer.MeshInfo info = assets.meshInfo(t.lods[lod]);
            if (mesh == null || info == null) continue;
            BoundObject o = t.obj;
            model.translation(o.x(), o.y(), o.z()).rotateY((float) Math.toRadians(o.yawDeg())).scale(o.scale());
            p.mat4("u_model", model.get(m16));
            glBindVertexArray(mesh.vao());
            for (var sub : info.subMeshes()) glDrawElements(GL_TRIANGLES, sub.indexCount(), GL_UNSIGNED_INT, sub.firstIndex() * 4L);
        }
        glBindVertexArray(0);
        if (cairn.api.CairnNature.nature() != null) { natureFrame.set(s, view, projA, eye, shadows.lightViewProj, null, 0f); cairn.api.CairnNature.draw(natureFrame, true); }
        shadows.endDraw();
    }

    private void bindShadowMap() {
        glActiveTexture(GL_TEXTURE0 + WAVES_UNIT);
        glBindTexture(GL_TEXTURE_2D, wavesTex);
        glActiveTexture(GL_TEXTURE0 + SHADOW_UNIT);
        glBindTexture(GL_TEXTURE_2D, fShadow > 0f ? shadows.texture() : 0);
        org.lwjgl.opengl.GL33.glBindSampler(SHADOW_UNIT, 0);
        glActiveTexture(GL_TEXTURE0);
    }

    private void unbindShadowMap() {
        glActiveTexture(GL_TEXTURE0 + WAVES_UNIT);
        glBindTexture(GL_TEXTURE_2D, 0);
        glActiveTexture(GL_TEXTURE0 + SHADOW_UNIT);
        glBindTexture(GL_TEXTURE_2D, 0);
        glActiveTexture(GL_TEXTURE0);
    }

    /** Shadow and lamp uniforms for the frame's scene program. */
    private void frameLighting(FrameSnapshot s) {
        cur.i("u_shadowMap", SHADOW_UNIT);
        bindShadowMap();
        cur.mat4("u_shadowMat", shadows.shadowMat.get(m16));
        cur.vec4("u_shadow", fShadow, shadows.texelWorld, Math.max(1, s.shadowTaps), s.shadowSoftness);
        cur.vec3("u_shadowArea", shadows.centerX, shadows.centerZ, Math.max(1f, shadows.radius));
        cur.f("u_detail", 0f);
        cur.f("u_a2c", 0f);

        // the nearest lit lamps around the view
        int n = 0;
        StaticBatch b = s.statics;
        int limit = Math.min(MAX_LAMPS, Math.max(0, s.lampLimit));
        float cx = s.camTo.targetX(), cz = s.camTo.targetZ();
        for (int i = 0; i < b.lampCount && limit > 0; i++) {
            int o = i * StaticBatch.LAMP_STRIDE;
            float dx = b.lamps[o] - cx, dz = b.lamps[o + 2] - cz;
            float d = dx * dx + dz * dz;
            int at;
            if (n < limit) at = n++;
            else {
                at = -1;
                float worst = d;
                for (int k = 0; k < n; k++) if (lampDist[k] > worst) { worst = lampDist[k]; at = k; }
                if (at < 0) continue;
            }
            lampDist[at] = d;
            System.arraycopy(b.lamps, o, lampPos, at * 4, 4);
            lampCol[at * 4] = b.lamps[o + 4];
            lampCol[at * 4 + 1] = b.lamps[o + 5];
            lampCol[at * 4 + 2] = b.lamps[o + 6];
            lampCol[at * 4 + 3] = 0f;
        }
        cur.i("u_plCount", n);
        if (n > 0) {
            cur.vec4v("u_plPos", lampPos, n);
            cur.vec4v("u_plCol", lampCol, n);
        }
        // lamps carry the night; by day they only add a little indoors
        cur.f("u_plGain", n > 0 ? 1f - 0.8f * s.daylight : 0f);
        cur.f("u_bounce", cairn.host.CairnSettings.number("look.bounce", 0.6f, 0f, 1.5f));
        post.lamps(lampPos, lampCol, n, 1f - 0.8f * s.daylight);

        // light cones (flashlights, headlights) and the vehicles' small lights
        int ns = s.lightCones ? Math.min(FrameSnapshot.MAX_SPOTS, s.spotCount) : 0;
        for (int i = 0; i < ns; i++) {
            int o = i * FrameSnapshot.SPOT_STRIDE;
            System.arraycopy(s.spots, o, spPos, i * 4, 4);
            System.arraycopy(s.spots, o + 4, spDir, i * 4, 4);
            System.arraycopy(s.spots, o + 8, spCol, i * 4, 4);
        }
        cur.i("u_spCount", ns);
        if (ns > 0) {
            cur.vec4v("u_spPos", spPos, ns);
            cur.vec4v("u_spDir", spDir, ns);
            cur.vec4v("u_spCol", spCol, ns);
        }
        fWet = s.weatherFx ? Math.max(0f, Math.min(1f, s.wetness)) : 0f;
        fSnow = s.weatherFx ? Math.max(0f, Math.min(1f, s.snowCover)) : 0f;
        cur.vec4("u_weather", fWet, fSnow, cairn.view.CameraRig.LEVEL_HEIGHT, 0f);
        cur.vec3("u_eye", eye[0], eye[1], eye[2]);
    }

    /**
     * Soft shadows on the ground under characters and vehicles: a dark contact patch, and in
     * sunshine a longer patch cast away from the sun. The game draws these models itself, so they
     * aren't in the shadow map.
     */
    private void drawBlobs(FrameSnapshot s) {
        ActorList a = s.actors;
        if (blob == null || a.count == 0) return;
        glUseProgram(blob.id);
        blob.mat4("u_viewProj", viewProj.get(m16));
        blob.vec2("u_fogCenter", s.statics.centerX, s.statics.centerZ);
        blob.vec2("u_fog", s.fogStart, s.fogEnd);
        glBindVertexArray(quadVao);
        glEnable(GL_BLEND);
        org.lwjgl.opengl.GL14.glBlendFuncSeparate(GL_ZERO, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(-2f, -8f);

        // horizontal direction shadows fall, and how long they get per metre of height
        float hx = -s.sunDir[0], hz = -s.sunDir[2];
        float hl = (float) Math.sqrt(hx * hx + hz * hz);
        float per = hl / Math.max(0.15f, s.sunDir[1]);
        if (hl > 1e-4f) { hx /= hl; hz /= hl; }
        float sunUp = smooth(0.1f, 0.3f, s.sunDir[1]) * s.daylight;
        float castAngle = (float) Math.atan2(hx, hz);
        float expected = 0.22f + (0.95f - 0.22f) * s.daylight;
        for (int i = 0; i < a.count; i++) {
            if (i == a.self) continue;
            boolean car = a.kind[i] == ActorList.VEHICLE;
            float lum = 0.2126f * a.lr[i] + 0.7152f * a.lg[i] + 0.0722f * a.lb[i];
            float open = smooth(0.5f, 0.85f, lum / Math.max(expected, 0.2f));
            float y = a.y[i] + 0.012f;
            // contact patch
            blob.f("u_soft", car ? 0.55f : 0.25f);
            blob.f("u_strength", car ? 0.55f : 0.42f);
            if (car) model.translation(a.x[i], y, a.z[i]).rotateY(a.yaw[i]).scale(a.sx[i] * 1.12f, 1f, a.sz[i] * 1.06f);
            else model.translation(a.x[i], y, a.z[i]).scale(0.34f, 1f, 0.34f);
            blob.mat4("u_model", model.get(m16));
            glDrawArrays(GL_TRIANGLES, 0, 6);
            // cast shadow, outdoors in sunshine
            float k = sunUp * open * (fShadow > 0f ? 1f : 0.6f);
            if (k < 0.02f || hl < 1e-4f) continue;
            float len = Math.min(a.sy[i] * per, car ? 5f : 4f);
            if (len < 0.15f) continue;
            blob.f("u_soft", 0.35f);
            blob.f("u_strength", 0.38f * k);
            if (car) {
                float c = (float) Math.cos(a.yaw[i]), sn = (float) Math.sin(a.yaw[i]);
                // stretch the car's footprint along the shadow (in the car's own axes)
                float along = hx * sn + hz * c, across = hx * c - hz * sn;
                model.translation(a.x[i] + hx * len * 0.5f, y, a.z[i] + hz * len * 0.5f).rotateY(a.yaw[i])
                        .scale(a.sx[i] * 1.05f + Math.abs(across) * len * 0.5f, 1f, a.sz[i] * 1.05f + Math.abs(along) * len * 0.5f);
            } else {
                model.translation(a.x[i] + hx * len * 0.5f, y, a.z[i] + hz * len * 0.5f).rotateY(castAngle)
                        .scale(0.24f, 1f, len * 0.5f + 0.18f);
            }
            blob.mat4("u_model", model.get(m16));
            glDrawArrays(GL_TRIANGLES, 0, 6);
        }
        glDisable(GL_POLYGON_OFFSET_FILL);
        glDisable(GL_BLEND);
        glDepthMask(true);
        glEnable(GL_CULL_FACE);
        glBindVertexArray(0);
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
        return t * t * (3f - 2f * t);
    }

    // ------------------------------------------------------------------ pack models

    @SuppressWarnings("unchecked")
    private void syncTracked(StaticBatch b) {
        if (b.version == trackedVersion) return;
        trackedVersion = b.version;
        for (Tracked t : tracked.values()) t.seen = false;
        for (BoundObject o : b.bound) {
            Tracked t = tracked.get(o.hostId());
            if (t == null) {
                ModelDef def = assets.modelDef(o.model());
                if (def == null) continue;
                t = new Tracked();
                t.entity = nextEntity++;
                t.def = def;
                t.lods = new Handle[def.lods().size()];
                for (int i = 0; i < t.lods.length; i++) {
                    t.lods[i] = assets.mesh(def.lods().get(i).mesh());
                    assets.acquireMesh(t.lods[i], (int) dist(o, b));
                }
                swaps.track(t.entity, new SwapTarget(o.model(), o.sprite(), new int[0], o.hostId()));
                tracked.put(o.hostId(), t);
                gridCount = -1;      // the grid is made again
            }
            t.obj = o;
            t.seen = true;
        }
        for (Iterator<Tracked> it = tracked.values().iterator(); it.hasNext(); ) {
            Tracked t = it.next();
            if (t.seen) continue;
            release(t);
            it.remove();
            gridCount = -1;
        }
    }

    private void untrackAll() {
        shadows.invalidate();
        for (Tracked t : tracked.values()) release(t);
        tracked.clear();
        trackedVersion = -1;
        staticVersion = -1;
    }

    private void release(Tracked t) {
        swaps.untrack(t.entity);
        for (Handle<MeshDef> h : t.lods) assets.releaseMesh(h);
    }

    private final org.joml.FrustumIntersection trackedFrustum = new org.joml.FrustumIntersection();
    private void drawTracked(FrameSnapshot s) {
        glVertexAttrib4f(GlBackend.A_RECT, -1, -1, 2, 2);
        cur.f("u_texGamma", 0f);
        cur.vec4("u_arfSurface", 0.7f, 0f, 1f, 0.3f);
        if (tracked.isEmpty()) return;
        glVertexAttrib3f(GlBackend.A_COL, 1, 1, 1);
        // only what the camera can see: a big LOD distance holds thousands of these, nearly all off screen
        if (instancing && gpuDriven) { drawTrackedGpu(s); glEnable(GL_CULL_FACE); return; }
        if (frustumCull) trackedFrustum.set(viewProj, false);
        java.util.BitSet hiddenRooms = s.hiddenGroups;
        java.util.Map<Long, Integer> groupOf = s.statics == null ? java.util.Map.of() : s.statics.boundGroup;
        // copies of the same piece (mesh, look, detail level) are gathered and drawn together: one call each, the GPU
        // places every copy from a buffer of their places; the CPU no longer sets each one up and draws it alone
        for (InstGroup g : instGroups.values()) g.n = 0;
        if (instGroups.size() > 4000) instGroups.clear();     // a long way travelled: start the list again
        trackedFrame++;
        int all = tracked.size(), seenNow = 0;
        if (gridCount != tracked.size() || trackedFrame - gridFrame > 300) buildGrid();
        for (GridCell cell : grid.values()) {
          int inside = !frustumCull ? org.joml.FrustumIntersection.INSIDE
                  : (useGrid ? trackedFrustum.intersectAab(cell.x0 - 3f, cell.y0 - 1f, cell.z0 - 3f, cell.x0 + 19f, cell.y1 + 4f, cell.z0 + 19f) : org.joml.FrustumIntersection.INTERSECT);
          if (inside == org.joml.FrustumIntersection.OUTSIDE) continue;
          for (Tracked t : cell.items) {
            BoundObject o = t.obj;
            if (o == null) continue;
            if (inside != org.joml.FrustumIntersection.INSIDE) {
                float r = 2.5f * Math.max(1f, o.scale());
                if (!trackedFrustum.testSphere(o.x(), o.y() + 1f, o.z(), r)) continue;
            }
            if (hiddenRooms != null && !groupOf.isEmpty()) {
                if (t.cGroupOf != groupOf) { Integer gr = groupOf.get(o.hostId()); t.cGroup = gr == null ? -1 : gr; t.cGroupOf = groupOf; }
                if (t.cGroup >= 0 && hiddenRooms.get(t.cGroup)) continue;      // in a room nobody can see into
            }
            float d = dist(o, s.statics);
            // the detail level and what it draws with: worked out again every half second, or when the level changes
            int lod;
            GlBackend.GlMesh mesh; ResourceStreamer.MeshInfo info; OverrideSet set; int setId;
            boolean fresh = trackedFrame - t.cFrame < 30 && t.cLod >= 0 && t.cMesh != null
                    && d <= t.def.lods().get(t.cLod).maxDistance() && (t.cLod == 0 || d > t.def.lods().get(t.cLod - 1).maxDistance());
            if (fresh) { lod = t.cLod; mesh = t.cMesh; info = t.cInfo; set = t.cSet; setId = t.cSetId; }
            else {
                lod = pickLod(t, d);
                if (lod < 0) { t.cLod = -1; continue; }
                mesh = (GlBackend.GlMesh) assets.meshBinding(t.lods[lod]);
                info = assets.meshInfo(t.lods[lod]);
                setId = swaps.setOf(t.entity);
                set = swaps.set(setId);
                t.cLod = lod; t.cMesh = mesh; t.cInfo = info; t.cSet = set; t.cSetId = setId; t.cFrame = trackedFrame;
            }
            if (mesh == null || info == null || set == null) continue;
            seenNow++;
            if (instancing) {
                InstKey key = new InstKey(mesh, setId, lod, t.def);
                InstGroup g = instGroups.get(key);
                if (g == null) { g = new InstGroup(mesh, info, set, t.def.lods().get(lod)); instGroups.put(key, g); }
                g.add(model.translation(o.x(), o.y(), o.z()).rotateY((float) Math.toRadians(o.yawDeg())).scale(o.scale()), o.lr(), o.lg(), o.lb());
                continue;
            }

            model.translation(o.x(), o.y(), o.z()).rotateY((float) Math.toRadians(o.yawDeg())).scale(o.scale());
            cur.mat4("u_model", model.get(m16));
            glVertexAttrib3f(GlBackend.A_LIGHT, o.lr(), o.lg(), o.lb());
            glBindVertexArray(mesh.vao());
            ModelDef.LodLevel level = t.def.lods().get(lod);
            for (var sub : info.subMeshes()) {
                MaterialInstance mi = set.slot(level.modelSlot(sub.slot()));
                bindAlbedo(mi);
                float[] bc = mi.baseColor();
                cur.vec4("u_baseColor", bc[0], bc[1], bc[2], bc[3]);
                float[] em = mi.emissive();
                cur.vec3("u_emissive", em[0] * mi.emissiveStrength, em[1] * mi.emissiveStrength, em[2] * mi.emissiveStrength);
                cur.f("u_alphaCutoff", mi.alphaMode == AlphaMode.OPAQUE ? -1f : mi.alphaCutoff);
                cur.vec4("u_arfSurface", mi.roughness, mi.metallic, 1f, 0f);
                if (mi.doubleSided) glDisable(GL_CULL_FACE); else glEnable(GL_CULL_FACE);
                glDrawElements(GL_TRIANGLES, sub.indexCount(), GL_UNSIGNED_INT, sub.firstIndex() * 4L);
            }
        }
        }
        lastTrackedAll = all; lastTrackedSeen = seenNow;
        if (instancing && !instGroups.isEmpty()) drawInstanced();
        glEnable(GL_CULL_FACE);
    }

    // ---------------------------------------------------------------- instanced drawing (copies of a piece in one call)
    /** Off: the old way, one draw per piece (-Dcairn.instancing=false to compare). */
    private static final boolean instancing = !"false".equals(System.getProperty("cairn.instancing"));
    private record InstKey(GlBackend.GlMesh mesh, int setId, int lod, ModelDef def) {}
    private static final class InstGroup {
        final GlBackend.GlMesh mesh; final ResourceStreamer.MeshInfo info; final OverrideSet set; final ModelDef.LodLevel level;
        float[] data = new float[19 * 8]; int n;
        /** Per sub-mesh: its texture, and {base r g b a, emissive r g b, alpha cutoff, roughness, metallic, double-sided}. */
        int[] tex; float[][] mat; int matFrame = -100000;
        InstGroup(GlBackend.GlMesh mesh, ResourceStreamer.MeshInfo info, OverrideSet set, ModelDef.LodLevel level) { this.mesh = mesh; this.info = info; this.set = set; this.level = level; }
        void add(org.joml.Matrix4f m, float lr, float lg, float lb) {
            if ((n + 1) * 19 > data.length) data = java.util.Arrays.copyOf(data, data.length * 2);
            m.get(data, n * 19);
            data[n * 19 + 16] = lr; data[n * 19 + 17] = lg; data[n * 19 + 18] = lb;
            n++;
        }
    }
    private final java.util.HashMap<InstKey, InstGroup> instGroups = new java.util.HashMap<>();
    private int instVbo;
    private java.nio.FloatBuffer instBuf;
    public static int lastInstDraws, lastInstPieces;

    // ---------------------------------------------------------------- GPU-driven pieces
    /** The pieces' places live on the GPU and are refreshed a slice at a time; every frame the CPU only issues one draw
     *  per group and the GPU leaves out what's off screen (-Dcairn.gpuDriven=false for the per-frame CPU way). */
    private static final boolean gpuDriven = "true".equals(System.getProperty("cairn.gpuDriven"));
    private final java.util.ArrayList<Tracked> scanList = new java.util.ArrayList<>();
    private int scanPos;
    private java.util.HashMap<InstKey, InstGroup> backGroups = new java.util.HashMap<>(), frontGroups = new java.util.HashMap<>();
    private final java.util.IdentityHashMap<InstGroup, Long> frontBase = new java.util.IdentityHashMap<>();
    private int frontVbo;

    private void drawTrackedGpu(FrameSnapshot s) {
        // a whole pass over the pieces is done: its groups become what's drawn, sent to the GPU once
        if (scanPos >= scanList.size()) {
            if (!scanList.isEmpty()) publish();
            scanList.clear();
            scanList.addAll(tracked.values());
            scanPos = 0;
        }
        // this frame's slice: an eighth of the pieces (a full refresh every 8 frames)
        int end = Math.min(scanList.size(), scanPos + Math.max(400, scanList.size() / 8 + 1));
        for (; scanPos < end; scanPos++) {
            Tracked t = scanList.get(scanPos);
            BoundObject o = t.obj;
            if (o == null || tracked.get(o.hostId()) != t) continue;      // gone since the pass began
            float d = dist(o, s.statics);
            int lod;
            GlBackend.GlMesh mesh; ResourceStreamer.MeshInfo info; OverrideSet set; int setId;
            boolean fresh = t.cLod >= 0 && t.cMesh != null && trackedFrame - t.cFrame < 240
                    && d <= t.def.lods().get(t.cLod).maxDistance() && (t.cLod == 0 || d > t.def.lods().get(t.cLod - 1).maxDistance());
            if (fresh) { lod = t.cLod; mesh = t.cMesh; info = t.cInfo; set = t.cSet; setId = t.cSetId; }
            else {
                lod = pickLod(t, d);
                if (lod < 0) { t.cLod = -1; continue; }
                mesh = (GlBackend.GlMesh) assets.meshBinding(t.lods[lod]);
                info = assets.meshInfo(t.lods[lod]);
                setId = swaps.setOf(t.entity);
                set = swaps.set(setId);
                t.cLod = lod; t.cMesh = mesh; t.cInfo = info; t.cSet = set; t.cSetId = setId; t.cFrame = trackedFrame;
            }
            if (mesh == null || info == null || set == null) continue;
            InstKey key = new InstKey(mesh, setId, lod, t.def);
            InstGroup g = backGroups.get(key);
            if (g == null) { g = new InstGroup(mesh, info, set, t.def.lods().get(lod)); backGroups.put(key, g); }
            g.add(model.translation(o.x(), o.y(), o.z()).rotateY((float) Math.toRadians(o.yawDeg())).scale(o.scale()), o.lr(), o.lg(), o.lb());
        }
        trackedFrame++;
        // draw what's on the GPU: one call per group, nothing uploaded
        if (frontGroups.isEmpty() || frontVbo == 0) return;
        org.lwjgl.opengl.GL20.glVertexAttrib4f(GlBackend.A_LIGHT, 1f, 1f, 1f, 1f);
        int draws = 0, pieces = 0;
        cur.f("u_instanced", 1f);
        for (InstGroup g : frontGroups.values()) {
            Long base = frontBase.get(g);
            if (base == null || g.n == 0) continue;
            glBindVertexArray(g.mesh.vao());
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, frontVbo);
            for (int c = 0; c < 4; c++) {
                int a = GlBackend.A_I0 + c;
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(a);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(a, 4, GL_FLOAT, false, 19 * 4, base + c * 16L);
                org.lwjgl.opengl.GL33.glVertexAttribDivisor(a, 1);
            }
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(GlBackend.A_ILIGHT);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(GlBackend.A_ILIGHT, 3, GL_FLOAT, false, 19 * 4, base + 64L);
            org.lwjgl.opengl.GL33.glVertexAttribDivisor(GlBackend.A_ILIGHT, 1);
            for (var sub : g.info.subMeshes()) {
                MaterialInstance mi = g.set.slot(g.level.modelSlot(sub.slot()));
                bindAlbedo(mi);
                float[] bc = mi.baseColor();
                cur.vec4("u_baseColor", bc[0], bc[1], bc[2], bc[3]);
                float[] em = mi.emissive();
                cur.vec3("u_emissive", em[0] * mi.emissiveStrength, em[1] * mi.emissiveStrength, em[2] * mi.emissiveStrength);
                cur.f("u_alphaCutoff", mi.alphaMode == AlphaMode.OPAQUE ? -1f : mi.alphaCutoff);
                cur.vec4("u_arfSurface", mi.roughness, mi.metallic, 1f, 0f);
                if (mi.doubleSided) glDisable(GL_CULL_FACE); else glEnable(GL_CULL_FACE);
                org.lwjgl.opengl.GL31.glDrawElementsInstanced(GL_TRIANGLES, sub.indexCount(), GL_UNSIGNED_INT, sub.firstIndex() * 4L, g.n);
                draws++;
            }
            pieces += g.n;
            for (int c = 0; c < 5; c++) org.lwjgl.opengl.GL20.glDisableVertexAttribArray(GlBackend.A_I0 + c);
        }
        cur.f("u_instanced", 0f);
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, 0);
        lastInstDraws = draws; lastInstPieces = pieces; lastTrackedAll = tracked.size(); lastTrackedSeen = pieces;
    }

    /** A finished pass: its groups go to the GPU in one buffer, and become the ones drawn until the next pass ends. */
    private void publish() {
        java.util.HashMap<InstKey, InstGroup> done = backGroups;
        backGroups = frontGroups;
        for (InstGroup g : backGroups.values()) g.n = 0;
        backGroups.clear();
        frontGroups = done;
        int total = 0;
        for (InstGroup g : frontGroups.values()) total += g.n * 19;
        if (frontVbo == 0) frontVbo = org.lwjgl.opengl.GL15.glGenBuffers();
        if (instBuf == null || instBuf.capacity() < total) instBuf = org.lwjgl.BufferUtils.createFloatBuffer(Math.max(total * 2, 19 * 4096));
        instBuf.clear();
        frontBase.clear();
        long at = 0;
        for (InstGroup g : frontGroups.values()) {
            frontBase.put(g, at * 4L);
            instBuf.put(g.data, 0, g.n * 19);
            at += (long) g.n * 19;
        }
        instBuf.flip();
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, frontVbo);
        org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, instBuf, org.lwjgl.opengl.GL15.GL_DYNAMIC_DRAW);
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, 0);
    }

    private void drawInstanced() {
        if (instVbo == 0) instVbo = org.lwjgl.opengl.GL15.glGenBuffers();
        org.lwjgl.opengl.GL20.glVertexAttrib4f(GlBackend.A_LIGHT, 1f, 1f, 1f, 1f);    // the material tag (w) for whole pieces: plain
        int draws = 0, pieces = 0, total = 0;
        for (InstGroup g : instGroups.values()) total += g.n * 19;
        // the shader's places, once a frame (not looked up by name for every draw)
        int uBase = cur.loc("u_baseColor"), uEm = cur.loc("u_emissive"), uCut = cur.loc("u_alphaCutoff"), uSurf = cur.loc("u_arfSurface");
        if (instBuf == null || instBuf.capacity() < total) instBuf = org.lwjgl.BufferUtils.createFloatBuffer(Math.max(total * 2, 19 * 2048));
        instBuf.clear();
        for (InstGroup g : instGroups.values()) instBuf.put(g.data, 0, g.n * 19);
        instBuf.flip();
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, instVbo);
        org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, instBuf, org.lwjgl.opengl.GL15.GL_STREAM_DRAW);
        long at = 0;
        for (InstGroup g : instGroups.values()) {
            if (g.n == 0) continue;
            long base = at * 4L;
            at += (long) g.n * 19;
            glBindVertexArray(g.mesh.vao());
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, instVbo);
            for (int c = 0; c < 4; c++) {
                int a = GlBackend.A_I0 + c;
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(a);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(a, 4, GL_FLOAT, false, 19 * 4, base + c * 16L);
                org.lwjgl.opengl.GL33.glVertexAttribDivisor(a, 1);
            }
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(GlBackend.A_ILIGHT);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(GlBackend.A_ILIGHT, 3, GL_FLOAT, false, 19 * 4, base + 64L);
            org.lwjgl.opengl.GL33.glVertexAttribDivisor(GlBackend.A_ILIGHT, 1);
            cur.f("u_instanced", 1f);
            var subs = g.info.subMeshes();
            if (g.tex == null || g.tex.length != subs.size() || trackedFrame - g.matFrame > 120) {
                // the materials: again every couple of seconds, so a texture that streams in later is picked up
                g.tex = new int[subs.size()]; g.mat = new float[subs.size()][];
                int i = 0;
                for (var sub : subs) {
                    MaterialInstance mi = g.set.slot(g.level.modelSlot(sub.slot()));
                    Object tx = assets.textureBinding(mi == null ? null : mi.texture(TextureChannel.ALBEDO), TextureChannel.ALBEDO);
                    g.tex[i] = ((GlBackend.GlTexture) tx).id();
                    float[] bc = mi.baseColor(), em = mi.emissive();
                    g.mat[i] = new float[]{bc[0], bc[1], bc[2], bc[3], em[0] * mi.emissiveStrength, em[1] * mi.emissiveStrength, em[2] * mi.emissiveStrength,
                            mi.alphaMode == AlphaMode.OPAQUE ? -1f : mi.alphaCutoff, mi.roughness, mi.metallic, mi.doubleSided ? 1f : 0f};
                    i++;
                }
                g.matFrame = trackedFrame;
            }
            int i = 0;
            for (var sub : subs) {
                float[] m = g.mat[i];
                glBindTexture(GL_TEXTURE_2D, g.tex[i]);
                org.lwjgl.opengl.GL20.glUniform4f(uBase, m[0], m[1], m[2], m[3]);
                org.lwjgl.opengl.GL20.glUniform3f(uEm, m[4], m[5], m[6]);
                org.lwjgl.opengl.GL20.glUniform1f(uCut, m[7]);
                org.lwjgl.opengl.GL20.glUniform4f(uSurf, m[8], m[9], 1f, 0f);
                if (m[10] > 0.5f) glDisable(GL_CULL_FACE); else glEnable(GL_CULL_FACE);
                org.lwjgl.opengl.GL31.glDrawElementsInstanced(GL_TRIANGLES, sub.indexCount(), GL_UNSIGNED_INT, sub.firstIndex() * 4L, g.n);
                draws++; i++;
            }
            pieces += g.n;
            for (int c = 0; c < 5; c++) org.lwjgl.opengl.GL20.glDisableVertexAttribArray(GlBackend.A_I0 + c);
            g.n = 0;
        }
        cur.f("u_instanced", 0f);
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, 0);
        lastInstDraws = draws; lastInstPieces = pieces;
    }

    /** Most detailed LOD in range whose mesh is resident; falls back to any resident lower LOD. */
    private int pickLod(Tracked t, float d) {
        int want = -1;
        for (int i = 0; i < t.lods.length; i++) {
            if (d <= t.def.lods().get(i).maxDistance()) { want = i; break; }
        }
        if (want < 0) return -1;
        for (int i = want; i < t.lods.length; i++) {
            if (assets.state(t.lods[i]) == LoadState.READY) return i;
        }
        for (int i = want - 1; i >= 0; i--) {
            if (assets.state(t.lods[i]) == LoadState.READY) return i;
        }
        return -1;
    }

    private void bindAlbedo(MaterialInstance mi) {
        Object tex = assets.textureBinding(mi == null ? null : mi.texture(TextureChannel.ALBEDO), TextureChannel.ALBEDO);
        glBindTexture(GL_TEXTURE_2D, ((GlBackend.GlTexture) tex).id());
    }

    // ------------------------------------------------------------------ actors

    private void drawActors(ActorList a, boolean gameModels) {
        if (a.count == 0) return;
        // 1.46: while the game draws its own models, a character or car it did not draw is one it hides (out of
        // sight, in the fog, not loaded yet): Cairn draws nothing there either. The coloured boxes that stood in
        // for them ("green blocks" zombies, red block cars) only come back with option "standIns".
        if (gameModels && !cairn.host.CairnSettings.flag("standIns", false)) return;
        glVertexAttrib4f(GlBackend.A_RECT, -1, -1, 2, 2);
        cur.f("u_texGamma", 0f);
        bindAlbedo(null);
        cur.vec3("u_emissive", 0, 0, 0);
        cur.f("u_alphaCutoff", -1f);
        cur.vec4("u_baseColor", 1, 1, 1, 1);
        glVertexAttrib2f(GlBackend.A_UV, 0, 0);
        glBindVertexArray(cubeVao);
        for (int i = 0; i < a.count; i++) {
            if (i == a.self) continue;
            if (NativeCrowd.nativeActor(a, i)) continue;   // the Odin renderer draws it
            // the game drew this one as its real model
            if (gameModels && ModelPass.wasDrawnNear(a.x[i], a.z[i], a.kind[i] == ActorList.VEHICLE ? 1.2f : 0.35f)) continue;
            glVertexAttrib3f(GlBackend.A_LIGHT, a.lr[i], a.lg[i], a.lb[i]);
            if (a.kind[i] == ActorList.VEHICLE) {
                // body + cabin
                part(a, i, 0, 0, 0, a.sx[i], a.sy[i] * 0.55f, a.sz[i], 1f);
                part(a, i, 0, a.sy[i] * 0.55f, -a.sz[i] * 0.1f, a.sx[i] * 0.85f, a.sy[i] * 0.42f, a.sz[i] * 0.5f, 0.75f);
            } else {
                // body + head (head slightly forward so facing reads at a glance)
                part(a, i, 0, 0, 0, a.sx[i], a.sy[i] * 0.84f, a.sz[i], 1f);
                part(a, i, 0, a.sy[i] * 0.86f, 0.03f, 0.12f, a.sy[i] * 0.14f, 0.12f, 1.12f);
            }
        }
    }

    /** Doors swinging open or shut (DoorSwings): a slab turned about its hinge, one box each. */
    private void drawDoors(FrameSnapshot s) {
        if (s.doorCount == 0) return;
        glVertexAttrib4f(GlBackend.A_RECT, -1, -1, 2, 2);
        cur.f("u_texGamma", 0f);
        bindAlbedo(null);
        cur.vec3("u_emissive", 0, 0, 0);
        cur.f("u_alphaCutoff", -1f);
        cur.vec4("u_baseColor", 1, 1, 1, 1);
        glVertexAttrib2f(GlBackend.A_UV, 0, 0);
        glBindVertexArray(cubeVao);
        float[] d = s.doors;
        for (int i = 0; i < s.doorCount; i++) {
            int o = i * FrameSnapshot.DOOR_STRIDE;
            glVertexAttrib3f(GlBackend.A_LIGHT, d[o + 11], d[o + 12], d[o + 13]);
            glVertexAttrib3f(GlBackend.A_COL, d[o + 8], d[o + 9], d[o + 10]);
            float yaw = (float) Math.atan2(-d[o + 4], d[o + 3]);
            float half = d[o + 5] * 0.5f;
            model.translation(d[o], d[o + 1], d[o + 2]).rotateY(yaw).translate(half, 0, 0).scale(half, d[o + 6], d[o + 7]);
            cur.mat4("u_model", model.get(m16));
            glDrawArrays(GL_TRIANGLES, 0, cubeVertexCount);
            // raised panels on both faces (two tall, two short, like the game's panel doors), a shade darker, so the
            // moving slab reads as the same door the game shows once it has arrived
            glVertexAttrib3f(GlBackend.A_COL, d[o + 8] * 0.86f, d[o + 9] * 0.86f, d[o + 10] * 0.86f);
            float pw = d[o + 5] * 0.19f, ph = d[o + 6];
            for (int col = 0; col < 2; col++) {
                float px = d[o + 5] * (col == 0 ? 0.27f : 0.71f);
                for (int row = 0; row < 2; row++) {
                    float py = row == 0 ? ph * 0.08f : ph * 0.53f, hh = row == 0 ? ph * 0.38f : ph * 0.39f;
                    model.translation(d[o], d[o + 1], d[o + 2]).rotateY(yaw).translate(px, py, 0).scale(pw, hh, d[o + 7] + 0.008f);
                    cur.mat4("u_model", model.get(m16));
                    glDrawArrays(GL_TRIANGLES, 0, cubeVertexCount);
                }
            }
            // the handle, near the free end at hand height
            glVertexAttrib3f(GlBackend.A_COL, 0.74f, 0.63f, 0.34f);
            model.translation(d[o], d[o + 1], d[o + 2]).rotateY(yaw).translate(d[o + 5] - 0.11f, d[o + 6] * 0.46f, 0).scale(0.028f, 0.056f, d[o + 7] + 0.045f);
            cur.mat4("u_model", model.get(m16));
            glDrawArrays(GL_TRIANGLES, 0, cubeVertexCount);
        }
    }

    private void part(ActorList a, int i, float ox, float oy, float oz, float hx, float h, float hz, float shade) {
        glVertexAttrib3f(GlBackend.A_COL, Math.min(1, a.r[i] * shade), Math.min(1, a.g[i] * shade), Math.min(1, a.b[i] * shade));
        model.translation(a.x[i], a.y[i], a.z[i]).rotateY(a.yaw[i]).translate(ox, oy, oz).scale(hx, h, hz);
        cur.mat4("u_model", model.get(m16));
        glDrawArrays(GL_TRIANGLES, 0, cubeVertexCount);
    }

    /** Cube spanning x,z in [-1,1] and y in [0,1]; position + normal per vertex, CCW outward. */
    private static float[] unitCube() {
        float[][] faces = {
                // normal, then 4 corners CCW seen from outside
                {0, 1, 0, -1, 1, -1, -1, 1, 1, 1, 1, 1, 1, 1, -1},
                {0, -1, 0, -1, 0, -1, 1, 0, -1, 1, 0, 1, -1, 0, 1},
                {1, 0, 0, 1, 0, -1, 1, 1, -1, 1, 1, 1, 1, 0, 1},
                {-1, 0, 0, -1, 0, -1, -1, 0, 1, -1, 1, 1, -1, 1, -1},
                {0, 0, 1, -1, 0, 1, 1, 0, 1, 1, 1, 1, -1, 1, 1},
                {0, 0, -1, -1, 0, -1, -1, 1, -1, 1, 1, -1, 1, 0, -1},
        };
        float[] out = new float[6 * 6 * 6];
        int o = 0;
        int[] order = {0, 1, 2, 0, 2, 3};
        for (float[] f : faces) {
            for (int k : order) {
                out[o++] = f[3 + k * 3]; out[o++] = f[4 + k * 3]; out[o++] = f[5 + k * 3];
                out[o++] = f[0]; out[o++] = f[1]; out[o++] = f[2];
            }
        }
        return out;
    }

    private static float dist(BoundObject o, StaticBatch b) {
        float dx = o.x() - b.centerX, dz = o.z() - b.centerZ;
        return (float) Math.sqrt(dx * dx + dz * dz);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    /** Set -Dcairn.glcheck=true to log the first GL error with its location (development only). */
    private static final boolean GL_CHECK = Boolean.getBoolean("cairn.glcheck");

    private static void probe(String where) {
        if (!GL_CHECK) return;
        int e = glGetError();
        if (e != GL_NO_ERROR) RenderStatus.log("GL error 0x" + Integer.toHexString(e) + " at " + where);
    }

    private static float gamma(float c) { return (float) Math.pow(Math.max(0, c), 1 / 2.2); }
}
