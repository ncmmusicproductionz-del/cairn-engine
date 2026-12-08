/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

/**
 * The third-person camera driven by the mouse: it orbits a pivot at the character's shoulders,
 * looking along the mouse-look angles, pushed out behind and to one side.
 *
 * Render space: x east, y up, z south (game y). Yaw 0 looks south, PI/2 east (as {@link MouseLook});
 * pitch is positive looking up.
 *
 * Pure maths: the main thread works out the boom length (shortened by walls) and the height
 * limits; the render thread calls {@link #pose} again with the newest mouse angles so the view
 * turns in the frame the mouse moved.
 */
public final class OrbitCamera {

    private OrbitCamera() {}

    /**
     * @param px,py,pz  pivot (render space)
     * @param boom      distance behind the pivot
     * @param shoulder  sideways offset, + = camera to the right of the character (over the right shoulder)
     * @param minY,maxY the eye stays between these heights (ground: the boom shortens; ceiling: the camera slides under it)
     */
    public static CameraState pose(float px, float py, float pz, float yaw, float pitch, float boom, float shoulder,
                                   float minY, float maxY, float fovDeg, float near, float far) {
        float cp = (float) Math.cos(pitch);
        float dx = (float) Math.sin(yaw) * cp, dy = (float) Math.sin(pitch), dz = (float) Math.cos(yaw) * cp;
        // right of the view, seen from above (game x east, y south): facing south (+z) the right is west (-x)
        float rx = -(float) Math.cos(yaw), rz = (float) Math.sin(yaw);
        float b = boom;
        // looking up: the camera would go under the ground, so it comes in toward the character
        if (dy > 1e-4f && py - dy * b < minY) b = Math.max(0.9f, (py - minY) / dy);
        // looking down under a ceiling: the camera slides along the ceiling at full distance
        // (shortening it there would put the camera on top of the character's head)
        float ex = px - dx * b + rx * shoulder;
        float ey = py - dy * b;
        float ez = pz - dz * b + rz * shoulder;
        ey = Math.max(minY, Math.min(maxY, ey));
        // aim point at about the pivot's distance, so blends between views keep a sensible orbit radius
        float reach = Math.max(1f, b);
        return new CameraState(false, ex, ey, ez, ex + dx * reach, ey + dy * reach, ez + dz * reach,
                fovDeg, 0f, near, far);
    }

    /** Unit view direction {x, y, z} for the angles. */
    public static float[] direction(float yaw, float pitch) {
        float cp = (float) Math.cos(pitch);
        return new float[]{(float) Math.sin(yaw) * cp, (float) Math.sin(pitch), (float) Math.cos(yaw) * cp};
    }
}
