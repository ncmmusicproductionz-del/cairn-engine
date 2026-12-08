/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.def;

import cairn.asset.AssetKey;

public record TextureDef(
        AssetKey key,
        TextureSource source,
        ColorSpace colorSpace,
        boolean mipmaps,
        Wrap wrap,
        Filter filter
) {
    public enum Wrap { REPEAT, CLAMP, MIRROR }
    public enum Filter { LINEAR, NEAREST }
}
