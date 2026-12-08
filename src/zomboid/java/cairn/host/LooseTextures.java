/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.asset.data.TextureData;
import cairn.asset.image.ImageDecoder;
import cairn.frame.TexInfo;
import cairn.render.gl.FileTextures;
import zombie.core.textures.Texture;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * AtomicHD's loose texture files used directly by the world scanner (main thread):
 *  - rug patterns: media/cairn/rugs/rug_SPRITE.png, a top-down picture of one tile of a rug.
 *    The rug's outline comes from the game sprite's pixel mask, so round and animal-skin rugs
 *    keep their shape.
 *  - foliage cards: media/cairn/materials/NAME.png, cut-out pictures of bushes and grass.
 *
 * Returns null until the image is decoded and uploaded (the scanner simply uses the game
 * sprite meanwhile and picks the new texture up on a later rebuild).
 */
final class LooseTextures {

    /** Explicit-UV texture info whose clip rectangle never discards (cards use 0..1, materials may tile). */
    private static final float OPEN = 1e4f;
    private final Map<String, TexInfo> ready = new HashMap<>();
    private final Map<String, Boolean> missing = new HashMap<>();

    void reset() {
        ready.clear();
        missing.clear();
    }

    /** Hi-res rug picture for this rug sprite, or null. */
    TexInfo rug(String spriteName, Texture spriteTex, TexInfo spriteInfo, float levelHeight) {
        if (spriteName == null) return null;
        String rel = "media/cairn/rugs/rug_" + spriteName + ".png";
        TexInfo t = ready.get(rel);
        if (t != null) return t;
        if (missing.containsKey(rel)) return null;
        Path file = ModFiles.find(rel);
        if (file == null) { missing.put(rel, true); return null; }
        String key = file.toString();
        int id = FileTextures.INSTANCE.id(key);
        if (id == 0) {
            FileTextures.INSTANCE.request(key, () -> masked(ImageDecoder.decodeFile(file), spriteTex, spriteInfo, levelHeight), false, true);
            return null;
        }
        t = open(id);
        ready.put(rel, t);
        return t;
    }

    /** Cut-out card picture by material name, or null while loading / when not shipped. */
    TexInfo material(String name) {
        String rel = "media/cairn/materials/" + name + ".png";
        TexInfo t = ready.get(rel);
        if (t != null) return t;
        if (missing.containsKey(rel)) return null;
        Path file = ModFiles.find(rel);
        if (file == null) { missing.put(rel, true); return null; }
        String key = file.toString();
        int id = FileTextures.INSTANCE.id(key);
        if (id == 0) {
            FileTextures.INSTANCE.request(key, () -> ImageDecoder.decodeFile(file), false, true);
            return null;
        }
        t = open(id);
        ready.put(rel, t);
        return t;
    }

    /** A material for tiling over a surface (repeat wrap, mipmapped), or null while loading. */
    TexInfo tiling(String name) {
        String rel = "media/cairn/materials/" + name + ".png";
        String k = rel + "#tile";
        TexInfo t = ready.get(k);
        if (t != null) return t;
        if (missing.containsKey(rel)) return null;
        Path file = ModFiles.find(rel);
        if (file == null) { missing.put(rel, true); return null; }
        String key = file + "#tile";
        int id = FileTextures.INSTANCE.id(key);
        if (id == 0) {
            FileTextures.INSTANCE.request(key, () -> ImageDecoder.decodeFile(file), true, true);
            return null;
        }
        t = open(id);
        ready.put(k, t);
        return t;
    }

    /** A texture Cairn generates itself (tiling), or null until uploaded. */
    TexInfo generated(String key, java.util.function.Supplier<TextureData> make) {
        String k = "gen:" + key;
        TexInfo t = ready.get(k);
        if (t != null) return t;
        int id = FileTextures.INSTANCE.id(k);
        if (id == 0) {
            FileTextures.INSTANCE.request(k, make, true, true);
            return null;
        }
        t = open(id);
        ready.put(k, t);
        return t;
    }

    private static TexInfo open(int id) {
        return new TexInfo(id, -OPEN, -OPEN, OPEN, OPEN, 0, 0, 1, 1, 1, 1, 1);
    }

    /**
     * Clears the alpha of every rug texel whose spot on the floor isn't covered by the game sprite
     * (the sprite's mask, sampled where the iso view draws that spot). No mask = keep it all.
     */
    private static TextureData masked(TextureData d, Texture tex, TexInfo info, float levelHeight) {
        if (d == null || tex == null || info == null) return d;
        try {
            if (tex.getMask() == null) return d;
            ByteBuffer b = d.rgba;
            int kept = 0;
            for (int j = 0; j < d.height; j++) {
                float v = (j + 0.5f) / d.height;
                for (int i = 0; i < d.width; i++) {
                    float u = (i + 0.5f) / d.width;
                    int px = (int) Math.floor(info.px(u, v));
                    int py = (int) Math.floor(info.py(u, v, 0f, levelHeight));
                    boolean on = tex.isMaskSet(px, py);
                    int a = (j * d.width + i) * 4 + 3;
                    if (!on) b.put(a, (byte) 0); else kept++;
                }
            }
            // A mask that hides nearly everything is a mismatch (e.g. different art scale): keep the square.
            if (kept < d.width * d.height / 20) {
                for (int k = 3; k < d.width * d.height * 4; k += 4) b.put(k, (byte) 255);
            }
        } catch (Throwable t) {
            CairnHost.log("rug outline unavailable for " + tex.getName() + ": " + t);
        }
        return d;
    }
}
