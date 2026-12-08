/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

/**
 * Generational handle into an asset table. A handle whose generation no longer matches
 * the slot (because the asset was unregistered, e.g. a pack reload) is detected as stale
 * instead of silently pointing at a different asset.
 *
 * @param <T> phantom type documenting what the handle refers to (TextureDef, MeshDef, ...)
 */
public record Handle<T>(AssetKind kind, int index, int generation) {

    public static final int NONE_INDEX = -1;

    @SuppressWarnings("rawtypes")
    private static final Handle NONE = new Handle<>(AssetKind.TEXTURE, NONE_INDEX, 0);

    @SuppressWarnings("unchecked")
    public static <T> Handle<T> none() { return (Handle<T>) NONE; }

    public boolean isNone() { return index == NONE_INDEX; }

    /** Packed form for storing in primitive arrays / ECS components. */
    public long packed() {
        return ((long) kind.ordinal() << 56) | ((long) (generation & 0xFFFFFF) << 32) | (index & 0xFFFFFFFFL);
    }

    public static <T> Handle<T> unpack(long v) {
        AssetKind k = AssetKind.values()[(int) (v >>> 56)];
        int gen = (int) ((v >>> 32) & 0xFFFFFF);
        int idx = (int) v;
        return new Handle<>(k, idx, gen);
    }
}
