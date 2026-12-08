/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.frame.FrameSnapshot;
import cairn.host.CairnHost;
import zombie.core.textures.TextureDraw;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The game's hook for custom drawing: queued from the main thread with
 * SpriteRenderer.drawGeneric, executed later on the render thread in draw order.
 *
 * A Cairn frame is two drawers: BEGIN (queued before the game's world drawing) and END
 * (queued after it), so the game's own 3D models, drawn in between, land in Cairn's picture.
 * FULL draws a whole frame at once (no game models).
 */
public final class CairnDrawer extends TextureDraw.GenericDrawer {

    public enum Phase { BEGIN, END, FULL }

    private static final ConcurrentLinkedQueue<CairnDrawer> POOL = new ConcurrentLinkedQueue<>();

    private CairnRenderer renderer;
    private FrameSnapshot snapshot;
    private Phase phase;

    public static CairnDrawer obtain(CairnRenderer r, FrameSnapshot s) {
        return obtain(r, s, Phase.FULL);
    }

    public static CairnDrawer obtain(CairnRenderer r, FrameSnapshot s, Phase phase) {
        CairnDrawer d = POOL.poll();
        if (d == null) d = new CairnDrawer();
        d.renderer = r;
        d.snapshot = s;
        d.phase = phase;
        return d;
    }

    @Override
    public void render() {
        FrameSnapshot s = snapshot;
        if (s == null) return;
        switch (phase) {
            case BEGIN -> renderer.begin(s);
            case END -> renderer.end(s);
            default -> renderer.render(s);
        }
    }

    @Override
    public void postRender() {
        FrameSnapshot s = snapshot;
        Phase p = phase;
        snapshot = null;
        renderer = null;
        // the snapshot belongs to the frame until its last phase has run
        if (s != null && p != Phase.BEGIN) CairnHost.releaseSnapshot(s);
        POOL.add(this);
    }
}
