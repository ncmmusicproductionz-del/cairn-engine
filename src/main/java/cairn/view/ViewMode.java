/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

/** Camera modes. OFF means the game's normal 2D isometric view is shown untouched. */
public enum ViewMode {
    OFF,
    /** 3D render from the game's isometric angle (orthographic). */
    ISO,
    /** Raised perspective camera at the iso heading: the iso layout with real depth. */
    OVERVIEW,
    /** Behind-the-shoulder perspective camera. */
    THIRD,
    /**
     * Eye-level camera. An experiment: only reachable with its switch on (the host falls back to ISO).
     */
    FIRST;

    /** F7 cycle: off, 3D iso, off. Overview is removed from the cycle. */
    public ViewMode next(boolean withOverview) {
        return next();
    }

    /** F7 cycle: off, 3D iso, off. [first person] joins when its switch is on. */
    public ViewMode next(boolean withOverview, boolean withFirst) {
        return switch (this) {
            case OFF -> ISO;
            case ISO -> withFirst ? FIRST : OFF;
            case FIRST -> OFF;
            default -> OFF;
        };
    }

    public ViewMode next() {
        return switch (this) {
            case OFF -> ISO;
            case ISO -> OFF;
            default -> OFF;
        };
    }

    /** Perspective modes (ARF and the LOD world run in these). */
    public boolean perspective() {
        return this == OVERVIEW || this == THIRD || this == FIRST;
    }

    /** Views from above at the iso heading: walls toward the camera are cut away, upper floors hidden indoors. */
    public boolean fromAbove() {
        return this == ISO || this == OVERVIEW;
    }
}
