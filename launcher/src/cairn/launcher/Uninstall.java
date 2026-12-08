package cairn.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Uninstall Cairn360.exe: removes Cairn360 from its folder, its shortcuts and its entry in Windows' app list. Your saves
 * and mods stay unless you tick the box. The game itself is never touched. The uninstaller's own files can't be removed
 * while it runs, so a small step finishes the job a moment after it closes.
 */
public final class Uninstall {
    static final String REG = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Cairn360";

    public static void main(String[] args) {
        Look.init();
        Path home = Paths.home();
        if (System.getProperty("cairn.autoUninstall") != null) {      // for checks: no windows
            try { remove(home, Boolean.getBoolean("cairn.removeSaves")); System.out.println("removed " + home); } catch (Exception e) { e.printStackTrace(); }
            System.exit(0);
        }
        SwingUtilities.invokeLater(() -> show(home));
    }

    static void show(Path home) {
        JFrame f = Look.frame("Uninstall Cairn360", 640, 400);
        Look.Backdrop root = new Look.Backdrop(new BorderLayout());
        root.setBorder(BorderFactory.createLineBorder(new Color(0x2C, 0x2D, 0x33)));
        root.add(Look.titleBar(f, "Uninstall"), BorderLayout.NORTH);
        Look.Card card = new Look.Card();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        JLabel t = Look.label("Remove Cairn360?", 26f, Font.BOLD, Look.TEXT);
        t.setAlignmentX(0);
        card.add(t);
        card.add(Box.createVerticalStrut(8));
        JLabel s = Look.label("<html><div style='width:450px'>This removes Cairn360 from <b>" + home.toString().replace("&", "&amp;").replace("<", "&lt;")
                + "</b>, and its desktop and Start menu shortcuts. Project Zomboid and its files aren't touched.</div></html>", 14.5f, Font.PLAIN, Look.DIM);
        s.setAlignmentX(0);
        card.add(s);
        card.add(Box.createVerticalStrut(18));
        JCheckBox saves = Setup.check("Also delete my Cairn360 saves, mods and settings", false);
        card.add(saves);
        JLabel warn = Look.label("<html><div style='width:450px'>Left unticked, your saves and mods stay in the folder, so a new install picks them up again.</div></html>", 12.5f, Font.PLAIN, Look.FAINT);
        warn.setAlignmentX(0);
        card.add(warn);
        JPanel mid = new JPanel(new BorderLayout());
        mid.setOpaque(false);
        mid.setBorder(new EmptyBorder(8, 22, 8, 22));
        mid.add(card);
        root.add(mid, BorderLayout.CENTER);
        JPanel nav = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        nav.setOpaque(false);
        nav.setBorder(new EmptyBorder(6, 22, 20, 22));
        Look.Button cancel = new Look.Button("Cancel", false);
        cancel.addActionListener(e -> System.exit(0));
        Look.Button go = new Look.Button("Uninstall", true);
        go.setFont(Look.font(Font.BOLD, 16f));
        go.addActionListener(e -> {
            go.setEnabled(false); cancel.setEnabled(false);
            go.setText("Removing...");
            new Thread(() -> {
                try {
                    remove(home, saves.isSelected());
                    SwingUtilities.invokeLater(() -> { Look.message(f, "Cairn360 is removed", saves.isSelected() ? "Everything is gone." : "Your saves and mods were kept in " + home + ".", false); System.exit(0); });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> { Look.message(f, "Not everything was removed", String.valueOf(ex.getMessage()), true); System.exit(1); });
                }
            }, "cairn uninstall").start();
        });
        nav.add(cancel); nav.add(go);
        root.add(nav, BorderLayout.SOUTH);
        f.setContentPane(root);
        if (Look.snapshot(f, System.getProperty("cairn.snapshot"))) System.exit(0);
        f.setVisible(true);
    }

    /** What's kept unless the player asks: their saves, mods, game folder choice and settings. */
    static boolean kept(String rel) {
        return rel.startsWith("editor/saves/") || rel.startsWith("editor/mods/") || rel.startsWith("editor/builds/") || rel.startsWith("editor/shots/areahome/")
                || rel.equals("launcher.properties") || rel.equals("gamepath.txt");
    }

    static void remove(Path home, boolean everything) throws Exception {
        if (!Paths.isCairn(home) && !Files.isRegularFile(home.resolve("Cairn360.exe"))) throw new IOException("This doesn't look like a Cairn360 folder: " + home);
        // shortcuts and the Windows app list entry
        for (Path lnk : new Path[]{desktop().resolve("Cairn360.lnk"), Path.of(System.getenv("APPDATA"), "Microsoft", "Windows", "Start Menu", "Programs", "Cairn360.lnk")})
            try { Files.deleteIfExists(lnk); } catch (IOException ignored) { }
        try { new ProcessBuilder("reg", "delete", REG, "/f").redirectErrorStream(true).start().waitFor(); } catch (Exception ignored) { }
        // the files, except the running uninstaller's own (exe, app, runtime): those go just after it closes
        List<Path> files = new ArrayList<>();
        try (var st = Files.walk(home)) { st.filter(Files::isRegularFile).forEach(files::add); }
        for (Path f : files) {
            String rel = home.relativize(f).toString().replace('\\', '/');
            if (Updater.selfFile(rel) || rel.equals("Uninstall Cairn360.exe")) continue;
            if (!everything && kept(rel)) continue;
            try { Files.delete(f); } catch (IOException ignored) { }
        }
        // empty folders left behind
        try (var st = Files.walk(home)) {
            for (Path d : st.filter(Files::isDirectory).sorted(java.util.Comparator.reverseOrder()).toList()) {
                String rel = home.relativize(d).toString().replace('\\', '/');
                if (rel.isEmpty() || rel.equals("app") || rel.startsWith("app/") || rel.equals("runtime") || rel.startsWith("runtime/")) continue;
                try (var in = Files.list(d)) { if (in.findAny().isEmpty()) Files.delete(d); } catch (IOException ignored) { }
            }
        }
        // the last step, from outside the folder: the uninstaller itself, and the folder if it's now empty
        Path ps = Files.createTempFile("cairn-uninstall", ".ps1");
        String h = home.toString().replace("'", "''");
        Files.writeString(ps, "$ErrorActionPreference='SilentlyContinue'\n"
                + "Wait-Process -Id " + ProcessHandle.current().pid() + " -Timeout 60\nStart-Sleep -Milliseconds 500\n"
                + "foreach ($x in 'app','runtime','Cairn360.exe','Uninstall Cairn360.exe') { Remove-Item -LiteralPath (Join-Path '" + h + "' $x) -Recurse -Force }\n"
                + "if (-not (Get-ChildItem -LiteralPath '" + h + "' -Force)) { Remove-Item -LiteralPath '" + h + "' -Force }\n"
                + "Remove-Item -LiteralPath $MyInvocation.MyCommand.Path -Force\n");
        new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", ps.toString()).start();
    }

    private static Path desktop() {
        try {
            Process pr = new ProcessBuilder("powershell", "-NoProfile", "-Command", "[Environment]::GetFolderPath('Desktop')").redirectErrorStream(true).start();
            String s = new String(pr.getInputStream().readAllBytes()).trim();
            if (!s.isEmpty()) return Path.of(s);
        } catch (Exception ignored) { }
        return Path.of(System.getProperty("user.home"), "Desktop");
    }

    /** Puts Cairn360 in Windows' Settings > Apps list (for this user; no admin rights needed). Called by Setup. */
    static void register(Path home, String version) {
        String[][] vals = {
                {"DisplayName", "REG_SZ", "Cairn360"},
                {"DisplayVersion", "REG_SZ", version},
                {"Publisher", "REG_SZ", "Cairn360"},
                {"DisplayIcon", "REG_SZ", home.resolve("Cairn360.exe").toString()},
                {"InstallLocation", "REG_SZ", home.toString()},
                {"UninstallString", "REG_SZ", "\"" + home.resolve("Uninstall Cairn360.exe") + "\""},
                {"NoModify", "REG_DWORD", "1"}, {"NoRepair", "REG_DWORD", "1"}};
        for (String[] v : vals) {
            try { new ProcessBuilder("reg", "add", REG, "/v", v[0], "/t", v[1], "/d", v[2], "/f").redirectErrorStream(true).start().waitFor(); } catch (Exception ignored) { }
        }
    }
}
