/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.api;

/**
 * A way of drawing building roofs, supplied by an add-on mod (for example Cairn360 Vanilla Roofs).
 * Register one with {@link CairnRoofs#register}. Cairn still works out the footprints, hides the
 * game's roof art under a roof that was drawn, and leaves out the roof of the building the player
 * is in (iso view), so roofs disappear indoors as before.
 */
public interface RoofStyle {

    /** Shown in the Cairn menu. */
    String name();

    /**
     * Draw the roof over {@link RoofJob#footprint()} (main thread). Return false to let Cairn draw
     * its own roof there instead (for example when the game's roof art isn't loaded yet).
     */
    boolean roof(RoofJob job);

    /** Also used in the vanilla look (where Cairn's own roofs are off)? */
    default boolean vanillaLook() { return true; }
}
