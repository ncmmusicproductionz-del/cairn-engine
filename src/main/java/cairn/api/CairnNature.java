/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.api;

/**
 * Where an add-on nature mod (AtomicsNature) plugs into Cairn. Small and versioned: an add-on
 * checks {@link #API_VERSION} before registering and stays off if it is older than it needs.
 *
 * <ul>
 *   <li>Tree instances: while the world scanner builds, each game tree is offered to
 *   {@link Nature#tree}. Returning true means the add-on draws it, and Cairn skips its own
 *   trunk planes and crown for that tree.</li>
 *   <li>Drawing: {@link Nature#draw} runs on the render thread right after Cairn's world
 *   (statics and models) with the frame's matrices; {@link Nature#drawShadow} runs inside
 *   Cairn's sun shadow map so the add-on's trees cast real shadows.</li>
 * </ul>
 * API 2: every world scan is bracketed by {@link Nature#scanStart} and {@link Nature#scanDone};
 * the add-on collects trees between them and swaps them in at scanDone, the moment Cairn's new
 * world goes live (so a felled tree simply is not in the next list).
 * Particles and post-effects are planned for a later version.
 */
public final class CairnNature {

    /** Bumped whenever the interface below changes. */
    public static final int API_VERSION = 5;   // 2: scanStart / scanDone; 3: shadow map, player, ground tiles; 4: objects, walls; 5: tree crowns

    private CairnNature() {}

    /** Frame data handed to the add-on (column-major 4x4 matrices, world units = tiles). */
    public interface Frame {
        float[] view();
        float[] proj();
        float[] lightViewProj();     // only meaningful in drawShadow
        float[] eye();               // x, y (up), z
        float[] sunDir();
        float daylight();
        float windSpeed();
        double seconds();            // animation clock
        boolean ortho();
        // API 3 -----------------------------------------------------------------------
        /** Cairn's sun shadow map (GL depth texture, compare mode on: sample as sampler2DShadow), 0 = none this frame. */
        default int shadowTexture() { return 0; }
        /** World -> shadow map coordinates (0..1, bias included), column-major. */
        default float[] shadowMat() { return null; }
        /** Shadowed area: centre x, centre z, radius (fade the shadow out toward its edge). */
        default float[] shadowArea() { return null; }
        /** 0 = no sun shadows, 1 = full. */
        default float shadowStrength() { return 0f; }
        /** The player in world units: x, height, z; null when unknown. */
        default float[] player() { return null; }
    }

    public interface Nature {
        String name();
        /** Scanner thread; may be offered the same tile again on partial rebuilds, so key by x,y,z. Return true to take this tree over (Cairn won't draw it). */
        boolean tree(String trunkSprite, String leafSprite, int x, int y, int z, float base);
        /** Called before a rescan, so the add-on can drop its instance list. */
        void clearTrees();
        void draw(Frame f);
        void drawShadow(Frame f);
        /**
         * API 4, scanner thread: any other object on a square, by sprite name (crops, hay, the game's
         * grass cards...). Return true to draw it yourself: Cairn then skips it. Keep it cheap (prefix checks).
         */
        default boolean object(String sprite, int x, int y, int z, float base) { return false; }
        /**
         * API 4, scanner thread: a wall with an outdoor face. north: on the tile's north edge (else west);
         * outside: +1 when the outdoor side is +y (north wall) / +x (west wall), -1 the other way.
         */
        default void wall(String sprite, int x, int y, int z, float base, boolean north, int outside) {}
        /**
         * API 5, scanner thread: asked after tree() returned false. Return true to draw this tree's leaf crown
         * yourself: Cairn then draws only the trunk picture (bark and branches) and none of its leaf pictures.
         */
        default boolean treeCrown(String trunkSprite, String leafSprite, int x, int y, int z, float base) { return false; }
        /** API 3, scanner thread: an outdoor floor tile (for grass and ground detail). */
        default void ground(String floorSprite, int x, int y, int z, float base) {}
        /** API 2, scanner thread: a full world scan begins (trees follow through tree()). */
        default void scanStart() {}
        /** API 2, scanner thread: that scan's world is now the one drawn. */
        default void scanDone() {}
    }

    private static volatile Nature nature;
    private static volatile long version;

    /** Register (or null to remove). Rebuilds the 3D world. Returns Cairn's API version. */
    public static int register(Nature n) {
        nature = n;
        version++;
        System.out.println("[Cairn] nature add-on registered: " + (n == null ? "none" : n.name()) + " (API " + API_VERSION + ")");
        return API_VERSION;
    }

    public static Nature nature() { return nature; }

    /** Changes whenever an add-on registers (the world scanner rebuilds). */
    public static long version() { return version; }

    /** Engine side: ask the add-on, never let it break Cairn. */
    public static boolean offerTree(String trunk, String leaf, int x, int y, int z, float base) {
        Nature n = nature;
        if (n == null) return false;
        try { return n.tree(trunk, leaf, x, y, z, base); } catch (Throwable t) { fail(t); return false; }
    }

    /** Engine side (API 5): does the add-on draw this tree's crown? */
    public static boolean offerTreeCrown(String trunk, String leaf, int x, int y, int z, float base) {
        Nature n = nature;
        if (n == null) return false;
        try { return n.treeCrown(trunk, leaf, x, y, z, base); } catch (Throwable t) { fail(t); return false; }
    }

    public static void clearTrees() {
        Nature n = nature;
        if (n != null) try { n.clearTrees(); } catch (Throwable t) { fail(t); }
    }

    public static void offerGround(String floor, int x, int y, int z, float base) {
        Nature n = nature;
        if (n != null) try { n.ground(floor, x, y, z, base); } catch (Throwable t) { fail(t); }
    }

    public static boolean offerObject(String sprite, int x, int y, int z, float base) {
        Nature n = nature;
        if (n == null) return false;
        try { return n.object(sprite, x, y, z, base); } catch (Throwable t) { fail(t); return false; }
    }

    public static void offerWall(String sprite, int x, int y, int z, float base, boolean north, int outside) {
        Nature n = nature;
        if (n != null) try { n.wall(sprite, x, y, z, base, north, outside); } catch (Throwable t) { fail(t); }
    }

    public static void scanStart() {
        Nature n = nature;
        if (n != null) try { n.scanStart(); } catch (Throwable t) { fail(t); }
    }

    public static void scanDone() {
        Nature n = nature;
        if (n != null) try { n.scanDone(); } catch (Throwable t) { fail(t); }
    }

    public static void draw(Frame f, boolean shadow) {
        Nature n = nature;
        if (n == null) return;
        try { if (shadow) n.drawShadow(f); else n.draw(f); } catch (Throwable t) { fail(t); }
    }

    private static void fail(Throwable t) {
        System.out.println("[Cairn] nature add-on failed, switching it off: " + t);
        nature = null;
        version++;
    }
}
