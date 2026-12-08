/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import zombie.iso.IsoGridSquare;
import zombie.iso.objects.IsoDoor;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Doors that swing (from the standalone engine's TestArea.swingDoor). The game flips a door between its
 * closed and open picture in one frame; in 3D that snap looked wrong. When a door is opened or closed, its
 * piece of the static world is left out and a slab turns about the hinge instead: quick off the latch,
 * slowing into the stop with a little give. Once it has arrived the world is rebuilt with the door in its
 * new place, and the slab is held until that world is on screen, so it never blinks.
 * Main thread only (the game's door toggles, the scanner and the frame snapshot all run there).
 */
public final class DoorSwings {
    private DoorSwings() { }

    static final float SECONDS = 0.34f;

    static final class Swing {
        final int x, y, z, side;
        final boolean north, opening;
        final String sprite;
        final long toggledAt, buildsAtToggle;
        /** When the swing itself began (0: still waiting for the world without the door), builds it waits for. */
        long start;
        int startNeeds = -1;
        long arrivedBuilds = -1;
        int needs;
        long arrivedAt, doneAt;

        Swing(int x, int y, int z, boolean north, boolean opening, int side, String sprite) {
            this.x = x; this.y = y; this.z = z; this.north = north; this.opening = opening; this.side = side; this.sprite = sprite;
            this.toggledAt = System.nanoTime();
            this.buildsAtToggle = WorldScanner.builds();
        }
    }

    private static final Map<Long, Swing> swings = new ConcurrentHashMap<>();

    static long key(int x, int y, int z, boolean north) {
        return ((long) x << 36) ^ ((long) y << 12) ^ ((long) (z + 64) << 1) ^ (north ? 1L : 0L);
    }

    /** ZombieBuddy patch: the game opened or closed a door (any way: a player, an NPC, a sync). */
    public static void toggled(IsoDoor d) {
        try {
            if (d == null || !CairnSettings.flag("doorSwing", true)) return;
            IsoGridSquare sq = d.getSquare();
            if (sq == null) return;
            String name = d.getSprite() == null ? null : d.getSprite().getName();
            if (WorldScanner.isGarage(d, name)) return;           // garage doors roll up instead
            boolean north = d.getNorth(), open = d.IsOpen();
            int x = sq.getX(), y = sq.getY(), z = sq.getZ();
            long k = key(x, y, z, north);
            Swing old = swings.get(k);
            if (old != null && old.opening == open && old.arrivedBuilds < 0) return;   // the same toggle seen twice
            swings.put(k, new Swing(x, y, z, north, open, WorldScanner.openSide(d, north), name));
            WorldScanner.noteDoorMoved();
        } catch (Throwable t) {
            // a door the swing can't follow just snaps, as in the game
        }
    }

    /** The scanner leaves this door out while it swings (it comes back once it has arrived). */
    static boolean hidden(int x, int y, int z, boolean north) {
        if (swings.isEmpty()) return false;
        Swing s = swings.get(key(x, y, z, north));
        return s != null && s.arrivedBuilds < 0;
    }

    static boolean any() { return !swings.isEmpty(); }

    /** Each swinging door this frame (main thread), dropping the ones whose rebuilt world is on screen. */
    static void each(boolean scannerBusy, Consumer<Swing> out) {
        if (swings.isEmpty()) return;
        long now = System.nanoTime();
        for (var it = swings.values().iterator(); it.hasNext(); ) {
            Swing s = it.next();
            if (s.start == 0) {
                // the door stands where it was until the world without it is on screen, so it is never drawn twice
                // (a build already under way still has it: then wait for the next one too); never more than 0.6 s
                if (s.startNeeds < 0) s.startNeeds = scannerBusy ? 2 : 1;
                if (WorldScanner.builds() >= s.buildsAtToggle + s.startNeeds || now - s.toggledAt > 600_000_000L) s.start = now + 50_000_000L;
                out.accept(s);
                continue;
            }
            float t = (now - s.start) / 1e9f / SECONDS;
            if (s.arrivedBuilds < 0 && t >= 1.05f) {
                // arrived: ask for the world with the door built in, and hold the slab until it's there
                s.arrivedBuilds = WorldScanner.builds();
                s.needs = scannerBusy ? 2 : 1;      // a build already under way was started with the door left out
                s.arrivedAt = now;
                WorldScanner.noteDoorMoved();
            }
            if (s.arrivedBuilds >= 0) {
                if (s.doneAt == 0 && WorldScanner.builds() >= s.arrivedBuilds + s.needs) s.doneAt = now;
                // a few frames more for the new world to reach the graphics card; never longer than 3 s
                if ((s.doneAt != 0 && now - s.doneAt > 120_000_000L) || now - s.arrivedAt > 3_000_000_000L) { it.remove(); continue; }
            }
            out.accept(s);
        }
    }

    /** How far the door has turned toward open, 0..1 (eased, with a little give at the stop). */
    static float openness(Swing s, long now) {
        float t = s.start == 0 ? 0f : Math.max(0f, Math.min(1f, (now - s.start) / 1e9f / SECONDS));
        float e = 1f - (1f - t) * (1f - t);
        if (t > 0.6f) e += (float) Math.sin(t * Math.PI) * 0.04f;
        return s.opening ? e : 1f - e;
    }

    static void reset() { swings.clear(); }
}
