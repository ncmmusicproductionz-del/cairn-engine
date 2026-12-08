/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import cairn.asset.data.TextureData;
import cairn.render.RenderStatus;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL30.glGenerateMipmap;

/**
 * Loose image files Cairn draws with directly (skyboxes, rug patterns, material textures),
 * outside the model-pack asset system. Any thread may request a texture by key; images are
 * decoded on a worker thread and uploaded on the render thread a few per frame. Until then
 * {@link #id} returns 0 and the caller skips or falls back.
 */
public final class FileTextures {

    public static final FileTextures INSTANCE = new FileTextures();

    private record Pending(String key, TextureData data, boolean repeat, boolean mipmaps) {}

    private final Map<String, Integer> ids = new ConcurrentHashMap<>();
    private final Map<String, Boolean> requested = new ConcurrentHashMap<>();
    private final Map<String, int[]> sizes = new ConcurrentHashMap<>();
    private final java.util.Set<Integer> own = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<Pending> ready = new ConcurrentLinkedQueue<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Cairn image loader");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private FileTextures() {}

    /** GL texture name, or 0 while not loaded (or failed). */
    public int id(String key) {
        Integer i = ids.get(key);
        return i == null ? 0 : i;
    }

    /** True for textures created here (they carry their own filtering and wrap state). */
    public boolean owns(int glId) { return own.contains(glId); }

    /** {width, height} once loaded. */
    public int[] size(String key) { return sizes.get(key); }

    /**
     * Requests a texture once. {@code loader} runs on a worker thread and may return null
     * (missing / unreadable file: the key stays at 0 and is not retried).
     */
    public void request(String key, Supplier<TextureData> loader, boolean repeat, boolean mipmaps) {
        if (requested.putIfAbsent(key, Boolean.TRUE) != null) return;
        worker.execute(() -> {
            try {
                TextureData d = loader.get();
                if (d != null) ready.add(new Pending(key, d, repeat, mipmaps));
            } catch (Throwable t) {
                RenderStatus.log("could not load " + key + ": " + t);
            }
        });
    }

    private final java.util.List<Integer> mipmapped = new java.util.ArrayList<>();
    private int anisoGeneration;

    /** Render thread: upload up to {@code budget} decoded images. Leaves texture unit 0 unbound. */
    public void uploadPending(int budget) {
        if (anisoGeneration != Anisotropy.generation()) {
            // the quality changed: re-apply anisotropic filtering to everything already loaded
            anisoGeneration = Anisotropy.generation();
            for (int id : mipmapped) {
                glBindTexture(GL_TEXTURE_2D, id);
                try { Anisotropy.applyBound(); } catch (Throwable ignored) { }
            }
            glBindTexture(GL_TEXTURE_2D, 0);
        }
        for (int n = 0; n < budget; n++) {
            Pending p = ready.poll();
            if (p == null) return;
            int id = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, id);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            glTexImage2D(GL_TEXTURE_2D, 0, TextureCompression.format(false, p.data.width, p.data.height), p.data.width, p.data.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, p.data.rgba.duplicate());
            if (p.mipmaps) glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, p.mipmaps ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            int wrap = p.repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE;
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
            if (p.mipmaps) {
                try { Anisotropy.applyBound(); } catch (Throwable ignored) { }
                mipmapped.add(id);
            }
            glBindTexture(GL_TEXTURE_2D, 0);
            sizes.put(p.key, new int[]{p.data.width, p.data.height});
            own.add(id);
            ids.put(p.key, id);
        }
    }
}
