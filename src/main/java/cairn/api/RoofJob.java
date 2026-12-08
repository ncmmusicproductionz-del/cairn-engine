/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.api;

import cairn.frame.GeometryBuilder;
import cairn.frame.TexInfo;

import java.util.Set;

/**
 * One roof to draw: the top of one floor of one building (main thread, valid during the call).
 * World x runs east, world y (render z) south; heights are render units, one floor = {@link #levelHeight()}.
 */
public interface RoofJob {
    /** Where to put the triangles. */
    GeometryBuilder geo();

    /** footprint()[y][x]: the tiles under this roof; tile (0,0) is world tile (originX, originY). */
    boolean[][] footprint();
    int originX();
    int originY();

    /** The floor whose walls the roof sits on (game z); the roof starts at the floor above. */
    int level();
    /** Height of the wall tops (= floor level() + 1). */
    float base();
    /** Height of the ground under the building. */
    float ground();
    float levelHeight();

    /** Same for the same building and floor every time (for caching shapes). */
    long key();

    /** The game's pitched roof sprites over and around the footprint (names). */
    Set<String> roofSprites();
    /** The game's pitched roof sprite on this square, or null. */
    String roofSpriteAt(int x, int y, int z);
    /** Where a sprite's picture is (atlas or texture pack), or null while not loaded. */
    TexInfo art(String sprite);
    /** True where the sprite's picture is opaque, in frame pixels (0,0 = top left of the full frame). */
    boolean opaque(String sprite, int px, int py);

    /** The game's light on a square (linear rgb, the vanilla look multiplies the art by it). */
    float[] lightAt(int x, int y, int z);
    /** Average colour of the building's outer wall art (sRGB). */
    float[] wallColor();
    /** Average colour of the roof art (sRGB), or null. */
    float[] roofColor();
    /** The game's own look (vanilla look) in this view. */
    boolean vanillaLook();
}
