package cairn.render;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The sky pictures are 1024 x 512 for the whole way round, so a normal view stretches them ten times and the
 * clouds break into steps. Once per picture this makes a smooth copy four times the size (bicubic, then a light
 * blur so the steps don't come back), keeps it in Zomboid/cairn/skycache, and the sky draws that instead.
 * Made in the background; until it's ready the original is shown.
 */
final class Skies {
    private Skies() {}

    private static final Map<String, String> ready = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> started = new ConcurrentHashMap<>();
    static Path cache;

    static String smooth(String path) {
        if (path == null || cache == null || System.getProperty("cairn.rawSky") != null) return path;
        String r = ready.get(path);
        if (r != null) return r;
        if (started.putIfAbsent(path, true) == null) {
            Thread t = new Thread(() -> make(path), "sky smoothing");
            t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
        }
        return path;
    }

    private static void make(String path) {
        try {
            Path src = Path.of(path);
            String name = src.getFileName().toString();
            Path out = cache.resolve(Integer.toHexString(src.toAbsolutePath().toString().hashCode()) + "_" + Files.size(src) + "_" + name);
            if (!Files.isRegularFile(out)) {
                BufferedImage in = javax.imageio.ImageIO.read(src.toFile());
                if (in == null) return;
                int w = in.getWidth() * 4, h = in.getHeight() * 4;
                if (w > 8192) { h = h * 8192 / w; w = 8192; }
                // twice by two, bicubic each time: smoother than one big step
                BufferedImage a = scale(in, in.getWidth() * 2, in.getHeight() * 2);
                BufferedImage b = scale(a, w, h);
                b = new java.awt.image.ConvolveOp(new java.awt.image.Kernel(3, 3, new float[]{
                        1 / 16f, 2 / 16f, 1 / 16f, 2 / 16f, 4 / 16f, 2 / 16f, 1 / 16f, 2 / 16f, 1 / 16f}),
                        java.awt.image.ConvolveOp.EDGE_NO_OP, null).filter(b, null);
                Files.createDirectories(cache);
                Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
                javax.imageio.ImageIO.write(b, "png", tmp.toFile());
                Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                System.out.println("sky smoothed: " + name + " to " + w + " x " + h);
            }
            ready.put(path, out.toString());
        } catch (Throwable e) { System.out.println("sky not smoothed: " + path + ": " + e); }
    }

    private static BufferedImage scale(BufferedImage in, int w, int h) {
        BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = o.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(in, 0, 0, w, h, null);
        g.dispose();
        return o;
    }
}
