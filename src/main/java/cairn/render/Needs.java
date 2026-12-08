package cairn.render;

import java.util.Properties;

/** What your body wants: food, water, sleep, breath and calm. Cairn's own rules and numbers. */
final class Needs {
    /** 0 is fine, 1 is as bad as it gets; endurance is the other way up, 1 is fresh. */
    float hunger, thirst, tired, endurance = 1f, panic;
    boolean asleep, inBed;
    float hungerRate = 1f, thirstRate = 1f, tiredRate = 1f, panicRate = 1f, breathRate = 1f;

    private static int up(float v, float a, float b, float c, float d) { return v >= d ? 4 : v >= c ? 3 : v >= b ? 2 : v >= a ? 1 : 0; }
    int hungerLevel() { return up(hunger, 0.15f, 0.3f, 0.5f, 0.75f); }
    int thirstLevel() { return up(thirst, 0.15f, 0.3f, 0.55f, 0.8f); }
    int tiredLevel() { return up(tired, 0.5f, 0.65f, 0.8f, 0.92f); }
    int enduranceLevel() { return up(1f - endurance, 0.25f, 0.5f, 0.75f, 0.92f); }
    int panicLevel() { return up(panic, 0.15f, 0.35f, 0.6f, 0.85f); }

    /** You can't sprint on empty lungs: it comes back once you've got your breath. */
    boolean winded;
    boolean canRun() { return !winded && !asleep; }
    float moveFactor() { return 1f - 0.07f * tiredLevel() - 0.05f * enduranceLevel(); }
    float hitFactor() { return 1f - 0.08f * panicLevel() - 0.08f * enduranceLevel() - 0.05f * tiredLevel(); }
    float swingFactor() { return 1f + 0.1f * enduranceLevel() + 0.05f * tiredLevel(); }

    /**
     * Moves everything on.
     * @param dt real seconds
     * @param hours game hours that passed
     * @param threat 0 to 1, how close the nearest zombie is
     * @return change to health
     */
    float update(float dt, float hours, boolean running, boolean moving, float threat) {
        float slow = asleep ? 0.5f : 1f;
        hunger = clamp(hunger + 0.03f * hours * slow * hungerRate);
        thirst = clamp(thirst + 0.045f * hours * slow * thirstRate);
        if (asleep) tired = clamp(tired - (inBed ? 0.13f : 0.07f) * hours);
        else tired = clamp(tired + 0.04f * hours * tiredRate);

        if (running && !asleep) endurance = clamp(endurance - 0.045f * dt * breathRate);
        else endurance = clamp(endurance + (moving ? 0.018f : 0.04f) * dt * (asleep ? 3f : 1f));
        if (endurance < 0.08f) winded = true;
        if (endurance > 0.3f) winded = false;

        if (threat > 0f) panic = clamp(panic + threat * 0.22f * dt * panicRate);
        else panic = clamp(panic - 0.05f * dt);

        float health = 0f;
        if (hungerLevel() >= 4) health -= 7f * hours;
        if (thirstLevel() >= 4) health -= 11f * hours;
        if (hungerLevel() <= 2 && thirstLevel() <= 2 && tiredLevel() <= 3) health += (asleep ? 14f : 7f) * hours;
        return health;
    }

    /** What you've eaten and drunk: the game's items give these as negative hundredths. */
    void consume(float hungerChange, float thirstChange) {
        hunger = clamp(hunger + hungerChange / 100f);
        thirst = clamp(thirst + thirstChange / 100f);
    }

    void reset() { hunger = thirst = tired = panic = 0f; endurance = 1f; asleep = false; inBed = false; winded = false; }

    void save(Properties p) { p.setProperty("needs", hunger + "," + thirst + "," + tired + "," + endurance + "," + panic); }

    void load(Properties p) {
        reset();
        String[] a = p.getProperty("needs", "0,0,0,1,0").split(",");
        hunger = Float.parseFloat(a[0]); thirst = Float.parseFloat(a[1]); tired = Float.parseFloat(a[2]); endurance = Float.parseFloat(a[3]); panic = Float.parseFloat(a[4]);
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
