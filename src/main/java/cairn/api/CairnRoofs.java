/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.api;

/** Where add-on mods register a roof style. */
public final class CairnRoofs {

    private CairnRoofs() {}

    private static volatile RoofStyle style;
    private static volatile long version;

    /** Use this style for every roof (the last registered wins). Rebuilds the 3D world. */
    public static void register(RoofStyle s) {
        style = s;
        version++;
        System.out.println("[Cairn] roof style registered: " + (s == null ? "none" : s.name()));
    }

    /** The registered style, or null. */
    public static RoofStyle style() { return style; }

    /** Changes whenever a style is registered (the world scanner rebuilds). */
    public static long version() { return version; }
}
