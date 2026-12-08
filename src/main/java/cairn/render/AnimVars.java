package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The player's animation variables (what a mod sets with player:setVariable) and the walk / run states mods add in
 * media/AnimSets/player. Zomboid picks a movement state whose conditions hold and scales the step by its m_SpeedScale
 * variable; Cairn does the same for how fast you move, so a skateboard, a scooter or a sprint mod changes your speed.
 */
public final class AnimVars {
    private AnimVars() {}

    /** Set from the Lua runtime (player:setVariable). */
    public static final Map<String, Object> vars = new ConcurrentHashMap<>();

    record Cond(String name, String type, String value) {}
    record State(String name, String kind, String speed, String scalar, String anim, List<Cond> conds) {}
    static final List<State> states = new ArrayList<>();

    /** Reads the movement, run and sprint states of every enabled mod's AnimSets. */
    /** A mod's "bumped" poses for NPC bodies (A-Life's sit_ground...): bump type -> {animation, looped}. */
    public static final Map<String, String[]> bumps = new ConcurrentHashMap<>();
    public static String[] bumpAnim(String type) { return type == null || type.isEmpty() ? null : bumps.get(type); }

    public static synchronized void load(List<Path> modRoots) {
        states.clear();
        bumps.clear();
        for (Path root : modRoots) {
            try (var st = Files.walk(root, 9)) {
                for (Path f : st.filter(p -> p.toString().replace('\\', '/').toLowerCase(java.util.Locale.ROOT).matches(".*/animsets/zombie/bumped/[^/]+\\.xml")).toList()) {
                    String s = Files.readString(f, StandardCharsets.UTF_8);
                    Matcher m = Pattern.compile("<m_Name>BumpType</m_Name>\\s*<m_Type>\\w+</m_Type>\\s*<m_(?:Value|StringValue)>([^<]+)<").matcher(s);
                    String anim = tag(s, "m_AnimName");
                    if (m.find() && anim != null) bumps.put(m.group(1).trim(), new String[]{anim.trim(), String.valueOf(!"false".equalsIgnoreCase(String.valueOf(tag(s, "m_Looped"))))});
                }
            } catch (Exception e) { System.out.println("bumped poses in " + root + ": " + e); }
        }
        if (!bumps.isEmpty()) System.out.println("mod NPC poses: " + bumps.size());
        for (Path root : modRoots) {
            try (var st = Files.walk(root, 8)) {
                for (Path f : st.filter(p -> p.toString().replace('\\', '/').toLowerCase(java.util.Locale.ROOT).matches(".*/animsets/player/(movement|run|sprint|idle)/[^/]+\\.xml")).toList()) read(f);
            } catch (Exception e) { System.out.println("anim sets in " + root + ": " + e); }
        }
        if (!states.isEmpty()) System.out.println("mod movement states: " + states.size() + " " + states.stream().map(State::name).limit(8).toList());
    }

    private static final Pattern COND = Pattern.compile("<m_Conditions>\\s*<m_Name>(\\w+)</m_Name>\\s*<m_Type>(\\w+)</m_Type>\\s*(?:<m_(?:Value|StringValue|BoolValue|FloatValue|IntValue)>([^<]*)</m_(?:Value|StringValue|BoolValue|FloatValue|IntValue)>)?", Pattern.DOTALL);
    private static void read(Path f) throws Exception {
        String s = Files.readString(f, StandardCharsets.UTF_8);
        // the state's own conditions, not its transitions'
        String top = s.replaceAll("(?s)<m_Transitions>.*?</m_Transitions>", "");
        String speed = tag(top, "m_SpeedScale");
        if (speed == null) speed = "1";
        List<Cond> conds = new ArrayList<>();
        Matcher m = COND.matcher(top);
        while (m.find()) conds.add(new Cond(m.group(1), m.group(2), m.group(3) == null ? "" : m.group(3).trim()));
        // only states a mod's own variable switches on: the game's plain walk has no mod variable to wait for
        if (conds.stream().noneMatch(c -> !BUILT_IN.contains(c.name()))) return;
        String kind = f.getParent().getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        String name = tag(top, "m_Name");
        String scalar = tag(top, "m_Scalar");
        String anim = tag(top, "m_AnimName");
        states.add(new State(name == null ? f.getFileName().toString() : name, kind, speed.trim(), scalar == null ? null : scalar.trim(), anim == null ? null : anim.trim(), conds));
    }
    private static String tag(String s, String t) {
        Matcher m = Pattern.compile("<" + t + ">([^<]*)</" + t + ">").matcher(s);
        return m.find() ? m.group(1) : null;
    }

    static final java.util.Set<String> BUILT_IN = java.util.Set.of("isMoving", "isRunning", "isSprinting", "aim", "Aim", "isAiming", "bMoving", "isSneaking", "sneaking", "intrees", "inTrees", "isTurningAround", "isTurning");

    static Object value(String name, boolean running) {
        return switch (name) {
            case "isMoving", "bMoving" -> movingNow;
            case "isRunning" -> running;
            case "isSprinting" -> false;
            case "aim", "Aim", "isAiming" -> Cairn.aiming();
            case "isSneaking", "sneaking", "isTurningAround", "isTurning" -> false;
            case "intrees", "inTrees" -> TestArea.map != null && TestArea.map.treeNear(TestArea.px, TestArea.pz);
            default -> vars.get(name);
        };
    }
    static boolean truth(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.doubleValue() != 0;
        String s = v.toString().trim();
        return !(s.isEmpty() || s.equalsIgnoreCase("false") || s.equals("0"));
    }
    static float number(Object v, float d) {
        if (v instanceof Number n) return n.floatValue();
        if (v == null) return d;
        try { return Float.parseFloat(v.toString().trim()); } catch (NumberFormatException e) { return d; }
    }
    static boolean holds(Cond c, boolean running) {
        Object v = value(c.name(), running);
        return switch (c.type().toUpperCase(java.util.Locale.ROOT)) {
            case "BOOL" -> truth(v) == c.value().equalsIgnoreCase("true");
            case "STRING" -> String.valueOf(v == null ? "" : v).equalsIgnoreCase(c.value());
            case "GTR" -> number(v, 0f) > number(c.value(), 0f);
            case "LESS" -> number(v, 0f) < number(c.value(), 0f);
            default -> true;
        };
    }

    static volatile boolean movingNow = true;
    /** The animation a mod's state wants on you now (Bob_Skateboard_Kick), or null for Cairn's own walk, run or idle. */
    public static synchronized String animFor(boolean moving, boolean running) {
        if (states.isEmpty() || vars.isEmpty()) return null;
        movingNow = moving;
        try {
            String want = !moving ? "idle" : running ? "run" : "movement";
            for (State st : states) {
                if (!st.kind().equals(want) || st.anim() == null) continue;
                boolean ok = true;
                for (Cond c : st.conds()) if (!holds(c, running)) { ok = false; break; }
                if (ok) return st.anim();
            }
            return null;
        } finally { movingNow = true; }
    }
    /** The mod state you're in while moving (null if none), and how much it scales your speed. */
    public static String stateNow = null;
    public static float speedScale(boolean running) {
        stateNow = null;
        if (states.isEmpty() || vars.isEmpty()) return 1f;
        String want = running ? "run" : "movement";
        for (int pass = 0; pass < 2; pass++) for (State st : states) {
            if (pass == 0 && !st.kind().equals(want) || st.kind().equals("idle")) continue;
            boolean ok = true;
            for (Cond c : st.conds()) if (!holds(c, running)) { ok = false; break; }
            if (!ok) continue;
            stateNow = st.name();
            float k = number(st.speed().matches("[-0-9.]+") ? st.speed() : vars.get(st.speed()), 1f);
            // a second scale the mod sets (a skateboard on grass rolls slowly)
            if (st.scalar() != null && !st.scalar().matches("[-0-9.]+") && vars.containsKey(st.scalar())) k *= number(vars.get(st.scalar()), 1f);
            return Math.max(0.1f, Math.min(4f, k));
        }
        return 1f;
    }
}
