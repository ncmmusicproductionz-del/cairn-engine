/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Memory: what the game's Java heap holds (live), what Cairn's own parts take, and the game's
 * memory limit (-Xmx) checked against the PC's RAM.
 *
 * The limit lives in ProjectZomboid64.json next to the game (its "vmArgs"); B42 ships with
 * -Xmx2048m. On a 16 GB PC a 3-4 GB heap gives the game room for big saves, mods and Cairn's 3D
 * world without starving Windows and the graphics driver; more than that only makes the garbage
 * collector's pauses longer. The collector should stay G1 (the game's default): ZGC wants a much
 * larger heap and more CPU cores than most players have.
 *
 * Changing the limit edits that file: a backup is made first (ProjectZomboid64.json.cairn-backup),
 * only the -Xmx value is touched, and "Put back" restores the backup. It takes effect the next time
 * the game starts. Steam's "Verify integrity of game files" also puts the original back.
 */
public final class Memory {

    private Memory() {}

    static final long MB = 1024L * 1024L;

    /** Java heap in use (MB). */
    public static long heapUsed() {
        Runtime r = Runtime.getRuntime();
        return (r.totalMemory() - r.freeMemory()) / MB;
    }

    /** The heap's limit (MB): -Xmx. */
    public static long heapMax() { return Runtime.getRuntime().maxMemory() / MB; }

    /** The PC's RAM (MB), or 0 if the system won't say. */
    public static long systemRam() {
        try {
            java.lang.management.OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean s) return s.getTotalMemorySize() / MB;
        } catch (Throwable ignored) { }
        return 0;
    }

    /** The garbage collector in use, by its usual name. */
    public static String collector() {
        StringBuilder b = new StringBuilder();
        try {
            for (GarbageCollectorMXBean g : ManagementFactory.getGarbageCollectorMXBeans()) b.append(g.getName()).append(' ');
        } catch (Throwable ignored) { }
        String s = b.toString();
        if (s.contains("G1")) return "G1";
        if (s.contains("ZGC")) return "ZGC";
        if (s.contains("Shenandoah")) return "Shenandoah";
        if (s.contains("PS ") || s.contains("Parallel")) return "Parallel";
        if (s.contains("Copy") || s.contains("MarkSweepCompact")) return "Serial";
        return s.isBlank() ? "unknown" : s.trim();
    }

    /** The -Xmx Cairn recommends for this much RAM (MB). */
    public static long recommended(long ramMb) {
        if (ramMb <= 0) return 0;
        if (ramMb < 7 * 1024) return 2048;          // 4-6 GB PCs: keep the game's default
        if (ramMb < 11 * 1024) return 3072;         // 8 GB
        if (ramMb < 20 * 1024) return 4096;         // 12-16 GB
        if (ramMb < 40 * 1024) return 6144;         // 24-32 GB
        return 8192;
    }

    /** Cairn's own share: { 3D world in video memory, LOD map cells in Java, LOD meshes in video memory } in MB. */
    public static double[] cairn() {
        double world = cairn.render.CairnRenderer.worldBytes() / (double) MB;
        double cells = 0, lodGpu = 0;
        try {
            long[] m = atomics.dh.DHRenderer.memory();
            cells = m[0] / (double) MB;
            lodGpu = m[1] / (double) MB;
        } catch (Throwable ignored) { }
        return new double[]{world, cells, lodGpu};
    }

    // ------------------------------------------------------------------ ProjectZomboid64.json

    private static final Pattern XMX = Pattern.compile("-Xmx(\\d+)([mMgGkK]?)");

    /** The game's launch settings file, or null when there is none (or not on Windows / Linux). */
    static Path launchFile() {
        List<Path> tries = new ArrayList<>();
        String dir = System.getProperty("user.dir");
        if (dir != null) {
            tries.add(Path.of(dir, "ProjectZomboid64.json"));
            tries.add(Path.of(dir).resolve("..").normalize().resolve("ProjectZomboid64.json"));
        }
        for (Path p : tries) if (Files.isRegularFile(p)) return p;
        return null;
    }

    /** The -Xmx in the launch file (MB), 0 if not found. */
    static long fileXmx(String json) {
        Matcher m = XMX.matcher(json);
        if (!m.find()) return 0;
        long v = Long.parseLong(m.group(1));
        String u = m.group(2).toLowerCase();
        return u.equals("g") ? v * 1024 : u.equals("k") ? v / 1024 : u.isEmpty() ? v / MB : v;
    }

    /** The launch file with -Xmx set to mb (only that value changes); null if it has no -Xmx to change. */
    static String withXmx(String json, long mb) {
        Matcher m = XMX.matcher(json);
        if (!m.find()) return null;
        return json.substring(0, m.start()) + "-Xmx" + mb + "m" + json.substring(m.end());
    }

    /**
     * One line for the menu: key=value pairs separated by '|':
     * used, max, ram, rec, gc, file (path or ""), fileXmx, backup (true/false), world, cells, lodgpu.
     */
    public static String report() {
        long ram = systemRam();
        Path f = launchFile();
        long fx = 0;
        if (f != null) {
            try { fx = fileXmx(Files.readString(f, StandardCharsets.UTF_8)); } catch (IOException ignored) { }
        }
        double[] c = cairn();
        return "used=" + heapUsed() + "|max=" + heapMax() + "|ram=" + ram + "|rec=" + recommended(ram)
                + "|gc=" + collector() + "|file=" + (f == null ? "" : f.toString().replace('|', '/')) + "|fileXmx=" + fx
                + "|backup=" + (f != null && Files.exists(backupOf(f)))
                + String.format(java.util.Locale.ROOT, "|world=%.1f|cells=%.1f|lodgpu=%.1f", c[0], c[1], c[2]);
    }

    static Path backupOf(Path f) { return f.resolveSibling(f.getFileName() + ".cairn-backup"); }

    /** Sets the game's -Xmx (MB, 1024..16384) in its launch file; "" when done, else why not. */
    public static String setXmx(long mb) {
        if (mb < 1024 || mb > 16384) return "that limit is out of range";
        long ram = systemRam();
        if (ram > 0 && mb > ram - 3072) return "that would leave too little memory for Windows and the graphics driver";
        Path f = launchFile();
        if (f == null) return "the game's ProjectZomboid64.json wasn't found next to the game";
        try {
            String json = Files.readString(f, StandardCharsets.UTF_8);
            String out = withXmx(json, mb);
            if (out == null) return "ProjectZomboid64.json has no -Xmx setting to change";
            Path bak = backupOf(f);
            if (!Files.exists(bak)) Files.copy(f, bak, StandardCopyOption.COPY_ATTRIBUTES);
            Path tmp = f.resolveSibling(f.getFileName() + ".cairn-tmp");
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            CairnHost.log("game memory limit set to " + mb + " MB in " + f + " (backup: " + bak.getFileName() + "); restart the game to use it");
            return "";
        } catch (IOException | RuntimeException e) {
            CairnHost.log("could not change the game's memory limit: " + e);
            return "the file couldn't be written (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** Puts the launch file back from Cairn's backup; "" when done. */
    public static String restore() {
        Path f = launchFile();
        if (f == null) return "the game's ProjectZomboid64.json wasn't found";
        Path bak = backupOf(f);
        if (!Files.exists(bak)) return "there is no backup to put back";
        try {
            Files.copy(bak, f, StandardCopyOption.REPLACE_EXISTING);
            Files.delete(bak);
            CairnHost.log("game memory limit put back from the backup");
            return "";
        } catch (IOException e) {
            return "the file couldn't be written (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** Asks the JVM to tidy up now (the "Free memory now" button); returns MB freed. */
    public static long collect() {
        long before = heapUsed();
        System.gc();
        return Math.max(0, before - heapUsed());
    }
}
