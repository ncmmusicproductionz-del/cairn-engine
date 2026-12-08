package cairn.render;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Random;

/**
 * Zombies knocked to the ground, as in Zomboid: a hard hit from the front sends one staggering back onto its back,
 * a hit from behind pitches it forward onto its front. It lies a few seconds (hit again, it jerks), then gets up.
 * While down it neither walks nor bites, and your attack on it is the game's floor attack or stomp.
 * All animations are the game's own (anims_X/Zombie), read at run time.
 */
public final class ZombieDown {
    private ZombieDown() {}

    static final class Down {
        /** 0 falling, 1 lying, 2 getting up. */
        int phase;
        boolean front;
        float t, lie, hitT = -1f;
    }

    static final Map<float[], Down> rows = new IdentityHashMap<>();
    static final Random rnd = new Random();
    static final Map<String, Characters.Clip> clips = new java.util.HashMap<>();

    static Characters.Clip clip(String name, boolean loop) {
        return clips.computeIfAbsent(name + (loop ? "~" : ""), k -> {
            try { return TestArea.people.clip("anims_X/Zombie/" + name + ".x", loop); }
            catch (Exception e) { System.out.println("zombie clip " + name + " not loaded: " + e); return null; }
        });
    }

    /** Is this zombie on the ground (falling, lying or getting up)? */
    public static boolean down(float[] q) { return !rows.isEmpty() && rows.containsKey(q); }
    /** On the ground and not yet getting up: what a floor attack is for. */
    public static boolean lying(float[] q) { Down d = rows.isEmpty() ? null : rows.get(q); return d != null && d.phase < 2; }
    public static int count() { return rows.size(); }

    /** Knocks it down; front = it falls on its front (hit from behind). */
    public static void knock(float[] q, boolean front) {
        if (q == null || q[3] <= 0f || Npcs.of(q) != null || rows.containsKey(q)) return;
        Down d = new Down();
        d.front = front;
        d.lie = 2.5f + rnd.nextFloat() * 4f;
        rows.put(q, d);
    }
    /** Hit while down: a jerk of the body, and it stays down a little longer. */
    public static void hitWhileDown(float[] q) {
        Down d = rows.get(q);
        if (d == null) return;
        d.hitT = 0f;
        if (d.phase == 1) d.lie = Math.max(d.lie, d.t + 1.5f);
    }
    public static void forget(float[] q) { rows.remove(q); }

    /** Each frame for a downed zombie: true while it's down (its own brain doesn't run). */
    public static boolean step(float[] q, float dt) {
        Down d = rows.get(q);
        if (d == null) return false;
        if (q[3] <= 0f) { rows.remove(q); return false; }
        d.t += dt;
        if (d.hitT >= 0f) { d.hitT += dt; Characters.Clip h = hitClip(d); if (h == null || d.hitT > h.seconds()) d.hitT = -1f; }
        switch (d.phase) {
            case 0 -> { Characters.Clip f = fallClip(d); if (f == null || d.t >= f.seconds()) { d.phase = 1; d.t = 0f; } }
            case 1 -> { if (d.t >= d.lie) { d.phase = 2; d.t = 0f; } }
            default -> { Characters.Clip g = upClip(d); if (g == null || d.t >= g.seconds()) rows.remove(q); }
        }
        return true;
    }

    static Characters.Clip fallClip(Down d) { return d.front ? clip("Zombie_PushedFwdOver_FromBehind", false) : clip("Zombie_StaggerBackFall", false); }
    static Characters.Clip lieClip(Down d) { return d.front ? clip("Zombie_Idle_FloorOnFront", true) : clip("Zombie_Idle_FloorOnBack", true); }
    static Characters.Clip upClip(Down d) { return d.front ? clip("Zombie_GetUpFront", false) : clip("Zombie_GetUp", false); }
    static Characters.Clip hitClip(Down d) { return d.front ? clip("Zombie_HitReact_FloorOnFront", false) : clip("Zombie_HitReact_FloorOnBack", false); }

    /** The clip and time to draw a downed zombie with, or null when it isn't down. */
    static Object[] pose(float[] q) {
        Down d = rows.isEmpty() ? null : rows.get(q);
        if (d == null) return null;
        Characters.Clip c;
        float t;
        if (d.phase == 1 && d.hitT >= 0f && hitClip(d) != null) { c = hitClip(d); t = d.hitT; }
        else if (d.phase == 0) { c = fallClip(d); t = d.t; }
        else if (d.phase == 1) { c = lieClip(d); t = d.t; }
        else { c = upClip(d); t = d.t; }
        return c == null ? null : new Object[]{c, t};
    }

    /**
     * The chance a melee hit knocks a zombie down, by the weapon's SwingAnim as in the game: heavy two-handed swings
     * floor them most, bats often, light one-handed weapons and fists seldom; from behind, more often.
     */
    static float knockChance(Inventory.Item weapon, boolean fromBehind) {
        String s = weapon == null ? "" : weapon.swingAnim.toLowerCase(java.util.Locale.ROOT);
        boolean two = weapon != null && TestArea.twoHanded(weapon);
        float c = switch (s) {
            case "heavy" -> 0.55f;
            case "bat" -> two ? 0.35f : 0.18f;
            case "spear" -> 0.2f;
            case "stab" -> 0.06f;
            default -> weapon == null ? 0.08f : 0.12f;
        };
        return Math.min(0.9f, c + (fromBehind ? 0.25f : 0f));
    }
}
