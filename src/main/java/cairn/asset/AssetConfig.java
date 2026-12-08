/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

/**
 * Streaming and residency limits. Mirrors the relevant part of the quality profile.
 *
 * @param workerThreads     decode threads (0 = decode synchronously on the render thread; tests only)
 * @param uploadBytesPerFrame max bytes uploaded to the GPU per frame, to avoid hitches
 * @param gpuBudgetBytes    soft VRAM budget; unreferenced assets are evicted LRU-first above it
 * @param keepAliveFrames   unreferenced assets are kept at least this long (avoids thrash when
 *                          the camera swings back and forth)
 */
public record AssetConfig(int workerThreads, long uploadBytesPerFrame, long gpuBudgetBytes, int keepAliveFrames) {

    public static AssetConfig defaults() {
        int cpus = Runtime.getRuntime().availableProcessors();
        return new AssetConfig(Math.max(1, Math.min(4, cpus / 2)), 8L << 20, 768L << 20, 120);
    }
}
