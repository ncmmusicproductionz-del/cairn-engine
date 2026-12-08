/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import zombie.characters.IsoPlayer;
import zombie.input.JoypadManager;

import java.lang.reflect.Field;

/**
 * Which controllers are plugged in and which local player each one drives, for the "a controller
 * joins as player 2" hint. Read-only: the game itself does the joining (a free controller's A
 * button in game starts player 2, in split screen). Main thread.
 */
public final class Controllers {

    private static Field fPlayer, fConnected, fDisabled, fName;
    private static boolean failed;

    private Controllers() {}

    private static boolean ready() {
        if (failed) return false;
        if (fPlayer != null) return true;
        try {
            Class<?> c = JoypadManager.Joypad.class;
            fPlayer = c.getDeclaredField("player");
            fConnected = c.getDeclaredField("connected");
            fDisabled = c.getDeclaredField("disabled");
            fName = c.getDeclaredField("name");
            for (Field f : new Field[]{fPlayer, fConnected, fDisabled, fName}) f.setAccessible(true);
            return true;
        } catch (Throwable t) {
            failed = true;
            CairnHost.log("controller check unavailable: " + t);
            return false;
        }
    }

    /**
     * For Lua: "connected|free|freeName|players" - controllers plugged in, how many of them aren't
     * driving anyone yet (one could join as the next player), the name of the first free one, and
     * how many local players are in the game.
     */
    public static String info() {
        int connected = 0, free = 0;
        String freeName = "";
        if (ready()) {
            try {
                for (JoypadManager.Joypad j : JoypadManager.instance.joypadList) {
                    if (j == null || !fConnected.getBoolean(j)) continue;
                    connected++;
                    if (fPlayer.getInt(j) < 0 && !fDisabled.getBoolean(j)) {
                        if (free == 0) {
                            Object n = fName.get(j);
                            freeName = n == null ? "" : n.toString().replace('|', '/');
                        }
                        free++;
                    }
                }
            } catch (Throwable t) {
                failed = true;
                CairnHost.log("controller check failed: " + t);
            }
        }
        int players = 0;
        try {
            for (IsoPlayer p : IsoPlayer.players) if (p != null) players++;
        } catch (Throwable ignored) { }
        return connected + "|" + free + "|" + freeName + "|" + players;
    }
}
