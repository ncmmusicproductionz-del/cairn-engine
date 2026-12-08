/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn;

import cairn.host.CairnHost;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * ZombieBuddy hooks. They must live directly in the javaPkgName package ("cairn"):
 * ZombieBuddy 2.x ignores @Patch classes in sub-packages.
 */
public class CairnPatches {

    /**
     * After the game has queued the isometric world for drawing, queue Cairn's 3D frame.
     * Runs on the main thread; the GL work happens later on the render thread, in order,
     * before the frame is presented and before the UI is drawn on top.
     */
    @Patch(className = "zombie.iso.IsoWorld", methodName = "render")
    public static class Patch_IsoWorld_render {
        @Patch.OnExit
        public static void exit() {
            CairnHost.afterWorldRender();
        }
    }

    /** Atomics FarSight: after the game sizes its chunk grid, apply the requested size. */
    @Patch(className = "zombie.iso.IsoChunkMap", methodName = "CalcChunkWidth", warmUp = true)
    public static class Patch_IsoChunkMap_CalcChunkWidth {
        @Patch.OnExit
        public static void exit() {
            // Atomics FarSight removed: the game keeps its own chunk grid (no extra render distance)
        }
    }

    /** The game marks part of the world as changed: the 3D world rebuilds soon. */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderLevels", methodName = "invalidateLevel")
    public static class Patch_FBORenderLevels_invalidateLevel {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            cairn.host.WorldScanner.noteChunkChanged(self);
        }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderLevels", methodName = "invalidateAll")
    public static class Patch_FBORenderLevels_invalidateAll {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            cairn.host.WorldScanner.noteChunkChanged(self);
        }
    }

    /** First person: aiming and swings follow the view. */
    @Patch(className = "zombie.characters.IsoPlayer", methodName = "setAngleFromAim")
    public static class Patch_IsoPlayer_setAngleFromAim {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.IsoPlayer self) {
            cairn.host.FirstPersonControls.afterAim(self);
        }
    }

    /** Containers in new squares fill over several frames. */
    @Patch(className = "zombie.LoadGridsquarePerformanceWorkaround$ItemPicker", methodName = "checkObject")
    public static class Patch_ItemPicker_checkObject {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) zombie.iso.IsoObject o) {
            return cairn.host.GameSavers.deferLoot(o);
        }
    }

    /** Far zombies update less often in the 3D views. */
    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "getUpdateSchedulerSimulationLevelForObject")
    public static class Patch_Scheduler_level {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) zombie.iso.IsoMovingObject o,
                                @Patch.Return(readOnly = false) zombie.UpdateSchedulerSimulationLevel out) {
            out = cairn.host.GameSavers.simulation(o, out);
        }
    }

    /** First person: nothing is hidden by the game's view cone. */
    @Patch(className = "zombie.iso.LightingJNI", methodName = "calculateVisionCone")
    public static class Patch_LightingJNI_calculateVisionCone {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) zombie.characters.IsoGameCharacter who, @Patch.Return(readOnly = false) float out) {
            out = cairn.host.GameSavers.visionCone(who, out);
        }
    }

    // First person keys (FirstPersonKeys)
    @Patch(className = "zombie.characters.component.CharacterInputComponent", methodName = "isAimKeyDownInternal")
    public static class Patch_Input_isAimKeyDownInternal {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.component.CharacterInputComponent self, @Patch.Return(readOnly = false) boolean out) {
            if (self.getJoypadBind() == -1) out = cairn.host.FirstPersonKeys.aim(out);
        }
    }

    @Patch(className = "zombie.characters.component.CharacterInputComponent", methodName = "isAttackButtonDown")
    public static class Patch_Input_isAttackButtonDown {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.component.CharacterInputComponent self, @Patch.Return(readOnly = false) boolean out) {
            if (self.getJoypadBind() == -1) out = cairn.host.FirstPersonKeys.attack(out);
        }
    }

    @Patch(className = "zombie.characters.component.CharacterInputComponent", methodName = "isRunButtonDown")
    public static class Patch_Input_isRunButtonDown {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.component.CharacterInputComponent self, @Patch.Return(readOnly = false) boolean out) {
            if (self.getJoypadBind() == -1) out = cairn.host.FirstPersonKeys.run(out);
        }
    }

    @Patch(className = "zombie.characters.component.CharacterInputComponent", methodName = "isSprintButtonDown")
    public static class Patch_Input_isSprintButtonDown {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.component.CharacterInputComponent self, @Patch.Return(readOnly = false) boolean out) {
            if (self.getJoypadBind() == -1) out = cairn.host.FirstPersonKeys.sprint(out);
        }
    }

    @Patch(className = "zombie.characters.component.CharacterInputComponent", methodName = "isInteractButtonDownInternal")
    public static class Patch_Input_isInteractButtonDownInternal {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.component.CharacterInputComponent self, @Patch.Return(readOnly = false) boolean out) {
            if (self.getJoypadBind() == -1) out = cairn.host.FirstPersonKeys.interact(out);
        }
    }

    @Patch(className = "zombie.characters.component.CharacterInputComponent", methodName = "isMeleeButtonDownInternal")
    public static class Patch_Input_isMeleeButtonDownInternal {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.component.CharacterInputComponent self, @Patch.Return(readOnly = false) boolean out) {
            if (self.getJoypadBind() == -1) out = cairn.host.FirstPersonKeys.melee(out);
        }
    }

    /** First person: the wheel chooses instead of zooming. */
    @Patch(className = "zombie.core.textures.MultiTextureFBO2", methodName = "doZoomScroll")
    public static class Patch_MultiTextureFBO2_doZoomScroll {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) int delta) {
            return cairn.host.FirstPersonKeys.takeWheel(delta);
        }
    }

    /** First person: WASD moves relative to where the mouse looks. */
    @Patch(className = "zombie.characters.IsoPlayer", methodName = "getInputMoveVector")
    public static class Patch_IsoPlayer_getInputMoveVector {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.IsoPlayer self, @Patch.Return zombie.iso.Vector2 out) {
            cairn.host.FirstPersonControls.rotateMove(self, out);
        }
    }

    /** Turned iso view: a controller player's aim follows their turned view. */
    @Patch(className = "zombie.characters.IsoPlayer", methodName = "getAimVector")
    public static class Patch_IsoPlayer_getAimVector {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.characters.IsoPlayer self, @Patch.Return zombie.iso.Vector2 out) {
            cairn.host.IsoTurn.rotateAim(self, out);
        }
    }

    /**
     * Turned iso view: the game's aim reticle (right-click and hold: the ring on the ground and its line) is drawn
     * at the real pointer, like the cursor. The game's cursor is moved to the matching spot of the unturned view so
     * aiming picks the right target; drawn there, the reticle showed away from the pointer when the view was turned.
     */
    @Patch(className = "zombie.input.AimingReticle", methodName = "getX")
    public static class Patch_AimingReticle_getX {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int pi, @Patch.Return(readOnly = false) int out) {
            out = cairn.host.IsoTurn.reticleX(pi, out);
        }
    }

    @Patch(className = "zombie.input.AimingReticle", methodName = "getY")
    public static class Patch_AimingReticle_getY {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int pi, @Patch.Return(readOnly = false) int out) {
            out = cairn.host.IsoTurn.reticleY(pi, out);
        }
    }

    @Patch(className = "zombie.input.AimingReticle", methodName = "getXA")
    public static class Patch_AimingReticle_getXA {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int pi, @Patch.Return(readOnly = false) int out) {
            out = cairn.host.IsoTurn.reticleX(pi, out);
        }
    }

    @Patch(className = "zombie.input.AimingReticle", methodName = "getYA")
    public static class Patch_AimingReticle_getYA {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int pi, @Patch.Return(readOnly = false) int out) {
            out = cairn.host.IsoTurn.reticleY(pi, out);
        }
    }

    /** First person: the game's cursor sits on the spot the view points at (aiming, clicks). */
    @Patch(className = "zombie.input.Mouse", methodName = "update")
    public static class Patch_Mouse_update {
        @Patch.OnExit
        public static void exit() {
            cairn.host.FirstPersonControls.afterMouseUpdate();
        }
    }

    /** Turned iso view: the game's own drawn cursor (when it draws one) stays at the real pointer. */
    @Patch(className = "zombie.input.Mouse", methodName = "renderCursorTexture")
    public static class Patch_Mouse_renderCursorTexture {
        /** First person with the mouse captured: Cairn's own crosshair is drawn, so the game's cursor is skipped. */
        static boolean skipped;

        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            skipped = cairn.host.FirstPersonControls.hideGameCursor();
            if (skipped) return true;
            cairn.host.IsoTurn.beforeCursorDraw();
            return false;
        }

        @Patch.OnExit
        public static void exit() {
            if (skipped) { skipped = false; return; }
            cairn.host.IsoTurn.afterCursorDraw();
        }
    }

    /**
     * "Skip the game's hidden 2D world" (skip2d): while Cairn's 3D view covers the screen, the game's own floor
     * tiles and see-through tiles are not drawn underneath it. Characters, zombies, cars and items still draw (Cairn
     * places their models in 3D). Back in the game's own view everything is redrawn.
     */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderFloor")
    public static class Patch_FBORenderCell_renderFloor {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            return CairnHost.skip2d();
        }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderTranslucent")
    public static class Patch_FBORenderCell_renderTranslucent {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            return CairnHost.skip2d();
        }
    }

    /** A door opened or shut: Cairn swings it about its hinge instead of snapping it (DoorSwings). */
    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "ToggleDoorActual")
    public static class Patch_IsoDoor_ToggleDoorActual {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.objects.IsoDoor self) {
            cairn.host.DoorSwings.toggled(self);
        }
    }

    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "ToggleDoorSilent")
    public static class Patch_IsoDoor_ToggleDoorSilent {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.objects.IsoDoor self) {
            cairn.host.DoorSwings.toggled(self);
        }
    }

    /** Before the game draws the world: Cairn opens its frame, so the game's models can join it. */
    @Patch(className = "zombie.iso.IsoWorld", methodName = "render")
    public static class Patch_IsoWorld_render_enter {
        @Patch.OnEnter
        public static void enter() {
            CairnHost.beforeWorldRender();
        }
    }

    /** Every world model (characters, zombies, vehicles, items): placed with Cairn's camera. */
    @Patch(className = "zombie.core.Core", methodName = "DoPushIsoStuff")
    public static class Patch_Core_DoPushIsoStuff {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) float x, @Patch.Argument(1) float y, @Patch.Argument(2) float z,
                                @Patch.Argument(3) float angle, @Patch.Argument(4) boolean vehicle) {
            cairn.host.ModelBridge.afterPush(x, y, z, angle, vehicle);
        }
    }

    @Patch(className = "zombie.core.Core", methodName = "DoPopIsoStuff")
    public static class Patch_Core_DoPopIsoStuff {
        @Patch.OnExit
        public static void exit() {
            cairn.host.ModelBridge.afterPop();
        }
    }

    /** The model shaders' iso depth push, neutral for models drawn in Cairn's view. */
    @Patch(className = "zombie.core.opengl.ShaderProgram", methodName = "setValue")
    public static class Patch_ShaderProgram_setValue {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name, @Patch.Argument(value = 1, readOnly = false) float value) {
            if (cairn.host.ModelBridge.active()) value = cairn.host.ModelBridge.depthUniform(name, value);
        }
    }

    @Patch(className = "zombie.core.rendering.ShaderPropertyBlock", methodName = "SetFloat")
    public static class Patch_ShaderPropertyBlock_SetFloat {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name, @Patch.Argument(value = 1, readOnly = false) float value) {
            if (cairn.host.ModelBridge.active()) value = cairn.host.ModelBridge.depthUniform(name, value);
        }
    }

    /** Objects the game outlines are remembered so Cairn can outline them in 3D. */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderObjectOutline", methodName = "registerObject")
    public static class Patch_FBORenderObjectOutline_registerObject {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object obj) {
            cairn.host.Outlines3D.track(obj);
        }
    }

    /** Hover and container highlights: remembered when switched on, so the 3D outline catches them. */
    @Patch(className = "zombie.iso.IsoObject", methodName = "setOutlineHighlight")
    public static class Patch_IsoObject_setOutlineHighlight {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.AllArguments Object[] args) {
            if (cairn.host.Outlines3D.blockGame(args)) return true;
            cairn.host.Outlines3D.highlightSet(self, args);
            return false;
        }
    }

    /** The game's coloured tint on hovered items and containers, off with the same switch. */
    /** Odin-drawn zombies far off and not hunting: the game may skip their skeleton animation (it draws nothing). */
    @Patch(className = "zombie.characters.IsoZombie", methodName = "allowsInvisibleAnimationSkips")
    public static class Patch_IsoZombie_animSkips {
        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Return(readOnly = false) boolean out) {
            if (!out && cairn.render.NativeCrowd.animSkippable(self)) out = true;
        }
    }

    @Patch(className = "zombie.iso.IsoObject", methodName = "isSceneCulled")
    public static class Patch_IsoObject_sceneCulled {
        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Return(readOnly = false) boolean out) {
            if (!out && self instanceof zombie.characters.IsoZombie && cairn.render.NativeCrowd.animSkippable(self)) out = true;
        }
    }

    /** Native zombies: the game skips its own zombie model while Cairn's Odin renderer draws them. */
    @Patch(className = "zombie.characters.IsoZombie", methodName = "render")
    public static class Patch_IsoZombie_render {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            return cairn.render.NativeCrowd.skipGameZombies(self);
        }
    }

    @Patch(className = "zombie.iso.IsoObject", methodName = "setHighlighted")
    public static class Patch_IsoObject_setHighlighted {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.AllArguments Object[] args) {
            return cairn.host.Outlines3D.blockGame(args);
        }
    }

    /**
     * The game's outline pass is about to draw one object's flat outline: exactly the objects it has
     * decided to outline this frame (hover, containers, picked items). Cairn remembers each one for
     * its 3D outline and, in a 3D view, skips the flat one.
     */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderObjectOutline", methodName = "renderObject")
    public static class Patch_FBORenderObjectOutline_renderObject {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) Object obj) {
            cairn.host.Outlines3D.drawnByGame(obj);
            return cairn.host.Outlines3D.skipFlat();
        }
    }

    /** Leaving a game (quit to menu): turn the 3D view off and drop world-specific state. */
    @Patch(className = "zombie.gameStates.IngameState", methodName = "exit")
    public static class Patch_IngameState_exit {
        @Patch.OnExit
        public static void exit() {
            CairnHost.onWorldExit();
        }
    }
}
