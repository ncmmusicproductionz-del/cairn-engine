package cairn.render;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * People made from zombie bodies, as NPC mods make them (A-Life's "shells", Bandits): a mod creates a zombie,
 * marks it useless (it doesn't hunt you), dresses it and walks it where it wants. Here such a body skips the
 * zombie's brain, walks to its goal at a person's pace, and is drawn as a living person in the clothes it was given.
 */
public final class Npcs {
    private Npcs() {}

    public static final class Npc {
        /** Doesn't hunt, bite or moan. */
        public boolean passive = true;
        /** Drawn as a living person, not a zombie. */
        public boolean human = true;
        public boolean female;
        /** Clothing item ids (Base.Shirt_...) worn, in order. */
        public final List<String> wear = new ArrayList<>();
        /** Walking pace, metres a second; running pace when running. */
        public float walk = 1.25f, run = 3.6f;
        public boolean running;
        /** What the mod calls it (a name over its head, if it has one). */
        public String name = "";
        /** What it holds (item ids like Base.AssaultRifle), as the mod put them in its hands; empty for none. */
        public String held = "", offHand = "";
        /** What it last said, shown over its head while sayT lasts. */
        public String saying = "";
        public float sayT;
        /** A climb it is part-way through ("fence" or "window", empty when none): it goes from one tile to the next over climbDur seconds. */
        public String climb = "";
        public float climbT, climbDur = 1.5f, climbFx, climbFz, climbTx, climbTz;
        /** It has its gun raised (the mod's setIsAiming). */
        public boolean aiming;
        /** A pose a mod asked for (its BumpType: sitting, leaning on a wall...); empty when none. */
        public String bump = "";
        /** On the player's side (a squad member): zombies go for it, and the player's swings pass it by. */
        public boolean friend;
        /** Your swings pass it by (a trader at their stall). */
        public boolean noHit;
        /** Harm zombies did to it since the mod last asked (Cairn.npcTakeHurt). */
        public float hurt;
        /** A game animation it plays now (anims_X/Bob name, like Bob_HitReact_01), once or held on its last frame. */
        public String clip = "";
        public boolean clipHold;
        public float clipT;
        /** Finds its way round walls and through doorways to where it's sent (squad people), not just straight at it. */
        public boolean route;
        /** Limbs it has lost ("LArm", "RArm", "LLeg", "RLeg"). */
        public java.util.Set<String> lost = java.util.Set.of();
        /** A race body kit (Races: "rustwalker", "iron", "swarm", "horned") or null for a plain human. */
        public String kit;
        final Route way = new Route();
        Characters.Look look;
        boolean dirty = true;
        final Characters.Anim anim = new Characters.Anim();
        int hair = -1;
        public void changed() { dirty = true; }
    }

    static final Map<float[], Npc> rows = new IdentityHashMap<>();
    static final Random rnd = new Random();

    public static Npc of(float[] q) { return rows.isEmpty() ? null : rows.get(q); }
    /** Makes this zombie a person (or returns the person it already is). */
    public static Npc make(float[] q) {
        if (q == null) return null;
        return rows.computeIfAbsent(q, k -> { Npc n = new Npc(); n.female = ((int) q[5] & 2) != 0; return n; });
    }
    public static void forget(float[] q) { rows.remove(q); }
    public static int count() { return rows.size(); }
    /** People from mods who are not on your side: the HUD's enemy count. */
    public static int enemies() {
        int n = 0;
        for (Npc v : rows.values()) if (!v.friend && !v.passive) n++;
        return n;
    }
    /** The nearest living friend to this zombie row within reach, or null. */
    static float[] nearestFriend(float[] z, float reach) {
        float[] best = null; float bd = reach;
        for (Map.Entry<float[], Npc> e : rows.entrySet()) {
            if (!e.getValue().friend) continue;
            float[] f = e.getKey();
            if (f[3] <= 0f || (int) f[8] != (int) z[8]) continue;
            float d = (float) Math.hypot(f[0] - z[0], f[1] - z[1]);
            if (d < bd) { bd = d; best = f; }
        }
        return best;
    }
    static boolean anyFriend() { for (Npc n : rows.values()) if (n.friend) return true; return false; }

    /** One step: towards its goal (q[12], q[13]) when it has one, otherwise standing still. */
    static void step(float[] q, Npc n, float dt) {
        q[2] = n.running ? n.run : n.walk;
        if (!n.climb.isEmpty()) {          // over a fence or through a window: carried across, not walked
            n.climbT += dt;
            float f = Math.min(1f, n.climbT / n.climbDur);
            q[0] = n.climbFx + (n.climbTx - n.climbFx) * f;
            q[1] = n.climbFz + (n.climbTz - n.climbFz) * f;
            q[7] = (float) Math.atan2(n.climbTx - n.climbFx, n.climbTz - n.climbFz);
            if (f >= 1f) { n.climb = ""; q[11] = 0f; }
            return;
        }
        if (q[11] < 1f) return;
        float gx = q[12] - q[0], gz = q[13] - q[1], gl = (float) Math.hypot(gx, gz);
        if (gl < 0.35f) { q[11] = 0f; n.way.reset(); return; }
        if (n.route) { float[] w = n.way.next(q[0], q[1], (int) q[8], q[12], q[13], dt); if (w != null) { gx = w[0] - q[0]; gz = w[1] - q[1]; } }
        float wantYaw = (float) Math.atan2(gx, gz), turnBy = wantYaw - q[7];
        while (turnBy > Math.PI) turnBy -= (float) (Math.PI * 2);
        while (turnBy < -Math.PI) turnBy += (float) (Math.PI * 2);
        q[7] += turnBy * Math.min(1f, dt * 8f);
        int ql = (int) q[8];
        float[] way = TestArea.steer(q, gx, gz, ql, false);
        float st = q[2] * dt;
        float[] m = TestArea.map.step(q[0], q[1], ql, way[0] * st, 0f, 0.22f);
        m = TestArea.map.step(m[0], m[1], (int) m[2], 0f, way[1] * st, 0.22f);
        q[0] = m[0]; q[1] = m[1]; q[8] = m[2];
        q[9] = TestArea.map.heightAt(q[0], q[1], (int) q[8]);
    }

    /** What people said lately, over their heads (and their names when close), as the game shows speech. */
    static void drawSpeech(float dt) {
        if (rows.isEmpty()) return;
        for (Map.Entry<float[], Npc> e : rows.entrySet()) {
            Npc n = e.getValue();
            float[] q = e.getKey();
            if (n.sayT > 0f) n.sayT -= dt;
            if (n.sayT <= 0f || n.saying.isEmpty()) continue;
            if (Math.hypot(q[0] - TestArea.px, q[1] - TestArea.pz) > 25f) continue;
            float[] sp = Cairn.worldToScreen(q[0], q[1], q[9] + 2.05f / cairn.view.CameraRig.LEVEL_HEIGHT);
            if (sp[0] < -1000f || sp[0] < 0 || sp[0] > TestArea.W || sp[1] < 0 || sp[1] > TestArea.H) continue;
            String line = n.saying.length() > 70 ? n.saying.substring(0, 67) + "..." : n.saying;
            int w = TestArea.menu.textWidth(line, 18, false);
            float a = Math.min(1f, n.sayT);
            TestArea.quad(sp[0] - w / 2f - 8, sp[1] - 26, sp[0] + w / 2f + 8, sp[1] + 2, 0f, 0f, 0f, 0.45f * a);
            TestArea.menu.text(line, sp[0] - w / 2f, sp[1] - 24, 18, false, 0.95f, 0.93f, 0.85f);
        }
    }

    /** Draws a person; false if it couldn't be (the caller draws the zombie then). */
    static boolean draw(float[] q, Npc n, float dt, float flash) {
        Characters people = TestArea.people;
        if (n.dirty || n.look == null) {
            n.dirty = false;
            try { n.look = lookOf(n); } catch (Exception e) { System.out.println("npc look not built: " + e); n.look = null; }
        }
        if (n.look == null) return false;
        Characters.Anim a = n.anim;
        float moved = (float) Math.hypot(q[0] - a.lastX, q[1] - a.lastZ);
        float v = dt > 0f ? moved / dt : 0f;
        Inventory.Item heldItem = n.held.isEmpty() || TestArea.inv == null ? null : TestArea.inv.items.get(n.held);
        boolean gun = heldItem != null && heldItem.ranged, gunTwo = gun && !heldItem.reloadKind.equals("handgun");
        boolean armed = heldItem != null && !heldItem.weaponSprite.isEmpty();
        Characters.Clip c = v > 2.4f ? (armed && TestArea.cRunArmed != null ? TestArea.cRunArmed : TestArea.cRun)
                : v > 0.15f ? (gun ? (gunTwo ? TestArea.cWalkRifle : TestArea.cWalkHand) : armed && TestArea.cWalkArmed != null ? TestArea.cWalkArmed : TestArea.cWalk)
                : gun && n.aiming ? (gunTwo ? TestArea.cAimRifle : TestArea.cAimHand)
                : armed && TestArea.cArmsBat != null ? TestArea.cArmsBat : TestArea.cIdle;
        if (c == null) c = TestArea.cIdle;
        String[] pose = v > 0.15f ? null : AnimVars.bumpAnim(n.bump);
        boolean posed = false;
        if (pose != null) { Characters.Clip pc = TestArea.modClip(pose[0], Boolean.parseBoolean(pose[1])); if (pc != null) { c = pc; posed = true; } }
        if (c == null) return false;
        if (!n.climb.isEmpty() && TestArea.cClimb != null) c = TestArea.cClimb;
        Characters.Clip played = n.clip.isEmpty() ? null : TestArea.bobClip(n.clip);
        if (played != null) c = played; else n.clip = "";
        Characters.step(a, c, dt, 1f, 0.24f);
        if (played != null) {
            float len = played.seconds();
            n.clipT += dt;
            if (n.clipT >= len) { if (n.clipHold) n.clipT = len - 0.001f; else n.clip = ""; }
            a.t = Math.min(n.clipT, len - 0.001f);
        }
        if (!n.climb.isEmpty()) a.t = Math.min(1f, n.climbT / n.climbDur) * c.seconds() * 0.98f;
        a.lastX = q[0]; a.lastZ = q[1];
        people.use(a);
        n.look.lost = n.lost;
        n.look.kit = n.kit;
        // ground and wall poses put a body lower than its clip's own root does (a bench or chair needs no correction)
        String bumpLower = n.bump.toLowerCase(java.util.Locale.ROOT);
        float sink = posed && (bumpLower.contains("ground") || bumpLower.contains("wall")) ? 0.82f : 0f;
        try { people.draw(n.look, c, a.t, q[0], q[9] * cairn.view.CameraRig.LEVEL_HEIGHT - sink, q[1], q[7] + TestArea.YAW_FIX, 1f, 1f - flash * 0.75f, 1f - flash * 0.8f); }
        finally { people.use(null); }
        return true;
    }

    /** A living body in the clothes it was given (or a plain civilian set when it was given none). */
    private static Characters.Look lookOf(Npc n) throws Exception {
        Characters people = TestArea.people;
        Characters.Mesh body = n.female && TestArea.bodyFemale != null ? TestArea.bodyFemale : TestArea.bodyMale;
        Characters.Look l = new Characters.Look();
        float[][] skins = {{0.86f, 0.74f, 0.64f}, {0.72f, 0.56f, 0.44f}, {0.52f, 0.38f, 0.28f}, {0.93f, 0.82f, 0.72f}};
        float[] skin = skins[Math.floorMod(System.identityHashCode(n), skins.length)];
        l.add(body, people.texture(n.female ? "Body/FemaleBody01" : "Body/MaleBody01"), false, skin, 0f, null);
        List<String> wear = new ArrayList<>(n.wear);
        if (wear.isEmpty()) wear.addAll(n.female ? List.of("Base.Tshirt_DefaultTEXTURE_TINT", "Base.Trousers_Denim", "Base.Shoes_TrainerTINT")
                : List.of("Base.Tshirt_DefaultTEXTURE_TINT", "Base.Trousers_Denim", "Base.Shoes_Black"));
        boolean hat = false;
        for (String id : wear) {
            Inventory.Item it = TestArea.inv.items.get(id.contains(".") ? id : "Base." + id);
            if (it == null || it.clothing.isEmpty()) continue;
            Inventory.ClothingDef d = TestArea.inv.clothing(it.clothing);
            if (d == null) continue;
            if (!d.bases.isEmpty()) { int t = people.texture(d.bases.get(0)); if (t != 0) l.add(body, t, true, null, 0f, null); }
            TestArea.dress(l, it.clothing, n.female);
            if (it.location.toLowerCase(java.util.Locale.ROOT).contains("hat")) hat = true;
        }
        people.putHair(l, n.female, people.anyHair(n.female, rnd), hat, Inventory.HAIR[Math.floorMod(System.identityHashCode(n) >> 3, Inventory.HAIR.length)]);
        // what it holds, on the hand's prop bone (the model the game's own scripts give that weapon)
        Inventory.Item held = n.held.isEmpty() ? null : TestArea.inv.items.get(n.held);
        if (held != null && !held.weaponSprite.isEmpty()) {
            String[] wm = people.weaponModel(held.weaponSprite);
            if (wm != null) {
                Characters.Mesh mesh = people.modelFile(wm[0]);
                int wt = people.texture(wm[1]);
                if (mesh != null && wt != 0) { l.add(mesh, wt, false, null, 0f, wm[2]); l.attachScale.put(l.meshes.size() - 1, held.ranged ? 2f : 1f); }
            }
        }
        return l;
    }
}
