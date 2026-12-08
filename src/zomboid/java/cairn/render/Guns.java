package cairn.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import static org.lwjgl.opengl.GL33.*;

/** How a gun is held and worked: where it sits, where each hand goes, and every moving part. */
final class Guns {
    static float raise = 1f;       // 0 lowered out of sight, 1 ready
    static float slideBack, boltBack, pump, leverOpen, shake;
    static float cycle = -1f;      // working the action after a shot, 0 to 1
    static float cycleTotal = 0.55f;
    static float reloadTotal = 1f;
    static float low;              // carried low while running
    static boolean empty;
    static final List<float[]> brass = new ArrayList<>();   // x y z vx vy vz life
    static final List<float[]> mags = new ArrayList<>();    // x y z vy yaw life
    static Inventory.Item shown;
    static GunModels.Model magModel;
    static final Vector3f muzzle = new Vector3f(), port = new Vector3f();
    static boolean placed;
    static boolean magOut, magDropped;
    private static float sway;

    static boolean oneAtATime(Inventory.Item i) { String k = i.reloadKind; return k.contains("shotgun") || k.contains("nomag") || k.contains("revolver") || k.contains("lever"); }

    static float ease(float a) { a = Math.max(0f, Math.min(1f, a)); return a * a * (3f - 2f * a); }
    private static float band(float t, float a, float b) { return ease((t - a) / (b - a)); }

    /** Fire: the kick, and the parts that move by themselves. */
    static void fired(GunModels.Model m, boolean lastRound) {
        shake = 1f;
        empty = lastRound;
        switch (m.style) {
            case "pistol" -> slideBack = 1f;
            case "ar" -> boltBack = 1f;
            case "pump", "bolt", "lever" -> { cycle = 0f; cycleTotal = m.style.equals("pump") ? 0.5f : 0.62f; }
            default -> { }
        }
        // a spent case out of the side, except where it stays in the gun
        if (!m.style.equals("revolver") && !m.style.equals("double") && !m.style.equals("pump") && !m.style.equals("bolt") && !m.style.equals("lever")) throwCase();
    }
    static void throwCase() {
        float rx = TestArea.fz, rz = -TestArea.fx;      // to the right of where you're facing
        brass.add(new float[]{port.x, port.y, port.z, -rx * (1.1f + TestArea.rnd.nextFloat()) * -1f, 1.1f + TestArea.rnd.nextFloat() * 0.7f, -rz * (1.1f + TestArea.rnd.nextFloat()) * -1f, 0.75f});
    }

    static void update(float dt, Inventory.Item held, boolean running) {
        if (held != shown) { shown = held; raise = 0f; cycle = -1f; magOut = false; magDropped = false; empty = false; }
        raise = Math.min(1f, raise + dt * 3.2f);
        low += ((running ? 1f : 0f) - low) * Math.min(1f, dt * 8f);
        shake = Math.max(0f, shake - dt * 8f);
        if (slideBack > 0f && !empty) slideBack = Math.max(0f, slideBack - dt * 14f);
        boltBack = Math.max(0f, boltBack - dt * 18f);
        sway += dt;
        pump = 0f; leverOpen = 0f;
        if (cycle >= 0f) {
            float was = cycle;
            cycle += dt / cycleTotal;
            float c = Math.min(1f, cycle), open = band(c, 0.1f, 0.45f) * (1f - band(c, 0.55f, 0.9f));
            if (shown != null) { pump = open; leverOpen = open; boltBack = open; }
            if (was < 0.45f && cycle >= 0.45f) throwCase();
            if (cycle >= 1f) cycle = -1f;
        }
        for (var it = brass.iterator(); it.hasNext(); ) {
            float[] c = it.next();
            c[0] += c[3] * dt; c[1] += c[4] * dt; c[2] += c[5] * dt; c[4] -= 9.8f * dt;
            float floor = TestArea.playerZ * CameraRig_H + 0.015f;
            if (c[1] < floor) { c[1] = floor; c[4] = Math.abs(c[4]) * 0.3f; c[3] *= 0.4f; c[5] *= 0.4f; }
            c[6] -= dt;
            if (c[6] <= 0f) it.remove();
        }
        for (var it = mags.iterator(); it.hasNext(); ) {
            float[] c = it.next();
            c[3] -= 9.8f * dt; c[1] += c[3] * dt;
            float floor = TestArea.playerZ * CameraRig_H + 0.02f;
            if (c[1] < floor) { c[1] = floor; c[3] = 0f; }
            c[5] -= dt;
            if (c[5] <= 0f) it.remove();
        }
    }
    private static final float CameraRig_H = 2.44949f;

    /** Everything about the hold in one go. */
    static final class Hold {
        Matrix4f gun;      // gun metres into the body's own space
        final Vector3f rH = new Vector3f(), rF = new Vector3f(), rT = new Vector3f();
        final Vector3f lH = new Vector3f(), lF = new Vector3f(), lT = new Vector3f();
        float magDrop; boolean magInLeft; boolean showMag = true;
        float rackBack, leverAngle, cylOut, breakOpen;
    }

    /**
     * Where the gun and hands are. Body space: z forward, y up, side is the sign of x on your right.
     * base is the point it all hangs from: the eyes in first person, the chest otherwise.
     */
    /** How far below level the gun points, in radians. */
    static float aimDown;
    static Hold pose(GunModels.Model m, Inventory.Item item, Vector3f base, float side, boolean first, float aim, boolean moving, float unit, float reloadT) {
        Hold h = new Hold();
        float s = side;
        boolean longArm = m.twoHands;
        // ---- at rest and at the sights, in body units from the base
        float hipX, hipY, hipZ;
        if (first) { hipX = longArm ? s * 0.06f : s * 0.062f; hipY = longArm ? -0.105f : -0.115f; hipZ = longArm ? 0.17f : 0.3f; }
        else { hipX = longArm ? s * 0.05f : s * 0.015f; hipY = longArm ? 0.0f : 0.02f; hipZ = longArm ? 0.17f : 0.3f; }
        // pumps and doubles have a raised stock behind the bead: the eye sits a little higher on them
        float adsY = -(m.sightY + (m.style.equals("pump") || m.style.equals("double") ? 0.032f : 0f)) / unit, adsZ = longArm ? 0.19f : 0.34f;
        float a = first ? ease(aim) : 0f;
        float x = hipX + (0f - hipX) * a, y = hipY + (adsY - hipY) * a, z = hipZ + (adsZ - hipZ) * a;
        float pitch = 0f, roll = 0f, yaw = (first ? -s * 0.05f : 0f) * (1f - a);
        // ---- life: breathing, walking, a stock pushing back when it fires
        float idle = (float) Math.sin(sway * 1.3f) * 0.0028f * (1f - a * 0.7f);
        float step = moving ? (float) Math.sin(sway * 8.5f) * 0.0065f * (1f - a * 0.6f) : 0f, stepSide = moving ? (float) Math.cos(sway * 4.25f) * 0.006f * (1f - a * 0.6f) : 0f;
        y += idle + step; x += stepSide;
        pitch -= aimDown; y -= aimDown * 0.14f; z -= aimDown * 0.05f;
        float k = shake * shake;
        boolean heavy = m.style.equals("pump") || m.style.equals("double") || m.style.equals("bolt") || m.style.equals("lever");
        z -= k * (heavy ? 0.05f : 0.022f); y += k * (heavy ? 0.012f : 0.006f); pitch += k * (heavy ? 0.16f : 0.09f);
        // ---- brought up from below, or carried low on the run
        y -= (1f - ease(raise)) * 0.32f; pitch -= (1f - ease(raise)) * 0.7f;
        y -= low * 0.06f; pitch -= low * 0.55f; yaw += low * s * -0.45f; x -= low * s * -0.03f; z -= low * 0.04f;

        // ---- the left hand's job: where it goes unless it's busy
        Vector3f leftAt = new Vector3f(longArm ? -s * 0.012f : -s * 0.018f, m.foreY - (longArm ? 0.016f : 0f), longArm ? Math.min(m.foreZ, 0.27f) : m.foreZ + 0.002f);
        boolean leftOnGun = true;
        Vector3f leftBody = null;

        // ---- working the action
        if (cycle >= 0f) {
            float c = Math.min(1f, cycle), open = band(c, 0.1f, 0.45f) * (1f - band(c, 0.55f, 0.9f));
            if (m.style.equals("pump")) { h.rackBack = open * 0.085f; leftAt.z -= open * 0.085f; pitch += open * 0.04f; }
            if (m.style.equals("lever")) { h.leverAngle = open * 0.95f; pitch -= open * 0.05f; }
            if (m.style.equals("bolt")) { roll += open * 0.18f * s; pitch += open * 0.05f; }
        }

        // ---- reloading
        if (reloadT >= 0f) {
            float r = reloadT;
            if (m.style.equals("pistol") || m.style.equals("ar")) {
                float tilt = band(r, 0f, 0.14f) * (1f - band(r, 0.82f, 1f));
                pitch += tilt * (longArm ? 0.2f : 0.45f); roll += tilt * s * (longArm ? 0.55f : 0.35f);
                if (first) { y += tilt * 0.035f; x -= tilt * s * 0.05f; z -= tilt * 0.07f; } else { y -= tilt * 0.035f; z -= tilt * 0.03f; x -= tilt * s * 0.03f; }
                h.showMag = !(r > 0.2f && r < 0.5f);
                if (r > 0.2f && !magOut) magOut = true;
                h.magDrop = r < 0.2f ? band(r, 0.13f, 0.2f) * 0.06f : 0f;
                Vector3f magSpot = new Vector3f(0f, m.magY, m.magZ);
                if (r < 0.5f) {
                    // down to the belt for a fresh one
                    float go = band(r, 0.2f, 0.45f);
                    leftBody = new Vector3f(base).add(-s * 0.15f, (first ? -0.45f : -0.3f), first ? 0.08f : 0.05f);
                    leftAt.set(magSpot);
                    h.lH.set(go);
                } else if (r < 0.74f) {
                    float go = band(r, 0.5f, 0.68f);
                    h.magInLeft = true;
                    h.magDrop = (1f - band(r, 0.68f, 0.74f)) * 0.09f;
                    leftBody = new Vector3f(base).add(-s * 0.15f, (first ? -0.45f : -0.3f), first ? 0.08f : 0.05f);
                    leftAt.set(magSpot).add(0f, -h.magDrop, 0f);
                    h.lH.set(1f - go);
                } else {
                    // and work the action to chamber a round
                    float back = band(r, 0.8f, 0.87f) * (1f - band(r, 0.87f, 0.93f));
                    if (m.style.equals("pistol")) { slideBack = empty ? (r > 0.92f ? 0f : 1f) : back; if (r > 0.92f) empty = false; }
                    else { boltBack = back; if (r > 0.92f) empty = false; }
                    Vector3f rack = new Vector3f(longArm ? -s * 0.018f : 0f, m.sightY - 0.012f, m.rackZ - back * (longArm ? 0.07f : 0.05f));
                    float toRack = band(r, 0.74f, 0.8f) * (1f - band(r, 0.93f, 1f));
                    leftAt.lerp(rack, toRack);
                }
            } else if (m.style.equals("pump") || m.style.equals("bolt") || m.style.equals("lever")) {
                // one round at a time into the side of the gun
                float tilt = 0.5f * (float) Math.sin(r * Math.PI);
                roll += tilt * s * 0.7f; pitch += tilt * 0.22f; y += tilt * (first ? 0.12f : -0.03f);
                float fetch = (float) Math.sin(Math.min(1f, r * 1.1f) * Math.PI);
                leftAt.lerp(new Vector3f(-s * 0.02f, m.magY - 0.01f, m.magZ - 0.02f), Math.min(1f, r * 4f) * (1f - band(r, 0.9f, 1f)));
                leftBody = new Vector3f(base).add(-s * 0.12f, first ? -0.42f : -0.28f, first ? 0.1f : 0.06f);
                h.lH.set(fetch);
            } else if (m.style.equals("double")) {
                float open = band(r, 0.08f, 0.22f) * (1f - band(r, 0.82f, 0.95f));
                h.breakOpen = open * 0.65f;
                pitch += open * 0.1f;
                if (first) y += open * 0.08f;
                float fetch = band(r, 0.25f, 0.45f) * (1f - band(r, 0.6f, 0.78f));
                leftBody = new Vector3f(base).add(-s * 0.12f, first ? -0.42f : -0.28f, first ? 0.1f : 0.06f);
                h.lH.set(fetch);
            } else {
                // a revolver: swing the cylinder out, feed it, swing it home
                float open = band(r, 0.05f, 0.2f) * (1f - band(r, 0.82f, 0.95f));
                h.cylOut = open;
                roll += open * s * 0.5f; pitch += open * 0.32f; y += open * (first ? 0.1f : -0.03f);
                float fetch = (float) Math.sin(Math.min(1f, r * 1.05f) * Math.PI);
                leftBody = new Vector3f(base).add(-s * 0.13f, first ? -0.4f : -0.27f, first ? 0.12f : 0.07f);
                h.lH.set(fetch);
            }
        }
        // ---- the gun itself
        float gx = base.x + x, gy = base.y + y, gz = base.z + z;
        h.gun = new Matrix4f().translate(gx, gy, gz).rotateY(yaw).rotateX(-pitch).rotateZ(roll).scale(1f / unit);
        // ---- the hands
        Vector3f rFd = new Vector3f(-s * 0.72f, -0.24f, 0.62f).normalize(), rTd = new Vector3f(-s * 0.1f, 0.55f, 0.82f).normalize();
        Vector3f rPt = new Vector3f(s * 0.0065f, -0.008f, -0.022f);
        Vector3f lFd, lTd;
        if (longArm) { lFd = new Vector3f(s * 0.86f, -0.22f, 0.42f).normalize(); lTd = new Vector3f(s * 0.1f, 0.62f, 0.78f).normalize(); }
        else { lFd = new Vector3f(s * 0.72f, -0.2f, 0.65f).normalize(); lTd = new Vector3f(s * 0.06f, 0.58f, 0.8f).normalize(); }
        h.gun.transformPosition(rPt, h.rH);
        h.gun.transformDirection(rFd, h.rF).normalize();
        h.gun.transformDirection(rTd, h.rT).normalize();
        Vector3f lOnGun = h.gun.transformPosition(new Vector3f(leftAt));
        float busy = h.lH.x;
        h.lH.set(lOnGun);
        if (leftBody != null) h.lH.lerp(leftBody, busy);
        h.gun.transformDirection(lFd, h.lF).normalize();
        h.gun.transformDirection(lTd, h.lT).normalize();
        h.rF.normalize(); h.rT.normalize();
        // the mag falling
        if (m.style.equals("pistol") || m.style.equals("ar")) {
            if (reloadT >= 0.2f && reloadT < 0.5f && !magDropped) magDropped = true;
            if (reloadT < 0f) { magDropped = false; magOut = false; }
        }
        return h;
    }

    /** Parts, with their moving bits where they belong. */
    static void drawGun(Characters people, GunModels.Model m, Matrix4f worldGun, Hold h) {
        GunModels.drawPart(people, m, "body", worldGun);
        float slideTravel = 0.038f * Math.min(1f, slideBack);
        GunModels.drawPart(people, m, "slide", new Matrix4f(worldGun).translate(0f, 0f, -slideTravel));
        GunModels.drawPart(people, m, "bolt", new Matrix4f(worldGun).translate(0f, 0f, -0.065f * boltBack));
        GunModels.drawPart(people, m, "pump", new Matrix4f(worldGun).translate(0f, 0f, h == null ? 0f : -h.rackBack));
        float bo = h == null ? 0f : h.breakOpen;
        GunModels.drawPart(people, m, "barrels", new Matrix4f(worldGun).translate(0f, 0.04f, 0.1f).rotateX(bo).translate(0f, -0.04f, -0.1f));
        float la = h == null ? 0f : h.leverAngle;
        GunModels.drawPart(people, m, "lever", new Matrix4f(worldGun).translate(0f, 0.05f, 0.03f).rotateX(la).translate(0f, -0.05f, -0.03f));
        float co = h == null ? 0f : h.cylOut;
        GunModels.drawPart(people, m, "cyl", new Matrix4f(worldGun).translate(-co * 0.032f, -co * 0.012f, 0f).rotateZ(co * 0.5f));
        if (h == null || h.showMag) GunModels.drawPart(people, m, "mag", new Matrix4f(worldGun).translate(0f, h == null ? 0f : -h.magDrop, 0f));
    }

    /** Spent cases and dropped magazines, flying and falling. */
    static void drawLoose(Characters people, GunModels.Model m, float[] fxOut) { }

    /** Records where the muzzle and port are, for the flash and the case. */
    static void note(GunModels.Model m, Matrix4f worldGun) {
        worldGun.transformPosition(new Vector3f(0f, m.muzzleY, m.muzzleZ), muzzle);
        worldGun.transformPosition(new Vector3f(-0.02f, m.ejectY, m.ejectZ), port);
        placed = true;
    }
}
