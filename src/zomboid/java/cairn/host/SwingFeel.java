package cairn.host;

/**
 * How a melee swing feels in first person: the view leans into the swing, jolts when the blow
 * lands, and holds for a moment on a hit (longer for heavy weapons and killing blows). Each
 * offset is a spring that settles back on its own.
 */
public final class SwingFeel {
    /** One way of swinging: the lean while winding through it and the jolt when it connects (radians). */
    private record Style(float swingPitch, float swingYaw, float hitPitch, float hitYaw, float hold) {}

    // pitch down is positive here: the view dips; yaw positive turns the view right
    private static final Style ACROSS = new Style(0.04f, -0.07f, 0.025f, 0.05f, 0.06f);     // bats, clubs: a sideways sweep
    private static final Style OVERHEAD = new Style(-0.055f, -0.015f, 0.065f, 0.01f, 0.09f);     // axes, sledges: up, then down hard
    private static final Style THRUST = new Style(-0.012f, 0f, 0.03f, 0f, 0.045f);              // knives, spears: a short jab
    private static final Style FISTS = new Style(0.012f, -0.035f, 0.02f, 0.025f, 0.03f);

    private static final Spring pitch = new Spring(), yaw = new Spring();
    private static float hold;

    static float pitch() { return pitch.value; }
    static float yaw() { return yaw.value; }
    /** True while the blow holds, so the swing's animation waits. */
    static boolean holding() { return hold > 0f; }

    private static Style style(String skill) {
        return switch (skill) {
            case "Axe", "Blunt" -> OVERHEAD;
            case "SmallBlade", "Spear" -> THRUST;
            case "SmallBlunt", "LongBlade" -> ACROSS;
            case "" -> FISTS;
            default -> ACROSS;
        };
    }

    private static float heft(float weight, boolean twoHanded) {
        return twoHanded ? 1.35f : 1f + Math.min(0.4f, Math.max(0f, weight) * 0.1f);
    }

    public static void swung(String skill, float weight, boolean twoHanded) {
        Style s = style(skill);
        float k = heft(weight, twoHanded);
        pitch.velocity += s.swingPitch() * k * 9f;
        yaw.velocity += s.swingYaw() * k * 9f;
    }

    public static void landed(String skill, float weight, boolean twoHanded, boolean killed) {
        Style s = style(skill);
        float k = heft(weight, twoHanded);
        pitch.velocity += s.hitPitch() * k * 14f;
        yaw.velocity += s.hitYaw() * k * 14f;
        hold = Math.max(hold, s.hold() * k + (killed ? 0.035f : 0f));
    }

    /** Guns: the view kicks up and settles (heavier recoil = bigger kick). */
    public static void fired(float recoil) {
        float k = Math.max(0.4f, Math.min(2.5f, recoil / 15f));
        pitch.velocity -= 0.05f * k * 14f;
        yaw.velocity += (float) ((Math.random() - 0.5) * 0.02 * k * 14f);
    }

    private static long last;

    static void update(float dt) {
        hold = Math.max(0f, hold - dt);
        float step = Math.min(dt, 0.05f);
        pitch.settle(step, 0.22f);
        yaw.settle(step, 0.22f);
    }

    /** The first-person view turned by the current lean and jolt, about the eye. */
    static cairn.view.CameraState apply(cairn.view.CameraState c) {
        long now = System.nanoTime();
        update(last == 0 ? 0f : Math.min(0.1f, (now - last) / 1e9f));
        last = now;
        if (!CairnSettings.flag("fpSwingFeel", true)) return c;
        if (c.ortho() || (pitch.value == 0f && yaw.value == 0f)) return c;
        float dx = c.targetX() - c.eyeX(), dy = c.targetY() - c.eyeY(), dz = c.targetZ() - c.eyeZ();
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f) return c;
        double flat = Math.hypot(dx, dz), heading = Math.atan2(dx, dz), up = Math.atan2(dy, flat);
        heading -= yaw.value;
        up = Math.max(-1.5, Math.min(1.5, up - pitch.value));
        float nx = (float) (Math.cos(up) * Math.sin(heading)) * len, ny = (float) Math.sin(up) * len, nz = (float) (Math.cos(up) * Math.cos(heading)) * len;
        return new cairn.view.CameraState(false, c.eyeX(), c.eyeY(), c.eyeZ(), c.eyeX() + nx, c.eyeY() + ny, c.eyeZ() + nz, c.fovYDeg(), c.orthoHalfHeight(), c.near(), c.far());
    }

    static void reset() { pitch.value = pitch.velocity = yaw.value = yaw.velocity = 0f; hold = 0f; }

    /** A critically damped spring pulled back to zero: it settles in about {@code settle} seconds without bouncing. */
    private static final class Spring {
        float value, velocity;

        void settle(float dt, float settle) {
            float w = 4.6f / settle;      // ~99% settled after `settle` seconds
            float e = (float) Math.exp(-w * dt);
            float x = value, v = velocity, c = v + w * x;
            value = (x + c * dt) * e;
            velocity = (v - w * c * dt) * e;
            if (Math.abs(value) < 1e-5f && Math.abs(velocity) < 1e-4f) value = velocity = 0f;
        }
    }

    private SwingFeel() {}
}
