/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import java.util.function.Consumer;

/**
 * Logging and kill-switch shared by the main thread and the render thread. Kept free of game
 * classes so the renderer can be exercised outside the game (see the GL smoke test).
 */
public final class RenderStatus {

    private static volatile Consumer<String> sink = s -> System.out.println("[Cairn] " + s);
    private static volatile boolean disabled;
    private static volatile String reason;

    private RenderStatus() {}

    public static void setSink(Consumer<String> s) { sink = s; }

    public static void log(String msg) { sink.accept(msg); }

    public static boolean isDisabled() { return disabled; }

    public static String reason() { return reason; }

    /** Lets Cairn try again after {@link #disable}; three more failed frames turn it off again. */
    public static void enable() {
        if (!disabled) return;
        disabled = false;
        reason = null;
        log("trying the 3D view again");
    }

    /** Turns Cairn off for the session. The game's own view keeps working. */
    public static void disable(String where, Throwable t) {
        if (disabled) return;
        disabled = true;
        reason = where + ": " + t;
        log("DISABLED after repeated errors (" + reason + "). The normal game view is unaffected. Details:");
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        log(sw.toString());
    }
}
