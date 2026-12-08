/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import java.util.List;

/**
 * Pre-baked static geometry around the player plus the world objects that render with a
 * pack model.
 *
 * Vertex layout ({@link #STRIDE} bytes, packed like Sodium's compact chunk vertices):
 *   0  pos.xyz        3 x float32  (world positions need the full float)
 *   12 normal.xyz     3 x int8, normalised (+1 pad byte)
 *   16 color.rgb      3 x float16  (sRGB, may go above 1 with tints) (+ alpha 1)
 *   24 light.rgb      3 x float16  (game lighting, up to 1.25) (+ material: 0 plain, 2 water)
 *   32 uv             2 x float32  (atlas coordinates need the full float on big atlases)
 *   40 uvRect         4 x uint16, normalised (s0, t0, s1, t1)
 * 48 bytes instead of the 72 of plain floats: a third less memory for the 3D world, in Java and
 * on the graphics card, and less to read per vertex.
 * uvRect is the sprite's region in its atlas; fragments projecting outside it are discarded
 * (that area of the sprite frame is transparent by definition). Untextured faces get 0,0,1,1.
 *
 * Vertices are grouped into {@link Section}s, one per GL texture (0 = untextured) and decal
 * layer; sections come sorted by layer.
 */
public final class StaticBatch {

    public static final int STRIDE = 48;
    public static final int OFF_POS = 0, OFF_NRM = 12, OFF_COL = 16, OFF_LIGHT = 24, OFF_UV = 32, OFF_RECT = 40;

    /**
     * @param layer 0 = surfaces; 1..n = decals drawn over a surface in the same plane (floor
     *              overlays, rugs, wallpaper). The renderer pulls each layer toward the camera with
     *              polygon offset so coplanar art never z-fights, whatever the distance.
     * @param oneSided faces seen only from the side their normal points to (floors, ceilings, the
     *              two faces of a wall): drawn with back-face culling, so a hidden face a hair
     *              behind a visible one (a floor's underside, a wall's far face) can never show
     *              through it at a distance or a grazing angle.
     */
    public record Section(int glTexture, int firstVertex, int vertexCount, int layer, boolean oneSided, int chunk, float[] box) {
        public Section(int glTexture, int firstVertex, int vertexCount) { this(glTexture, firstVertex, vertexCount, 0, false, 0, null); }
        public Section(int glTexture, int firstVertex, int vertexCount, int layer) { this(glTexture, firstVertex, vertexCount, layer, false, 0, null); }
        public Section(int glTexture, int firstVertex, int vertexCount, int layer, boolean oneSided) { this(glTexture, firstVertex, vertexCount, layer, oneSided, 0, null); }
    }

    /** Tiles per side of a chunk: each section holds one chunk's faces, with their bounds, so the renderer can skip chunks out of view. */
    public static final int CHUNK = 16;

    /** Highest decal layer the renderer offsets separately. */
    public static final int MAX_LAYER = 4;

    public final long version;
    /**
     * The packed vertices (direct, native order), or null once the renderer has them on the
     * graphics card and {@link #dropAfterUpload} let it free this copy.
     */
    public volatile java.nio.ByteBuffer vertices;
    /** The game's batches: free the Java copy once uploaded (a lost GPU copy asks for a rebuild). */
    public boolean dropAfterUpload;
    public final int vertexCount;
    public final List<Section> sections;
    public final List<BoundObject> bound;
    /** The room group each bound object (by host id) stands in; objects not listed are always drawn. */
    public java.util.Map<Long, Integer> boundGroup = java.util.Map.of();
    /** What the world builder knows about the room groups (rooms and their openings), for deciding each frame which can be seen. */
    public volatile Object roomData;
    public final float centerX, centerZ, radius;

    /** Floats per lamp in {@link #lamps}: x, y, z, radius, r, g, b, 0 (render space, linear colour). */
    public static final int LAMP_STRIDE = 8;
    /** Lit lamps in the area (filled by the scanner before the batch is handed to the renderer). */
    public float[] lamps = new float[0];

    /**
     * Rain cover: per tile of the scanned square (row-major, {@code coverN} x {@code coverN}
     * from tile ({@code coverX0}, {@code coverZ0})), the render-space height below which rain
     * can't fall there (a roof, a room's ceiling, a floor above). Very low = open sky.
     */
    public float[] cover = new float[0];
    public int coverX0, coverZ0, coverN;
    public int lampCount;

    public StaticBatch(long version, java.nio.ByteBuffer vertices, int vertexCount, List<Section> sections, List<BoundObject> bound,
                       float centerX, float centerZ, float radius) {
        this.version = version;
        this.vertices = vertices;
        this.vertexCount = vertexCount;
        this.sections = List.copyOf(sections);
        this.bound = List.copyOf(bound);
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.radius = radius;
    }
}
