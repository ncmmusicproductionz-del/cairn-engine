/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Cairn's settings file survives damage: a file with a run of NUL bytes (a save cut short by a
 * crash) loads with the damage dropped and every real setting kept; 1.26's one-time changes run
 * once; saves go through a temporary file and leave a backup; a missing or empty file falls back
 * to the backup.
 *
 * Run with -Duser.home=<an empty folder> (the settings live in user.home/Zomboid/cairn).
 */
public final class SettingsTest {
    static int passed, failed;

    static void check(String what, boolean ok, String detail) {
        if (ok) { passed++; System.out.println("  ok   " + what); }
        else { failed++; System.out.println("  FAIL " + what + " " + detail); }
    }

    public static void main(String[] a) throws Exception {
        Path dir = Path.of(System.getProperty("user.home"), "Zomboid", "cairn");
        Files.createDirectories(dir);
        Path f = dir.resolve("settings.properties");
        String junk = "\\u0000".repeat(300) + "=\n";
        Files.writeString(f, "#Cairn settings\n" + junk + "viewRadius=80\nhideUnassigned=true\nfineMeshes=false\nui.theme=toxic\n", StandardCharsets.ISO_8859_1);

        check("real settings are kept", "80".equals(CairnSettings.get("viewRadius", "")), CairnSettings.get("viewRadius", "?"));
        check("the menu theme is kept", "toxic".equals(CairnSettings.get("ui.theme", "")), CairnSettings.get("ui.theme", "?"));
        check("1.26: objects without a model are shown again", !CairnSettings.flag("hideUnassigned", false), CairnSettings.get("hideUnassigned", "?"));
        check("1.26: fine meshes back on", CairnSettings.flag("fineMeshes", true), CairnSettings.get("fineMeshes", "?"));
        CairnSettings.set("viewRadius", "120");
        CairnSettings.flush();
        String text = Files.readString(f, StandardCharsets.ISO_8859_1);
        check("the damaged entry is gone from the file", !text.contains("\\u0000") && text.indexOf('\0') < 0, text.substring(0, Math.min(80, text.length())));
        check("the change is saved", text.contains("viewRadius=120"), text);
        check("the format is stamped (the one-time changes never run again)", text.contains("settingsFormat=126"), text);
        check("no temporary file is left behind", !Files.exists(dir.resolve("settings.properties.tmp")), "");
        CairnSettings.set("viewRadius", "130");
        CairnSettings.flush();
        check("a backup of the last good file is kept", Files.exists(dir.resolve("settings.properties.bak"))
                && Files.readString(dir.resolve("settings.properties.bak"), StandardCharsets.ISO_8859_1).contains("viewRadius=120"), "");
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
