package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The game's own music, from its media/music folder: the theme on the title screen, quiet ambient pieces now and then
 * while you play, a chase piece when they're on you, and a few notes when you die. Volume in the Cairn menu.
 */
final class Music {
    private Music() {}

    private static Path dir;
    private static final List<Path> ambient = new ArrayList<>(), chase = new ArrayList<>();
    private static Path theme, death;
    private static String mood = "";
    private static float nextAmbient = 90f, calmFor;
    private static final java.util.Random rnd = new java.util.Random();

    static void find(Path media) {
        dir = media.resolve("music");
        if (!Files.isDirectory(dir)) return;
        theme = file("theme2.ogg");
        death = file("tunedeath.ogg");
        for (String n : new String[]{"ambient/BrassAmbient.ogg", "ambient/CreepyAmbient.ogg", "ambient/PercussiveAmbient.ogg", "ambient/RhythmicAmbient.ogg", "ambient/VoiceAmbient.ogg", "ambient1.ogg", "ambient2.ogg", "luatriggered/alone.ogg", "luatriggered/long_ambient.ogg", "luatriggered/guitar.ogg"}) { Path p = file(n); if (p != null) ambient.add(p); }
        for (String n : new String[]{"luatriggered/chase.ogg", "luatriggered/fight_or_flight.ogg", "luatriggered/desperate_escape.ogg"}) { Path p = file(n); if (p != null) chase.add(p); }
        System.out.printf("music: theme %s, %d ambient pieces, %d chase pieces%n", theme != null, ambient.size(), chase.size());
    }
    private static Path file(String rel) { Path p = Mods.over(dir.getParent(), "music/" + rel); return Files.isRegularFile(p) ? p : null; }

    static float volume() { return cairn.host.CairnSettings.number("musicVolume", 0.5f, 0f, 1f); }

    /** Every frame: what should be playing. */
    static void frame(float dt) {
        if (Trailer.on || dir == null || System.getProperty("cairn.nomusic") != null) return;
        float vol = volume();
        GameMenu menu = TestArea.menu;
        String want;
        if (!TestArea.inWorld) want = "theme";
        else if (menu != null && menu.screen == GameMenu.Screen.DEAD) want = "death";
        else if (danger()) { want = "chase"; calmFor = 0f; }
        else if (mood.equals("chase") && (calmFor += dt) < 8f) want = "chase";
        else want = Sound.musicPlaying() && mood.equals("ambient") ? "ambient" : "";
        if (want.equals("") && TestArea.inWorld) {
            nextAmbient -= dt;
            if (nextAmbient <= 0f && !ambient.isEmpty()) { nextAmbient = 240f + rnd.nextFloat() * 300f; want = "ambient"; mood = ""; }
        }
        if (!want.equals(mood)) {
            mood = want;
            System.out.println("music now: " + (want.isEmpty() ? "quiet" : want));
            switch (want) {
                case "theme" -> Sound.music(theme, vol * 0.8f, true);
                case "death" -> Sound.music(death, vol, false);
                case "chase" -> Sound.music(chase.isEmpty() ? null : chase.get(rnd.nextInt(chase.size())), vol * 0.7f, true);
                case "ambient" -> Sound.music(ambient.get(rnd.nextInt(ambient.size())), vol * 0.55f, false);
                default -> Sound.music(null, 0f, false);
            }
        } else Sound.musicVolume(vol * (mood.equals("theme") ? 0.8f : mood.equals("chase") ? 0.7f : mood.equals("ambient") ? 0.55f : 1f) * (menu != null && menu.isOpen() && TestArea.inWorld ? 0.4f : 1f));
    }
    /** Several of them chasing you, close. */
    private static boolean danger() {
        if (!TestArea.zombiesOn) return false;
        int n = 0;
        for (float[] q : TestArea.zs) if (q[11] >= 2f && Math.hypot(q[0] - TestArea.px, q[1] - TestArea.pz) < 14f) n++;
        return n >= 2;
    }
    static String mood() { return mood; }
}
