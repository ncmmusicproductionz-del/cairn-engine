package cairn.render;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * What mods add to an item's right-click menu (Zomboid's OnFillInventoryObjectContextMenu, through the Lua runtime;
 * Cairn mods can set a provider too). Each action is a label and what it does.
 */
public final class ItemActions {
    private ItemActions() {}

    public static final class Action {
        public final String label;
        public final Runnable run;
        public Action(String label, Runnable run) { this.label = label; this.run = run; }
    }

    /** Item id ("Base.Apple") -> the actions mods offer for it. */
    public static final List<Function<String, List<Action>>> providers = new ArrayList<>();

    static List<Action> forItem(String id) {
        List<Action> out = new ArrayList<>();
        for (Function<String, List<Action>> p : new ArrayList<>(providers)) {
            try { List<Action> l = p.apply(id); if (l != null) out.addAll(l); }
            catch (RuntimeException | StackOverflowError e) { System.out.println("item menu from a mod: " + e); }
        }
        return out;
    }
}
