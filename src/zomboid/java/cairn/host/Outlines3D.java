/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.FrameSnapshot;
import cairn.view.CameraRig;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The game's object outlines (hover, containers, picked items) are drawn as flat sprite outlines
 * that float over the 3D view. In a 3D view those are switched off (CairnPatches) and the objects
 * the game wants outlined are collected here, then drawn by the renderer as 3D boxes around the
 * object's tile volume. Main thread.
 */
public final class Outlines3D {

    private Outlines3D() {}

    /** Most boxes drawn in one frame. */
    public static final int MAX = 32;

    private static final Set<IsoObject> tracked = Collections.newSetFromMap(Collections.synchronizedMap(new WeakHashMap<>()));
    /** When each object's highlight was last switched on (ms): hover code switches it on and off within one UI pass. */
    private static final java.util.Map<IsoObject, Long> litAt = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ArrayList<IsoObject> scratch = new ArrayList<>();
    private static Method isHl, isHlNoArg, hlCol, hlColNoArg;
    private static boolean looked;
    /** How long an object stays outlined after the game last switched its highlight on. */
    private static final long HOLD_MS = 150;

    /** The game registered an object for outlining (any thread). */
    public static void track(Object o) {
        if (o instanceof IsoObject io) tracked.add(io);
    }

    private static boolean announced, announcedDraw;

    /** The game's outline pass drew (or, in 3D, would have drawn) this object's outline this frame. */
    public static void drawnByGame(Object o) {
        if (!(o instanceof IsoObject io) || CairnSettings.flag("noGameHighlight", true)) return;
        litAt.put(io, System.currentTimeMillis());
        tracked.add(io);
        if (!announced) {
            announced = true;
            CairnHost.log("3D outlines: the game's outline pass is hooked (first object: " + io.getClass().getSimpleName() + ")");
        }
    }

    /** IsoObject.setOutlineHighlight([player,] on): remember when it was switched on (any thread). */
    public static void highlightSet(Object self, Object[] args) {
        if (!(self instanceof IsoObject io) || args == null || args.length == 0) return;
        if (Boolean.TRUE.equals(args[args.length - 1])) {
            litAt.put(io, System.currentTimeMillis());
            tracked.add(io);
        }
    }

    private static volatile boolean ownCall;

    /** Cairn's own outline on an object (first-person target and items), past the switch below. */
    public static void own(IsoObject o, boolean on, float r, float g, float b) {
        ownCall = true;
        try {
            if (on) o.setOutlineHighlightCol(0, r, g, b, 1f);
            o.setOutlineHighlight(0, on);
        } finally {
            ownCall = false;
        }
    }

    /**
     * Should the game's request to highlight something be ignored ("No game item highlights")?
     * Only switching on is stopped; placing something keeps its red and green feedback.
     */
    public static boolean blockGame(Object[] args) {
        if (ownCall || !CairnSettings.flag("noGameHighlight", true)) return false;
        boolean on = false;
        if (args != null) for (Object a : args) if (a instanceof Boolean b) { on = b; break; }
        if (!on) return false;
        try {
            zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance == null ? null : zombie.iso.IsoWorld.instance.currentCell;
            return cell == null || cell.getDrag(0) == null;
        } catch (Throwable t) {
            return true;
        }
    }

    /** Is a 3D view on (the game's flat outlines are skipped then)? */
    public static boolean skipFlat() {
        try {
            return CairnHost.mode() != cairn.view.ViewMode.OFF && CairnSettings.flag("outlines3d", true);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Fills the frame's outline boxes for player pi. */
    public static void capture(FrameSnapshot s, int pi) {
        s.outlineCount = 0;
        if (!CairnSettings.flag("outlines3d", true)) return;
        scratch.clear();
        synchronized (tracked) { scratch.addAll(tracked); }
        float lh = CameraRig.LEVEL_HEIGHT;
        int n = 0;
        long now = System.currentTimeMillis();
        for (IsoObject o : scratch) {
            if (n >= MAX) break;
            IsoGridSquare sq = o.getSquare();
            Long lit = litAt.get(o);
            boolean recent = lit != null && now - lit < HOLD_MS;
            if (sq == null || !(recent || highlighted(o, pi))) {
                // forget objects that are gone, or haven't been highlighted for a while
                if (sq == null || lit == null || now - lit > 5000) { tracked.remove(o); litAt.remove(o); }
                continue;
            }
            float r = 1f, g = 1f, b = 1f;
            float[] c = colour(o, pi);
            if (c != null) { r = c[0]; g = c[1]; b = c[2]; }
            float x = sq.getX(), y = sq.getY(), z = sq.getZ() * lh;
            float x0, x1, y0, y1, h;
            if (o instanceof zombie.iso.objects.IsoWorldInventoryObject wi) {
                // an item on the ground: the space around where it lies, floor left out
                float cx = x + wi.xoff, cy = y + wi.yoff;
                x0 = cx - 0.3f; x1 = cx + 0.3f; y0 = cy - 0.3f; y1 = cy + 0.3f;
                h = 0.4f;
                z += wi.zoff * lh;
            } else if (o instanceof zombie.iso.objects.IsoDoor d && !d.IsOpen()) {
                // a closed door stands in its wall
                boolean north = d.getNorth();
                x0 = north ? x : x - 0.14f; x1 = north ? x + 1f : x + 0.14f;
                y0 = north ? y - 0.14f : y; y1 = north ? y + 0.14f : y + 1f;
                h = lh * 0.92f;
            } else if (o instanceof zombie.iso.objects.IsoDoor) {
                // an open door swings out of its wall, either way
                x0 = x - 1f; x1 = x + 1f; y0 = y - 1f; y1 = y + 1f;
                h = lh * 0.86f;
            } else if (o instanceof zombie.iso.objects.IsoWindow w) {
                boolean north = w.getNorth();
                x0 = north ? x : x - 0.14f; x1 = north ? x + 1f : x + 0.14f;
                y0 = north ? y - 0.14f : y; y1 = north ? y + 0.14f : y + 1f;
                h = lh * 0.9f;
            } else {
                // furniture and other tile objects: the tile, clear of its walls, full height
                x0 = x + 0.11f; x1 = x + 0.89f; y0 = y + 0.11f; y1 = y + 0.89f;
                h = lh * 0.97f;
            }
            int k = n * 9;
            float[] bx = s.outlineBoxes;
            // render space: x east, y up, z south
            bx[k] = x0; bx[k + 1] = z + 0.05f; bx[k + 2] = y0;   // the floor itself is never part of an object
            bx[k + 3] = x1; bx[k + 4] = z + h; bx[k + 5] = y1;
            bx[k + 6] = r; bx[k + 7] = g; bx[k + 8] = b;
            n++;
        }
        s.outlineCount = n;
        if (n > 0 && !announcedDraw) {
            announcedDraw = true;
            CairnHost.log("3D outlines: drawing " + n + " box(es) this frame");
        }
    }

    private static void lookUp() {
        if (looked) return;
        looked = true;
        Class<?> c = IsoObject.class;
        try { isHl = c.getMethod("isOutlineHighlight", int.class); } catch (Throwable ignored) { }
        try { isHlNoArg = c.getMethod("isOutlineHighlight"); } catch (Throwable ignored) { }
        try { hlCol = c.getMethod("getOutlineHighlightCol", int.class); } catch (Throwable ignored) { }
        try { hlColNoArg = c.getMethod("getOutlineHighlightCol"); } catch (Throwable ignored) { }
    }

    private static boolean highlighted(IsoObject o, int pi) {
        lookUp();
        // the no-argument check first: the per-player one only answers true with a debug option on
        try {
            if (isHlNoArg != null) return (Boolean) isHlNoArg.invoke(o);
            if (isHl != null) return (Boolean) isHl.invoke(o, pi);
        } catch (Throwable ignored) { }
        return false;
    }

    private static float[] colour(IsoObject o, int pi) {
        try {
            Object ci = hlCol != null ? hlCol.invoke(o, pi) : hlColNoArg != null ? hlColNoArg.invoke(o) : null;
            if (ci instanceof zombie.core.textures.ColorInfo c) return new float[] { c.r, c.g, c.b };
        } catch (Throwable ignored) { }
        return null;
    }

    /** Leaving a game: forget every tracked object. */
    public static void clear() {
        tracked.clear();
        litAt.clear();
    }
}
