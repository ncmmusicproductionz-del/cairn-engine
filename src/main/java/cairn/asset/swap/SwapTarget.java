/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetKey;

/**
 * What the swap system knows about one renderable entity. Built by the scene layer from
 * host data; the swap system never sees game classes.
 *
 * @param model  model the entity renders with (required)
 * @param sprite host sprite name, or null if the entity isn't sprite-backed
 * @param tags   sorted tag ids specific to this entity (model tags are added automatically)
 * @param hostId stable id of the game object, or 0 if none
 */
public record SwapTarget(AssetKey model, String sprite, int[] tags, long hostId) {
    public SwapTarget {
        if (model == null) throw new IllegalArgumentException("SwapTarget needs a model");
        tags = tags == null ? new int[0] : tags.clone();
    }

    public static SwapTarget of(AssetKey model, String sprite) {
        return new SwapTarget(model, sprite, new int[0], 0L);
    }

    @Override public int[] tags() { return tags.clone(); }
    int[] tagsUnsafe() { return tags; }
}
