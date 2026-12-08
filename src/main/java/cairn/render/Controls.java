package cairn.render;

import static org.lwjgl.glfw.GLFW.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Every key the game listens for, changeable by the player and kept between sessions. */
final class Controls {
    record Action(String id, String label, int fallback) {}
    static final Action[] ALL = {
        new Action("forward", "Walk forward / accelerate", GLFW_KEY_W), new Action("back", "Walk back / reverse", GLFW_KEY_S),
        new Action("left", "Walk left / steer left", GLFW_KEY_A), new Action("right", "Walk right / steer right", GLFW_KEY_D),
        new Action("run", "Run (hold)", GLFW_KEY_LEFT_SHIFT), new Action("sneak", "Sneak (hold)", GLFW_KEY_LEFT_CONTROL),
        new Action("attack", "Attack / shoot / brake", GLFW_KEY_SPACE), new Action("reload", "Reload", GLFW_KEY_R),
        new Action("jump", "Jump (first person, on foot)", GLFW_KEY_SPACE),
        new Action("weapon1", "First weapon", GLFW_KEY_1), new Action("weapon2", "Second weapon", GLFW_KEY_2),
        new Action("weapon3", "Third weapon", GLFW_KEY_3), new Action("weapon4", "Fourth weapon", GLFW_KEY_4),
        new Action("interact", "Use, open, get in or out", GLFW_KEY_E), new Action("inventory", "Inventory", GLFW_KEY_TAB),
        new Action("land", "Farm, fish, forage", GLFW_KEY_J), new Action("map", "World map", GLFW_KEY_M), new Action("health", "Health", GLFW_KEY_H),
        new Action("skills", "Skills", GLFW_KEY_K), new Action("craft", "Crafting", GLFW_KEY_B), new Action("build", "Build", GLFW_KEY_N), new Action("move", "Pick up furniture", GLFW_KEY_U),
        new Action("smash", "Smash window / pour petrol", GLFW_KEY_G), new Action("barricade", "Barricade", GLFW_KEY_X),
        new Action("drink", "Drink", GLFW_KEY_Q), new Action("sleep", "Sleep", GLFW_KEY_Z),
        new Action("flashlight", "Flashlight", GLFW_KEY_F), new Action("camera", "Change camera (hold F7: Cairn menu)", GLFW_KEY_F7), new Action("chat", "Type or give a command", GLFW_KEY_T),
        new Action("mouse", "Free or catch the mouse", GLFW_KEY_C), new Action("look", "Cairn or vanilla look", GLFW_KEY_V),
        new Action("turnLeft", "Turn the camera left", GLFW_KEY_LEFT_BRACKET), new Action("turnRight", "Turn the camera right", GLFW_KEY_RIGHT_BRACKET),
        new Action("volumeDown", "Volume down", GLFW_KEY_MINUS), new Action("volumeUp", "Volume up", GLFW_KEY_EQUAL),
    };
    private static final Map<String, Integer> keys = new HashMap<>();
    private static Path file;

    static { for (Action a : ALL) keys.put(a.id(), a.fallback()); }

    static int k(String id) { return keys.get(id); }

    static void load(Path f) {
        file = f;
        if (!Files.isRegularFile(f)) return;
        try {
            for (String line : Files.readAllLines(f)) {
                String[] p = line.split("=");
                if (p.length == 2 && keys.containsKey(p[0])) keys.put(p[0], Integer.parseInt(p[1].trim()));
            }
            // a list saved before typing existed: T goes to typing, and the camera to F7
            List<String> all = Files.readAllLines(f);
            if (all.stream().noneMatch(l -> l.startsWith("chat=")) && keys.get("camera") == GLFW_KEY_T) {
                keys.put("camera", GLFW_KEY_F7);
            }
        } catch (Exception e) { System.out.println("controls not read: " + e); }
    }

    private static void save() {
        if (file == null) return;
        List<String> out = new ArrayList<>();
        for (Action a : ALL) out.add(a.id() + "=" + keys.get(a.id()));
        try { Files.write(file, out); } catch (Exception e) { System.out.println("controls not saved: " + e); }
    }

    /** Gives an action a new key. If something else had it, that one takes this action's old key. */
    static void bind(String id, int key) {
        int old = keys.get(id);
        for (Action a : ALL) if (!a.id().equals(id) && keys.get(a.id()) == key) keys.put(a.id(), old);
        keys.put(id, key);
        save();
    }

    static void reset() {
        for (Action a : ALL) keys.put(a.id(), a.fallback());
        save();
    }

    static String name(int key) {
        return switch (key) {
            case GLFW_KEY_SPACE -> "Space"; case GLFW_KEY_LEFT_SHIFT -> "Left Shift"; case GLFW_KEY_RIGHT_SHIFT -> "Right Shift";
            case GLFW_KEY_LEFT_CONTROL -> "Left Ctrl"; case GLFW_KEY_RIGHT_CONTROL -> "Right Ctrl"; case GLFW_KEY_LEFT_ALT -> "Left Alt"; case GLFW_KEY_RIGHT_ALT -> "Right Alt";
            case GLFW_KEY_TAB -> "Tab"; case GLFW_KEY_ENTER -> "Enter"; case GLFW_KEY_BACKSPACE -> "Backspace"; case GLFW_KEY_CAPS_LOCK -> "Caps Lock";
            case GLFW_KEY_UP -> "Up"; case GLFW_KEY_DOWN -> "Down"; case GLFW_KEY_LEFT -> "Left"; case GLFW_KEY_RIGHT -> "Right";
            case GLFW_KEY_INSERT -> "Insert"; case GLFW_KEY_DELETE -> "Delete"; case GLFW_KEY_HOME -> "Home"; case GLFW_KEY_END -> "End"; case GLFW_KEY_PAGE_UP -> "Page Up"; case GLFW_KEY_PAGE_DOWN -> "Page Down";
            default -> {
                if (key >= GLFW_KEY_F1 && key <= GLFW_KEY_F25) yield "F" + (key - GLFW_KEY_F1 + 1);
                if (key >= GLFW_KEY_KP_0 && key <= GLFW_KEY_KP_9) yield "Num " + (key - GLFW_KEY_KP_0);
                String n = glfwGetKeyName(key, 0);
                yield n == null ? "Key " + key : n.toUpperCase(java.util.Locale.ROOT);
            }
        };
    }

    /** The key's name, for prompts. */
    static String of(String id) { return name(k(id)); }
}
