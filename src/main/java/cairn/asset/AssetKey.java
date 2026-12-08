/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Namespaced asset identifier: "packId:name". Keys are interned, so equality is identity
 * and each key has a dense int id usable in arrays and hash-consing.
 *
 * In pack JSON, a bare name ("sofa_red") resolves against the declaring pack; a qualified
 * name ("otherpack:sofa_red") refers to another pack, which must be listed in "requires".
 */
public final class AssetKey implements Comparable<AssetKey> {

    private static final ConcurrentHashMap<String, AssetKey> INTERN = new ConcurrentHashMap<>();
    private static final List<AssetKey> BY_ID = new ArrayList<>();

    private final String pack;
    private final String name;
    private final String full;
    private final int id;

    private AssetKey(String pack, String name, int id) {
        this.pack = pack;
        this.name = name;
        this.full = pack + ":" + name;
        this.id = id;
    }

    public static AssetKey of(String pack, String name) {
        validatePart(pack, "pack id");
        validatePart(name, "asset name");
        String full = pack + ":" + name;
        AssetKey k = INTERN.get(full);
        if (k != null) return k;
        synchronized (BY_ID) {
            return INTERN.computeIfAbsent(full, f -> {
                AssetKey nk = new AssetKey(pack, name, BY_ID.size());
                BY_ID.add(nk);
                return nk;
            });
        }
    }

    /** Parse "pack:name", or a bare "name" relative to {@code contextPack}. */
    public static AssetKey resolve(String ref, String contextPack) {
        int i = ref.indexOf(':');
        if (i < 0) return of(contextPack, ref);
        return of(ref.substring(0, i), ref.substring(i + 1));
    }

    /** Parse a fully qualified "pack:name". */
    public static AssetKey parse(String qualified) {
        int i = qualified.indexOf(':');
        if (i <= 0) throw new IllegalArgumentException("Asset key must be 'pack:name': " + qualified);
        return of(qualified.substring(0, i), qualified.substring(i + 1));
    }

    public static AssetKey byId(int id) {
        synchronized (BY_ID) { return BY_ID.get(id); }
    }

    private static void validatePart(String s, String what) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("Empty " + what);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == '/' || c == '#';
            if (!ok) throw new IllegalArgumentException("Invalid character '" + c + "' in " + what + " \"" + s + "\"");
        }
    }

    public String pack() { return pack; }
    public String name() { return name; }
    public int id() { return id; }

    @Override public String toString() { return full; }
    @Override public int compareTo(AssetKey o) { return full.compareTo(o.full); }
    // equals/hashCode: identity is correct because keys are interned.
}
