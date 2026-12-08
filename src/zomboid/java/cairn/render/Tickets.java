/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.host.CairnHost;
import zombie.core.SpriteRenderer;
import zombie.core.textures.TextureDraw;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.opengl.GL11.*;

/**
 * Cairn ticket desk (Ctrl+F9, CairnTickets.lua): grabs the finished frame, UI included, and later
 * draws the player's marks on it and saves it with their note.
 *
 * The grab is a GenericDrawer queued from Lua's OnPostUIDraw, so on the render thread it runs after
 * everything the game drew this frame; it reads the back buffer with glReadPixels (java.awt's Robot
 * is not available: the game runs with java.awt.headless=true, but ImageIO and Graphics2D work).
 * Files: Zomboid/cairn/tickets/&lt;id&gt;.png (plain), &lt;id&gt;_marked.png, &lt;id&gt;.txt, index.txt.
 */
public final class Tickets {
    private Tickets() { }

    /** id -> "pending" | "ok" | "fail: ..." */
    private static final Map<String, String> STATE = new ConcurrentHashMap<>();

    public static File dir() {
        String base = null;
        try { base = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
        File d = new File(base == null ? "." : base, "cairn" + File.separator + "tickets");
        d.mkdirs();
        return d;
    }

    /** Main thread (Lua, from OnPostUIDraw): grab this frame. */
    public static void shot(String id) {
        STATE.put(id, "pending");
        SpriteRenderer.instance.drawGeneric(new Grab(id));
    }

    public static String state(String id) { return STATE.getOrDefault(id, ""); }

    private static final class Grab extends TextureDraw.GenericDrawer {
        private final String id;
        Grab(String id) { this.id = id; }

        @Override
        public void render() {
            try {
                int[] vp = new int[4];
                glGetIntegerv(GL_VIEWPORT, vp);
                int w = zombie.core.Core.getInstance().getScreenWidth(), h = zombie.core.Core.getInstance().getScreenHeight();
                if (w <= 0 || h <= 0) { w = vp[2]; h = vp[3]; }
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, 0);
                glReadBuffer(GL_BACK);
                glPixelStorei(GL_PACK_ALIGNMENT, 1);
                ByteBuffer buf = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
                glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf);
                final int fw = w, fh = h;
                Thread t = new Thread(() -> save(id, buf, fw, fh), "cairn-ticket-png");
                t.setDaemon(true);
                t.start();
            } catch (Throwable e) {
                STATE.put(id, "fail: " + e);
                CairnHost.log("ticket screenshot failed: " + e);
            }
        }
    }

    private static void save(String id, ByteBuffer buf, int w, int h) {
        try {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < h; y++) {
                int row = (h - 1 - y) * w * 4;            // GL rows start at the bottom
                for (int x = 0; x < w; x++) {
                    int i = row + x * 4;
                    int r = buf.get(i) & 255, g = buf.get(i + 1) & 255, b = buf.get(i + 2) & 255;
                    img.setRGB(x, y, (r << 16) | (g << 8) | b);
                }
            }
            ImageIO.write(img, "png", new File(dir(), id + ".png"));
            STATE.put(id, "ok");
        } catch (Throwable e) {
            STATE.put(id, "fail: " + e);
            CairnHost.log("ticket screenshot could not be saved: " + e);
        }
    }

    /**
     * Main thread: saves the note and the marked picture. strokes = "x,y;x,y;...|x,y;..." in UI
     * pixels (top-left origin), sw/sh = the UI size they were drawn at. Returns the folder path.
     */
    public static String save(String id, String text, String strokes, String context, int sw, int sh) {
        File d = dir();
        try {
            File plain = new File(d, id + ".png");
            if (plain.isFile()) {
                BufferedImage img = ImageIO.read(plain);
                Graphics2D g = img.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                float sx = sw > 0 ? img.getWidth() / (float) sw : 1f, sy = sh > 0 ? img.getHeight() / (float) sh : 1f;
                for (int pass = 0; pass < 2; pass++) {          // dark outline, then copper
                    g.setStroke(new BasicStroke(pass == 0 ? 9f : 5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.setColor(pass == 0 ? new Color(0, 0, 0, 170) : new Color(242, 154, 94));
                    for (String stroke : strokes.split("\\|")) {
                        String[] pts = stroke.split(";");
                        int px = Integer.MIN_VALUE, py = 0;
                        for (String p : pts) {
                            String[] xy = p.split(",");
                            if (xy.length != 2) continue;
                            int x = Math.round(Float.parseFloat(xy[0]) * sx), y = Math.round(Float.parseFloat(xy[1]) * sy);
                            if (px != Integer.MIN_VALUE) g.drawLine(px, py, x, y);
                            px = x; py = y;
                        }
                    }
                }
                g.dispose();
                ImageIO.write(img, "png", new File(d, id + "_marked.png"));
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(d, id + ".txt")), StandardCharsets.UTF_8)) {
                w.write("ticket: " + id + "\n");
                w.write("screenshot: " + id + ".png\n");
                w.write("marked: " + id + "_marked.png\n");
                w.write(context == null ? "" : context);
                w.write("\n--- what to fix ---\n" + (text == null ? "" : text) + "\n");
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(d, "index.txt"), true), StandardCharsets.UTF_8)) {
                String first = text == null ? "" : text.replace('\n', ' ');
                w.write(id + "  " + (first.length() > 120 ? first.substring(0, 120) + "..." : first) + "\n");
            }
            CairnHost.log("ticket " + id + " saved in " + d);
        } catch (Throwable e) {
            CairnHost.log("ticket " + id + " could not be saved: " + e);
            return "";
        }
        return d.getAbsolutePath();
    }
}
