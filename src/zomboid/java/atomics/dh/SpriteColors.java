/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

/**
 * Cairn port: public access to the real average colour of a game sprite, read from the game's
 * texture packs (the same data the LOD world uses). Blocking: call from a worker thread.
 */
public final class SpriteColors {

    private SpriteColors() {}

    /** 0xRRGGBB, or -1 when the sprite has no readable art. */
    public static int rgb(String spriteName) {
        if (spriteName == null || spriteName.isEmpty()) return -1;
        return TileColors.rgb(TileColors.id(spriteName));
    }
}
