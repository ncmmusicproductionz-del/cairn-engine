/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.awt.image.BufferedImage;

/**
 * A game sprite's whole frame (as the iso view draws it: the frame's bottom centre on the tile's
 * south corner), read from the game's texture pages. Worker threads; nothing is kept here (the
 * swatch atlas and the road-line shapes keep what they need).
 */
final class SpriteArt {
    private SpriteArt() {}

    /** Tests: frames come from {name}.png files in this folder (exported whole frames). */
    static volatile java.nio.file.Path testDir;

    static final class Frame {
        final int w, h;
        final int[] argb;
        Frame(int w, int h, int[] argb) { this.w = w; this.h = h; this.argb = argb; }

        int at(int x, int y) { return x < 0 || y < 0 || x >= w || y >= h ? 0 : argb[y * w + x]; }

        /** Bilinear-free sample at a fractional pixel (nearest). */
        int at(float x, float y) { return at((int) Math.floor(x), (int) Math.floor(y)); }
    }

    static Frame frame(String name) {
        if (name == null) return null;
        java.nio.file.Path dir = testDir;
        try {
            if (dir != null) {
                java.nio.file.Path p = dir.resolve(name + ".png");
                if (!java.nio.file.Files.isRegularFile(p)) return null;
                BufferedImage img = javax.imageio.ImageIO.read(p.toFile());
                int w = img.getWidth(), h = img.getHeight();
                return new Frame(w, h, img.getRGB(0, 0, w, h, null, 0, w));
            }
            if (zombie.GameWindow.texturePackTextures == null || zombie.GameWindow.fileSystem == null) return null;
            Object o = zombie.GameWindow.texturePackTextures.get(name);
            if (!(o instanceof zombie.fileSystem.FileSystem.SubTexture sub) || sub.info == null) return null;
            zombie.core.textures.TexturePackPage.SubTextureInfo in = sub.info;
            if (in.w <= 0 || in.h <= 0 || in.fx <= 0 || in.fy <= 0 || in.fx > 1024 || in.fy > 2048) return null;
            BufferedImage page = TileColors.page(sub.packName, sub.pageName);
            if (page == null) return null;
            int[] out = new int[in.fx * in.fy];
            for (int y = 0; y < in.h; y++) {
                int py = in.y + y, fy = in.oy + y;
                if (py < 0 || py >= page.getHeight() || fy < 0 || fy >= in.fy) continue;
                for (int x = 0; x < in.w; x++) {
                    int px = in.x + x, fx = in.ox + x;
                    if (px < 0 || px >= page.getWidth() || fx < 0 || fx >= in.fx) continue;
                    out[fy * in.fx + fx] = page.getRGB(px, py);
                }
            }
            return new Frame(in.fx, in.fy, out);
        } catch (Throwable t) {
            DHLog.error("sprite art unavailable: " + name, t);
            return null;
        }
    }
}
