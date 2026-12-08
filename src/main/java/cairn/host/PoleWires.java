/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.util.HashMap;
import java.util.Map;

/**
 * Where the wires hang on the game's power-pole tops (the crossarm pieces that stand one floor
 * above the pole's foot), for the "wires between poles" experiment.
 *
 * The points are the insulators' wire grooves, in the pole top's own tile space (x east, z south
 * from the tile centre, y up from that floor), read off the 3D models of the Atomic Town Props
 * pack, which were fitted to these sprites with the game's iso camera. So the wires meet the
 * insulators the game draws, with or without the pack.
 *
 * A pole's line runs across its crossarm: a crossarm along x carries a line running north-south.
 */
public final class PoleWires {

    private PoleWires() {}

    /** One kind of pole top: which way its line runs, and its insulators (x, y, z triples). */
    public record Kind(String sprite, boolean alongX, float[] points) {}

    private static final Kind[] KINDS = {
            // crossarm along x (east-west): the line runs north-south
            new Kind("appliances_com_01_93", false, new float[]{
                    -0.772f, 1.258f, 0.094f,
                    -0.006f, 1.353f, -0.040f,
                    0.832f, 1.258f, 0.094f}),
            // crossarm along z (north-south): the line runs east-west
            new Kind("appliances_com_01_92", true, new float[]{
                    0.080f, 1.232f, 0.850f,
                    -0.054f, 1.339f, 0.008f,
                    0.080f, 1.232f, -0.746f}),
    };

    private static final Map<String, Integer> BY_NAME = new HashMap<>();

    static {
        for (int i = 0; i < KINDS.length; i++) BY_NAME.put(KINDS[i].sprite(), i);
    }

    /** The pole top this sprite is, or null. */
    public static Kind of(String sprite) {
        Integer i = BY_NAME.get(sprite);
        return i == null ? null : KINDS[i];
    }

    static int index(String sprite) { return BY_NAME.getOrDefault(sprite, -1); }

    static Kind kind(int index) { return KINDS[index]; }
}
