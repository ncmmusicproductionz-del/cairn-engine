package cairn.render;

/**
 * The height of the ground under a point, in metres above Cairn's flat ground. Cairn itself is flat:
 * this is 0 everywhere until a mod (Hills) gives it a shape with {@link Cairn#setGroundHeight}.
 * Everything drawn in the world (the map, buildings, models, people, cars, the camera) is lifted by it;
 * walking and collisions stay on the map's own flat grid.
 */
public final class Ground {
    /** A ground shape: metres up at world tile position (x, z). Must be cheap and safe to call from any thread. */
    public interface Height { float at(float x, float z); }

    static volatile Height height;

    /** Metres to lift whatever stands at (x, z). */
    public static float at(float x, float z) {
        Height h = height;
        if (h == null) return 0f;
        try { return h.at(x, z); } catch (RuntimeException e) { return 0f; }
    }

    static boolean on() { return height != null; }

    private Ground() {}
}
