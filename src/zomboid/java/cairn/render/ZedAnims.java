package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A mod's zombie animation states, from media/AnimSets/zombie/&lt;state name&gt;.xml (Crossed ships hundreds:
 * idle, walktoward, pathfind, sprint, attack, hitreaction...). Each file names the clip to play and the
 * conditions on the zombie's variables that switch it on, exactly as Zomboid's anim sets do.
 *
 * Cairn picks the state whose conditions hold and plays its clip; when nothing holds, the engine's own
 * animation is used. Only the states actually chosen are loaded from disk (the clips are cached by modClip).
 */
public final class ZedAnims {
    private ZedAnims() {}

    static final class Cond {
        final String name, type, value;
        Cond(String name, String type, String value) { this.name = name; this.type = type; this.value = value; }
    }
    static final class State {
        final String name, category, anim;
        final boolean looped;
        final int priority;
        final List<Cond> conds;
        State(String name, String category, String anim, boolean looped, int priority, List<Cond> conds) {
            this.name = name; this.category = category; this.anim = anim;
            this.looped = looped; this.priority = priority; this.conds = conds;
        }
    }

    private static final Map<String, List<State>> byCategory = new LinkedHashMap<>();
    private static final Map<float[], Map<String, Choice>> chosen = new WeakHashMap<>();
    /** A category's pick for one zombie: the variable key it was chosen under, and the clip. */
    private record Choice(String key, Characters.Clip clip) {}
    private static int loaded;

    /** Reads every enabled mod's zombie animation states. Called with the same roots as AnimVars.load. */
    public static synchronized void load(List<Path> modRoots) {
        byCategory.clear();
        chosen.clear();
        loaded = 0;
        for (Path root : modRoots) {
            Path base = root.resolve("media").resolve("AnimSets").resolve("zombie");
            if (!Files.isDirectory(base)) continue;
            try (var dirs = Files.list(base)) {
                for (Path dir : (Iterable<Path>) dirs::iterator) {
                    if (!Files.isDirectory(dir)) continue;
                    String category = dir.getFileName().toString().toLowerCase(Locale.ROOT);
                    try (var st = Files.walk(dir, 3)) {
                        for (Path f : st.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".xml")).toList()) read(f, category);
                    } catch (Exception e) { System.out.println("zombie anim sets in " + dir + ": " + e); }
                }
            } catch (Exception e) { System.out.println("zombie anim sets in " + root + ": " + e); }
        }
        if (loaded > 0) System.out.println("mod zombie animations: " + loaded + " states in " + byCategory.size() + " groups " + byCategory.keySet());
    }

    private static final Pattern COND = Pattern.compile(
            "<m_Conditions[^>]*>\\s*<m_Name>([^<]+)</m_Name>\\s*<m_Type>(\\w+)</m_Type>\\s*(?:<m_(?:Value|StringValue|BoolValue|FloatValue|IntValue)>([^<]*)</m_(?:Value|StringValue|BoolValue|FloatValue|IntValue)>)?",
            Pattern.DOTALL);

    private static void read(Path f, String category) throws Exception {
        String s = Files.readString(f, StandardCharsets.UTF_8);
        // a state's own conditions, not the conditions of the transitions it can make
        String top = s.replaceAll("(?s)<m_Transitions>.*?</m_Transitions>", "");
        String anim = tag(top, "m_AnimName");
        if (anim == null || anim.isBlank()) return;
        String name = tag(top, "m_Name");
        List<Cond> conds = new ArrayList<>();
        Matcher m = COND.matcher(top);
        while (m.find()) conds.add(new Cond(m.group(1).trim(), m.group(2).trim(), m.group(3) == null ? "" : m.group(3).trim()));
        int priority = (int) number(tag(top, "m_Priority"), (int) number(tag(top, "m_ConditionPriority"), 0));
        boolean looped = !"false".equalsIgnoreCase(String.valueOf(tag(top, "m_Looped")));
        byCategory.computeIfAbsent(category, k -> new ArrayList<>())
                .add(new State(name == null ? f.getFileName().toString() : name.trim(), category, anim.trim(), looped, priority, conds));
        loaded++;
    }

    private static String tag(String s, String t) {
        Matcher m = Pattern.compile("<" + t + ">([^<]*)</" + t + ">").matcher(s);
        return m.find() ? m.group(1).trim() : null;
    }
    private static double number(String s, double def) {
        if (s == null) return def;
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return def; }
    }

    /**
     * The clip a mod's animation set wants for this zombie now, or {@code fallback} when no state holds.
     * categories Cairn asks for: "idle", "walktoward", "pathfind", "sprint".
     */
    public static Characters.Clip clip(float[] row, String category, Characters.Clip fallback) {
        List<State> states = byCategory.get(category);
        if (states == null || states.isEmpty()) return fallback;
        Map<String, Object> vars = Cairn.zombieVars(row);
        // the mod says "none" while a zombie sprints or crawls: no style of its own, keep the engine's clip
        if (vars != null && !vars.isEmpty()) {
            String walk = String.valueOf(vars.getOrDefault("CrossedWalkStyle", ""));
            String run = String.valueOf(vars.getOrDefault("CrossedRunStyle", ""));
            if (("walktoward".equals(category) || "pathfind".equals(category)) && "none".equalsIgnoreCase(walk)) return fallback;
            if (("sprint".equals(category) || "sprintlunge".equals(category)) && "none".equalsIgnoreCase(run)) return fallback;
        }
        String key = key(category, vars);
        Map<String, Choice> mine = chosen.computeIfAbsent(row, k -> new java.util.HashMap<>());
        Choice had = mine.get(category);
        if (had != null && had.key.equals(key)) return had.clip != null ? had.clip : fallback;
        State best = pick(category, vars);
        Characters.Clip clip = best == null ? null : TestArea.modClip(best.anim, best.looped);
        mine.put(category, new Choice(key, clip));
        return clip != null ? clip : fallback;
    }

    /** The state whose conditions hold best for these variables (for checks), or null. */
    static State pick(String category, Map<String, Object> vars) {
        List<State> states = byCategory.get(category);
        if (states == null) return null;
        State best = null;
        for (State st : states) {
            if (!holds(st, vars)) continue;
            if (best == null || st.priority > best.priority) best = st;
        }
        return best;
    }

    private static String key(String category, Map<String, Object> vars) {
        if (vars == null || vars.isEmpty()) return category + "|";
        StringBuilder b = new StringBuilder(category);
        for (String n : new String[]{"CrossedWalkStyle", "CrossedRunStyle", "CrossedIdleVariant", "CrossedBody", "Weapon", "walkinjury"})
            b.append('|').append(vars.get(n));
        return b.toString();
    }

    /** What a zombie variable is when the mod hasn't set it: the game's own built-ins, at their plain values. */
    private static Object builtIn(String name) {
        return switch (name) {
            case "isTurning90", "isTurningAround", "isTurning", "isSneaking", "isMoving", "bMoving",
                    "isRunning", "isSprinting", "isOverEncumbered", "aim", "Aim", "isAiming" -> Boolean.FALSE;
            case "walkinjury" -> 0.0;
            case "targetSeenTime" -> 1.0;
            case "Weapon", "AttackType", "AttackOutcome", "hitreaction", "CrossedWalkStyle", "CrossedIdleVariant" -> "";
            default -> null;
        };
    }

    private static boolean holds(State st, Map<String, Object> vars) {
        for (Cond c : st.conds) {
            Object v = vars != null && vars.containsKey(c.name) ? vars.get(c.name) : builtIn(c.name);
            // a condition on something Cairn doesn't track can't be known to hold: leave the engine's own clip
            if (v == null) return false;
            if (!holds(c, v)) return false;
        }
        return true;
    }

    private static boolean holds(Cond c, Object v) {
        return switch (c.type.toUpperCase(Locale.ROOT)) {
            case "BOOL" -> truth(v) == c.value.equalsIgnoreCase("true");
            case "STRING" -> String.valueOf(v == null ? "" : v).equalsIgnoreCase(c.value);
            case "GTR" -> num(v, 0) > num(c.value, 0);
            case "LESS" -> num(v, 0) < num(c.value, 0);
            case "EQU", "EQ" -> Math.abs(num(v, 0) - num(c.value, 0)) < 0.0001;
            case "NEQ" -> Math.abs(num(v, 0) - num(c.value, 0)) >= 0.0001;
            default -> true;
        };
    }
    private static boolean truth(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.doubleValue() != 0;
        String s = v.toString().trim();
        return !(s.isEmpty() || s.equalsIgnoreCase("false") || s.equals("0"));
    }
    private static double num(Object v, double d) {
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(v).trim()); } catch (Exception e) { return d; }
    }
}
