package cairn.host;

/**
 * Frame-time meter for the 3D view (player 1). Every 10 s it logs average FPS, the 1% low,
 * the worst frame and how many frames took longer than 33 ms ("hitches"), plus the time the
 * world rebuild took. Lines start "[Cairn] frames:" in console.txt, so before/after runs can be
 * compared. {@link #lastMs()} feeds the adaptive rebuild budget.
 */
public final class FrameStats {
    private FrameStats() { }
    private static final int N = 4096;
    private static final float[] ms = new float[N];
    private static int count;
    private static long last, windowStart;
    private static float lastMs = 16f;

    public static float lastMs() { return lastMs; }

    private static double cpuSum; private static int cpuN; private static float cpuMax;
    /** Cairn's own main-thread time this frame (scanning + snapshot), for the report. */
    static void cairnCpu(long nanos) { float ms = nanos / 1e6f; cpuSum += ms; cpuN++; cpuMax = Math.max(cpuMax, ms); }

    private static float gameWorldMs;
    /** The game's own world drawing (IsoWorld.render without Cairn's part), smoothed. */
    static void gameWorld(float ms) { if (ms >= 0 && ms < 1000) gameWorldMs += (ms - gameWorldMs) * 0.05f; }
    public static float gameWorldMs() { return gameWorldMs; }

    private static String mode = "";

    static void frame(long now, String m) {
        if (!m.equals(mode)) { mode = m; count = 0; last = 0; }   // a new window for each view
        frame(now);
    }

    static void frame(long now) {
        if (last != 0) {
            float d = (now - last) / 1e6f;
            if (d > 1000f) { count = 0; windowStart = now; last = now; return; } // paused / menu
            lastMs = d;
            if (count < N) ms[count++] = d;
        } else windowStart = now;
        last = now;
        if (now - windowStart >= 10_000_000_000L && count > 30) report(now);
    }

    private static void report(long now) {
        float[] a = java.util.Arrays.copyOf(ms, count);
        java.util.Arrays.sort(a);
        double sum = 0; int hitches = 0;
        for (float v : a) { sum += v; if (v > 33.4f) hitches++; }
        float avg = (float) (sum / count);
        float p99 = a[Math.min(count - 1, (int) (count * 0.99f))];
        CairnHost.log(String.format("frames[" + mode + "]: %.1f fps avg, 1%% low %.1f fps, worst %.1f ms, hitches(>33ms) %d of %d, rebuild %.2f ms",
                1000f / avg, 1000f / p99, a[count - 1], hitches, count, WorldScanner.buildMs()));
        if (cpuN > 0) CairnHost.log(String.format("frames[" + mode + "] split: Cairn main thread %.2f ms avg (worst %.1f), graphics card %.2f ms, whole frame %.1f ms, game's own world %.2f ms%s",
                cpuSum / cpuN, cpuMax, cairn.render.FrameRate.gpuMs(), 1000f / Math.max(1f, 1000f / (float) (sum / count)),
                gameWorldMs, CairnHost.skip2d() ? " (2D skipped)" : ""));
        cpuSum = 0; cpuN = 0; cpuMax = 0;
        count = 0;
        windowStart = now;
    }
}
