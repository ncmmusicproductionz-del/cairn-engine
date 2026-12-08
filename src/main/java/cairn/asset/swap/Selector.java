/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetKey;

/**
 * Chooses which entities a swap rule affects. Every non-null criterion must match (AND).
 * An empty selector matches every entity.
 *
 * @param model  exact model key, or null
 * @param sprite sprite glob ("furniture_seating_*"), or null
 * @param tag    tag id (see {@link Tags}), or -1
 * @param hostId one specific game object, or 0
 */
public record Selector(AssetKey model, Glob sprite, int tag, long hostId) {

    public static final Selector ALL = new Selector(null, null, -1, 0L);

    public static Selector model(AssetKey model) { return new Selector(model, null, -1, 0L); }
    public static Selector sprite(String glob) { return new Selector(null, Glob.of(glob), -1, 0L); }
    public static Selector tag(String tag) { return new Selector(null, null, Tags.id(tag), 0L); }
    public static Selector instance(long hostId) { return new Selector(null, null, -1, hostId); }

    public Selector andModel(AssetKey m) { return new Selector(m, sprite, tag, hostId); }
    public Selector andSprite(String glob) { return new Selector(model, Glob.of(glob), tag, hostId); }
    public Selector andTag(String t) { return new Selector(model, sprite, Tags.id(t), hostId); }

    /** {@code effectiveTags} = entity tags ∪ model tags, sorted. */
    boolean matches(SwapTarget t, int[] effectiveTags) {
        if (hostId != 0L && t.hostId() != hostId) return false;
        if (model != null && t.model() != model) return false;
        if (sprite != null && !sprite.matches(t.sprite())) return false;
        if (tag >= 0 && !Tags.contains(effectiveTags, tag)) return false;
        return true;
    }

    @Override public String toString() {
        StringBuilder sb = new StringBuilder("Selector{");
        if (model != null) sb.append("model=").append(model).append(' ');
        if (sprite != null) sb.append("sprite=").append(sprite).append(' ');
        if (tag >= 0) sb.append("tag=").append(Tags.name(tag)).append(' ');
        if (hostId != 0) sb.append("host=").append(hostId).append(' ');
        return sb.toString().trim() + "}";
    }
}
