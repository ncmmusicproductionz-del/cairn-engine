/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.opengl.GL11.*;

/**
 * Works out what kind of PC Cairn runs on: Potato, Normal or Gaming PC.
 *
 * It reads the graphics card's name and video memory from OpenGL (render thread, once), the CPU
 * threads, system memory and screen size, and scores the graphics card by its model number.
 * The score is capped by weak parts (little video memory, few CPU threads, little RAM).
 * Lua picks the matching settings (CairnOptions.applyTier) and checks the real frame rate
 * afterwards, stepping down once if the PC can't keep up.
 */
public final class PcTier {

    private PcTier() {}

    public static final int POTATO = 0, NORMAL = 1, GAMING = 2;
    public static final String[] NAMES = {"Potato", "Normal", "Gaming PC"};

    private static volatile boolean probed;
    private static volatile String renderer = "", vendor = "", glVersion = "";
    private static volatile int vramMB = -1;

    /** Render thread, with Cairn's GL context current: read the graphics card once. */
    static void probeGl() {
        if (probed) return;
        try {
            renderer = str(glGetString(GL_RENDERER));
            vendor = str(glGetString(GL_VENDOR));
            glVersion = str(glGetString(GL_VERSION));
            GLCapabilities caps = GL.getCapabilities();
            while (glGetError() != GL_NO_ERROR) { /* clear */ }
            if (caps.GL_NVX_gpu_memory_info) {
                int kb = glGetInteger(0x9047);                       // GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX
                if (glGetError() == GL_NO_ERROR && kb > 0) vramMB = kb / 1024;
            } else if (caps.GL_ATI_meminfo) {
                int[] v = new int[4];
                glGetIntegerv(0x87FC, v);                             // TEXTURE_FREE_MEMORY_ATI (free, not total)
                if (glGetError() == GL_NO_ERROR && v[0] > 0) vramMB = v[0] / 1024;
            }
        } catch (Throwable t) {
            RenderStatus.log("PC check: could not read the graphics card: " + t);
        }
        if (vramMB > 49152) vramMB = -1;          // software drivers report system memory: not a real card
        probed = true;
        RenderStatus.log("PC check: " + summary());
    }

    /** Same, callable from outside the render package (queued on the render context). */
    public static void probeGlNow() { probeGl(); }

    /** Main menu "Scan System": forget the last reading so the next probe reads everything again. */
    public static void forget() { probed = false; scans++; }

    private static volatile int scans;

    /** How many times the PC was (re)scanned this session. */
    public static int scans() { return scans; }

    public static String glVersion() { return glVersion; }

    /** The Java heap the game was started with (its memory setting), in MB. */
    public static int heapMB() { return (int) (Runtime.getRuntime().maxMemory() / (1024L * 1024L)); }

    private static String str(String s) { return s == null ? "" : s.trim(); }

    public static boolean ready() { return probed; }

    public static String gpu() { return renderer; }

    public static int vramMB() { return vramMB; }

    public static int threads() { return Runtime.getRuntime().availableProcessors(); }

    /** Total system memory in MB, or -1. */
    public static int ramMB() {
        try {
            java.lang.management.OperatingSystemMXBean os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                return (int) (sun.getTotalMemorySize() / (1024L * 1024L));
            }
        } catch (Throwable ignored) { }
        return -1;
    }

    // ------------------------------------------------------------------ scoring

    private static final Pattern RTX = Pattern.compile("rtx\\s*(\\d{2})(\\d{2})"),
            GTX = Pattern.compile("gtx\\s*(\\d{3,4})"),
            RX4 = Pattern.compile("\\brx\\s*(\\d{4})"),
            RX3 = Pattern.compile("\\brx\\s*(\\d{3})\\b"),
            ARC = Pattern.compile("arc(?:\\(tm\\))?\\s*([ab])(\\d{3})"),
            RADEON_M = Pattern.compile("radeon\\s*(\\d{3})m");

    /** Graphics card score 0..100 from its name (0 = software rendering). */
    static int gpuScore(String name) {
        String r = name.toLowerCase(Locale.ROOT);
        if (r.contains("llvmpipe") || r.contains("softpipe") || r.contains("swiftshader") || r.contains("microsoft basic")
                || r.contains("gdi generic")) return 0;
        if (r.contains("vangogh") || r.contains("custom gpu 0405") || r.contains("custom gpu 0932")) return 26;   // Steam Deck
        Matcher m;
        if (Pattern.compile("\\bmx\\s*\\d{3}").matcher(r).find()) return 20;                  // GeForce MX laptop chips
        if ((m = RTX.matcher(r)).find()) {
            int series = Integer.parseInt(m.group(1)), cls = Integer.parseInt(m.group(2));
            int base = cls >= 90 ? 95 : cls >= 80 ? 88 : cls >= 70 ? 78 : cls >= 60 ? 65 : 55;
            int bonus = series >= 50 ? 16 : series >= 40 ? 12 : series >= 30 ? 6 : 0;
            if (r.contains("laptop") || r.contains("mobile") || r.contains("max-q")) base -= 8;
            return Math.min(100, base + bonus);
        }
        if ((m = GTX.matcher(r)).find()) {
            int n = Integer.parseInt(m.group(1));
            if (n >= 1600 && n < 1700) return n >= 1660 ? 52 : 45;
            if (n >= 1000 && n < 1100) return n >= 1080 ? 62 : n >= 1070 ? 55 : n >= 1060 ? 45 : 35;
            if (n >= 900 && n < 1000) return n >= 980 ? 45 : n >= 970 ? 40 : n >= 960 ? 30 : 25;
            return 18;
        }
        if ((m = RX4.matcher(r)).find()) {
            int n = Integer.parseInt(m.group(1));
            int gen = n / 1000, cls = (n % 1000) / 100;
            if (gen == 9) return cls >= 7 || n >= 9070 ? 88 : 72;
            if (gen == 7) return cls >= 9 ? 92 : cls >= 8 ? 82 : cls >= 7 ? 76 : 65;
            if (gen == 6) return cls >= 9 ? 88 : cls >= 8 ? 80 : cls >= 7 ? 70 : cls >= 6 ? 62 : 36;
            if (gen == 5) return cls >= 7 ? 60 : cls >= 6 ? 52 : 40;
            return 45;
        }
        if ((m = RX3.matcher(r)).find()) {
            int n = Integer.parseInt(m.group(1));
            if (n >= 580 && n < 600) return 42;
            if (n >= 570 || n == 480) return 38;
            if (n >= 470) return 30;
            return 20;
        }
        if (r.contains("vega 64") || r.contains("vega 56") || r.contains("radeon vii")) return 52;
        if ((m = ARC.matcher(r)).find()) {
            int n = Integer.parseInt(m.group(2));
            if (m.group(1).equals("b")) return n >= 570 ? 68 : 62;
            return n >= 770 ? 65 : n >= 750 ? 60 : n >= 580 ? 55 : 32;
        }
        if (r.contains("arc")) return 25;                         // integrated Arc (Meteor Lake and later)
        if ((m = RADEON_M.matcher(r)).find()) {                   // Radeon 680M / 780M / 890M integrated
            int n = Integer.parseInt(m.group(1));
            return n >= 880 ? 36 : n >= 780 ? 33 : 26;
        }
        if (r.contains("radeon") && (r.contains("vega") || r.contains("(tm) graphics") || r.endsWith("radeon graphics"))) return 18;
        if (r.contains("iris") && r.contains("xe")) return 18;
        if (r.contains("iris")) return 14;
        if (r.contains("uhd") || r.contains("hd graphics") || r.contains("intel")) return 8;
        if (r.contains("apple m")) return r.contains("max") || r.contains("ultra") ? 70 : r.contains("pro") ? 55 : 40;
        if (r.contains("quadro") || r.contains("rtx a")) return 58;
        if (r.contains("nvidia") || r.contains("geforce") || r.contains("radeon")) return 40;  // unknown discrete card
        return 30;
    }

    /** The overall score after weak parts cap it. */
    public static int score() {
        int s = gpuScore(renderer);
        if (s == 0) return 0;
        int v = vramMB;
        if (v > 0) {
            if (v < 2048) s = Math.min(s, 28);
            else if (v < 4096) s = Math.min(s, 50);
            else if (v >= 8000) s = Math.min(100, s + 3);
        }
        int t = threads();
        if (t < 4) s = Math.min(s, 28);
        else if (t <= 4) s = Math.min(s, 50);
        int ram = ramMB();
        if (ram > 0) {
            if (ram < 7000) s = Math.min(s, 28);
            else if (ram < 11000) s = Math.min(s, 55);
        }
        return s;
    }

    public static int tier() {
        int s = score();
        return s < 32 ? POTATO : s < 62 ? NORMAL : GAMING;
    }

    /** Why the tier came out as it did (weakest part first). */
    public static String reason() {
        int g = gpuScore(renderer), s = score();
        if (g == 0) return "software rendering: the graphics card driver isn't being used";
        if (s < g) {
            if (vramMB > 0 && vramMB < 4096) return "limited by video memory";
            if (threads() <= 4) return "limited by the CPU";
            int ram = ramMB();
            if (ram > 0 && ram < 11000) return "limited by system memory";
        }
        return "from the graphics card";
    }

    public static String summary() {
        StringBuilder b = new StringBuilder();
        b.append(NAMES[tier()]).append(" (score ").append(score()).append(", ").append(reason()).append("): ");
        b.append(renderer.isEmpty() ? "unknown graphics card" : renderer);
        if (vramMB > 0) b.append(", ").append(Math.round(vramMB / 1024f)).append(" GB video memory");
        b.append(", ").append(threads()).append(" CPU threads");
        int ram = ramMB();
        if (ram > 0) b.append(", ").append(Math.round(ram / 1024f)).append(" GB RAM");
        return b.toString();
    }

    /** For Lua: "ready|tier|tier name|score|gpu|vram MB|threads|ram MB|reason|gl version|heap MB|vendor". */
    public static String info() {
        if (!probed) return "0";
        return "1|" + tier() + "|" + NAMES[tier()] + "|" + score() + "|" + renderer.replace('|', '/') + "|" + vramMB + "|"
                + threads() + "|" + ramMB() + "|" + reason().replace('|', '/') + "|" + glVersion.replace('|', '/') + "|" + heapMB()
                + "|" + vendor.replace('|', '/');
    }
}
