/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn;

import cairn.host.FarSight;
import me.zed_0xff.zombie_buddy.Exposer;

/** Lua global {@code AtomicsFarSightAPI} (used by PZ3DFarSight.lua and the Distant Horizons page). */
@Exposer.LuaClass(name = "AtomicsFarSightAPI")
public final class FarSightLua {

    private FarSightLua() {}

    private static int toInt(Object o) {
        if (o instanceof Number n) return (int) Math.round(n.doubleValue());
        try { return (int) Math.round(Double.parseDouble(String.valueOf(o))); } catch (Throwable t) { return 0; }
    }

    private static boolean toBool(Object o) {
        if (o instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(String.valueOf(o));
    }

    public static void request(Object grid, Object experimental) { FarSight.request(toInt(grid), toBool(experimental)); }

    public static boolean applyNow() { return FarSight.applyNow(); }

    public static String status() { return FarSight.status(); }

    public static int radiusTiles() { return FarSight.radiusTiles(); }
}
