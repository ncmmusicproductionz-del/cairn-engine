package cairn.render;

import static org.lwjgl.opengl.GL33.*;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.lwjgl.BufferUtils;

/** The whole of the country, drawn by Cairn from the game's own map data. Click somewhere and go there. */
final class WorldMap {
    record Place(String name, float x, float z, int rank) {}     // rank 0 town, 1 landmark

    static final float TILES_PER_PIXEL = 5f;
    final List<Place> places = new ArrayList<>();
    final List<Place> towns = new ArrayList<>();
    boolean open;
    float[] marker;
    /** Places a mod put on the map: {x, z, r, g, b} by id, with their names. */
    static final java.util.Map<String, float[]> modMarks = new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Map<String, String> modLabels = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile BufferedImage drawn;
    private volatile String problem;
    private int tex, imgW, imgH;
    private float cx = 6400f, cz = 5400f, scale = 0.12f;      // screen pixels per tile
    private boolean dragging, moved;
    private double downX, downY, lastX, lastY;
    private boolean ready;

    /** Starts drawing in the background: it never holds up the game. */
    void start(Path media) {
        Path dir = media.resolve("maps/Muldraugh, KY");
        try { readPlaces(media, dir); } catch (Exception e) { System.out.println("map places not read: " + e); }
        Thread t = new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                drawn = paint(dir);
                System.out.println("world map drawn in " + (System.currentTimeMillis() - t0) + " ms");
            } catch (Throwable e) { problem = String.valueOf(e); System.out.println("world map not drawn: " + e); }
        }, "cairn world map");
        t.setDaemon(true);
        t.start();
    }

    private void readPlaces(Path media, Path dir) throws Exception {
        String lua = Files.readString(dir.resolve("worldmap-annotations.lua"), StandardCharsets.ISO_8859_1);
        Path tr = Mods.over(media, "lua/shared/Translate/EN/MapLabel.json");
        String names = Files.isRegularFile(tr) ? Files.readString(tr, StandardCharsets.UTF_8) : "";
        Matcher m = Pattern.compile("Text\\(\"([^\"]*)\",\\s*\"(text-[a-z-]+)\",\\s*(\\d+),\\s*(\\d+)").matcher(lua);
        while (m.find()) {
            String kind = m.group(2);
            if (kind.contains("water")) continue;
            String n = m.group(1);
            Matcher t = Pattern.compile("\"" + Pattern.quote(n) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(names);
            if (t.find()) n = t.group(1);
            n = n.replaceAll("(?i)<br>", " ").trim();
            Place p = new Place(n, Float.parseFloat(m.group(3)), Float.parseFloat(m.group(4)), kind.contains("town") ? 0 : 1);
            places.add(p);
            if (p.rank == 0) towns.add(p);
        }
        towns.sort(Comparator.comparing(Place::name));
        System.out.println("world map: " + places.size() + " places, " + towns.size() + " towns");
    }

    /** The nearest named place to a point. */
    String nearestTown(float x, float z) {
        Place best = null; double bd = 1e18;
        for (Place p : towns) { double d = Math.hypot(p.x - x, p.z - z); if (d < bd) { bd = d; best = p; } }
        if (best == null) return "";
        String n = best.name.substring(0, 1) + best.name.substring(1).toLowerCase(java.util.Locale.ROOT);
        Matcher w = Pattern.compile(" (\\w)").matcher(n);
        StringBuilder sb = new StringBuilder();
        while (w.find()) w.appendReplacement(sb, " " + w.group(1).toUpperCase(java.util.Locale.ROOT));
        w.appendTail(sb);
        return (bd > 700 ? "Near " : "") + sb + ", KY";
    }

    private BufferedImage paint(Path dir) throws Exception {
        int w = (int) (66 * 300 / TILES_PER_PIXEL), h = (int) (53 * 300 / TILES_PER_PIXEL);
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0xB9, 0xBE, 0x93));
        g.fillRect(0, 0, w, h);
        layer(g, dir.resolve("worldmap-forest.xml"), true);
        layer(g, dir.resolve("worldmap.xml"), false);
        g.dispose();
        return im;
    }

    private void layer(Graphics2D g, Path f, boolean forest) throws Exception {
        if (!Files.isRegularFile(f)) return;
        Pattern cell = Pattern.compile("<cell x=\"(\\d+)\" y=\"(\\d+)\""), pt = Pattern.compile("<point x=\"(-?[\\d.]+)\" y=\"(-?[\\d.]+)\""), prop = Pattern.compile("<property name=\"(\\w+)\" value=\"([^\"]*)\"");
        int ox = 0, oy = 0;
        Path2D.Float shape = null;
        boolean first = true, line = false;
        String key = "", value = "";
        List<Object[]> later = new ArrayList<>();
        try (var lines = Files.lines(f, StandardCharsets.ISO_8859_1)) {
            for (String s : (Iterable<String>) lines::iterator) {
                if (s.contains("<cell ")) { Matcher m = cell.matcher(s); if (m.find()) { ox = Integer.parseInt(m.group(1)) * 300; oy = Integer.parseInt(m.group(2)) * 300; } }
                else if (s.contains("<geometry")) { if (s.contains("Point")) { shape = null; } else { line = s.contains("LineString"); if (shape == null) { shape = new Path2D.Float(Path2D.WIND_EVEN_ODD); key = ""; value = ""; } first = true; } }
                else if (s.contains("<coordinates")) first = true;
                else if (s.contains("<point ")) {
                    if (shape == null) continue;
                    Matcher m = pt.matcher(s);
                    if (!m.find()) continue;
                    float x = (ox + Float.parseFloat(m.group(1))) / TILES_PER_PIXEL, y = (oy + Float.parseFloat(m.group(2))) / TILES_PER_PIXEL;
                    if (first) { shape.moveTo(x, y); first = false; } else shape.lineTo(x, y);
                }
                else if (s.contains("<property ")) { Matcher m = prop.matcher(s); if (m.find() && !m.group(1).equals("RoomTone")) { key = m.group(1); value = m.group(2); } }
                else if (s.contains("</feature")) {
                    if (shape != null) {
                        if (forest) { g.setColor(new Color(0x8F, 0xA5, 0x74)); g.fill(shape); }
                        else later.add(new Object[]{shape, key, value, line});
                    }
                    shape = null;
                }
            }
        }
        // water first, buildings next, roads on top
        for (int pass = 0; pass < 3; pass++) for (Object[] o : later) {
            Path2D.Float p = (Path2D.Float) o[0];
            String k = (String) o[1], v = (String) o[2];
            if (pass == 0 && k.equals("water")) { g.setColor(new Color(0x7F, 0xA8, 0xC2)); g.fill(p); }
            if (pass == 1 && k.equals("building")) { g.setColor(switch (v) { case "Industrial" -> new Color(0x8A, 0x83, 0x7A); case "RetailAndCommercial", "RestaurantsAndEntertainment" -> new Color(0xA8, 0x74, 0x5E); case "CommunityServices" -> new Color(0x85, 0x74, 0x9A); default -> new Color(0xB8, 0x98, 0x76); }); g.fill(p); g.setColor(new Color(0x5A, 0x4A, 0x3A)); g.setStroke(new BasicStroke(0.5f)); g.draw(p); }
            if (pass == 2 && k.equals("highway")) {
                g.setColor(v.equals("primary") ? new Color(0xB5, 0x4A, 0x32) : v.equals("trail") ? new Color(0x9A, 0x8A, 0x6A) : new Color(0xEF, 0xEA, 0xDD));
                g.fill(p);
                g.setColor(v.equals("primary") ? new Color(0x7A, 0x2E, 0x20) : new Color(0x6E, 0x66, 0x58));
                g.setStroke(new BasicStroke(0.5f));
                g.draw(p);
            }
            if (pass == 2 && k.equals("railway")) { g.setColor(new Color(0x45, 0x40, 0x3A)); g.setStroke(new BasicStroke(1.2f)); g.draw(p); }
        }
    }

    private void upload() {
        BufferedImage im = drawn;
        imgW = im.getWidth(); imgH = im.getHeight();
        int[] px = im.getRGB(0, 0, imgW, imgH, null, 0, imgW);
        ByteBuffer b = BufferUtils.createByteBuffer(imgW * imgH * 4);
        for (int c : px) b.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) 255);
        b.flip();
        tex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, imgW, imgH, 0, GL_RGBA, GL_UNSIGNED_BYTE, b);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glBindTexture(GL_TEXTURE_2D, 0);
        drawn = null;
        ready = true;
    }

    boolean isReady() { return ready || drawn != null; }

    void centre(float x, float z, float zoom) { cx = x; cz = z; if (zoom > 0f) scale = zoom; }

    private float sx(float x) { return TestArea.W / 2f + (x - cx) * scale; }
    private float sy(float z) { return TestArea.H / 2f + (z - cz) * scale; }

    /** Draws it and deals with the mouse. Inside the 2D pass. */
    void frame(double mx, double my, boolean left, boolean right, float wheel, float px, float pz, GameMenu menu) {
        if (!ready && drawn != null) upload();
        int W = TestArea.W, H = TestArea.H;
        TestArea.quad(0, 0, W, H, 0.09f, 0.1f, 0.09f, 1f);
        float panel = 300f;
        boolean overMap = mx > panel && my < H - 60;
        if (wheel != 0f && overMap) {
            float wx = cx + ((float) mx - W / 2f) / scale, wz = cz + ((float) my - H / 2f) / scale;
            scale = Math.max(0.05f, Math.min(4f, scale * (float) Math.pow(1.22, wheel)));
            cx = wx - ((float) mx - W / 2f) / scale; cz = wz - ((float) my - H / 2f) / scale;
        }
        if (left && overMap && !dragging) { dragging = true; moved = false; downX = lastX = mx; downY = lastY = my; }
        if (dragging) {
            if (left) {
                if (Math.hypot(mx - downX, my - downY) > 5) moved = true;
                if (moved) { cx -= (float) (mx - lastX) / scale; cz -= (float) (my - lastY) / scale; }
                lastX = mx; lastY = my;
            } else {
                dragging = false;
                if (!moved) marker = new float[]{cx + ((float) mx - W / 2f) / scale, cz + ((float) my - H / 2f) / scale};
            }
        }
        if (ready) TestArea.image(tex, sx(0f), sy(0f), sx(imgW * TILES_PER_PIXEL), sy(imgH * TILES_PER_PIXEL), 1f, 1f, 1f, 1f);
        else {
            String s = problem != null ? "The map couldn't be drawn: " + problem : "Drawing the map...";
            menu.text(s, W / 2f - 120, H / 2f, 26, false, 0.9f, 0.88f, 0.84f);
        }
        // ---- names
        for (Place p : places) {
            if (p.rank == 1 && scale < 0.2f) continue;
            float x = sx(p.x), y = sy(p.z);
            if (x < panel - 100 || x > W + 100 || y < -20 || y > H + 20) continue;
            int size = p.rank == 0 ? (scale > 0.5f ? 28 : 21) : 16;
            int tw = menu.textWidth(p.name, size, p.rank == 0);
            menu.text(p.name, x - tw / 2f + 1, y + 1, size, p.rank == 0, 1f, 1f, 0.95f);
            menu.text(p.name, x - tw / 2f, y, size, p.rank == 0, 0.13f, 0.1f, 0.08f);
        }
        // ---- cars and you
        for (Vehicles.Car c : TestArea.vehicles.cars) {
            float x = sx(c.x), y = sy(c.z);
            if (scale > 0.25f && x > panel) TestArea.quad(x - 2, y - 2, x + 2, y + 2, 0.15f, 0.2f, 0.55f, 1f);
        }
        if (marker != null) {
            float x = sx(marker[0]), y = sy(marker[1]);
            TestArea.quad(x - 12, y - 2, x + 12, y + 2, 0.85f, 0.1f, 0.08f, 1f);
            TestArea.quad(x - 2, y - 12, x + 2, y + 12, 0.85f, 0.1f, 0.08f, 1f);
        }
        for (java.util.Map.Entry<String, float[]> e : modMarks.entrySet()) {
            float[] m = e.getValue();
            float x = sx(m[0]), y = sy(m[1]);
            if (x < panel) continue;
            TestArea.quad(x - 7, y - 7, x + 7, y + 7, 0f, 0f, 0f, 1f);
            TestArea.quad(x - 5, y - 5, x + 5, y + 5, m[2], m[3], m[4], 1f);
            String label = modLabels.get(e.getKey());
            if (label != null && scale > 0.12f) { menu.text(label, x + 12, y - 11, 16, false, 0f, 0f, 0f); menu.text(label, x + 11, y - 12, 16, false, m[2], m[3], m[4]); }
        }
        float yx = sx(px), yy = sy(pz);
        float pulse = 7f + 2f * (float) Math.sin(System.currentTimeMillis() * 0.006);
        TestArea.quad(yx - pulse - 2, yy - pulse - 2, yx + pulse + 2, yy + pulse + 2, 0f, 0f, 0f, 1f);
        TestArea.quad(yx - pulse, yy - pulse, yx + pulse, yy + pulse, 0.94f, 0.6f, 0.2f, 1f);
        // ---- the side panel
        TestArea.quad(0, 0, panel, H, 0.07f, 0.07f, 0.08f, 1f);
        menu.text("Go to", 22, 16, 30, true, 0.95f, 0.93f, 0.9f);
        float y = 66;
        for (Place t : towns) {
            boolean hot = mx > 14 && mx < panel - 14 && my > y && my < y + 38;
            TestArea.quad(14, y, panel - 14, y + 38, hot ? 0.3f : 0.14f, hot ? 0.21f : 0.14f, hot ? 0.15f : 0.16f, 1f);
            menu.text(t.name, 26, y + 6, 18, false, 0.92f, 0.9f, 0.86f);
            if (hot && left && !wasLeft) { marker = new float[]{t.x, t.z}; centre(t.x, t.z, Math.max(scale, 0.3f)); }
            y += 42;
        }
        boolean hotMe = mx > 14 && mx < panel - 14 && my > y + 8 && my < y + 46;
        TestArea.quad(14, y + 8, panel - 14, y + 46, hotMe ? 0.3f : 0.14f, hotMe ? 0.21f : 0.14f, hotMe ? 0.15f : 0.16f, 1f);
        menu.text("Find me", 26, y + 14, 18, false, 0.94f, 0.6f, 0.37f);
        if (hotMe && left && !wasLeft) centre(px, pz, Math.max(scale, 0.5f));
        // ---- the bottom bar
        TestArea.quad(panel, H - 60, W, H, 0.07f, 0.07f, 0.08f, 1f);
        menu.text("Drag: move   |   Wheel: zoom   |   Click: mark a place   |   " + Controls.of("map") + ": close", panel + 20, H - 44, 18, false, 0.75f, 0.73f, 0.7f);
        if (marker != null) {
            float d = (float) Math.hypot(marker[0] - px, marker[1] - pz);
            String trip = String.format("Travel here: %.0f km, about %s", d / 1000f, TestArea.tripWords(d));
            int tw = menu.textWidth(trip, 20, false) + 40;
            float bx = W - tw - 16, by = H - 54;
            boolean hot = mx > bx && mx < bx + tw && my > by && my < by + 46;
            TestArea.quad(bx, by, bx + tw, by + 46, hot ? 0.82f : 0.72f, hot ? 0.5f : 0.43f, hot ? 0.3f : 0.24f, 1f);
            menu.text(trip, bx + 20, by + 10, 20, false, 0.97f, 0.95f, 0.9f);
            if (hot && left && !wasLeft) { TestArea.travelWanted = marker.clone(); open = false; }
        }
        wasLeft = left;
    }
    private boolean wasLeft;
}
