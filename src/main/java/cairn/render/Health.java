package cairn.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Random;

/** Wounds on the body, bleeding, and the infection. Cairn's own rules and numbers. */
final class Health {
    static final String[] PARTS = {"Head", "Neck", "Torso", "Left arm", "Right arm", "Left hand", "Right hand", "Left leg", "Right leg", "Left foot", "Right foot"};
    static final int HEAD = 0, NECK = 1, TORSO = 2, L_ARM = 3, R_ARM = 4, L_HAND = 5, R_HAND = 6, L_LEG = 7, R_LEG = 8, L_FOOT = 9, R_FOOT = 10;
    static final String[] KINDS = {"Scratch", "Deep cut", "Bite", "Glass cut", "Sprain"};
    static final int SCRATCH = 0, CUT = 1, BITE = 2, GLASS = 3, SPRAIN = 4;
    private static final float[] HEAL_HOURS = {8f, 18f, 30f, 10f, 24f};
    private static final float[] BLEED = {0.03f, 0.1f, 0.16f, 0.06f, 0f};      // health a real second
    private static final float[] STOPS_AFTER = {0.6f, 3f, 1e9f, 1.2f, 0f};     // game hours until it clots by itself

    static final class Wound {
        int part, kind;
        float age;
        boolean bandaged;
        boolean bleeding() { return !bandaged && age < STOPS_AFTER[kind] && BLEED[kind] > 0f; }
    }

    final List<Wound> wounds = new ArrayList<>();
    boolean infected;
    float infectedHours, healRate = 1f, infectionRate = 1f;
    float sick;      // food poisoning: 0 well, 1 very ill
    int sickLevel() { return sick > 0.75f ? 4 : sick > 0.5f ? 3 : sick > 0.25f ? 2 : sick > 0.05f ? 1 : 0; }
    boolean infectionOn = true;

    Wound add(int part, int kind) {
        Wound w = new Wound();
        w.part = part; w.kind = kind;
        wounds.add(w);
        return w;
    }

    /** A zombie gets its hands on you. Returns the damage right now; {@code said} is what to tell the player. */
    String said;
    float attacked(Random r, float protection) {
        said = null;
        if (r.nextFloat() > 0.6f) { said = "You shook it off!"; return 0f; }
        int[] where = {L_ARM, L_ARM, R_ARM, R_ARM, L_ARM, R_ARM, L_HAND, R_HAND, TORSO, TORSO, NECK, HEAD, L_LEG, R_LEG, L_FOOT, R_FOOT};
        int part = where[r.nextInt(where.length)];
        if (r.nextFloat() < protection) { said = "Your clothes took the worst of it."; return 1f; }
        float k = r.nextFloat();
        int kind = k < 0.6f ? SCRATCH : k < 0.85f ? CUT : BITE;
        add(part, kind);
        float chance = kind == BITE ? 1f : kind == CUT ? 0.25f : 0.07f;
        if (infectionOn && r.nextFloat() < (kind == BITE ? 1f : chance * infectionRate)) infected = true;
        said = (kind == BITE ? "You've been bitten on the " : kind == CUT ? "It tore into your " : "It scratched your ") + PARTS[part].toLowerCase(java.util.Locale.ROOT) + (kind == BITE ? "!" : ".");
        return kind == BITE ? 10f : kind == CUT ? 6f : 3f;
    }

    /** Moves everything on and returns the change to health. */
    float update(float dt, float hours) {
        float change = 0f;
        for (int i = wounds.size() - 1; i >= 0; i--) {
            Wound w = wounds.get(i);
            if (w.bleeding()) change -= BLEED[w.kind] * dt;
            w.age += hours * healRate * (w.bandaged || w.kind == SCRATCH ? 1f : 0.35f);
            if (w.age >= HEAL_HOURS[w.kind] && (w.bandaged || w.kind == SCRATCH || w.kind == SPRAIN)) wounds.remove(i);
        }
        if (sick > 0f) {
            if (sick > 0.5f) change -= (sick - 0.5f) * 14f * hours;
            sick = Math.max(0f, sick - 0.035f * hours);
        }
        if (infected) {
            infectedHours += hours;
            if (illLevel() == 3) change -= 4f * hours;
            if (illLevel() == 4) change -= 10f * hours;
        }
        return change;
    }

    /** Puts a dressing on the worst wound without one. False when there's nothing to dress. */
    boolean bandage() {
        Wound best = null;
        for (Wound w : wounds) if (!w.bandaged && (best == null || BLEED[w.kind] > BLEED[best.kind])) best = w;
        if (best == null) return false;
        best.bandaged = true;
        return true;
    }

    int bleedingLevel() {
        float b = 0f;
        for (Wound w : wounds) if (w.bleeding()) b += BLEED[w.kind];
        return b <= 0f ? 0 : b < 0.08f ? 1 : b < 0.18f ? 2 : b < 0.35f ? 3 : 4;
    }
    int painLevel() {
        int p = 0;
        for (Wound w : wounds) p += w.kind == SCRATCH ? 1 : w.kind == SPRAIN ? 2 : w.bandaged ? 1 : 2;
        return Math.min(4, (p + 1) / 2);
    }
    /** How sick you feel: nothing shows for the first hours. */
    int illLevel() { return !infected ? 0 : infectedHours > 38f ? 4 : infectedHours > 28f ? 3 : infectedHours > 18f ? 2 : infectedHours > 8f ? 1 : 0; }

    private int worse(int a, int b) {
        int n = 0;
        for (Wound w : wounds) if (w.part == a || w.part == b) n += w.kind == SPRAIN ? 2 : 1;
        return n;
    }
    float speedFactor() { return Math.max(0.55f, 1f - 0.08f * worse(L_LEG, R_LEG) - 0.05f * worse(L_FOOT, R_FOOT)); }
    float hitFactor() { return Math.max(0.5f, 1f - 0.05f * worse(L_ARM, R_ARM) - 0.05f * worse(L_HAND, R_HAND) - 0.04f * painLevel()); }

    /** The worst thing on a body part, for the picture on the health screen: 0 fine, 1 dressed, 2 scratch, 3 cut, 4 bite. */
    int partState(int part) {
        int s = 0;
        for (Wound w : wounds) if (w.part == part) s = Math.max(s, w.bandaged ? 1 : w.kind == BITE ? 4 : w.kind == SCRATCH ? 2 : 3);
        return s;
    }

    void reset() { wounds.clear(); infected = false; infectedHours = 0f; sick = 0f; }

    void save(Properties p) {
        StringBuilder b = new StringBuilder();
        for (Wound w : wounds) b.append(b.length() == 0 ? "" : ";").append(w.part).append(':').append(w.kind).append(':').append(w.age).append(':').append(w.bandaged ? 1 : 0);
        p.setProperty("wounds", b.toString());
        p.setProperty("infection", infected ? String.valueOf(infectedHours) : "-1");
        p.setProperty("sick", String.valueOf(sick));
    }

    void load(Properties p) {
        reset();
        for (String s : p.getProperty("wounds", "").split(";")) {
            String[] a = s.split(":");
            if (a.length < 4) continue;
            Wound w = add(Integer.parseInt(a[0]), Integer.parseInt(a[1]));
            w.age = Float.parseFloat(a[2]); w.bandaged = a[3].equals("1");
        }
        float i = Float.parseFloat(p.getProperty("infection", "-1"));
        infected = i >= 0f; infectedHours = Math.max(0f, i);
        sick = Float.parseFloat(p.getProperty("sick", "0"));
    }
}
