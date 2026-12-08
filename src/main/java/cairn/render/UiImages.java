package cairn.render;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;

/** Pictures for mod screens: PNG files from the game's media folder (media/ui/..., media/textures/...),
 *  read when first drawn and kept as GL textures. Read at run time from the player's own install. */
final class UiImages {
    private UiImages() {}

    /** name -> {texture, width, height}; texture 0 when there is no such picture. */
    private static final Map<String, int[]> cache = new HashMap<>();

    /** A picture's size read from its file (no graphics needed), or null; pack pictures count as 32. */
    static final java.util.Map<String, int[]> sizes = new java.util.HashMap<>();
    static int[] fileSize(String name) {
        if (name == null) return null;
        int[] c = cache.get(name);
        if (c != null && c[0] != 0) return new int[]{c[1], c[2]};
        return sizes.computeIfAbsent(name, k -> {
            try {
                Path f = file(k);
                if (f == null) return TestArea.map == null ? null : TestArea.map.artSize(packKey(k));
                try (var in = javax.imageio.ImageIO.createImageInputStream(f.toFile())) {
                    var readers = javax.imageio.ImageIO.getImageReaders(in);
                    if (!readers.hasNext()) return null;
                    var r = readers.next();
                    try { r.setInput(in); return new int[]{r.getWidth(0), r.getHeight(0)}; } finally { r.dispose(); }
                }
            } catch (Exception e) { return null; }
        });
    }
    /** The name a picture has inside the texture packs: "media/ui/Foo.png" is "Foo". */
    static String packKey(String name) {
        String key = name.replace('\\', '/');
        key = key.substring(key.lastIndexOf('/') + 1);
        return key.endsWith(".png") ? key.substring(0, key.length() - 4) : key;
    }
    static Path file(String name) {
        if (name == null || name.isBlank() || TestArea.map == null) return null;
        Path media = TestArea.map.media;
        String n = name.replace('\\', '/');
        if (n.startsWith("/")) n = n.substring(1);
        if (n.startsWith("media/")) n = n.substring(6);
        String[] tries = n.toLowerCase().endsWith(".png")
                ? new String[]{n, "ui/" + n, "textures/" + n}
                : new String[]{n + ".png", "ui/" + n + ".png", "textures/" + n + ".png", "ui/" + n};
        for (String t : tries) {
            Path p = Mods.over(media, t);
            if (Files.isRegularFile(p)) return p;
        }
        return null;
    }

    /** Pictures that are a part of a texture-pack page: {page texture, u0, v0, u1, v1}. */
    static final java.util.Map<String, float[]> packUv = new java.util.HashMap<>();
    static int[] get(String name) {
        int[] c = cache.get(name);
        if (c != null) return c;
        c = new int[]{0, 0, 0};
        try {
            Path f = file(name);
            if (f == null && TestArea.map != null) {
                // a picture inside the game's texture packs (item icons, "Item_Hammer"): its place on the pack page
                String key = name.replace('\\', '/');
                key = key.substring(key.lastIndexOf('/') + 1);
                if (key.endsWith(".png")) key = key.substring(0, key.length() - 4);
                float[] ic = TestArea.map.icon(key);
                int[] sz = TestArea.map.artSize(key);
                if (ic != null) { packUv.put(name, ic); c = new int[]{(int) ic[0], sz == null ? 32 : sz[0], sz == null ? 32 : sz[1]}; cache.put(name, c); return c; }
            }
            BufferedImage img = f == null ? null : javax.imageio.ImageIO.read(f.toFile());
            if (img != null) {
                int w = img.getWidth(), h = img.getHeight();
                int[] px = img.getRGB(0, 0, w, h, null, 0, w);
                ByteBuffer buf = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
                for (int p : px) buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
                buf.flip();
                int tex = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, tex);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
                glBindTexture(GL_TEXTURE_2D, 0);
                c = new int[]{tex, w, h};
            }
        } catch (Exception | LinkageError e) { /* no picture: nothing is drawn */ }
        cache.put(name, c);
        return c;
    }

    static boolean draw(String name, float x, float y, float w, float h, float u0, float v0, float u1, float v1,
                        float r, float g, float b, float a) {
        int[] c = get(name);
        if (c[0] == 0) return false;
        float[] pu = packUv.get(name);
        if (pu != null) {
            float du = pu[3] - pu[1], dv = pu[4] - pu[2];
            u0 = pu[1] + u0 * du; u1 = pu[1] + u1 * du; v0 = pu[2] + v0 * dv; v1 = pu[2] + v1 * dv;
            org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        }
        glEnable(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, c[0]);
        glColor4f(r, g, b, a);
        glBegin(GL_QUADS);
        glTexCoord2f(u0, v0); glVertex2f(x, y);
        glTexCoord2f(u1, v0); glVertex2f(x + w, y);
        glTexCoord2f(u1, v1); glVertex2f(x + w, y + h);
        glTexCoord2f(u0, v1); glVertex2f(x, y + h);
        glEnd();
        glBindTexture(GL_TEXTURE_2D, 0);
        glDisable(GL_TEXTURE_2D);
        return true;
    }
}
