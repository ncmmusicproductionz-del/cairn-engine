/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.render.ModelPass;
import cairn.view.CameraRig;
import org.joml.Matrix4f;
import zombie.core.Core;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING;
import static org.lwjgl.opengl.GL30.glBindFramebuffer;

/**
 * Puts the game's own 3D models into Cairn's view (render thread).
 *
 * Every model the game draws in the world (characters, zombies, animals, vehicles, items on the
 * ground, clock hands...) is set up by Core.DoPushIsoStuff(x, y, z, angle, vehicle), which pushes
 * the iso camera and the model's placement onto the game's matrix stacks. While Cairn's frame is
 * open and the model is being drawn into the game's world view, this replaces those matrices with
 * Cairn's camera and the same placement in Cairn's world, and sends the drawing to Cairn's target.
 * Drawing into the game's cached chunk textures is left alone.
 *
 * Placement: the game works in a frame F with F = (-(wx - cx), (wz - cz) * 2.449, -(wy - cy)).
 * Cairn's render space is (wx, wz * 2.449, wy) = rotateY(PI) * F + camera offset, so the model
 * matrix becomes view * translate(x, z*H, y) * rotateY(PI) * (the game's own model part).
 */
public final class ModelBridge {

    private static final float H = CameraRig.LEVEL_HEIGHT;
    private static final int MAX_DEPTH = 16;
    /** Per nesting level: redirected? and the framebuffer / viewport to put back. */
    private static final boolean[] redirected = new boolean[MAX_DEPTH];
    private static final int[] prevFbo = new int[MAX_DEPTH];
    private static final int[][] prevViewport = new int[MAX_DEPTH][4];
    private static int depth;
    /** True while a redirected model is being drawn (neutralises the game's depth offset). */
    private static boolean active;

    private ModelBridge() {}

    public static boolean active() { return active; }

    /** Core.DoPushIsoStuff exit. */
    private static int frameSeen = -1;
    /** The player's own height adjustment (option), render units. */
    private static float adjust;
    /**
     * The game draws every model lower than its true ground: characters and items 0.48 model
     * units (x1.5) down, vehicles by BaseVehicle.centerOfMassMagic (0.7). In the iso view that
     * reads as standing on the floor; in a real 3D view it sinks them, so it is put back.
     */
    private static final float LIFT_CHARACTER = 0.48f * 1.5f, LIFT_VEHICLE = 0.7f;

    public static void afterPush(float ox, float oy, float oz, float angle, boolean vehicle) {
        if (frameSeen != ModelPass.frame) {
            frameSeen = ModelPass.frame; depth = 0; active = false;
            adjust = CairnSettings.number("modelHeight", 0f, -1f, 1f);
        }
        int level = depth++;
        if (level >= MAX_DEPTH) return;
        redirected[level] = false;
        if (!ModelPass.open) return;
        try {
            int cur = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
            if (cur != ModelPass.gameFbo) return;          // a chunk texture or other off-screen target
            Core core = Core.getInstance();
            Matrix4f mv = core.modelViewMatrixStack.peek();
            Matrix4f pr = core.projectionMatrixStack.peek();
            if (!Float.isNaN(ModelPass.hideX) && Math.abs(ox - ModelPass.hideX) < 0.22f && Math.abs(oy - ModelPass.hideY) < 0.22f
                    && Math.abs(oz - ModelPass.hideZ) < 0.3f && !vehicle) {
                // first person: the player's own body (and what it holds) would fill the camera.
                // "fpBody" (default on): draw it pushed back behind the eye along the view, so the arms
                // and the held item show from your own eyes; off: leave it in the game's own view.
                zombie.characters.IsoPlayer me = zombie.characters.IsoPlayer.players[0];
                if (!CairnSettings.flag("fpBody", true) || (me != null && me.getVehicle() != null)) {
                    ModelPass.recordDrawn(ox, oy);
                    return;
                }
                float back = CairnSettings.number("fpBodyBack", 0.26f, 0f, 0.8f);
                ox -= cairn.view.MouseLook.forwardX() * back;
                oy -= cairn.view.MouseLook.forwardY() * back;
            }
            pr.set(ModelPass.proj);
            mv.set(ModelPass.view)
                    .translate(ox, oz * H + (vehicle ? LIFT_VEHICLE : LIFT_CHARACTER) + adjust
                            + (oz < 0.5f ? HillsLook.cached(ox, oy) + WorldScanner.raisedAt(ox, oy, oz) : 0f), oy)   // hills, raised sidewalks
                    .rotateY((float) Math.PI);
            if (vehicle) mv.scale(-1f, 1f, 1f);
            else mv.scale(-1.5f, 1.5f, 1.5f);
            mv.rotateY(angle + (float) Math.PI);
            if (!vehicle) mv.translate(0f, -0.48f, 0f);
            prevFbo[level] = cur;
            glGetIntegerv(GL_VIEWPORT, prevViewport[level]);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, ModelPass.fbo);
            glViewport(0, 0, ModelPass.width, ModelPass.height);
            glDepthRange(0.0, 1.0);
            glDisable(GL_SCISSOR_TEST);
            redirected[level] = true;
            active = true;
            ModelPass.recordDrawn(ox, oy);
        } catch (Throwable t) {
            ModelPass.open = false;
            CairnHost.log("game models in 3D turned off after an error: " + t);
        }
    }

    /** Core.DoPopIsoStuff exit. */
    public static void afterPop() {
        if (depth == 0) return;
        int level = --depth;
        if (level >= MAX_DEPTH || !redirected[level]) return;
        redirected[level] = false;
        int[] vp = prevViewport[level];
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, prevFbo[level]);
        glViewport(vp[0], vp[1], vp[2], vp[3]);
        active = false;
        for (int i = 0; i < level; i++) if (redirected[i]) active = true;
    }

    /**
     * The game's model shaders push each model's depth toward the depth of its iso tile
     * ("targetDepth"); in Cairn's view the real depth is right, so the push is turned off (0.5).
     */
    public static float depthUniform(String name, float value) {
        if (active && "targetDepth".equals(name)) return 0.5f;
        if (active && "HighResDepthMultiplier".equals(name)) return 0f;
        return value;
    }

    /** New frame or world: forget any unbalanced push (an exception inside the game's drawing). */
    public static void resetFrame() {
        depth = 0;
        active = false;
    }
}
