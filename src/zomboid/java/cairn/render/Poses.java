package cairn.render;

import java.util.Locale;

/**
 * What you're doing with your body when you're not walking: sitting on a chair, bench or sofa, sitting on the ground
 * or with your back to a wall, or an emote (waving, saluting, shrugging...). All of it plays the game's own animations
 * (anims_X/Bob/...). Moving gets you up again.
 */
public final class Poses {
    private Poses() {}

    /** The pose you hold (looped), the one-off move into or out of it (played once), and how far into that you are. */
    static String hold, move;
    static float moveT;
    /** Where you sat, so you stay put: x, z, and which kind (chair, wall, ground). */
    static float seatX, seatZ;
    static String kind = "";
    /** After the get-up animation: nothing held. */
    static boolean leaving;

    /** How far your eyes have come down (metres): eases in as you sit and back as you stand. */
    static float drop;
    static float eyeDrop(float dt) {
        float want = !active() || leaving ? 0f : switch (kind) { case "chair" -> 0.45f; case "wall", "ground" -> 0.78f; case "sleep" -> 1.3f; default -> 0f; };
        if (dt > 0f) drop += (want - drop) * Math.min(1f, dt * 3f);
        return drop;
    }
    /** How far the drawn body comes down from where its clip's root sits it (the game lowers these poses itself at
     *  render time; its animation data alone keeps the hips near standing height). Chair needs none: a chair's own
     *  height already matches where the clip puts you. Ground and wall sit you on the floor; sleep lies you flat. */
    static float bodySink = 0f;
    static float bodySink(float dt) {
        float want = !active() || leaving ? 0f : switch (kind) { case "wall", "ground" -> 0.82f; case "sleep" -> 0.95f; default -> 0f; };
        if (dt > 0f) bodySink += (want - bodySink) * Math.min(1f, dt * 6f);
        else bodySink = want;
        return bodySink;
    }
    /** Sitting or lying (not an emote, not getting up). */
    public static boolean seated() { return active() && !leaving && (kind.equals("chair") || kind.equals("wall") || kind.equals("ground") || kind.equals("sleep")); }
    public static boolean active() { return hold != null || move != null; }
    public static String describe() { return !active() ? "standing" : kind + (move != null ? " (" + move + ")" : "") + (hold != null ? " holding " + hold : ""); }

    // ---------------------------------------------------------------- seats

    static final String[] SEAT_WORDS = {"seating", "chair", "bench", "couch", "sofa", "stool", "seat", "pew", "armchair"};
    static boolean isSeat(String sprite) {
        String s = sprite.toLowerCase(Locale.ROOT);
        if (s.contains("wheelchair") || s.contains("table")) return false;
        for (String w : SEAT_WORDS) if (s.contains(w)) return true;
        String f = Cairn.spriteValue(sprite, "IsSeat"), g = Cairn.spriteValue(sprite, "GroupName"), c = Cairn.spriteValue(sprite, "CustomName");
        if (f != null) return true;
        for (String v : new String[]{g, c}) if (v != null) { String l = v.toLowerCase(Locale.ROOT); for (String w : SEAT_WORDS) if (l.contains(w)) return true; }
        return false;
    }
    /** The nearest seat within reach: {tile x, tile z, the way you face sitting on it (radians)}, or null. */
    public static float[] seatNear() {
        if (TestArea.map == null || TestArea.level < 0) return null;
        int cx = (int) Math.floor(TestArea.px), cz = (int) Math.floor(TestArea.pz);
        float[] best = null; double bd = 1.25;
        for (int z = cz - 1; z <= cz + 1; z++) for (int x = cx - 1; x <= cx + 1; x++) {
            for (String sp : Cairn.spritesAt(x, z, TestArea.level)) {
                if (!isSeat(sp)) continue;
                double d = Math.hypot(x + 0.5 - TestArea.px, z + 0.5 - TestArea.pz);
                if (d >= bd) continue;
                bd = d;
                best = new float[]{x, z, facing(sp, x, z)};
            }
        }
        return best;
    }
    /** The seat in reach that you're looking toward, or null: so E on a chair sits you even with a window or radio nearby. */
    public static float[] facingSeat() {
        float[] s = seatNear();
        if (s == null) return null;
        float dx = s[0] + 0.5f - TestArea.px, dz = s[1] + 0.5f - TestArea.pz, l = (float) Math.hypot(dx, dz);
        if (l < 0.35f) return s;
        return (dx * TestArea.fx + dz * TestArea.fz) / l > 0.6f ? s : null;
    }
    /** Which way a seat faces: the tile's Facing property (N, S, E, W) when it has one, else away from the nearest wall. */
    static float facing(String sprite, int x, int z) {
        String f = Cairn.spriteValue(sprite, "Facing");
        if (f != null) switch (f.trim().toUpperCase(Locale.ROOT)) {
            case "N" -> { return (float) Math.PI; }       // facing north: toward -z
            case "S" -> { return 0f; }
            case "E" -> { return (float) (Math.PI / 2); }
            case "W" -> { return (float) (-Math.PI / 2); }
            default -> { }
        }
        float[] w = wallBehind(x + 0.5f, z + 0.5f, 0.6f);
        return w != null ? w[0] : (float) Math.atan2(TestArea.fx, TestArea.fz);
    }

    // ---------------------------------------------------------------- walls

    /** A wall within reach of this point: {the way you'd face with your back to it, how far it is}, or null. */
    static float[] wallBehind(float x, float z, float reach) {
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z), lv = TestArea.level;
        RiverMap m = TestArea.map;
        float[] best = null;
        float fx0 = x - cx, fz0 = z - cz;
        // north edge of this tile, south (north of the next), west, east (west of the next); facing away from each
        float[][] tests = {
                {(m.edgesAt(cx, cz, lv) & 1) != 0 ? 1 : 0, fz0, 0f},
                {(m.edgesAt(cx, cz + 1, lv) & 1) != 0 ? 1 : 0, 1f - fz0, (float) Math.PI},
                {(m.edgesAt(cx, cz, lv) & 2) != 0 ? 1 : 0, fx0, (float) (Math.PI / 2)},
                {(m.edgesAt(cx + 1, cz, lv) & 2) != 0 ? 1 : 0, 1f - fx0, (float) (-Math.PI / 2)},
        };
        for (float[] t : tests) if (t[0] == 1f && t[1] <= reach && (best == null || t[1] < best[1])) best = new float[]{t[2], t[1]};
        return best;
    }

    // ---------------------------------------------------------------- doing it

    static void face(float yaw) { TestArea.fx = (float) Math.sin(yaw); TestArea.fz = (float) Math.cos(yaw); }

    /** Sits you on a seat: you step onto it, turn to face the way it faces, and sit down. */
    public static boolean sitOn(float[] seat) {
        if (seat == null) return false;
        TestArea.px = seat[0] + 0.5f; TestArea.pz = seat[1] + 0.5f;
        face(seat[2]);
        start("chair", "Bob_SatChairIn", "Bob_SatChair");
        return true;
    }
    /** Sits you down where you are: back to a wall if there's one just behind or beside you, else on the ground. */
    public static void sitHere() {
        float[] w = wallBehind(TestArea.px, TestArea.pz, 0.55f);
        if (w != null) {
            // shuffle back against it
            float back = Math.max(0f, w[1] - 0.22f);
            TestArea.px -= (float) Math.sin(w[0]) * back; TestArea.pz -= (float) Math.cos(w[0]) * back;
            face(w[0]);
            start("wall", "Bob_SatAgainstWall_GetIn", "Bob_SatAgainstWall_Idle");
        } else start("ground", "Bob_SitGround_In", "Bob_SitGround_Idle");
    }
    /** Lies down to sleep on the ground. */
    public static void sleepHere() { start("sleep", "Bob_SitGround_IdleToSleep", "Bob_SitGround_SleepIdle"); }
    /** An emote: played once, then you're back to normal (or sitting, if you were). */
    public static boolean emote(String name) {
        String n = name.replaceAll("[^A-Za-z0-9_]", "");
        String sat = kind.equals("chair") || kind.equals("ground") || kind.equals("wall") ? emoteSat(n) : null;
        String anim = sat != null ? sat : "Bob_Emote" + n;
        if (TestArea.modClip(anim, false) == null) {
            // a few friendly names for the game's emotes
            String alt = switch (n.toLowerCase(Locale.ROOT)) {
                case "wave", "hi", "hello" -> "Bob_EmoteWaveHi";
                case "bye" -> "Bob_EmoteWaveBye";
                case "salute" -> "Bob_EmoteSalute_Formal";
                case "thumbsup", "yes" -> "Bob_EmoteThumbsUp";
                case "thumbsdown" -> "Bob_EmoteThumbsDown";
                case "comehere", "come" -> "Bob_EmoteComeHere";
                case "follow", "followme" -> "Bob_EmoteFollowMe";
                case "stop", "halt" -> "Bob_EmoteStop";
                case "surrender", "handsup" -> "Bob_EmoteSurrender";
                case "clap" -> "Bob_EmoteClap";
                case "shrug" -> "Bob_EmoteShrug";
                case "no" -> "Bob_EmoteNo";
                case "insult" -> "Bob_EmoteInsult";
                case "shout" -> "Bob_EmoteShout";
                default -> null;
            };
            if (alt == null || TestArea.modClip(alt, false) == null) return false;
            anim = alt;
        }
        move = anim; moveT = 0f; leaving = false;
        if (hold == null) { kind = "emote"; seatX = TestArea.px; seatZ = TestArea.pz; }
        return true;
    }
    /** The sitting versions the game has for some emotes (sneezing, wiping...), when you're sat down. */
    static String emoteSat(String n) {
        String a = "Bob_Emote_" + n + "_Sat_1H";
        return TestArea.modClip(a, false) != null ? a : null;
    }
    /** Gets you up (with the right get-up move), or ends an emote. */
    public static void standUp() {
        if (!active() || leaving) return;
        String out = switch (kind) {
            case "chair" -> "Bob_SatChairOut";
            case "wall" -> "Bob_SatAgainstWall_GetUp";
            case "ground" -> "Bob_SitGround_Out";
            case "sleep" -> "Bob_SitGround_SleepToSitIdle";
            default -> null;
        };
        hold = null;
        if (out != null && TestArea.modClip(out, false) != null) { move = out; moveT = 0f; leaving = true; }
        else clear();
    }
    static void start(String k, String in, String loop) {
        kind = k; seatX = TestArea.px; seatZ = TestArea.pz; leaving = false;
        move = TestArea.modClip(in, false) != null ? in : null; moveT = 0f;
        hold = TestArea.modClip(loop, true) != null ? loop : null;
        if (move == null && hold == null) clear();
    }
    static void clear() { hold = null; move = null; kind = ""; leaving = false; }

    /** Every frame: the one-off move runs out into the held pose (or ends the pose when getting up); you stay put. */
    static void step(float dt) {
        if (!active()) return;
        if (move != null) {
            moveT += dt;
            Characters.Clip c = TestArea.modClip(move, false);
            if (c == null || moveT >= c.seconds()) {
                move = null; moveT = 0f;
                if (leaving || hold == null) clear();
            }
        }
        if (active() && !kind.equals("emote")) { TestArea.px = seatX; TestArea.pz = seatZ; }
    }
    /** The animation to draw you with now, and the time into it; null when you're not posed. */
    static Characters.Clip clip() {
        if (move != null) return TestArea.modClip(move, false);
        if (hold != null) return TestArea.modClip(hold, true);
        return null;
    }
    static boolean once() { return move != null; }
}
