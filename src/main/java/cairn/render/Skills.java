package cairn.render;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Skill levels and traits. The names and starting boosts come from the game's files; what they do is Cairn's own rules. */
final class Skills {
    static final String[] SHOWN = {"Strength", "Fitness", "Sprinting", "Lightfoot", "Nimble", "Sneak", "Axe", "Blunt", "SmallBlunt", "LongBlade", "SmallBlade", "Spear", "Aiming", "Reloading", "Woodwork", "Doctor", "Cooking", "Farming", "Fishing", "Trapping", "PlantScavenging"};
    /** Traits that change something in Cairn so far. */
    static final Set<String> WORKING = Set.of("strong", "stout", "weak", "feeble", "athletic", "fit", "unfit", "brawler", "baseballplayer", "gymnast", "jogger", "handy", "firstaid", "hunter", "fastlearner", "slowlearner",
            "heartyappetite", "lighteater", "highthirst", "lowthirst", "needslesssleep", "needsmoresleep", "insomniac", "cowardly", "brave", "adrenalinejunkie", "hemophobic", "fasthealer", "slowhealer",
            "thickskinned", "thinskinned", "inconspicuous", "conspicuous", "graceful", "clumsy", "pacifist", "asthmatic", "pronetoillness", "resilient", "outdoorsman", "deaf", "hardofhearing", "keenhearing", "formerscout", "tinkerer", "whittler", "mason", "cook", "wildernessknowledge");

    final Map<String, Integer> level = new LinkedHashMap<>();
    final Map<String, Float> xp = new LinkedHashMap<>();
    final Set<String> traits = new HashSet<>();
    final Set<String> recipes = new HashSet<>();
    String justLevelled;

    void reset() {
        level.clear(); xp.clear(); traits.clear(); recipes.clear();
        level.put("Strength", 5); level.put("Fitness", 5);
    }

    /** A list like Fitness=4;Sneak=1 from the game's data. */
    void boost(String list) {
        if (list == null || list.isBlank()) return;
        for (String part : list.split(";")) {
            String[] a = part.trim().split("=");
            if (a.length == 2) level.merge(a[0].trim(), Integer.parseInt(a[1].trim()), Integer::sum);
        }
        level.replaceAll((k, v) -> Math.max(0, Math.min(10, v)));
    }

    int of(String skill) { return level.getOrDefault(skill, 0); }
    boolean has(String trait) { return traits.contains(trait); }

    float needed(String skill) { return 60f * (of(skill) + 1); }
    float progress(String skill) { return Math.min(1f, xp.getOrDefault(skill, 0f) / needed(skill)); }

    /** Practice makes perfect. Returns true when it just went up a level. */
    boolean gain(String skill, float amount) {
        if (of(skill) >= 10) return false;
        float k = (has("fastlearner") ? 1.3f : has("slowlearner") ? 0.7f : 1f) * Living.bookMultiplier(skill, of(skill));
        float now = xp.getOrDefault(skill, 0f) + amount * k;
        if (now < needed(skill)) { xp.put(skill, now); return false; }
        xp.put(skill, now - needed(skill));
        level.put(skill, of(skill) + 1);
        justLevelled = skill;
        return true;
    }

    float hungerRate() { return has("heartyappetite") ? 1.5f : has("lighteater") ? 0.75f : 1f; }
    float thirstRate() { return has("highthirst") ? 2f : has("lowthirst") ? 0.5f : 1f; }
    float tiredRate() { return has("needslesssleep") ? 0.75f : has("needsmoresleep") ? 1.2f : has("insomniac") ? 1.15f : 1f; }
    float panicRate() { return has("cowardly") ? 2f : has("brave") ? 0.3f : has("adrenalinejunkie") ? 0.5f : 1f; }
    float healRate() { return has("fasthealer") ? 1.5f : has("slowhealer") ? 0.7f : 1f; }
    float toughness() { return has("thickskinned") ? 0.15f : has("thinskinned") ? -0.15f : 0f; }
    float noise() { return (has("inconspicuous") ? 0.75f : has("conspicuous") ? 1.5f : 1f) * (has("graceful") ? 0.85f : has("clumsy") ? 1.25f : 1f) * (1f - 0.06f * of("Lightfoot")); }
    float seen() { return (has("inconspicuous") ? 0.8f : has("conspicuous") ? 1.25f : 1f) * (1f - 0.05f * of("Sneak")); }
    float breath() { return (1.4f - 0.08f * of("Fitness")) * (has("asthmatic") ? 1.5f : 1f); }
    float sprint() { return 1f + 0.03f * of("Sprinting"); }
    float carry() { return (of("Strength") - 5) * 1.5f; }
    float coldFactor() { return has("outdoorsman") ? 0.7f : 1f; }
    float infection() { return has("pronetoillness") ? 1.5f : has("resilient") ? 0.6f : 1f; }
    float hearing() { return has("deaf") ? 0f : has("hardofhearing") ? 0.5f : 1f; }

    /** How hard you hit with something of this kind (blank for bare hands). */
    float hit(String weaponSkill) {
        float f = 0.6f + 0.08f * of("Strength");
        if (!weaponSkill.isEmpty()) f *= 1f + 0.05f * of(weaponSkill);
        return has("pacifist") ? f * 0.75f : f;
    }
    float swing(String weaponSkill) { return weaponSkill.isEmpty() ? 1f : 1f - 0.02f * of(weaponSkill); }

    /** The skill that goes with one of the game's weapon categories. */
    static String weaponSkill(String categories) {
        String c = categories == null ? "" : categories.toLowerCase(java.util.Locale.ROOT);
        return c.contains("smallblunt") ? "SmallBlunt" : c.contains("smallblade") ? "SmallBlade" : c.contains("longblade") ? "LongBlade" : c.contains("axe") ? "Axe" : c.contains("spear") ? "Spear" : c.contains("blunt") ? "Blunt" : "";
    }

    void save(Properties p) {
        StringBuilder b = new StringBuilder();
        for (var e : level.entrySet()) b.append(b.length() == 0 ? "" : ";").append(e.getKey()).append('=').append(e.getValue()).append('=').append(xp.getOrDefault(e.getKey(), 0f));
        p.setProperty("skills", b.toString());
        p.setProperty("traits", String.join(";", traits));
        p.setProperty("recipes", String.join(";", recipes));
    }
    void load(Properties p) {
        reset();
        for (String s : p.getProperty("skills", "").split(";")) {
            String[] a = s.split("=");
            if (a.length == 3) { level.put(a[0], Integer.parseInt(a[1])); xp.put(a[0], Float.parseFloat(a[2])); }
        }
        for (String s : p.getProperty("traits", "").split(";")) if (!s.isEmpty()) traits.add(s);
        for (String s : p.getProperty("recipes", "").split(";")) if (!s.isEmpty()) recipes.add(s);
    }
}
