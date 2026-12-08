package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Television and radio. The game's own broadcast schedule (radio/RadioData.xml) and its words (RadioData.json):
 * which channel says what, on which day, at which minute. E by a set turns it on, changes the channel, turns it off.
 * A television needs power; a radio runs on its batteries.
 */
final class Broadcasts {
    private Broadcasts() {}

    record Line(String text, float r, float g, float b) {}
    record Show(int day, int start, int end, List<Line> lines) {}
    record Channel(String name, String cat, int freq, List<Show> shows) {}

    static final List<Channel> tv = new ArrayList<>(), radio = new ArrayList<>();
    /** The set you're using: x, y, level, and which channel (-1 off). */
    static int setX, setY, setZ, channel = -1;
    static boolean setIsTv;
    private static Show playing;
    private static float lineClock;
    private static int lineAt;
    static final List<String[]> heard = new ArrayList<>();     // shown lines: text, colour, age

    static void read(Path media) {
        tv.clear(); radio.clear();
        try {
            Path xml = Mods.over(media, "radio/RadioData.xml"), words = Mods.over(media, "lua/shared/Translate/EN/RadioData.json");
            if (!Files.isRegularFile(xml)) return;
            Map<String, String> say = new HashMap<>();
            if (Files.isRegularFile(words)) {
                Matcher m = Pattern.compile("\"RD_([0-9a-f-]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(Files.readString(words, StandardCharsets.UTF_8));
                while (m.find()) say.put(m.group(1), m.group(2).replace("\\\"", "\""));
            }
            String x = Files.readString(xml, StandardCharsets.UTF_8);
            Matcher ch = Pattern.compile("<ChannelEntry [^>]*name=\"([^\"]*)\" cat=\"([^\"]*)\" freq=\"(\\d+)\"[^>]*>(.*?)</ChannelEntry>", Pattern.DOTALL).matcher(x);
            Pattern be = Pattern.compile("<BroadcastEntry [^>]*timestamp=\"(\\d+)\" endstamp=\"(\\d+)\"[^>]*day=\"(\\d+)\"[^>]*>(.*?)</BroadcastEntry>", Pattern.DOTALL);
            Pattern le = Pattern.compile("<LineEntry ID=\"([0-9a-f-]+)\" r=\"(\\d+)\" g=\"(\\d+)\" b=\"(\\d+)\"");
            while (ch.find()) {
                List<Show> shows = new ArrayList<>();
                Matcher b = be.matcher(ch.group(4));
                while (b.find()) {
                    List<Line> lines = new ArrayList<>();
                    Matcher l = le.matcher(b.group(4));
                    while (l.find()) {
                        String t = say.get(l.group(1));
                        if (t == null || t.isBlank()) continue;
                        lines.add(new Line(t, Integer.parseInt(l.group(2)) / 255f, Integer.parseInt(l.group(3)) / 255f, Integer.parseInt(l.group(4)) / 255f));
                    }
                    if (!lines.isEmpty()) shows.add(new Show(Integer.parseInt(b.group(3)), Integer.parseInt(b.group(1)), Integer.parseInt(b.group(2)), lines));
                }
                Channel c = new Channel(ch.group(1), ch.group(2), Integer.parseInt(ch.group(3)), shows);
                if (shows.isEmpty()) continue;
                if (c.cat().equals("Television")) tv.add(c); else if (c.cat().equals("Radio") || c.cat().equals("Amateur") || c.cat().equals("Military")) radio.add(c);
            }
            int n = 0; for (Channel c : tv) n += c.shows().size(); for (Channel c : radio) n += c.shows().size();
            System.out.printf("broadcasts: %d TV channels, %d radio stations, %d shows%n", tv.size(), radio.size(), n);
        } catch (Exception e) { System.out.println("broadcasts not read: " + e); }
    }

    /** The nearest set within reach: x, y, level, 1 for a television. */
    static int[] setNear() {
        RiverMap m = TestArea.map;
        int px = (int) Math.floor(TestArea.px), pz = (int) Math.floor(TestArea.pz), lv = TestArea.level;
        for (int r = 0; r <= 2; r++) for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) {
            if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
            for (String n : m.namesAt(px + a, pz + b, lv)) {
                String t = m.isoType.get(n);
                if ("IsoTelevision".equals(t)) return new int[]{px + a, pz + b, lv, 1};
                if ("IsoRadio".equals(t)) return new int[]{px + a, pz + b, lv, 0};
            }
        }
        return null;
    }
    static List<Channel> list() { return setIsTv ? tv : radio; }
    private static boolean usingThis(int[] s) { return channel >= 0 && s != null && s[0] == setX && s[1] == setY && s[2] == setZ; }

    static String prompt() {
        int[] s = setNear();
        if (s == null) return null;
        String what = s[3] == 1 ? "Television" : "Radio";
        String i = Controls.of("interact");
        if (usingThis(s)) {
            List<Channel> l = list();
            boolean last = channel >= l.size() - 1;
            return what + ": " + l.get(channel).name() + "   |   " + i + ": " + (last ? "turn off" : "next channel");
        }
        if (s[3] == 1 && !Living.poweredAt(s[0] + 0.5f, s[1] + 0.5f)) return what + ": no power";
        return what + "   |   " + i + ": turn on";
    }
    /** E by a set. True if there was one. */
    static boolean interact() {
        int[] s = setNear();
        if (s == null) return false;
        if (usingThis(s)) {
            channel++;
            if (channel >= list().size()) { off(); TestArea.menu.toast("Off."); return true; }
        } else {
            if (s[3] == 1 && !Living.poweredAt(s[0] + 0.5f, s[1] + 0.5f)) { TestArea.menu.toast("No power. A generator would do it."); return true; }
            setX = s[0]; setY = s[1]; setZ = s[2]; setIsTv = s[3] == 1; channel = 0;
            if (list().isEmpty()) { off(); TestArea.menu.toast("Nothing but static."); return true; }
        }
        playing = null; heard.clear();
        TestArea.menu.toast(list().get(channel).name());
        return true;
    }
    static void off() { channel = -1; playing = null; heard.clear(); }

    /** Every frame: what's on now, a line every few seconds, and silence once you walk away or the power goes. */
    static void frame(float dt) {
        if (channel < 0) return;
        if (Math.hypot(setX + 0.5f - TestArea.px, setY + 0.5f - TestArea.pz) > 9f || setZ != TestArea.level) { off(); return; }
        if (setIsTv && !Living.poweredAt(setX + 0.5f, setY + 0.5f)) { off(); TestArea.menu.toast("The television went dark."); return; }
        for (String[] h : heard) h[2] = String.valueOf(Float.parseFloat(h[2]) + dt);
        heard.removeIf(h -> Float.parseFloat(h[2]) > 12f);
        Channel c = list().get(channel);
        int day = Math.max(0, TestArea.dayNumber - 1), minute = (int) (TestArea.hour * 60f);
        Show now = null;
        for (Show s : c.shows()) if (s.day() == day && minute >= s.start() && minute < s.end()) { now = s; break; }
        if (now == null) {     // nothing scheduled: the channel's last show for an earlier day plays on, the way a recording does
            for (Show s : c.shows()) if (s.day() <= day && minute >= s.start() % 1440 && minute < s.end() % 1440 + (s.end() < s.start() ? 1440 : 0)) now = s;
        }
        if (now != playing) { playing = now; lineAt = 0; lineClock = 0f; }
        if (playing == null) return;
        lineClock -= dt;
        if (lineClock <= 0f && lineAt < playing.lines().size()) {
            Line l = playing.lines().get(lineAt++);
            heard.add(new String[]{l.text(), l.r() + "," + l.g() + "," + l.b(), "0"});
            while (heard.size() > 3) heard.remove(0);
            lineClock = Math.max(2.5f, l.text().length() * 0.07f);
            TestArea.makeNoise(setX + 0.5f, setY + 0.5f, 8f);
        }
    }
    /** The words, low on the screen, in each speaker's colour. 2D pass. */
    static void draw(GameMenu menu) {
        if (channel < 0 || heard.isEmpty()) return;
        float y = TestArea.H - 190f - (heard.size() - 1) * 30f;
        for (String[] h : heard) {
            String[] c = h[1].split(",");
            float age = Float.parseFloat(h[2]), a = Math.max(0f, Math.min(1f, (12f - age) / 2f));
            String t = h[0].length() > 120 ? h[0].substring(0, 117) + "..." : h[0];
            float w = menu.textWidth(t, 20, false);
            menu.textAlpha = a;
            menu.text(t, (TestArea.W - w) / 2f + 2, y + 2, 20, false, 0f, 0f, 0f);
            menu.text(t, (TestArea.W - w) / 2f, y, 20, false, Float.parseFloat(c[0]) * 0.7f + 0.3f, Float.parseFloat(c[1]) * 0.7f + 0.3f, Float.parseFloat(c[2]) * 0.7f + 0.3f);
            menu.textAlpha = 1f;
            y += 30f;
        }
    }
}
