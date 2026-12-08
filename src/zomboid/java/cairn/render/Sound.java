package cairn.render;

import java.io.File;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

/** Cairn's sound: a small software mixer that plays the game's own files, read at run time. */
final class Sound {
    private static final int RATE = 44100, FRAMES = 1024;

    static final class Data {
        final short[] s; final int channels, rate;
        Data(short[] s, int channels, int rate) { this.s = s; this.channels = channels; this.rate = rate; }
    }
    static final class Voice {
        final Data d;
        double pos;
        final double step;
        volatile float target;
        float gain;
        volatile float pan;
        final boolean loop;
        boolean dead, fades;
        Voice(Data d, float gain, float pan, float pitch, boolean loop) {
            this.d = d; this.gain = gain; this.target = gain; this.pan = pan; this.loop = loop;
            this.step = (double) d.rate / RATE * pitch;
        }
    }

    private static Path dir;
    private static final Map<String, Data> cache = new ConcurrentHashMap<>();
    private static final Map<String, Voice> loops = new ConcurrentHashMap<>();
    private static final List<Voice> voices = new CopyOnWriteArrayList<>();
    private static final List<String> failed = new CopyOnWriteArrayList<>();
    private static final java.util.Set<String> wanted = ConcurrentHashMap.newKeySet();
    private static ExecutorService loader;
    private static volatile boolean on;
    static volatile float master = 0.8f, hearing = 1f;
    static volatile long played;
    static volatile float peak;
    private static float lx, lz, rx = 1f, rz;
    private static final boolean offline = Trailer.on;

    /** Opens the sound card. With none, everything here quietly does nothing. */
    static void start(Path media) {
        dir = media.resolve("sound");
        loader = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "cairn sound files"); t.setDaemon(true); return t; });
        if (offline) { on = true; System.out.println("sound recording, not playing"); return; }
        try {
            AudioFormat f = new AudioFormat(RATE, 16, 2, true, false);
            SourceDataLine line = AudioSystem.getSourceDataLine(f);
            line.open(f, FRAMES * 4 * 4);
            line.start();
            on = true;
            Thread t = new Thread(() -> mix(line), "cairn sound");
            t.setDaemon(true);
            t.start();
            System.out.println("sound on: " + line.getFormat());
        } catch (Exception e) {
            System.out.println("sound off: " + e);
        }
    }

    static boolean isOn() { return on; }
    static int loaded() { return cache.size(); }
    static List<String> failures() { return new ArrayList<>(failed); }

    /** Where you are, and which way is to your right. */
    static void listen(float x, float z, float rightX, float rightZ) { lx = x; lz = z; rx = rightX; rz = rightZ; }

    static void play(String name, float vol) { play(name, vol, 0f, 1f); }

    static void play(String name, float vol, float pan, float pitch) {
        if (!on || vol <= 0.001f) return;
        Data d = cache.get(name);
        if (d == null && offline) d = read(name);
        if (d != null) { start(d, vol, pan, pitch); return; }
        if (!wanted.add(name + "|" + played)) return;
        loader.submit(() -> { Data got = read(name); if (got != null) start(got, vol, pan, pitch); });
    }

    private static void start(Data d, float vol, float pan, float pitch) {
        if (voices.size() > 40) return;
        voices.add(new Voice(d, vol, pan, pitch, false));
        played++;
    }

    /** One of several numbered files: name + 1..n, with so many digits. */
    static void any(String name, int n, int digits, float vol) { play(pick(name, n, digits), vol, 0f, 0.96f + (float) Math.random() * 0.08f); }

    static String pick(String name, int n, int digits) {
        int k = 1 + (int) (Math.random() * n);
        return name + (digits == 2 && k < 10 ? "0" : "") + k;
    }

    /** A sound out in the world: fades with distance and sits to the left or right. */
    static void at(String name, float x, float z, float vol, float range) {
        float dx = x - lx, dz = z - lz, d = (float) Math.hypot(dx, dz);
        if (d >= range) return;
        float g = 1f - d / range;
        float pan = d < 0.5f ? 0f : Math.max(-0.8f, Math.min(0.8f, (dx * rx + dz * rz) / d));
        play(name, vol * g * g, pan, 0.96f + (float) Math.random() * 0.08f);
    }

    /** A sound that keeps going, fading towards this volume. */
    static void loop(String name, float vol) {
        if (!on) return;
        Voice v = loops.get(name);
        if (v != null) { v.target = vol; return; }
        if (vol <= 0.001f || !wanted.add("loop " + name)) return;
        Runnable job = () -> {
            Data d = read(name);
            if (d == null) return;
            Voice nv = new Voice(d, 0f, 0f, 1f, true);
            nv.target = vol;
            loops.put(name, nv);
            voices.add(nv);
        };
        if (offline) job.run(); else loader.submit(job);
    }

    private static volatile Voice musicNow;
    private static volatile Path musicFile;
    /** Music: fades out what's playing and fades in this file (null for silence). Read in the background. */
    static void music(Path file, float vol, boolean loop) {
        if (!on || offline) return;
        Voice old = musicNow;
        if (old != null) old.target = 0f;
        musicNow = null; musicFile = file;
        if (file == null || vol <= 0.001f) return;
        loader.submit(() -> {
            try {
                Data d = readOggChunks(file);
                if (musicFile != file) return;
                Voice v = new Voice(d, 0f, 0f, 1f, loop);
                v.fades = true; v.target = vol;
                musicNow = v;
                System.out.println("music playing: " + file.getFileName() + ", " + d.getClass().getSimpleName());
                voices.add(v);
            } catch (Throwable e) { System.out.println("music not read: " + file.getFileName() + ": " + e); }
        });
    }
    static void musicVolume(float vol) { Voice v = musicNow; if (v != null) v.target = vol; }
    static boolean musicPlaying() { Voice v = musicNow; return v != null && !v.dead; }

    /** The film's score, as one long voice. */
    static void playScore(short[] stereo, float vol) { voices.add(new Voice(new Data(stereo, 2, RATE), vol, 0f, 1f, false)); }

    private static final float[] chunkL = new float[4096], chunkR = new float[4096];
    /** The next stretch of the mix, as 16-bit stereo, for recording. */
    static byte[] renderFrame(int samples) {
        mixInto(chunkL, chunkR, samples);
        byte[] out = new byte[samples * 4];
        for (int i = 0; i < samples; i++) {
            float a = soft(chunkL[i]), b = soft(chunkR[i]);
            if (Math.abs(a) > peak) peak = Math.abs(a);
            int x = (int) (a * 32767f), y = (int) (b * 32767f);
            out[i * 4] = (byte) x; out[i * 4 + 1] = (byte) (x >> 8);
            out[i * 4 + 2] = (byte) y; out[i * 4 + 3] = (byte) (y >> 8);
        }
        return out;
    }

    /** Reads a file ahead of time so its first use isn't late. */
    static void prepare(String... names) {
        if (!on) return;
        for (String n : names) loader.submit(() -> read(n));
    }

    /** Sound names mods' scripts define (sound AtomicEBike_Motor { clip { file = media/sound/X.ogg } }) -> the file's name. */
    private static Map<String, String> alias;
    private static String fileOf(String name) {
        if (alias == null) {
            Map<String, String> m = new ConcurrentHashMap<>();
            java.util.regex.Pattern p = java.util.regex.Pattern.compile("(?s)\\bsound\\s+(\\w+)\\s*\\{.*?file\\s*=\\s*([^,\\s}]+)");
            for (Path f : Mods.scriptFiles()) {
                try {
                    String t = Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1);
                    if (!t.contains("sound ")) continue;
                    java.util.regex.Matcher k = p.matcher(t);
                    while (k.find()) {
                        String file = k.group(2).replace((char) 92, '/');
                        // the file where the script says (media/sound/ALifeHeli/rotor.wav: in a folder of its own)
                        if (file.toLowerCase(java.util.Locale.ROOT).startsWith("media/") && file.contains(".")) { m.put(k.group(1), "@" + file.substring(6)); continue; }
                        file = file.substring(file.lastIndexOf('/') + 1);
                        if (file.contains(".")) file = file.substring(0, file.lastIndexOf('.'));
                        m.put(k.group(1), file);
                    }
                } catch (Exception ignored) { }
            }
            alias = m;
        }
        return alias.getOrDefault(name, name);
    }
    /** How long a sound lasts in seconds; below zero while it isn't read yet (or can't be). */
    static float length(String name) {
        Data d = cache.get(name);
        return d == null || d.rate <= 0 || d.channels <= 0 ? -1f : d.s.length / (float) (d.channels * d.rate);
    }
    static boolean looping(String name) { Voice v = loops.get(name); return v != null && !v.dead && v.target > 0.001f; }

    private static Data read(String name0) {
        Data got = cache.get(name0);
        if (got != null) return got;
        String name = fileOf(name0);
        if (!name.equals(name0)) { got = cache.get(name); if (got != null) { cache.put(name0, got); return got; } }
        Path wav, ogg;
        if (name.startsWith("@")) {
            // a mod's script names the very file: read it from there (wav or ogg, whichever it is)
            Path f = Mods.over(dir.getParent(), name.substring(1));
            String base = name.substring(1, name.lastIndexOf('.'));
            boolean isOgg = name.toLowerCase(java.util.Locale.ROOT).endsWith(".ogg");
            wav = isOgg ? Mods.over(dir.getParent(), base + ".wav") : f;
            ogg = isOgg ? f : Mods.over(dir.getParent(), base + ".ogg");
        } else {
            wav = Mods.over(dir.getParent(), "sound/" + name + ".wav"); ogg = Mods.over(dir.getParent(), "sound/" + name + ".ogg");
        }
        try { if (Files.isRegularFile(wav)) got = readWav(wav.toFile()); } catch (Exception e) { got = null; }
        if (got == null && Files.isRegularFile(ogg)) {
            // read in pieces: the one-call decoder frees with the wrong allocator, which can corrupt the heap
            try { got = readOggChunks(ogg); } catch (Throwable e) { System.out.println("sound " + name + " not read: " + e); }
        }
        if (got == null) { failed.add(name0); return null; }
        cache.put(name, got);
        cache.put(name0, got);
        return got;
    }

    private static Data readWav(File f) throws Exception {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(f)) {
            AudioFormat src = in.getFormat();
            int ch = src.getChannels();
            AudioFormat want = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, src.getSampleRate(), 16, ch, ch * 2, src.getSampleRate(), false);
            try (AudioInputStream pcm = AudioSystem.getAudioInputStream(want, in)) {
                byte[] b = pcm.readAllBytes();
                short[] s = new short[b.length / 2];
                for (int i = 0; i < s.length; i++) s[i] = (short) ((b[i * 2] & 255) | b[i * 2 + 1] << 8);
                return new Data(s, ch, (int) src.getSampleRate());
            }
        }
    }

    private static Data readOgg(Path p) throws Exception {
        try (org.lwjgl.system.MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
            IntBuffer ch = st.mallocInt(1), rate = st.mallocInt(1);
            ShortBuffer out = org.lwjgl.stb.STBVorbis.stb_vorbis_decode_filename(p.toString(), ch, rate);
            if (out == null) throw new IllegalStateException("not decoded");
            short[] s = new short[out.remaining()];
            out.get(s);
            org.lwjgl.system.libc.LibCStdlib.free(out);
            return new Data(s, ch.get(0), rate.get(0));
        }
    }

    /** A long file read a piece at a time: decoding several minutes of music in one call can bring the whole program down. */
    private static Data readOggChunks(Path p) throws Exception {
        try (org.lwjgl.system.MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
            IntBuffer err = st.mallocInt(1);
            long h = org.lwjgl.stb.STBVorbis.stb_vorbis_open_filename(p.toString(), err, null);
            if (h == 0) throw new IllegalStateException("not opened, error " + err.get(0));
            try {
                org.lwjgl.stb.STBVorbisInfo info = org.lwjgl.stb.STBVorbisInfo.malloc(st);
                org.lwjgl.stb.STBVorbis.stb_vorbis_get_info(h, info);
                int ch = info.channels(), rate = info.sample_rate();
                int total = org.lwjgl.stb.STBVorbis.stb_vorbis_stream_length_in_samples(h);
                short[] all = new short[Math.max(1, total) * ch];
                ShortBuffer buf = org.lwjgl.system.MemoryUtil.memAllocShort(4096 * ch);
                try {
                    int at = 0;
                    while (true) {
                        buf.clear();
                        int got = org.lwjgl.stb.STBVorbis.stb_vorbis_get_samples_short_interleaved(h, ch, buf);
                        if (got <= 0) break;
                        int n = got * ch;
                        if (at + n > all.length) all = java.util.Arrays.copyOf(all, (at + n) * 2);
                        buf.get(all, at, n);
                        at += n;
                    }
                    if (at < all.length) all = java.util.Arrays.copyOf(all, at);
                } finally { org.lwjgl.system.MemoryUtil.memFree(buf); }
                return new Data(all, ch, rate);
            } finally { org.lwjgl.stb.STBVorbis.stb_vorbis_close(h); }
        }
    }

    private static void mix(SourceDataLine line) {
        byte[] out = new byte[FRAMES * 4];
        float[] l = new float[FRAMES], r = new float[FRAMES];
        while (true) {
            mixInto(l, r, FRAMES);
            float top = 0f;
            for (int i = 0; i < FRAMES; i++) {
                float a = soft(l[i]), b = soft(r[i]);
                top = Math.max(top, Math.max(Math.abs(a), Math.abs(b)));
                int x = (int) (a * 32767f), y = (int) (b * 32767f);
                out[i * 4] = (byte) x; out[i * 4 + 1] = (byte) (x >> 8);
                out[i * 4 + 2] = (byte) y; out[i * 4 + 3] = (byte) (y >> 8);
            }
            if (top > peak) peak = top;
            line.write(out, 0, out.length);
        }
    }

    private static void mixInto(float[] l, float[] r, int n) {
        java.util.Arrays.fill(l, 0, n, 0f); java.util.Arrays.fill(r, 0, n, 0f);
        float m = offline ? 1f : master * hearing;
        for (Voice v : voices) {
            Data d = v.d;
            int frames = d.s.length / d.channels;
            float g0 = v.gain, g1 = v.loop || v.fades ? g0 + (v.target - g0) * (v.fades ? 0.012f : 0.04f) : g0;
            if (v.fades && v.target <= 0.0005f && g1 < 0.002f) { v.dead = true; voices.remove(v); continue; }
            float pl = Math.min(1f, 1f - v.pan), pr = Math.min(1f, 1f + v.pan);
            for (int i = 0; i < n; i++) {
                if (v.pos >= frames - 1) {
                    if (v.loop) v.pos -= frames - 1;
                    else { v.dead = true; break; }
                }
                int a = (int) v.pos;
                float f = (float) (v.pos - a), g = (g0 + (g1 - g0) * i / n) * m / 32768f;
                if (d.channels == 1) {
                    float x = (d.s[a] * (1f - f) + d.s[a + 1] * f) * g;
                    l[i] += x * pl; r[i] += x * pr;
                } else {
                    int c = d.channels;
                    l[i] += (d.s[a * c] * (1f - f) + d.s[(a + 1) * c] * f) * g * pl;
                    r[i] += (d.s[a * c + 1] * (1f - f) + d.s[(a + 1) * c + 1] * f) * g * pr;
                }
                v.pos += v.step;
            }
            v.gain = g1;
            if (v.dead) voices.remove(v);
        }
    }

    private static float soft(float x) { return x > 1f ? 1f - 1f / (x * 4f) * 0.25f : x < -1f ? -1f + 1f / (-x * 4f) * 0.25f : x; }
}
