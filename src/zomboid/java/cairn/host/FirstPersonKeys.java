/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import org.lwjglx.input.Keyboard;
import zombie.characters.IsoPlayer;
import zombie.input.GameKeyboard;
import zombie.input.Mouse;

/**
 * Sandbox-game keys for the first-person view: left click attacks (the character raises their
 * weapon by itself), a right-click tap uses what you look at, holding it aims, Left Ctrl sprints,
 * Left Shift sneaks while held, Space interacts and climbs, G shoves, the wheel chooses.
 * Patches on CharacterInputComponent ask here while the mouse steers the view.
 *
 * Main thread.
 */
public final class FirstPersonKeys {

    private static final long TAP_MS = 220, ATTACK_LATCH_MS = 350;
    private static volatile boolean on;
    private static boolean leftWas, rightWas, shiftWas, spaceWas;
    /** Jump (Space): the view rises and lands; the game's own Space action (vaulting) still runs. */
    private static final long JUMP_MS = 560;
    private static final float JUMP_HEIGHT = 0.42f;
    private static long jumpAt;
    private static long rightAt, attackUntil;
    private static boolean aimRight;
    private static int taps, wheel;

    private FirstPersonKeys() {}

    public static boolean on() { return on; }

    /** Every frame for player 1. */
    static void update(IsoPlayer p, boolean firstPersonCaptured) {
        boolean now = firstPersonCaptured && CairnSettings.flag("xFpControls", true);
        if (!now) {
            on = false;
            leftWas = rightWas = shiftWas = aimRight = false;
            taps = 0;
            wheel = 0;
            return;
        }
        on = true;
        long t = System.currentTimeMillis();
        boolean left = Mouse.isLeftDown(), right = Mouse.isRightDown();
        if (left && !leftWas) attackUntil = t + ATTACK_LATCH_MS;
        if (right && !rightWas) rightAt = t;
        if (!right && rightWas && t - rightAt < TAP_MS) taps++;
        aimRight = right && t - rightAt >= TAP_MS;
        leftWas = left;
        rightWas = right;
        boolean space = GameKeyboard.isKeyDown(Keyboard.KEY_SPACE);
        if (space && !spaceWas && t - jumpAt > JUMP_MS && CairnSettings.flag("fpJump", true)
                && p.getVehicle() == null && !p.isSitOnGround() && !p.isAsleep()) jumpAt = t;
        spaceWas = space;
        boolean shift = GameKeyboard.isKeyDown(Keyboard.KEY_LSHIFT);
        if (shift != shiftWas) { p.setSneaking(shift); shiftWas = shift; }
    }

    /** Extra eye height in metres for the jump arc (0 when not jumping). */
    public static float jumpLift() {
        if (!on) return 0f;
        long d = System.currentTimeMillis() - jumpAt;
        if (d < 0 || d >= JUMP_MS) return 0f;
        float k = d / (float) JUMP_MS;
        return 4f * JUMP_HEIGHT * k * (1f - k);
    }

    public static boolean aim(boolean game) { return on ? aimRight || attack(false) : game; }

    public static boolean attack(boolean game) {
        return on ? Mouse.isLeftDown() || System.currentTimeMillis() < attackUntil : game;
    }

    public static boolean run(boolean game) { return !on && game; }

    public static boolean sprint(boolean game) { return on ? GameKeyboard.isKeyDown(Keyboard.KEY_LCONTROL) : game; }

    public static boolean interact(boolean game) { return on ? GameKeyboard.isKeyDown(Keyboard.KEY_SPACE) : game; }

    public static boolean melee(boolean game) { return on ? GameKeyboard.isKeyDown(Keyboard.KEY_G) : game; }

    /** MultiTextureFBO2.doZoomScroll: the wheel chooses instead of zooming. */
    public static boolean takeWheel(int delta) {
        if (!on) return false;
        wheel += delta;
        return true;
    }

    public static int drainWheel() { int w = wheel; wheel = 0; return w; }

    public static int drainTaps() { int n = taps; taps = 0; return n; }
}
