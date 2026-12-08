package cairn.render;

/**
 * What a code mod implements. Put a .java file in your mod's code folder, or a mod.jar beside its mod.info with
 * main=YourClass, and Cairn runs it. Every method is optional. Use the Cairn class to change the game.
 */
public interface CairnMod {
    /** The game is ready: items, recipes and the menus are loaded. */
    default void start() {}
    /** A new game or a save has just begun. */
    default void worldReady() {}
    /** Every frame you're playing. seconds is the time since the last one. */
    default void frame(float seconds) {}
    /** A zombie just died at this place. */
    default void zombieKilled(float x, float z) {}
    /** You typed /name in chat. Return true if it was yours. */
    default boolean command(String name, String[] args) { return false; }
    /** A key went down while you're playing (GLFW key number). */
    default void keyPressed(int glfwKey) {}
    /** A key came back up. */
    default void keyReleased(int glfwKey) {}
    /** A mouse button: 0 left, 1 right, 2 middle. */
    default void mouseButton(int button, boolean down) {}
    /** The mouse wheel turned: up is positive. */
    default void mouseWheel(float delta) {}
    /** A recipe was just made. callback is the script's OnCreate name ("" if none); made are item handles, used are item ids. */
    default void recipeMade(String recipe, String callback, java.util.List<Object> made, java.util.List<String> used) {}
    /** May this recipe be made now? callback is the script's OnTest name. Return false to stop it. */
    default boolean recipeTest(String recipe, String callback) { return true; }
    /** The player swung (or fired) what they hold; item is its id ("Base.Axe"), null for bare hands. */
    default void weaponSwing(String item) {}
    /** The player's weapon connected with a zombie (its row); item is its id, damage is how hard. */
    default void weaponHitCharacter(float[] zombieRow, String item, float damage) {}
    /** A zombie (its row) hurt the player, for how much. */
    default void playerDamaged(float[] zombieRow, float damage) {}
    /** A noise in the world at this tile (Zomboid's OnWorldSound). */
    default void worldSound(float x, float z, float radius) {}
    /** A dead body is now lying at this tile (Zomboid's OnDeadBodySpawn). */
    default void deadBodySpawn(float x, float z) {}
    /** The player's clothes changed (Zomboid's OnClothingUpdated). */
    default void clothingUpdated() {}
    /** A blow is about to kill you. Return true to keep the player alive (set their health above 0 yourself). */
    default boolean playerDying() { return false; }
    /** You died. */
    default void playerDied() {}
    /** The game is being saved. */
    default void saving() {}
    /** Draw on top of the screen with Cairn.drawRect / drawText (1600 x 900 layout, top left is 0, 0). */
    default void drawUi() {}
}
