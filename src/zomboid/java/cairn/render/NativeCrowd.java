package cairn.render;

import cairn.frame.ActorList;
import cairn.frame.FrameSnapshot;
import cairn.host.CairnHost;
import cairn.host.CairnSettings;
import cairn.render.crowd.HordeLayout;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.io.File;
import java.nio.FloatBuffer;
import java.util.function.Consumer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING;
import static org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM;
import static org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING;
import static org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING;

/**
 * The crowd renderer ("Odin" in the menus, after the native prototype it was ported from): GPU-skinned zombies,
 * dressed in the game's own outfits, drawn inside the game's GL frame by cairn.render.crowd.CrowdRenderer
 * (Java + LWJGL, OpenGL 4.3; no native code, so the mod can ship on the Workshop).
 *
 * Setting "nativeCrowd": 0 off (default), 1 the crowd renderer, 2 the same count through the mod's
 * Java stand-in path (one draw per body part per person) for comparison.
 * "nativeCrowdCount": how many (default 2000).
 */
public final class NativeCrowd {
    private NativeCrowd() {}

    private static final cairn.render.crowd.CrowdRenderer renderer = new cairn.render.crowd.CrowdRenderer();

    private static int state;   // 0 untried, 1 ready, -1 failed
    private static FloatBuffer mat;
    private static final ActorList javaCrowd = new ActorList();
    private static int javaCount = -1;
    private static float jcx = Float.NaN, jcz;
    private static long sumNs, maxNs;
    private static int frames, lastMode;
    private static final int[] before = new int[STATE_N()], after = new int[STATE_N()];
    private static int stateChecks, stateBad;

    private static int STATE_N() { return 12; }

    private static FloatBuffer inst;
    private static volatile boolean zombiesLive;
    private static long zLastNs, zSumNs, zMaxNs;
    private static int zFrames, zCount;

    /** Setting "nativeZombies" (default off): the game's real zombies drawn by the Odin DLL. */
    public static boolean zombiesWanted() {
        return CairnSettings.flag("nativeZombies", true) && state >= 0
                && CairnHost.mode() != cairn.view.ViewMode.OFF && !RenderStatus.isDisabled();
    }

    /**
     * Which real zombies Odin draws: all of them with the setting odinZombiesAll; otherwise those more than
     * odinZombieNear tiles (8) from the player, or on another floor, and hunting nobody. The rest keep the game's
     * own model: their real outfit, attack and hit animations.
     */
    public static boolean odinZombie(zombie.characters.IsoZombie z) {
        if (CairnSettings.flag("odinZombiesAll", false)) return true;
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[0];
        if (p == null || z.getTarget() != null) return false;
        float near = CairnSettings.number("odinZombieNear", 8f, 0f, 60f);
        float dx = z.getX() - p.getX(), dy = z.getY() - p.getY();
        return dx * dx + dy * dy > near * near || Math.abs(z.getZ() - p.getZ()) > 1.5f;
    }

    /** IsoZombie.render entry (main thread): skip the game's model for the zombies Odin draws. */
    public static boolean skipGameZombies(Object z) {
        return zombiesLive && z instanceof zombie.characters.IsoZombie iz && zombiesWanted() && odinZombie(iz);
    }

    /**
     * Main thread: a zombie Odin draws, more than 8 tiles from the player and hunting nobody, may skip the game's
     * skeleton animation (setting zombieAnimSkip, on). Close or hunting zombies keep it: their attacks run on it.
     */
    public static boolean animSkippable(Object o) {
        if (!zombiesLive || !(o instanceof zombie.characters.IsoZombie z)) return false;
        if (!CairnSettings.flag("zombieAnimSkip", true)) return false;
        return z.getTarget() == null && odinZombie(z);
    }

    /** For the Java stand-ins: this actor is Odin's. */
    static boolean nativeActor(ActorList a, int i) { return zombiesLive && a.anim[i] >= 0f; }

    /** The real zombies in this frame's snapshot, one instanced draw. */
    public static void drawZombies(FrameSnapshot s, Matrix4f viewProj) {
        if (!zombiesWanted() || !load()) { zombiesLive = false; return; }
        ActorList a = s.actors;
        int n = 0;
        for (int i = 0; i < a.count; i++) if (a.anim[i] >= 0f) n++;
        if (inst == null || inst.capacity() < n * 8) {
            if (inst != null) MemoryUtil.memFree(inst);
            inst = MemoryUtil.memAllocFloat(Math.max(1024, n * 16));
        }
        inst.clear();
        for (int i = 0; i < a.count; i++) {
            if (a.anim[i] < 0f) continue;
            inst.put(a.x[i]).put(a.y[i]).put(a.z[i]).put(a.yaw[i])
                .put(a.lr[i]).put(a.lg[i]).put(a.lb[i]).put(a.anim[i]);
        }
        long t0 = System.nanoTime();
        if (n > 0) {
            viewProj.get(mat);
            renderer.render(mat, n, s.time, 0, 0, 0, 1, inst, HordeLayout.Params.fixed());
        }
        long dt = System.nanoTime() - t0;
        zombiesLive = true;
        zSumNs += dt; zMaxNs = Math.max(zMaxNs, dt); zCount = n;
        if (++zFrames % 300 == 0 && stats()) {
            CairnHost.log(String.format("nativeZombies: n=%d call avg %.3f ms max %.3f ms (300 frames)", zCount, zSumNs / 300 / 1e6, zMaxNs / 1e6));
            zSumNs = zMaxNs = 0;
        }
    }

    /** The Cairn menu's Odin horde (World > Zombie horde): a count, 0 = off. */
    static int horde() { return Math.round(CairnSettings.number("odinHorde", 0, 0, 100000)); }

    public static int mode() {
        int m = Math.round(CairnSettings.number("nativeCrowd", 0, 0, 2));
        return m != 0 ? m : horde() > 0 ? 1 : 0;
    }

    // the horde stays where it was put; it moves along once you are 40 tiles away
    private static float ax = Float.NaN, ay, az;

    private static int lib;   // 0 untried, 1 loaded, -1 failed

    /** For other packages: the DLL is loaded (or loads now). */
    public static boolean libraryReady() { return library(); }

    /** Timing lines in the log: only with the setting nativeStats or in a dev-bridge test run. */
    public static boolean stats() { return CairnSettings.flag("nativeStats", cairn.host.DevBridge.wanted()); }

    /** The master switch for everything drawn by cairn_gl.dll (setting odin, on). */
    public static boolean odinOn() { return CairnSettings.flag("odin", true); }

    /**
     * Crash guard: a marker file exists while the DLL is in use and is removed when the game closes normally.
     * Found at start, the game crashed while Odin was in use last time: Odin stays off (setting odin = false,
     * a notice in the Cairn menu) until it is switched on again.
     */
    private static boolean crashGuard() {
        try {
            File dir = new File(zombie.ZomboidFileSystem.instance.getCacheDir(), "cairn");
            dir.mkdirs();
            File marker = new File(dir, "native.running");
            if (marker.isFile()) {
                marker.delete();
                CairnSettings.setFlag("odin", false);
                CairnSettings.setFlag("odinCrashed", true);
                CairnHost.log("native: the game did not close normally last time while Cairn's Odin renderer was on; it is switched off (Cairn menu > World > Odin renderer)");
                return false;
            }
            java.nio.file.Files.writeString(marker.toPath(), "crowd renderer in use");
            Runtime.getRuntime().addShutdownHook(new Thread(marker::delete, "cairn-native-marker"));
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    /** The crowd renderer can run: switched on, OpenGL 4.3 (compute shaders), crash guard clear. */
    static boolean library() {
        if (lib != 0) return lib > 0 && odinOn();
        if (!odinOn()) return false;
        lib = -1;
        if (!crashGuard()) return false;
        try {
            org.lwjgl.opengl.GLCapabilities caps = org.lwjgl.opengl.GL.getCapabilities();
            if (caps == null || !caps.OpenGL43) { CairnHost.log("crowd renderer: needs OpenGL 4.3; the old drawing is used"); return false; }
        } catch (Throwable t) {
            CairnHost.log("crowd renderer: no OpenGL capabilities here (" + t + ")");
            return false;
        }
        lib = 1;
        return true;
    }

    private static boolean load() {
        if (state != 0) return state > 0;
        state = -1;
        if (!library()) return false;
        try {
            java.nio.file.Path media = new File(System.getProperty("user.dir"), "media").toPath();
            int r = renderer.init(media);
            CairnHost.log("crowd renderer: init " + r + ": " + renderer.log());
            if (r != 0) return false;
            mat = MemoryUtil.memAllocFloat(16);
            state = 1;
            return true;
        } catch (Throwable t) {
            CairnHost.log("crowd renderer: load failed: " + t);
            return false;
        }
    }

    /**
     * Called by CairnRenderer in its 3D pass (Cairn's target bound, depth on), after the actors.
     * javaDraw draws an ActorList through the renderer's own path (mode 2).
     */
    public static void draw(FrameSnapshot s, Matrix4f viewProj, Consumer<ActorList> javaDraw) {
        int mode = mode();
        if (mode != lastMode) { lastMode = mode; sumNs = maxNs = 0; frames = 0; }
        if (mode == 0) return;
        int horde = horde();
        int count = horde > 0 ? horde : Math.round(CairnSettings.number("nativeCrowdCount", 2000, 1, 200000));
        float H = cairn.view.CameraRig.LEVEL_HEIGHT;
        float px = s.selfX, py = s.selfZ * H, pz = s.selfY;
        if (Float.isNaN(ax) || (px - ax) * (px - ax) + (pz - az) * (pz - az) > 1600f || Math.abs(py - ay) > 0.5f) { ax = px; ay = py; az = pz; }
        float cx = ax, cy = ay, cz = az;
        float light = Math.max(0.35f, s.daylight);
        boolean check = mode == 1 && frames % 120 == 0;
        if (check) grab(before);
        long t0 = System.nanoTime();
        if (mode == 1) {
            if (!load()) return;
            viewProj.get(mat);
            float spacing = 0.95f, walk = 0f;
            int seen = count;
            if (horde > 0) {
                boolean fit = CairnSettings.flag(HordeLayout.FIT_SETTING, true);
                if (fit) {
                    // the whole requested horde is packed inside the visible ground area
                    cx = px; cy = py; cz = pz;
                    spacing = HordeLayout.spacing(count, HordeLayout.outerRadius(CairnSettings.viewRadius()));
                } else {
                    // the old reach-capped spiral, kept for the switch being off
                    float reach = CairnSettings.viewRadius() * 1.5f + (float) Math.hypot(px - cx, pz - cz) + 4f;
                    seen = (int) Math.min(count, (long) ((reach / 0.95f) * (reach / 0.95f)));
                }
                if (CairnSettings.flag(HordeLayout.WALK_SETTING, true)) walk = 1.5f;
            } else {
                float reach = CairnSettings.viewRadius() * 1.5f + (float) Math.hypot(px - cx, pz - cz) + 4f;
                seen = (int) Math.min(count, (long) ((reach / 0.95f) * (reach / 0.95f)));
            }
            HordeLayout.Params layout = new HordeLayout.Params(px, py, pz, spacing, walk);
            renderer.render(mat, seen, s.time, cx, cy, cz, light, null, layout);
        } else {
            layout(count, cx, cy, cz, light);
            javaDraw.accept(javaCrowd);
        }
        long dt = System.nanoTime() - t0;
        if (check) {
            grab(after);
            stateChecks++;
            for (int i = 0; i < before.length; i++) if (before[i] != after[i]) { stateBad++; CairnHost.log("nativeCrowd: GL state " + i + " changed " + before[i] + " -> " + after[i]); }
        }
        sumNs += dt; maxNs = Math.max(maxNs, dt);
        if (++frames % 120 == 0 && stats()) {
            CairnHost.log(String.format("nativeCrowd: %s n=%d call avg %.3f ms max %.3f ms (120 frames); GL state checks %d, changed %d",
                    mode == 1 ? "native" : "java", count, sumNs / 120 / 1e6, maxNs / 1e6, stateChecks, stateBad));
            sumNs = maxNs = 0;
        }
    }

    /** The same sunflower layout as the shader, as stand-in boxes (body + head). */
    private static void layout(int count, float cx, float cy, float cz, float light) {
        if (count == javaCount && cx == jcx && cz == jcz) return;
        javaCount = count; jcx = cx; jcz = cz;
        javaCrowd.clear();
        for (int i = 0; i < count; i++) {
            float k = i + 6f, rad = 0.95f * (float) Math.sqrt(k) + 1.5f, ang = k * 2.3999632f;
            float x = cx + (float) Math.cos(ang) * rad, z = cz + (float) Math.sin(ang) * rad;
            float yaw = (float) Math.atan2(-(cz - z), cx - x);
            javaCrowd.add(ActorList.CHARACTER, x, cy, z, yaw, 0.22f, 1.76f, 0.14f,
                    0.45f, 0.5f, 0.4f, light, light, light);
        }
    }

    private static void grab(int[] o) {
        o[0] = glGetInteger(GL_CURRENT_PROGRAM);
        o[1] = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        o[2] = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        o[3] = glGetInteger(GL_ACTIVE_TEXTURE);
        o[4] = glGetInteger(GL_TEXTURE_BINDING_2D);
        o[5] = glGetInteger(GL_SAMPLER_BINDING);
        o[6] = glIsEnabled(GL_BLEND) ? 1 : 0;
        o[7] = glIsEnabled(GL_DEPTH_TEST) ? 1 : 0;
        o[8] = glIsEnabled(GL_CULL_FACE) ? 1 : 0;
        o[9] = glGetInteger(GL_DEPTH_FUNC);
        o[10] = glGetInteger(GL_DEPTH_WRITEMASK);
        o[11] = glGetInteger(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
    }

    public static void shutdown() {
        if (state == 1) { renderer.shutdown(); state = 0; }
    }
}
