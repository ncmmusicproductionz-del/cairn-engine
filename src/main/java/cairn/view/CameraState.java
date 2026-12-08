/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

/**
 * A camera pose in render space (x east, y up, z south). Projection is either orthographic
 * ({@code orthoHalfHeight} units) or perspective ({@code fovYDeg}). The render thread builds
 * matrices from this with the real viewport aspect, and blends two states during transitions.
 */
public record CameraState(
        boolean ortho,
        float eyeX, float eyeY, float eyeZ,
        float targetX, float targetY, float targetZ,
        float fovYDeg,
        float orthoHalfHeight,
        float near, float far
) {}
