/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.FrameSnapshot;
import cairn.view.CameraRig;
import org.joml.Vector3f;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.vehicles.BaseVehicle;

/**
 * Light cones for the 3D view (main thread, every frame): flashlights carried by players, the
 * headlights of cars, and the small lights of vehicles (tail and brake lights, police and
 * ambulance light bars). The game already lights the tiles these lights reach; in 3D they add
 * the shape - a beam with a bright core and soft edge on walls, floors and wet ground.
 *
 * The nearest few to the camera's subject are kept (FrameSnapshot.MAX_SPOTS). By day they fade
 * almost out, as they do in the game.
 */
final class Lights {

    private Lights() {}

    private static final float H = CameraRig.LEVEL_HEIGHT;
    private static final Vector3f fwd = new Vector3f();

    // candidates, sorted by distance before they go into the snapshot
    private static final int CAP = 24;
    private static final float[][] cand = new float[CAP][13];
    private static int nc;

    static void capture(IsoCell cell, float cx, float cy, float radius, FrameSnapshot s) {
        s.spotCount = 0;
        nc = 0;
        if (!s.lightCones || cell == null) return;
        float night = 1f - 0.85f * Math.max(0f, Math.min(1f, s.daylight));
        float r2 = (radius + 6f) * (radius + 6f);
        try {
            for (IsoMovingObject m : cell.getObjectList()) {
                if (!(m instanceof IsoPlayer p) || p.isDead()) continue;
                float dx = p.getX() - cx, dy = p.getY() - cy;
                if (dx * dx + dy * dy > r2) continue;
                torch(p, night, dx * dx + dy * dy);
            }
        } catch (RuntimeException ignored) {
            // a list changing under us: no cones this frame
        }
        try {
            for (BaseVehicle v : cell.getVehicles()) {
                float dx = v.getX() - cx, dy = v.getY() - cy;
                if (dx * dx + dy * dy > r2) continue;
                vehicle(v, night, dx * dx + dy * dy);
            }
        } catch (RuntimeException ignored) {
        }
        // nearest first
        for (int i = 1; i < nc; i++) {
            float[] k = cand[i];
            int j = i - 1;
            while (j >= 0 && cand[j][12] > k[12]) { cand[j + 1] = cand[j]; j--; }
            cand[j + 1] = k;
        }
        for (int i = 0; i < nc && s.spotCount < FrameSnapshot.MAX_SPOTS; i++) {
            float[] c = cand[i];
            s.addSpot(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8], c[9], c[10], c[11]);
        }
    }

    private static void add(float x, float y, float z, float reach, float dx, float dy, float dz, float cosOuter,
                            float r, float g, float b, float cosInner, float dist2) {
        if (nc >= CAP) return;
        float[] c = cand[nc];
        if (c == null) c = cand[nc] = new float[13];
        nc++;
        c[0] = x; c[1] = y; c[2] = z; c[3] = reach; c[4] = dx; c[5] = dy; c[6] = dz; c[7] = cosOuter;
        c[8] = r; c[9] = g; c[10] = b; c[11] = cosInner; c[12] = dist2;
    }

    private static void torch(IsoPlayer p, float night, float d2) {
        InventoryItem it = p.getActiveLightItem();
        if (it == null || !it.isEmittingLight()) return;
        float fx = p.getForwardDirectionX(), fy = p.getForwardDirectionY();
        float l = (float) Math.sqrt(fx * fx + fy * fy);
        if (l < 1e-4f) return;
        fx /= l; fy /= l;
        float strength = Math.max(0.3f, Math.min(1.5f, it.getLightStrength()));
        float reach = Math.max(5f, Math.min(22f, it.getLightDistance() * 1.1f));
        float x = p.getX() + fx * 0.25f, y = p.getZ() * H + 1.25f, z = p.getY() + fy * 0.25f;
        float k = strength * night * 1.4f;
        if (it.isTorchCone()) {
            float outer = Math.max(0.8f, Math.min(0.95f, it.getTorchDot() - 0.04f));
            float inner = outer + (1f - outer) * 0.6f;
            // aimed slightly down, as you hold one
            add(x, y, z, reach, fx, -0.18f, fy, outer, 1.0f * k, 0.95f * k, 0.82f * k, inner, d2);
        } else {
            // a lantern or a lighter: light all round, close by
            add(x, y - 0.2f, z, Math.min(reach, 7f), 0, -1, 0, -1f, 1.0f * k * 0.6f, 0.78f * k * 0.6f, 0.5f * k * 0.6f, 0f, d2);
        }
    }

    private static void vehicle(BaseVehicle v, float night, float d2) {
        Vector3f f = v.getForwardVector(fwd);
        float fx = f.x, fz = f.z;                     // physics (x, up, z) == world (x, height, y)
        float l = (float) Math.sqrt(fx * fx + fz * fz);
        if (l < 1e-4f) return;
        fx /= l; fz /= l;
        float sx = -fz, sz = fx;                      // to the vehicle's side
        Vector3f ext = v.getScript() == null ? null : v.getScript().getExtents();
        float w = ext == null ? 1.8f : ext.x, h = ext == null ? 1.5f : ext.y, len = ext == null ? 4.5f : ext.z;
        float x = v.getX(), y = v.getZ() * H, z = v.getY();
        boolean head = v.getHeadlightsOn() && v.getHeadlightCanEmmitLight();
        if (head) {
            float k = night * 1.6f;
            for (int side = -1; side <= 1; side += 2) {
                float hx = x + fx * len * 0.5f + sx * w * 0.32f * side, hz = z + fz * len * 0.5f + sz * w * 0.32f * side;
                add(hx, y + Math.min(0.8f, h * 0.45f), hz, 20f, fx, -0.07f, fz, 0.86f, 1.0f * k, 0.96f * k, 0.86f * k, 0.95f, d2);
            }
        }
        boolean brake = v.getStoplightsOn();
        if (brake || head) {
            float k = (brake ? 1.0f : 0.35f) * Math.max(night, brake ? 0.5f : 0f);
            if (k > 0.01f)
                add(x - fx * (len * 0.5f + 0.2f), y + Math.min(0.8f, h * 0.45f), z - fz * (len * 0.5f + 0.2f), 4.5f,
                        -fx, -0.3f, -fz, 0.2f, 1.0f * k, 0.08f * k, 0.05f * k, 0.6f, d2 + 1f);
        }
        try {
            if (v.lightbarLightsMode != null && v.lightbarLightsMode.isEnable()) {
                boolean red = (v.lightbarLightsMode.getLightTexIndex() & 1) == 0;
                float k = 1.3f * Math.max(night, 0.45f);
                add(x, y + h + 0.4f, z, 9f, 0, -1, 0, -1f, red ? 1.0f * k : 0.1f * k, 0.08f * k, red ? 0.08f * k : 1.0f * k, 0f, d2 + 0.5f);
            }
        } catch (RuntimeException ignored) {
        }
    }
}
