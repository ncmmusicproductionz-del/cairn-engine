package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The real game, run by Cairn: the player picks their Project Zomboid folder once, and Cairn runs the game straight
 * from it with Steam switched off, inside a window of Cairn's own (no second window). Nothing is copied and the
 * install isn't changed. The game's saves and settings for this mode go in a folder of Cairn's on the same drive as
 * the install: the game works out paths between its own folder and that one, which fails across two drives.
 * (Links instead of the real folder don't work: the game lists its media by walking the folder, and Java doesn't
 * walk into a Windows link, so everything looks missing.)
 */
final class RealGame {
    private RealGame() {}

    private static volatile Process running;
    private static boolean hooked;
    private static float masterWas;
    /** What the installer is doing, for the setup card. */
    static volatile String installStatus = "";
    static volatile boolean installing;

    /** Cairn's own folder (the one holding "editor"): where the offline build goes. */
    static Path cairnRoot() {
        try {
            Path classes = Path.of(TestArea.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (Path p = classes; p != null; p = p.getParent()) if (Files.isDirectory(p.resolve("editor"))) return p;
        } catch (Exception ignored) { }
        return Path.of(".").toAbsolutePath();
    }
    /** Where the offline build is: set when it was made, else RealGame beside "editor". */
    static Path buildDir() {
        String set = cairn.host.CairnSettings.get("realGameBuild", "");
        return set.isBlank() ? cairnRoot().resolve("RealGame") : Path.of(set);
    }
    /**
     * Where to make the build for this install: on the same drive as it. The build's folders are links into the install,
     * and the game works out paths between its own folder and where those links lead, which fails across two drives
     * ("different root"). Cairn's own folder if that drive matches; else Cairn's settings drive; else the install's drive.
     */
    static Path targetFor(Path src) {
        Path root = src.toAbsolutePath().getRoot();
        Path cairn = cairnRoot().toAbsolutePath();
        if (root != null && root.equals(cairn.getRoot())) return cairn.resolve("RealGame");
        Path home = Path.of(System.getProperty("cairn.realHome", System.getProperty("user.home") + "/Zomboid")).toAbsolutePath();
        if (root != null && root.equals(home.getRoot())) return home.resolve("cairn").resolve("RealGame");
        return root.resolve("CairnRealGame");
    }

    /** The install to run, once one was picked; null until then. */
    static Path find() {
        try {
            Path f = buildDir().resolve("cairn_source.txt");
            if (!Files.isRegularFile(f)) return null;
            Path src = Path.of(Files.readString(f, StandardCharsets.UTF_8).trim());
            return whole(src) ? src : null;
        } catch (Exception e) { return null; }
    }
    static boolean installed() { return find() != null; }

    /** What a folder needs to be run from. */
    static boolean whole(Path p) {
        return p != null && Files.isRegularFile(p.resolve("projectzomboid.jar")) && Files.isDirectory(p.resolve("media"))
                && Files.isRegularFile(p.resolve("jre64/bin/javaw.exe"));
    }

    static String problem() { return installed() ? null : "Pick your Project Zomboid folder first."; }

    /** Project Zomboid installs on this PC: the one Cairn reads its files from, Steam's libraries, the usual places on every drive. */
    static List<Path> candidates() {
        java.util.LinkedHashSet<Path> tries = new java.util.LinkedHashSet<>();
        String media = System.getProperty("cairn.gameMedia");
        if (media != null) tries.add(Path.of(media).getParent().toAbsolutePath().normalize());
        for (Path root : java.nio.file.FileSystems.getDefault().getRootDirectories()) {
            for (String s : new String[]{"Program Files (x86)/Steam", "Program Files/Steam", "Steam", "SteamLibrary", "Games/Steam", "Games/SteamLibrary"}) {
                Path lib = root.resolve(s);
                tries.add(lib.resolve("steamapps/common/ProjectZomboid").normalize());
                Path vdf = lib.resolve("steamapps/libraryfolders.vdf");
                if (Files.isRegularFile(vdf)) try {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"path\"\\s+\"([^\"]+)\"").matcher(Files.readString(vdf));
                    while (m.find()) tries.add(Path.of(m.group(1).replace("\\\\", "\\")).resolve("steamapps/common/ProjectZomboid").normalize());
                } catch (Exception ignored) { }
            }
        }
        List<Path> out = new ArrayList<>();
        for (Path t : tries) if (whole(t) && !t.equals(buildDir().normalize())) out.add(t);
        return out;
    }

    /** Windows' own folder picker. Blocks until the player chooses; null if they cancel. */
    static Path browse() {
        String ps = "Add-Type -AssemblyName System.Windows.Forms; $d = New-Object System.Windows.Forms.FolderBrowserDialog; "
                + "$d.Description = 'Pick your Project Zomboid folder (the one with projectzomboid.jar in it)'; "
                + "if ($d.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { $d.SelectedPath }";
        try {
            Process pr = new ProcessBuilder("powershell", "-NoProfile", "-STA", "-Command", ps).redirectErrorStream(true).start();
            String got = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            pr.waitFor();
            return got.isEmpty() ? null : Path.of(got.lines().reduce((a, b) -> b).orElse(got).trim());
        } catch (Exception e) { return null; }
    }

    /** Remembers the player's install and makes this mode's saves folder beside it. Null when it worked, else why not. */
    static String install(Path src) {
        if (!whole(src)) return src + " isn't a Project Zomboid folder: it needs projectzomboid.jar, a media folder and jre64.";
        Path dst = targetFor(src);
        installing = true;
        try {
            installStatus = "Getting ready...";
            Files.createDirectories(dst.resolve("UserData"));
            Files.writeString(dst.resolve("cairn_source.txt"), src.toAbsolutePath().toString(), StandardCharsets.UTF_8);
            cairn.host.CairnSettings.set("realGameBuild", dst.toString());
            installStatus = "Ready.";
            return find() != null ? null : "Couldn't use " + src;
        } catch (Exception ex) {
            return "Setting up failed: " + ex.getMessage();
        } finally {
            installing = false;
        }
    }

    /**
     * Where this mode keeps the game's saves and settings: in the build folder, so it's on the same drive as the game.
     * (The game works out its own folder relative to this one and fails with "different root" across two drives.)
     */
    static Path userFolder() { return buildDir().resolve("UserData"); }

    // ---- the window that holds the game
    // The game can't be a child of Cairn's own window: both use GLFW, and each one's event check looks at the active
    // window and reads GLFW's pointer stored on it, which belongs to the other program, and crashes. So while the game
    // runs, Cairn's window hides and a plain Windows window (no GLFW on it) with the same title, place and size holds it.
    private static long host;
    private static org.lwjgl.system.windows.WindowProc hostProc;
    private static boolean hostClass;
    /** The player closed the holder window: end the game. */
    static volatile boolean closeAsked;

    /** Makes the holder where Cairn's window is (fullscreen: the whole screen, no frame). Returns its native window. */
    static long makeHost(long cairnWindow, boolean fullscreen) {
        closeAsked = false;
        try (org.lwjgl.system.MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
            long inst = org.lwjgl.system.windows.WinBase.GetModuleHandle(null, (java.nio.ByteBuffer) null);
            if (!hostClass) {
                hostProc = org.lwjgl.system.windows.WindowProc.create((hwnd, msg, wp, lp) -> {
                    if (msg == org.lwjgl.system.windows.User32.WM_CLOSE) { closeAsked = true; return 0L; }
                    return org.lwjgl.system.windows.User32.DefWindowProc(hwnd, msg, wp, lp);
                });
                org.lwjgl.system.windows.WNDCLASSEX wc = org.lwjgl.system.windows.WNDCLASSEX.calloc(st)
                        .cbSize(org.lwjgl.system.windows.WNDCLASSEX.SIZEOF)
                        .lpfnWndProc(hostProc)
                        .hInstance(inst)
                        .lpszClassName(st.UTF16("CairnGameHost"));
                org.lwjgl.system.windows.User32.RegisterClassEx(null, wc);
                hostClass = true;
            }
            org.lwjgl.system.windows.RECT r = org.lwjgl.system.windows.RECT.calloc(st);
            org.lwjgl.system.windows.User32.GetWindowRect(null, cairnWindow, r);
            int style = (fullscreen ? org.lwjgl.system.windows.User32.WS_POPUP : org.lwjgl.system.windows.User32.WS_OVERLAPPEDWINDOW)
                    | org.lwjgl.system.windows.User32.WS_VISIBLE | org.lwjgl.system.windows.User32.WS_CLIPCHILDREN;
            host = org.lwjgl.system.windows.User32.CreateWindowEx(null, 0, "CairnGameHost", "Cairn360", style,
                    r.left(), r.top(), r.right() - r.left(), r.bottom() - r.top(), 0L, 0L, inst, 0L);
            if (host != 0) org.lwjgl.system.windows.User32.BringWindowToTop(host);
            return host;
        }
    }

    static void destroyHost() {
        if (host != 0) { org.lwjgl.system.windows.User32.DestroyWindow(null, host); host = 0; }
    }

    /** Ends the game (the holder was closed, or Cairn is closing). */
    static void stop() { Process r = running; if (r != null && r.isAlive()) r.destroy(); }

    static boolean running() { return running != null && running.isAlive(); }

    /** Starts the offline game inside Cairn's window: parent is Cairn's native window, w and h its inside size in pixels. */
    static String start(long parent, int w, int h) {
        Path dir = find();
        if (dir == null) return problem();
        try {
            Path user = userFolder();
            Files.createDirectories(user);
            writeOptions(user.resolve("options.ini"), w, h);
            long gb = Math.max(4, Math.min(12, Runtime.getRuntime().maxMemory() / (1L << 30)));
            List<String> cmd = new ArrayList<>(List.of(
                    dir.resolve("jre64/bin/javaw.exe").toString(),
                    "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED", "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
                    "-Dzomboid.steam=0", "-Dzomboid.znetlog=0", "-XX:-CreateCoredumpOnCrash", "-XX:-OmitStackTraceInFastThrow",
                    "-XX:+UseG1GC", "-Xmx" + gb + "g", "-Djava.library.path=./win64/;./",
                    // no way out: any web or proxy call the game or a mod tried would go to nothing
                    "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=9", "-Dhttp.nonProxyHosts=",
                    "-cp", "./;projectzomboid.jar", "zombie.gameStates.MainScreenState",
                    "-nosteam", "-cachedir=" + user));
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile());
            pb.environment().remove("_JAVA_OPTIONS");
            pb.redirectErrorStream(true).redirectOutput(user.resolve("cairn_launch.log").toFile());
            running = pb.start();
            // the game lives inside Cairn's window: if Cairn closes, it goes too
            if (!hooked) { hooked = true; Runtime.getRuntime().addShutdownHook(new Thread(() -> { Process r = running; if (r != null && r.isAlive()) r.destroy(); })); }
            masterWas = Sound.master;
            Sound.master = 0f;
            embed(running.pid(), parent, w, h);
            System.out.println("real game started from " + dir + ", pid " + running.pid());
            return null;
        } catch (Exception e) {
            running = null;
            return "The offline game didn't start: " + e.getMessage();
        }
    }

    /** Called when it has closed: Cairn's sound comes back. Returns how it ended. */
    static int finished() {
        int code = running == null ? 0 : running.exitValue();
        running = null;
        Sound.master = masterWas;
        return code;
    }

    /** The game's own settings file, with only the window lines set: same size as Cairn, no frame, so it sits exactly where Cairn was. */
    private static void writeOptions(Path file, int w, int h) throws Exception {
        List<String> lines = Files.isRegularFile(file) ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8)) : new ArrayList<>(List.of("version=8"));
        String[][] want = {{"width", String.valueOf(w)}, {"height", String.valueOf(h)}, {"fullScreen", "false"}, {"borderless", "true"}};
        for (String[] kv : want) {
            boolean found = false;
            for (int i = 0; i < lines.size(); i++) if (lines.get(i).startsWith(kv[0] + "=")) { lines.set(i, kv[0] + "=" + kv[1]); found = true; }
            if (!found) lines.add(kv[0] + "=" + kv[1]);
        }
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    /** The little Windows script that puts the game's window inside Cairn's and keeps it filling it. */
    private static final String EMBED = String.join("\r\n",
            "param([int]$GamePid, [long]$Parent)",
            "Add-Type -Namespace W -Name U -MemberDefinition @'",
            "[DllImport(\"user32.dll\")] public static extern IntPtr SetParent(IntPtr c, IntPtr p);",
            "[DllImport(\"user32.dll\")] public static extern int SetWindowLong(IntPtr h, int i, int v);",
            "[DllImport(\"user32.dll\")] public static extern bool MoveWindow(IntPtr h, int x, int y, int w, int t, bool r);",
            "[DllImport(\"user32.dll\")] public static extern bool SetForegroundWindow(IntPtr h);",
            "[DllImport(\"user32.dll\")] public static extern IntPtr SetFocus(IntPtr h);",
            "[DllImport(\"user32.dll\")] public static extern bool GetClientRect(IntPtr h, out RECT r);",
            "public struct RECT { public int L, T, R, B; }",
            "'@",
            "$par = [IntPtr]$Parent; $h = [IntPtr]::Zero",
            "for ($i = 0; $i -lt 600 -and $h -eq [IntPtr]::Zero; $i++) {",
            "  $p = Get-Process -Id $GamePid -ErrorAction SilentlyContinue; if (-not $p) { exit }",
            "  if ($p.MainWindowHandle -ne 0) { $h = $p.MainWindowHandle } else { Start-Sleep -Milliseconds 200 }",
            "}",
            "if ($h -eq [IntPtr]::Zero) { exit }",
            "Start-Sleep -Milliseconds 400",
            "[void][W.U]::SetWindowLong($h, -16, 0x50000000)",
            "[void][W.U]::SetParent($h, $par)",
            "$rc = New-Object W.U+RECT; $last = ''",
            "$first = $true",
            "while (Get-Process -Id $GamePid -ErrorAction SilentlyContinue) {",
            "  [void][W.U]::GetClientRect($par, [ref]$rc)",
            "  $now = \"$($rc.R)x$($rc.B)\"",
            "  if ($now -ne $last) { [void][W.U]::MoveWindow($h, 0, 0, $rc.R, $rc.B, $true); $last = $now }",
            "  if ($first) { [void][W.U]::SetForegroundWindow($par); [void][W.U]::SetFocus($h); $first = $false }",
            "  Start-Sleep -Milliseconds 700",
            "}");

    /** Once the game's window appears: make it a child of Cairn's window, filling it, and keep it filling it. */
    private static void embed(long pid, long parent, int w, int h) {
        try {
            Path script = userFolder().resolve("cairn_embed.ps1");
            Files.writeString(script, EMBED, StandardCharsets.UTF_8);
            new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", script.toString(),
                    "-GamePid", String.valueOf(pid), "-Parent", String.valueOf(parent))
                    .redirectErrorStream(true).redirectOutput(script.resolveSibling("cairn_embed.log").toFile()).start();
        } catch (Exception e) { System.out.println("game window not placed in Cairn's: " + e); }
    }
}
