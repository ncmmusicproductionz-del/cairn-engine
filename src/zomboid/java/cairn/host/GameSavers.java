/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.view.ViewMode;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.inventory.ItemContainer;
import zombie.inventory.ItemPickerJava;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;

import java.util.ArrayList;

/**
 * Work the game does that the player needn't wait for, single player only:
 *  - containers in newly loaded squares fill with loot over several frames, nearest first, instead
 *    of all at once (a stutter while walking). A container opened sooner fills as usual when opened.
 *  - zombies far from the player update less often in the 3D views, through the game's own
 *    update levels. It never raises what the game chose, and hunting zombies keep more detail.
 */
public final class GameSavers {

    private static final long LOOT_NANOS_PER_FRAME = 1_000_000L;
    private static final float STOREY = 3f;
    private static final float[] HUNTING = {40f, 70f, 100f}, IDLE = {16f, 32f, 60f};
    private static final UpdateSchedulerSimulationLevel[] TIERS = {
            UpdateSchedulerSimulationLevel.HALF, UpdateSchedulerSimulationLevel.QUARTER, UpdateSchedulerSimulationLevel.EIGHTH};

    private static final ArrayList<IsoObject> waiting = new ArrayList<>();
    private static IsoCell waitingCell;

    private GameSavers() {}

    private static boolean singlePlayer() { return !GameClient.client && !GameServer.server && IsoPlayer.numPlayers <= 1; }

    /** ItemPicker.checkObject enter: true = it waits its turn. */
    public static boolean deferLoot(IsoObject o) {
        ItemContainer c = o.getContainer();
        if (c == null || c.isExplored() || !singlePlayer() || !CairnSettings.flag("lootSpread", true)) return false;
        if (o.getSprite() == null || o.getSprite().getName() == null) return false;
        synchronized (waiting) { waiting.add(o); }
        return true;
    }

    /** Main thread, once a frame. */
    static void frame() {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        IsoPlayer p = IsoPlayer.players[0];
        synchronized (waiting) {
            if (cell != waitingCell) { waiting.clear(); waitingCell = cell; }
            if (waiting.isEmpty() || p == null) return;
            long until = System.nanoTime() + LOOT_NANOS_PER_FRAME;
            do {
                int at = nearest(p);
                IsoObject o = waiting.get(at);
                waiting.set(at, waiting.get(waiting.size() - 1));
                waiting.remove(waiting.size() - 1);
                fill(o, p);
            } while (!waiting.isEmpty() && System.nanoTime() < until);
        }
    }

    private static int nearest(IsoPlayer p) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < waiting.size(); i++) {
            IsoGridSquare sq = waiting.get(i).getSquare();
            if (sq == null) return i;
            float dx = sq.getX() - p.getX(), dy = sq.getY() - p.getY(), dz = (sq.getZ() - p.getZ()) * STOREY;
            float d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    private static void fill(IsoObject o, IsoPlayer p) {
        ItemContainer c = o.getContainer();
        if (o.getSquare() == null || c == null) return;
        if (!c.isExplored()) {
            ItemPickerJava.fillContainer(c, p);
            c.setExplored(true);
        }
        if (!c.isEmpty()) ItemPickerJava.updateOverlaySprite(o);
    }

    /** MovingObjectUpdateScheduler exit: the level to use for this object. */
    public static UpdateSchedulerSimulationLevel simulation(IsoMovingObject o, UpdateSchedulerSimulationLevel game) {
        IsoPlayer p = IsoPlayer.players[0];
        if (game == null || p == null || !(o instanceof IsoZombie z) || !singlePlayer()
                || CairnHost.mode() == ViewMode.OFF || !CairnSettings.flag("zombieThin", true)) return game;
        float d = o.DistTo(p);
        float[] tiers = z.getTarget() != null ? HUNTING : IDLE;
        UpdateSchedulerSimulationLevel want = UpdateSchedulerSimulationLevel.FULL;
        for (int i = 0; i < tiers.length && d > tiers[i]; i++) want = TIERS[i];
        UpdateSchedulerSimulationLevel floor = o.getMinimumSimulationLevel();
        if (floor != null && want.ordinal() < floor.ordinal()) want = floor;
        return want.ordinal() < game.ordinal() ? want : game;
    }

    /** LightingJNI.calculateVisionCone exit: first person shows only ahead, so the view cone stays open. */
    public static float visionCone(IsoGameCharacter who, float game) {
        return FirstPersonKeys.on() && who == IsoPlayer.players[0] && CairnSettings.flag("xFpVision", true) ? 1f : game;
    }
}
