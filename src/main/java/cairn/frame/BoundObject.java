/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import cairn.asset.AssetKey;

/**
 * A world object whose sprite is bound to a pack model.
 * Position is in render space: x = east, y = up, z = south; one tile = 1 unit.
 *
 * @param hostId stable id derived from tile position + sprite, used to track the entity
 * @param light  game lighting at the object's tile (linear-ish, 0..1+)
 */
public record BoundObject(long hostId, String sprite, AssetKey model, float yawDeg,
                          float x, float y, float z, float lr, float lg, float lb, float scale) {
    public BoundObject(long hostId, String sprite, AssetKey model, float yawDeg,
                       float x, float y, float z, float lr, float lg, float lb) {
        this(hostId, sprite, model, yawDeg, x, y, z, lr, lg, lb, 1f);
    }
}
