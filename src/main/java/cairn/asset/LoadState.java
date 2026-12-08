/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

/** Lifecycle of a streamed resource (texture or mesh). */
public enum LoadState {
    /** Declared, not requested, nothing in memory. */
    DECLARED,
    /** Queued for decode on a worker thread. */
    QUEUED,
    /** Decoded on CPU, waiting for a render-thread upload slot. */
    STAGED,
    /** Resident on the GPU and usable. */
    READY,
    /** Load failed; a fallback is used instead. Error text is on the entry. */
    FAILED
}
