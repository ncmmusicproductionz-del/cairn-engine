package cairn.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cairn360 Setup.exe: finds Project Zomboid, asks where Cairn360 should live, copies it there with a progress bar,
 * and makes the desktop and Start menu shortcuts. It only writes inside the folder you choose (and the shortcuts);
 * the game's own files are never touched. Your saves, mods and settings are kept when you install over an older copy.
 */
public final class Setup {
    private final Path payload;
    private JFrame frame;
    private final CardLayout cards = new CardLayout();
    private final JPanel pages = new JPanel(cards);
    private Look.Button back, next;
    private int page;
    private JTextField gameField, dirField;
    private JLabel gameStatus, dirStatus, copyNow;
    private JCheckBox desktop, startMenu, launchAfter;
    private Look.Progress progress;
    private long payloadBytes = -1;
    private Path installed;

    public static void main(String[] args) {
        Look.init();
        Path p = findPayload();
        // -Dcairn.autoInstall=folder: install there without any windows or shortcuts (for checks)
        String auto = System.getProperty("cairn.autoInstall");
        if (auto != null) {
            try {
                Path game = Paths.findGame(null);
                long t0 = System.nanoTime();
                installTo(p, Path.of(auto), game, false, false, -1, (now, all, name) -> { });
                System.out.printf("installed %s into %s in %.0f s; game %s%n", Paths.size(folderSize(Path.of(auto))), auto, (System.nanoTime() - t0) / 1e9, game);
                System.exit(0);
            } catch (Exception e) { e.printStackTrace(); System.exit(1); }
        }
        SwingUtilities.invokeLater(() -> new Setup(p).show());
    }

    /** What gets installed: the "payload" folder beside Setup (or the folder given with -Dcairn.payload). */
    static Path findPayload() {
        String set = System.getProperty("cairn.payload");
        if (set != null) return Path.of(set);
        Path here = Paths.home();
        for (Path p = here; p != null; p = p.getParent()) {
            Path c = p.resolve("payload");
            if (Paths.isCairn(c)) return c;
        }
        return here.resolve("payload");
    }

    Setup(Path payload) { this.payload = payload; }

    void show() {
        frame = Look.frame("Cairn360 Setup", 820, 540);
        Look.Backdrop root = new Look.Backdrop(new BorderLayout());
        root.setBorder(BorderFactory.createLineBorder(new Color(0x2C, 0x2D, 0x33)));
        root.add(Look.titleBar(frame, "Setup"), BorderLayout.NORTH);
        pages.setOpaque(false);
        pages.setBorder(new EmptyBorder(8, 26, 8, 26));
        pages.add(welcome(), "0");
        pages.add(gamePage(), "1");
        pages.add(dirPage(), "2");
        pages.add(copyPage(), "3");
        pages.add(donePage(), "4");
        root.add(pages, BorderLayout.CENTER);
        root.add(nav(), BorderLayout.SOUTH);
        frame.setContentPane(root);
        go(0);
        String snap = System.getProperty("cairn.snapshot");
        if (snap != null) {
            payloadBytes = folderSize(payload);
            for (int i = 0; i < 5; i++) { go(i); if (i == 3) { progress.set(0.42); copyNow.setText("1.2 GB of 2.9 GB   ·   jdk/lib/modules"); } Look.snapshot(frame, snap.replace(".png", "_" + i + ".png")); }
            System.exit(0);
        }
        frame.setVisible(true);
        new Thread(() -> { long b = folderSize(payload); SwingUtilities.invokeLater(() -> { payloadBytes = b; checkDir(); }); }, "cairn size").start();
        if (!Paths.isCairn(payload)) Look.message(frame, "Nothing to install", "Setup couldn't find the Cairn360 files beside it (" + payload + "). Keep Setup in the folder it came in, next to its payload folder.", true);
    }

    // ---------------------------------------------------------------- pages
    private JComponent page(String title, String sub) {
        Look.Card c = new Look.Card();
        c.setLayout(new BoxLayout(c, BoxLayout.Y_AXIS));
        JLabel t = Look.label(title, 26f, Font.BOLD, Look.TEXT);
        t.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.add(t);
        c.add(Box.createVerticalStrut(6));
        JLabel s = text(sub, Look.DIM);
        c.add(s);
        c.add(Box.createVerticalStrut(22));
        return c;
    }
    private static JLabel text(String s, Color col) {
        JLabel t = Look.label("<html><div style='width:610px'>" + s.replace("&", "&amp;").replace("<", "&lt;") + "</div></html>", 14.5f, Font.PLAIN, col);
        t.setBorder(new EmptyBorder(2, 0, 2, 0));
        t.setAlignmentX(Component.LEFT_ALIGNMENT);
        return t;
    }

    private JComponent welcome() {
        JComponent c = page("Welcome", "This puts Cairn360, a new engine for Project Zomboid, on your PC. It runs on your own copy of the game from Steam, so you need Project Zomboid installed.");
        for (String l : new String[]{"•  Your game's files are never changed.", "•  Cairn360 gets a Play launcher with a desktop shortcut: no batch files.",
                "•  Installing over an older Cairn360 keeps your saves, mods and settings."})
            c.add(text(l, Look.TEXT));
        return c;
    }

    private JComponent gamePage() {
        JComponent c = page("Project Zomboid", "Where Steam installed Project Zomboid. Setup looked through Steam's libraries for you; change it if you have more than one copy.");
        Path found = Paths.findGame(null);
        gameField = Look.field(found == null ? "" : found.toString());
        c.add(row(gameField, button("Browse", () -> browse(gameField, "Choose your Project Zomboid folder"))));
        c.add(Box.createVerticalStrut(10));
        gameStatus = Look.label(" ", 14f, Font.PLAIN, Look.DIM);
        gameStatus.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.add(gameStatus);
        c.add(Box.createVerticalStrut(14));
        c.add(text("Not sure where it is? In Steam, right-click Project Zomboid, then Manage, then Browse local files.", Look.FAINT));
        onChange(gameField, this::checkGame);
        return c;
    }

    private JComponent dirPage() {
        JComponent c = page("Where to put Cairn360", "Any folder you can write to. A fast drive (an SSD) loads the world quicker.");
        dirField = Look.field(defaultDir().toString());
        c.add(row(dirField, button("Browse", () -> browse(dirField, "Choose where to install Cairn360"))));
        c.add(Box.createVerticalStrut(10));
        dirStatus = Look.label(" ", 14f, Font.PLAIN, Look.DIM);
        dirStatus.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.add(dirStatus);
        c.add(Box.createVerticalStrut(18));
        desktop = check("Make a desktop shortcut", true);
        startMenu = check("Add Cairn360 to the Start menu", true);
        c.add(desktop); c.add(startMenu);
        onChange(dirField, this::checkDir);
        return c;
    }

    private JComponent copyPage() {
        JComponent c = page("Installing", "Copying Cairn360 into place. This takes a minute or two.");
        progress = new Look.Progress();
        progress.setAlignmentX(Component.LEFT_ALIGNMENT);
        progress.setMaximumSize(new Dimension(Integer.MAX_VALUE, 10));
        c.add(progress);
        c.add(Box.createVerticalStrut(12));
        copyNow = Look.label(" ", 13f, Font.PLAIN, Look.FAINT);
        copyNow.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.add(copyNow);
        return c;
    }

    private JComponent donePage() {
        JComponent c = page("Ready to play", "Cairn360 is installed. Start it from the desktop shortcut or the Start menu: the launcher has your mods, your game folder and the Play button.");
        launchAfter = check("Start Cairn360 now", true);
        c.add(launchAfter);
        return c;
    }

    // ---------------------------------------------------------------- small parts
    private static JComponent row(JComponent a, JComponent b) {
        JPanel r = new JPanel(new BorderLayout(10, 0));
        r.setOpaque(false);
        r.add(a, BorderLayout.CENTER);
        r.add(b, BorderLayout.EAST);
        r.setAlignmentX(Component.LEFT_ALIGNMENT);
        r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        return r;
    }
    private static Look.Button button(String t, Runnable r) { Look.Button b = new Look.Button(t, false); b.addActionListener(e -> r.run()); return b; }
    static JCheckBox check(String t, boolean on) {
        JCheckBox b = new JCheckBox(t, on);
        b.setOpaque(false);
        b.setForeground(Look.TEXT);
        b.setFont(Look.font(Font.PLAIN, 14.5f));
        b.setFocusPainted(false);
        b.setIcon(box(false)); b.setSelectedIcon(box(true));
        b.setIconTextGap(10);
        b.setBorder(new EmptyBorder(5, 0, 5, 0));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        return b;
    }
    private static Icon box(boolean on) {
        return new Icon() {
            public int getIconWidth() { return 20; }
            public int getIconHeight() { return 20; }
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = Look.smooth(g.create());
                g2.setColor(on ? Look.COPPER : Look.FIELD);
                g2.fillRoundRect(x, y, 19, 19, 6, 6);
                g2.setColor(on ? Look.COPPER_LO : Look.EDGE);
                g2.drawRoundRect(x, y, 19, 19, 6, 6);
                if (on) { g2.setColor(new Color(0x1A, 0x12, 0x0D)); g2.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); g2.drawPolyline(new int[]{x + 5, x + 8, x + 14}, new int[]{y + 10, y + 14, y + 6}, 3); }
                g2.dispose();
            }
        };
    }
    private static void onChange(JTextField f, Runnable r) {
        f.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
        });
    }
    private void browse(JTextField f, String title) {
        JFileChooser fc = new JFileChooser(f.getText().isBlank() ? null : new File(f.getText()));
        fc.setDialogTitle(title);
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) f.setText(fc.getSelectedFile().getAbsolutePath());
    }
    private static Path defaultDir() {
        String la = System.getenv("LOCALAPPDATA");
        return la != null ? Path.of(la, "Programs", "Cairn360") : Path.of(System.getProperty("user.home"), "Cairn360");
    }

    private JComponent nav() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.setBorder(new EmptyBorder(8, 26, 20, 26));
        back = button("Back", () -> go(page - 1));
        next = new Look.Button("Next", true);
        next.setFont(Look.font(Font.BOLD, 16f));
        next.addActionListener(e -> onNext());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        right.setOpaque(false);
        right.add(back); right.add(next);
        bar.add(right, BorderLayout.EAST);
        JLabel steps = new JLabel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                for (int i = 0; i < 5; i++) { g2.setColor(i == page ? Look.COPPER : i < page ? new Color(0xE0, 0x8A, 0x52, 110) : new Color(255, 255, 255, 40)); g2.fillRoundRect(i * 30, getHeight() / 2 - 3, 24, 6, 6, 6); }
                g2.dispose();
            }
        };
        steps.setPreferredSize(new Dimension(160, 20));
        bar.add(steps, BorderLayout.WEST);
        return bar;
    }

    private void go(int p) {
        page = Math.max(0, Math.min(4, p));
        cards.show(pages, String.valueOf(page));
        back.setVisible(page > 0 && page < 3);
        next.setText(page == 2 ? "Install" : page == 4 ? "Finish" : "Next");
        next.setVisible(page != 3);
        if (page == 1) checkGame();
        if (page == 2) checkDir();
        frame.getContentPane().repaint();
    }

    private boolean checkGame() {
        String why = Paths.whyNotGame(Path.of(gameField.getText().trim()));
        gameStatus.setText(why == null ? "<html><span style='color:#7FC47A'>●</span>&nbsp; Project Zomboid found.</html>" : "<html><span style='color:#E06A5A'>●</span>&nbsp; " + why + "</html>");
        if (page == 1) next.setEnabled(why == null);
        return why == null;
    }
    private boolean checkDir() {
        String t = dirField.getText().trim();
        if (t.isEmpty()) { dirStatus.setText("Choose a folder."); if (page == 2) next.setEnabled(false); return false; }
        Path d = Path.of(t);
        long free = Paths.freeSpace(d);
        boolean over = Paths.isCairn(d);
        boolean room = payloadBytes < 0 || free < 0 || free > payloadBytes + (256L << 20);
        String need = payloadBytes < 0 ? "working out the size…" : "needs " + Paths.size(payloadBytes);
        String msg = (room ? "" : "<span style='color:#E06A5A'>Not enough room.</span> ") + need + ", " + Paths.size(free) + " free here."
                + (over ? "<br><span style='color:#E08A52'>Cairn360 is already here: it will be updated, keeping your saves, mods and settings.</span>" : "");
        dirStatus.setText("<html>" + msg + "</html>");
        if (page == 2) next.setEnabled(room);
        return room;
    }

    private void onNext() {
        switch (page) {
            case 0 -> go(1);
            case 1 -> { if (checkGame()) go(2); }
            case 2 -> { if (checkDir()) { go(3); install(); } }
            case 4 -> finish();
            default -> { }
        }
    }

    // ---------------------------------------------------------------- installing
    /** What's yours and stays when installing over an older copy. */
    private static boolean keep(Path rel) {
        String r = rel.toString().replace('\\', '/');
        return r.startsWith("editor/saves/") || r.startsWith("editor/builds/") || r.equals("editor/mods/enabled.txt") || r.equals("launcher.properties")
                || r.equals("gamepath.txt") || r.startsWith("editor/shots/areahome/");
    }

    private void install() {
        Path dest = Path.of(dirField.getText().trim()).toAbsolutePath();
        Path game = Path.of(gameField.getText().trim());
        boolean wantDesk = desktop.isSelected(), wantStart = startMenu.isSelected();
        long total = payloadBytes;
        new Thread(() -> {
            try {
                installTo(payload, dest, game, wantDesk, wantStart, total, (now, all, name) -> SwingUtilities.invokeLater(() -> {
                    progress.set(all > 0 ? now / (double) all : 0);
                    copyNow.setText(Paths.size(now) + " of " + Paths.size(all) + "   ·   " + (name.length() > 70 ? "..." + name.substring(name.length() - 70) : name));
                }));
                installed = dest;
                SwingUtilities.invokeLater(() -> { progress.set(1); go(4); });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> { Look.message(frame, "Install didn't finish", e.toString(), true); go(2); });
            }
        }, "cairn install").start();
    }

    interface Progress { void at(long now, long total, String name); }
    /** Copies Cairn360 into dest (keeping the player's own files there), remembers the game folder, makes the shortcuts. */
    static void installTo(Path payload, Path dest, Path game, boolean wantDesk, boolean wantStart, long total0, Progress pr) throws Exception {
        Files.createDirectories(dest);
        long total = total0 > 0 ? total0 : folderSize(payload);
        AtomicLong done = new AtomicLong();
        long[] lastUi = {0};
        Files.walkFileTree(payload, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                Files.createDirectories(dest.resolve(payload.relativize(d).toString()));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Path rel = payload.relativize(f), to = dest.resolve(rel.toString());
                if (!(keep(rel) && Files.exists(to))) Files.copy(f, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                long now = done.addAndGet(a.size());
                long t = System.nanoTime();
                if (t - lastUi[0] > 40_000_000L) { lastUi[0] = t; pr.at(now, total, rel.toString()); }
                return FileVisitResult.CONTINUE;
            }
        });
        Files.writeString(dest.resolve("gamepath.txt"), game + System.lineSeparator());
        java.util.Properties p = Paths.load(dest);
        p.setProperty("game", game.toString());
        Paths.save(dest, p);
        Files.createDirectories(dest.resolve("editor/saves"));
        Path exe = dest.resolve("Cairn360.exe");
        if (wantDesk) shortcut(desktopFolder().resolve("Cairn360.lnk"), exe, dest);
        if (wantStart) shortcut(Path.of(System.getenv("APPDATA"), "Microsoft", "Windows", "Start Menu", "Programs").resolve("Cairn360.lnk"), exe, dest);
        // in Windows' app list, with an Uninstall button (a real install only: not the windowless checks)
        if (wantDesk || wantStart) Uninstall.register(dest, Updater.installed(dest).version());
    }

    private static Path desktopFolder() {
        try {
            Process pr = new ProcessBuilder("powershell", "-NoProfile", "-Command", "[Environment]::GetFolderPath('Desktop')").redirectErrorStream(true).start();
            String s = new String(pr.getInputStream().readAllBytes()).trim();
            if (!s.isEmpty()) return Path.of(s);
        } catch (Exception ignored) { }
        return Path.of(System.getProperty("user.home"), "Desktop");
    }
    /** A Windows shortcut, made through the shell's own scripting object (no extra tools needed). */
    private static void shortcut(Path lnk, Path target, Path workDir) throws Exception {
        Files.createDirectories(lnk.getParent());
        String ps = "$s=(New-Object -ComObject WScript.Shell).CreateShortcut('" + lnk.toString().replace("'", "''") + "');"
                + "$s.TargetPath='" + target.toString().replace("'", "''") + "';"
                + "$s.WorkingDirectory='" + workDir.toString().replace("'", "''") + "';"
                + "$s.IconLocation='" + target.toString().replace("'", "''") + ",0';"
                + "$s.Description='Cairn360: a new engine for Project Zomboid';$s.Save()";
        Process pr = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", ps).redirectErrorStream(true).start();
        pr.getInputStream().readAllBytes();
        pr.waitFor();
    }

    private void finish() {
        if (launchAfter.isSelected() && installed != null) {
            try { new ProcessBuilder(installed.resolve("Cairn360.exe").toString()).directory(installed.toFile()).start(); } catch (Exception ignored) { }
        }
        System.exit(0);
    }

    static long folderSize(Path p) {
        AtomicLong n = new AtomicLong();
        try (var st = Files.walk(p)) { st.filter(Files::isRegularFile).forEach(f -> { try { n.addAndGet(Files.size(f)); } catch (IOException ignored) { } }); }
        catch (Exception e) { return -1; }
        return n.get();
    }
}
