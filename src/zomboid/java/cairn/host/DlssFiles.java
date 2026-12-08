/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * NVIDIA's DLSS files aren't part of the mod: a button fetches them from NVIDIA's own Streamline
 * release, reading only the files needed out of the big archive. Each file's size and SHA-256 must
 * match exactly, or it is thrown away. Nothing is fetched until the player asks.
 */
public final class DlssFiles {

    private static final String URL = "https://github.com/NVIDIA-RTX/Streamline/releases/download/v2.14.1/streamline-sdk-v2.14.1.zip";
    private record File(String name, long size, String sha256) {}
    private static final File[] FILES = {
        new File("sl.interposer.dll", 652928L, "8c87c9499461da561edd529aa9bf7831d67d7b94ebb1c1a5ed54ef4934e1ea4c"),
        new File("sl.common.dll", 843392L, "82924a8954dd671e09351c5de0eb87ad0eb25b944cc9f9ab955ca1d9950de15d"),
        new File("sl.pcl.dll", 360064L, "f13d51cfa05f4cd514df2026049e2db8adf359221713170ad386fd499915b582"),
        new File("sl.dlss.dll", 422016L, "73bf52c0cfaa5900a8f3f4a91306e4625e7cca696dfb305aae44c9f97b582e1f"),
        new File("nvngx_dlss.dll", 58956912L, "3975567b8943c53acce397f2b72380092f84f162d00b0d2c7d08a1025c563983"),
        new File("nvngx_dlss.license.txt", 26727L, "3027f23ca5a46dd9cb8183fbd522983a86f64d7daac5982912bf9f214671f294"),
    };

    private static volatile String state;
    private static volatile String problem = "";
    private static volatile long done, total;

    private DlssFiles() {}

    /** Where the files go; system property for tests. */
    public static Path folder() {
        String p = System.getProperty("cairn.dlssDir");
        return p != null ? Path.of(p) : Path.of(zombie.ZomboidFileSystem.instance.getCacheDir(), "cairn", "dlss");
    }

    /** "missing", "downloading", "ready" or "failed". */
    public static String state() {
        if (state == null) state = present() ? "ready" : "missing";
        return state;
    }

    public static String problem() { return problem; }

    public static int percent() { return total == 0 ? 0 : (int) (done * 100 / total); }

    /** Total download size in MB, for the button. */
    public static int sizeMb() {
        long t = 0;
        for (File f : FILES) t += f.size();
        return (int) (t / 1048576);
    }

    /** Sizes only: fast enough for a menu. The hash was checked when the file was fetched. */
    private static boolean present() {
        for (File f : FILES) {
            Path p = folder().resolve(f.name());
            try {
                if (!Files.isRegularFile(p) || Files.size(p) != f.size()) return false;
            } catch (IOException e) {
                return false;
            }
        }
        return true;
    }

    public static synchronized void download() {
        if ("downloading".equals(state) || "ready".equals(state())) return;
        state = "downloading";
        problem = "";
        Thread t = new Thread(() -> {
            try {
                fetchAll();
                state = "ready";
            } catch (Exception e) {
                problem = String.valueOf(e.getMessage());
                state = "failed";
                CairnHost.log("DLSS download failed: " + e);
            }
        }, "Cairn DLSS download");
        t.setDaemon(true);
        t.start();
    }

    private static void fetchAll() throws Exception {
        total = 0;
        done = 0;
        for (File f : FILES) total += f.size();
        Files.createDirectories(folder());
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build();
        // the archive's directory, from its end
        long length = http.send(HttpRequest.newBuilder(URI.create(URL)).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.discarding()).headers().firstValueAsLong("Content-Length").orElseThrow(() -> new IOException("no archive size"));
        byte[] tail = range(http, Math.max(0, length - 65558), length - 1);
        int e = tail.length - 22;
        while (e >= 0 && le(tail, e).getInt() != 0x06054b50) e--;
        if (e < 0) throw new IOException("not a zip archive");
        long dirSize = le(tail, e + 12).getInt() & 0xffffffffL, dirAt = le(tail, e + 16).getInt() & 0xffffffffL;
        byte[] dir = range(http, dirAt, dirAt + dirSize - 1);
        for (File f : FILES) fetch(http, dir, f);
    }

    private static void fetch(HttpClient http, byte[] dir, File f) throws Exception {
        String wanted = "bin/x64/" + f.name();
        int p = 0;
        while (p + 46 <= dir.length && le(dir, p).getInt() == 0x02014b50) {
            ByteBuffer h = le(dir, p);
            int nameLen = h.getShort(28) & 0xffff, extra = h.getShort(30) & 0xffff, comment = h.getShort(32) & 0xffff;
            String name = new String(dir, p + 46, nameLen, java.nio.charset.StandardCharsets.UTF_8);
            if (name.equals(wanted)) {
                int method = h.getShort(10) & 0xffff;
                long packed = h.getInt(20) & 0xffffffffL, local = h.getInt(42) & 0xffffffffL;
                byte[] lh = range(http, local, local + 29);
                ByteBuffer l = le(lh, 0);
                long start = local + 30 + (l.getShort(26) & 0xffff) + (l.getShort(28) & 0xffff);
                byte[] raw = range(http, start, start + packed - 1);
                store(f, method == 0 ? new ByteArrayInputStream(raw) : new InflaterInputStream(new ByteArrayInputStream(raw), new Inflater(true)));
                return;
            }
            p += 46 + nameLen + extra + comment;
        }
        throw new IOException(wanted + " is not in the archive");
    }

    private static void store(File f, InputStream in) throws Exception {
        Path part = folder().resolve(f.name() + ".part");
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        long n = 0;
        try (InputStream i = in; var out = Files.newOutputStream(part)) {
            byte[] buf = new byte[65536];
            for (int r; (r = i.read(buf)) >= 0; ) {
                out.write(buf, 0, r);
                sha.update(buf, 0, r);
                n += r;
                done += r;
            }
        }
        String got = HexFormat.of().formatHex(sha.digest());
        if (n != f.size() || !got.equals(f.sha256())) {
            Files.deleteIfExists(part);
            throw new IOException(f.name() + " is not the version Cairn expects");
        }
        Files.move(part, folder().resolve(f.name()), StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] range(HttpClient http, long from, long to) throws Exception {
        HttpRequest q = HttpRequest.newBuilder(URI.create(URL)).header("Range", "bytes=" + from + "-" + to).timeout(Duration.ofMinutes(5)).build();
        HttpResponse<byte[]> r = http.send(q, HttpResponse.BodyHandlers.ofByteArray());
        if (r.statusCode() != 206) throw new IOException("HTTP " + r.statusCode());
        return r.body();
    }

    private static ByteBuffer le(byte[] b, int at) {
        return ByteBuffer.wrap(b, at, b.length - at).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Test: fetches into the folder named by cairn.dlssDir. */
    public static void main(String[] a) throws Exception {
        fetchAll();
        System.out.println("fetched " + FILES.length + " files, " + sizeMb() + " MB, present: " + present());
    }
}
