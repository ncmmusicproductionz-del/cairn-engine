/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.Random;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL30.GL_RGBA16F;
import static org.lwjgl.opengl.GL30.glGenerateMipmap;

/**
 * Ocean-style waves: a spectrum of wind waves stepped through time and turned back into a repeating
 * patch of water with an inverse Fourier transform. The patch holds slopes (x, z) and height; the
 * water shader samples it at two sizes so the repeat doesn't show.
 *
 * Render thread for the texture; {@link #step} and the fields need no graphics context.
 */
final class WaterFft {

    static final int N = 128;
    private static final float PATCH = 40f, GRAVITY = 9.81f;
    private static final float STEP_SECONDS = 1f / 30f;

    private final float[] h0Re = new float[N * N], h0Im = new float[N * N];
    private final float[] freq = new float[N * N], kx = new float[N * N], kz = new float[N * N];
    private final float[] hRe = new float[N * N], hIm = new float[N * N], sRe = new float[N * N], sIm = new float[N * N];
    private final float[] cosT = new float[N / 2], sinT = new float[N / 2];
    private final int[] reversed = new int[N];
    private final float[] lineRe = new float[N], lineIm = new float[N];
    private final FloatBuffer pixels = BufferUtils.createFloatBuffer(N * N * 4), pixelsB = BufferUtils.createFloatBuffer(N * N * 4);
    /** The waves are worked out on their own thread (they were a tenth of the render thread's time); -1 = none ready. */
    private static final java.util.concurrent.ExecutorService WORKER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "cairn water"); t.setDaemon(true); return t; });
    private volatile int readyIdx = -1;
    private volatile boolean working;
    private int writeIdx;
    private FloatBuffer buf(int i) { return i == 0 ? pixels : pixelsB; }
    private void fill(FloatBuffer out, float t) {
        step(t);
        out.clear();
        for (int i = 0; i < N * N; i++) out.put(sRe[i] * slopeScale).put(sIm[i] * slopeScale).put(hRe[i] * heightScale).put(0f);
        out.flip();
    }
    private float slopeScale = 1f, heightScale = 1f, builtWind = -1f, lastT = -1f;
    private int texture;

    WaterFft() {
        int bits = Integer.numberOfTrailingZeros(N);
        for (int i = 0; i < N; i++) reversed[i] = Integer.reverse(i) >>> (32 - bits);
        for (int i = 0; i < N / 2; i++) {
            cosT[i] = (float) Math.cos(2 * Math.PI * i / N);
            sinT[i] = (float) Math.sin(2 * Math.PI * i / N);
        }
    }

    /** The wave spectrum for a wind strength (0..1); waves run mostly with the wind. */
    private void build(float wind) {
        builtWind = wind;
        Random r = new Random(1234);
        float speed = 4f + 16f * wind;
        float big = speed * speed / GRAVITY;
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                int i = y * N + x;
                float fx = (x < N / 2 ? x : x - N) * 6.2831855f / PATCH, fz = (y < N / 2 ? y : y - N) * 6.2831855f / PATCH;
                kx[i] = fx; kz[i] = fz;
                float k2 = fx * fx + fz * fz;
                float k = (float) Math.sqrt(k2);
                freq[i] = (float) Math.sqrt(GRAVITY * k);
                float p = 0f;
                if (k2 > 1e-8f) {
                    float along = (fx * 0.8f + fz * 0.6f) / k;
                    float cut = 0.12f;
                    p = (float) (Math.exp(-1f / (k2 * big * big)) / (k2 * k2) * along * along * Math.exp(-k2 * cut * cut));
                }
                float amp = (float) Math.sqrt(p * 0.5f);
                h0Re[i] = (float) r.nextGaussian() * amp;
                h0Im[i] = (float) r.nextGaussian() * amp;
            }
        }
        // same steepness whatever the numbers came to: only the wind decides how rough it looks
        slopeScale = 1f;
        heightScale = 1f;
        step(0f);
        double ss = 0, hh = 0;
        for (int i = 0; i < N * N; i++) {
            ss += sRe[i] * sRe[i] + sIm[i] * sIm[i];
            hh += hRe[i] * hRe[i];
        }
        slopeScale = (0.07f + 0.13f * wind) / (float) Math.max(1e-9, Math.sqrt(ss / (N * N)));
        heightScale = 0.3f / (float) Math.max(1e-9, Math.sqrt(hh / (N * N)));
    }

    /** One moment of the water: fills the height and slope fields. */
    void step(float t) {
        for (int y = 0; y < N; y++) {
            int my = (N - y) % N;
            for (int x = 0; x < N; x++) {
                int i = y * N + x, m = my * N + (N - x) % N;
                float c = (float) Math.cos(freq[i] * t), s = (float) Math.sin(freq[i] * t);
                // h(k) = h0(k) e^(iwt) + conj(h0(-k)) e^(-iwt)
                float re = h0Re[i] * c - h0Im[i] * s + h0Re[m] * c - h0Im[m] * s;
                float im = h0Re[i] * s + h0Im[i] * c - h0Re[m] * s - h0Im[m] * c;
                hRe[i] = re; hIm[i] = im;
                // two real slope fields in one complex one: i kx h + i (i kz h)
                sRe[i] = -kx[i] * im - kz[i] * re;
                sIm[i] = kx[i] * re - kz[i] * im;
            }
        }
        transform(hRe, hIm);
        transform(sRe, sIm);
    }

    private void transform(float[] re, float[] im) {
        for (int y = 0; y < N; y++) {
            int o = y * N;
            for (int x = 0; x < N; x++) { lineRe[reversed[x]] = re[o + x]; lineIm[reversed[x]] = im[o + x]; }
            butterflies();
            for (int x = 0; x < N; x++) { re[o + x] = lineRe[x]; im[o + x] = lineIm[x]; }
        }
        for (int x = 0; x < N; x++) {
            for (int y = 0; y < N; y++) { lineRe[reversed[y]] = re[y * N + x]; lineIm[reversed[y]] = im[y * N + x]; }
            butterflies();
            for (int y = 0; y < N; y++) { re[y * N + x] = lineRe[y]; im[y * N + x] = lineIm[y]; }
        }
    }

    private void butterflies() {
        for (int size = 2; size <= N; size <<= 1) {
            int half = size / 2, stride = N / size;
            for (int start = 0; start < N; start += size) {
                for (int j = 0; j < half; j++) {
                    int a = start + j, b = a + half;
                    float wr = cosT[j * stride], wi = sinT[j * stride];
                    float tr = lineRe[b] * wr - lineIm[b] * wi, ti = lineRe[b] * wi + lineIm[b] * wr;
                    lineRe[b] = lineRe[a] - tr; lineIm[b] = lineIm[a] - ti;
                    lineRe[a] += tr; lineIm[a] += ti;
                }
            }
        }
    }

    /** Render thread: the texture for this moment (updated 30 times a second at most), or 0. */
    int texture(float time, float wind) {
        if (Math.abs(wind - builtWind) > 0.1f && !working) { build(wind); lastT = -1f; readyIdx = -1; }
        if (texture != 0 && Math.abs(time - lastT) < STEP_SECONDS) return texture;
        FloatBuffer upload;
        if (texture == 0) { lastT = time; fill(pixels, time); upload = pixels; }      // the first one, here and now
        else {
            int r = readyIdx;
            if (r >= 0) { readyIdx = -1; upload = buf(r); writeIdx = 1 - r; }
            else upload = null;
            if (!working) {
                working = true;
                lastT = time;
                final int w = writeIdx;
                final float t = time + STEP_SECONDS;        // a step ahead: it's shown when it's ready
                WORKER.execute(() -> { try { fill(buf(w), t); readyIdx = w; } finally { working = false; } });
            }
            if (upload == null) return texture;
        }
        boolean fresh = texture == 0;
        if (fresh) texture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, texture);
        if (fresh) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, N, N, 0, GL_RGBA, GL_FLOAT, upload);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        } else {
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, N, N, GL_RGBA, GL_FLOAT, upload);
        }
        glGenerateMipmap(GL_TEXTURE_2D);
        return texture;
    }

    void release() {
        if (texture != 0) glDeleteTextures(texture);
        texture = 0;
    }

    /** RMS slope of the last step, for tests. */
    float slopeRms() {
        double ss = 0;
        for (int i = 0; i < N * N; i++) ss += sRe[i] * sRe[i] + sIm[i] * sIm[i];
        return (float) Math.sqrt(ss / (N * N)) * slopeScale;
    }

    /** Prepares the spectrum without a graphics context, for tests. */
    void prepare(float wind) { build(wind); }
}
