/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Global tile-name registry and the REAL average colour of each tile sprite, read from the game's
 * texture packs (same art pzmap renders). Colours are computed once on LOD worker threads and saved to
 * Zomboid/AtomicsDH/tilecolors-v1.txt, so later sessions start with them.
 */
final class TileColors {
    private TileColors() {}

    private static final HashMap<String, Integer> IDS = new HashMap<>();
    private static final ArrayList<String> NAMES = new ArrayList<>(List.of(""));
    private static final ConcurrentHashMap<String, Integer> RGB = new ConcurrentHashMap<>(); // -1 = no colour
    private static final LinkedHashMap<String, BufferedImage> PAGES = new LinkedHashMap<>(8, 0.75f, true);
    private static final ConcurrentHashMap<String, Object> PAGE_LOCKS = new ConcurrentHashMap<>();
    private static Path file;
    private static boolean loaded, disabled;
    static volatile int computed, missing;

    static synchronized int id(String name) {
        Integer i = IDS.get(name);
        if (i != null) return i;
        int n = NAMES.size();
        IDS.put(name, n);
        NAMES.add(name);
        return n;
    }

    static synchronized String name(int id) { return id > 0 && id < NAMES.size() ? NAMES.get(id) : null; }

    private static final ConcurrentHashMap<Integer, Integer> PITCH = new ConcurrentHashMap<>();

    /**
     * Whether a roof tile is a sloped one in the game (its sprite type is a west roof row): 1 sloped, 0 flat
     * (a flat store roof's tile), -1 unknown (no game art loaded). The far world gives flat-roofed buildings
     * no gables from this.
     */
    static int pitched(int id) {
        if (id <= 0) return -1;
        Integer c = PITCH.get(id);
        if (c != null) return c;
        String n = name(id);
        int v = -1;
        if (n != null) {
            try {
                zombie.iso.sprite.IsoSprite sp = zombie.iso.sprite.IsoSpriteManager.instance.namedMap.get(n);
                if (sp != null) {
                    zombie.iso.SpriteDetails.IsoObjectType t = sp.getType();
                    v = t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofB || t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofM
                            || t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofT ? 1 : 0;
                }
            } catch (Throwable ignored) { }
        }
        if (v >= 0) PITCH.put(id, v);   // unknown is asked again later (the art may load)
        return v;
    }

    /** 0xRRGGBB, or -1 if unknown. Blocks while the sprite page is read (worker threads only). */
    /** Tests: a tile's colour without the game's art. */
    static void putForTest(String name, int rgb) {
        id(name);
        RGB.put(name, rgb);
    }

    static int rgb(int id) {
        String name = name(id);
        if (name == null) return -1;
        Integer c = RGB.get(name);
        if (c != null) return c;
        ensureLoaded();
        c = RGB.get(name);
        if (c != null) return c;
        int v = disabled ? -1 : compute(name);
        RGB.put(name, v);
        if (v >= 0) { computed++; save(name, v); } else missing++;
        return v;
    }

    private static synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            file = CellCache.baseDir().resolve("tilecolors-v1.txt");
            if (Files.isRegularFile(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    int eq = line.lastIndexOf('=');
                    if (eq > 0) try { RGB.put(line.substring(0, eq), Integer.parseInt(line.substring(eq + 1), 16)); } catch (NumberFormatException ignored) { }
                }
                DHLog.info("tile colours: " + RGB.size() + " loaded from " + file);
            }
        } catch (Throwable t) {
            DHLog.error("tile colour file unreadable", t);
        }
    }

    private static synchronized void save(String name, int v) {
        if (file == null) return;
        try {
            Files.writeString(file, name + "=" + Integer.toHexString(v) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) { }
    }

    private static int intField(Object o, String... names) {
        for (String n : names) {
            try { return o.getClass().getField(n).getInt(o); } catch (Throwable ignored) { }
        }
        return -1;
    }

    private static int compute(String name) {
        try {
            if (zombie.GameWindow.texturePackTextures == null || zombie.GameWindow.fileSystem == null) return -1;
            Object o = zombie.GameWindow.texturePackTextures.get(name);
            if (!(o instanceof zombie.fileSystem.FileSystem.SubTexture)) return -1;
            zombie.fileSystem.FileSystem.SubTexture sub = (zombie.fileSystem.FileSystem.SubTexture) o;
            if (sub.info == null) return -1;
            int x = sub.info.x, y = sub.info.y;
            int w = intField(sub.info, "w", "width"), h = intField(sub.info, "h", "height");
            if (w <= 0 || h <= 0) return -1;
            BufferedImage page = page(sub.packName, sub.pageName);
            if (page == null) return -1;
            long r = 0, g = 0, b = 0, n = 0;
            int step = Math.max(1, Math.min(w, h) / 48);
            for (int yy = Math.max(0, y); yy < Math.min(page.getHeight(), y + h); yy += step)
                for (int xx = Math.max(0, x); xx < Math.min(page.getWidth(), x + w); xx += step) {
                    int p = page.getRGB(xx, yy);
                    if ((p >>> 24) < 200) continue;
                    r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255; n++;
                }
            if (n < 4) return -1;
            return (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        } catch (Throwable t) {
            DHLog.error("tile colour lookup failed (" + name + ") - using built-in palette", t);
            disabled = true;
            return -1;
        }
    }

    static BufferedImage page(String pack, String pageName) throws IOException {
        String key = pack + "/" + pageName;
        synchronized (PAGES) { BufferedImage img = PAGES.get(key); if (img != null) return img; }
        Object lock = PAGE_LOCKS.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            synchronized (PAGES) { BufferedImage img = PAGES.get(key); if (img != null) return img; }
            zombie.fileSystem.DeviceList dev = zombie.GameWindow.fileSystem.getTexturePackDevice(pack);
            BufferedImage img;
            try (InputStream in = zombie.GameWindow.fileSystem.openStream(dev, pageName)) {
                img = in == null ? null : javax.imageio.ImageIO.read(new BufferedInputStream(in));
            }
            if (img == null) return null;
            synchronized (PAGES) {
                PAGES.put(key, img);
                while (PAGES.size() > 4) { Iterator<String> it = PAGES.keySet().iterator(); it.next(); it.remove(); }
            }
            return img;
        }
    }
}
