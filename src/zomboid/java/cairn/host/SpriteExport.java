/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import zombie.characters.IsoPlayer;
import zombie.core.textures.Texture;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;

/**
 * Saves the game's sprite art as PNGs for texture pack makers: each sprite as its whole,
 * untrimmed frame (exactly the layout a pack's {@code tiles/SPRITE.png} uses), into
 * {@code Zomboid/cairn/export/}.
 *
 * Main thread picks the sprites; the render thread reads the atlas pages (each page once);
 * a background thread writes the files.
 */
public final class SpriteExport {

    private SpriteExport() {}

    private static final int MAX = 3000;

    static Path folder() {
        return TexturePacks.userFolder().getParent().resolve("export");
    }

    /** Every sprite on the squares around the player (floors, objects, overlays). Returns how many. */
    public static int nearby(int radius) {
        IsoPlayer p = IsoPlayer.players[0];
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (p == null || cell == null) return 0;
        int r = Math.max(1, Math.min(40, radius));
        int px = (int) Math.floor(p.getX()), py = (int) Math.floor(p.getY()), pz = (int) Math.floor(p.getZ());
        Map<String, Texture> want = new LinkedHashMap<>();
        for (int z = Math.max(-1, pz - 1); z <= pz + 2; z++)
            for (int y = py - r; y <= py + r; y++)
                for (int x = px - r; x <= px + r; x++) {
                    IsoGridSquare sq = cell.getGridSquare(x, y, z);
                    if (sq == null) continue;
                    for (int i = 0; i < sq.getObjects().size(); i++) {
                        IsoObject o = sq.getObjects().get(i);
                        if (o == null) continue;
                        add(want, o.getSprite());
                        add(want, o.overlaySprite);
                        if (o.attachedAnimSprite != null)
                            for (IsoSpriteInstance si : o.attachedAnimSprite) if (si != null) add(want, si.parentSprite);
                    }
                }
        return export(want);
    }

    /** Every loaded sprite whose name starts with {@code prefix}. Returns how many. */
    public static int byPrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) return 0;
        Map<String, Texture> want = new LinkedHashMap<>();
        try {
            for (Map.Entry<String, Texture> e : zombie.core.textures.TexturePackPage.subTextureMap.entrySet()) {
                if (want.size() >= MAX) break;
                String n = e.getKey();
                if (n != null && n.startsWith(prefix) && e.getValue() != null) want.put(strip(n), e.getValue());
            }
        } catch (Throwable t) {
            CairnHost.log("sprite export: cannot list sprites: " + t);
        }
        return export(want);
    }

    /** These sprites by exact name (comma or newline separated). Returns how many. */
    public static int names(String list) {
        if (list == null || list.isBlank()) return 0;
        Map<String, Texture> want = new LinkedHashMap<>();
        for (String n : list.split("[,\\n]")) {
            n = n.trim();
            if (n.isEmpty() || want.size() >= MAX) continue;
            IsoSprite s = null;
            try { s = zombie.iso.sprite.IsoSpriteManager.instance.namedMap.get(n); } catch (Throwable ignored) { }
            if (s != null) add(want, s);
            else {
                Texture t = Texture.getSharedTexture(n);
                if (t != null) want.putIfAbsent(n, t);
            }
        }
        return export(want);
    }

    public static String folderPath() { return folder().toString(); }

        private static String strip(String n) { return n.endsWith(".png") ? n.substring(0, n.length() - 4) : n; }

    private static void add(Map<String, Texture> want, IsoSprite s) {
        if (s == null || s.getName() == null || want.size() >= MAX) return;
        Texture t = s.getTextureForCurrentFrame(IsoDirections.N);
        if (t != null) want.putIfAbsent(s.getName(), t);
    }

    private record Job(String name, Texture tex, int page, float s0, float t0, float s1, float t1,
                       int offX, int offY, int w, int h, int wOrig, int hOrig) {}

    private static int export(Map<String, Texture> want) {
        List<Job> jobs = new ArrayList<>();
        for (Map.Entry<String, Texture> e : want.entrySet()) {
            Texture t = e.getValue();
            int id = t.getID();
            if (id <= 0 || t.getWidth() <= 0 || t.getHeight() <= 0) continue;
            jobs.add(new Job(e.getKey(), t, id, t.getXStart(), t.getYStart(), t.getXEnd(), t.getYEnd(),
                    Math.round(t.getOffsetX()), Math.round(t.getOffsetY()), Math.round(t.getWidth()), Math.round(t.getHeight()),
                    Math.round(t.getWidthOrig()), Math.round(t.getHeightOrig())));
        }
        if (jobs.isEmpty()) return 0;
        Path dir = folder();
        CairnHost.log("exporting " + jobs.size() + " sprite(s) to " + dir);
        zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(() -> readPages(jobs, dir));
        return jobs.size();
    }

    /** Render thread: read each atlas page once, cut the frames out, hand them to a writer. */
    private static void readPages(List<Job> jobs, Path dir) {
        Map<Integer, List<Job>> byPage = new LinkedHashMap<>();
        for (Job j : jobs) byPage.computeIfAbsent(j.page, k -> new ArrayList<>()).add(j);
        List<Object[]> out = new ArrayList<>();
        int prev = glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            for (Map.Entry<Integer, List<Job>> e : byPage.entrySet()) {
                glBindTexture(GL_TEXTURE_2D, e.getKey());
                int pw = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH);
                int ph = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_HEIGHT);
                if (pw <= 0 || ph <= 0) continue;
                ByteBuffer px = org.lwjgl.BufferUtils.createByteBuffer(pw * ph * 4);
                glPixelStorei(GL_PACK_ALIGNMENT, 1);
                glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, px);
                for (Job j : e.getValue()) {
                    int x0 = Math.round(Math.min(j.s0, j.s1) * pw), y0 = Math.round(Math.min(j.t0, j.t1) * ph);
                    int cw = Math.min(j.w, pw - x0), ch = Math.min(j.h, ph - y0);
                    int fw = Math.max(j.wOrig, j.offX + cw), fh = Math.max(j.hOrig, j.offY + ch);
                    int[] argb = new int[fw * fh];
                    for (int y = 0; y < ch; y++)
                        for (int x = 0; x < cw; x++) {
                            int i = ((y0 + y) * pw + x0 + x) * 4;
                            int r = px.get(i) & 0xFF, g = px.get(i + 1) & 0xFF, b = px.get(i + 2) & 0xFF, a = px.get(i + 3) & 0xFF;
                            argb[(j.offY + y) * fw + j.offX + x] = a << 24 | r << 16 | g << 8 | b;
                        }
                    out.add(new Object[]{j.name, fw, fh, argb});
                }
            }
        } catch (Throwable t) {
            CairnHost.log("sprite export failed reading textures: " + t);
        } finally {
            glBindTexture(GL_TEXTURE_2D, prev);
        }
        Thread w = new Thread(() -> write(out, dir), "Cairn sprite export");
        w.setDaemon(true);
        w.start();
    }

    private static void write(List<Object[]> frames, Path dir) {
        int n = 0;
        try {
            Files.createDirectories(dir);
            StringBuilder list = new StringBuilder();
            for (Object[] f : frames) {
                String name = ((String) f[0]).replaceAll("[^A-Za-z0-9_.-]", "_");
                int w = (Integer) f[1], h = (Integer) f[2];
                BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                img.setRGB(0, 0, w, h, (int[]) f[3], 0, w);
                ImageIO.write(img, "png", dir.resolve(name + ".png").toFile());
                list.append(name).append('\n');
                n++;
            }
            Files.writeString(dir.resolve("_exported.txt"), list.toString(), java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Throwable t) {
            CairnHost.log("sprite export failed writing files: " + t);
        }
        CairnHost.log("exported " + n + " sprite(s) to " + dir);
    }
}
