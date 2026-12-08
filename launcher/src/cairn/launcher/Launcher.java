package cairn.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Cairn360.exe: news, your mods, your game folder and memory, and a Play button that starts the engine with the
 * Java that comes with Cairn360. Nothing here touches the game's own files.
 */
public final class Launcher {
    private final Path home;
    private final Properties cfg;
    private JFrame frame;
    private JTextField gameField;
    private JLabel gameStatus, modsCount, footer, versionLabel, updTitle, updText;
    private JPanel updBanner;
    private Look.Button updButton;
    private Look.Progress updProgress;
    private Updater.Plan updPlan;
    private boolean updating;
    private Look.Button play, modsButton;
    private JComboBox<String> memory;
    private JComboBox<String> modeBox;            // the developer build: Cairn360, Viewpoint (once chosen), Vanilla
    private JPanel creditBanner;
    private JLabel creditPoster, creditText;
    private JComponent creditWrap;
    private Look.Button creditForget;
    private String lastMode = Modes.CAIRN;
    private static final String CHOOSE_VP = "Choose Viewpoint mod...";
    private final List<String[]> mods = new ArrayList<>();      // {folder, name}
    private final Set<String> enabled = new LinkedHashSet<>();

    public static void main(String[] args) {
        // a dry run for checks: get a mode ready and print the command PLAY would run, without starting anything
        String run = System.getProperty("cairn.runMode");
        if (run != null) {           // a check: start a mode as PLAY does, with no launcher window
            Path home = Paths.home();
            Properties cfg = Paths.load(home);
            Path game = Path.of(cfg.getProperty("game", ""));
            try {
                boolean vp = run.equals(Modes.VIEWPOINT);
                int memGB = Integer.parseInt(cfg.getProperty("memoryGB", "12"));
                List<String> cmd;
                Path logTo, dir;
                if (vp) { cmd = Engine.command(home, game, memGB, Modes.vpStyleArgs(home)); logTo = home.resolve("editor/shots/area.log"); dir = home; }
                else { Modes.prepareVanilla(); cmd = Modes.gameCommand(home, game, Modes.vanillaHome(), true, memGB); logTo = Modes.vanillaHome().resolve("launch.log"); dir = game; }
                Process pr = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).redirectOutput(logTo.toFile()).start();
                System.out.println("started " + run + " as process " + pr.pid() + ", log " + logTo);
            } catch (Exception e) { System.out.println("FAILED: " + e); }
            return;
        }
        String dry = System.getProperty("cairn.printMode");
        if (dry != null) {
            Path home = Paths.home();
            Properties cfg = Paths.load(home);
            Path game = Path.of(cfg.getProperty("game", ""));
            try {
                if (dry.equals(Modes.VIEWPOINT)) System.out.println(String.join(System.lineSeparator(), Engine.command(home, game, 12, Modes.vpStyleArgs(home))));
                else if (dry.equals(Modes.VANILLA)) { Modes.prepareVanilla(); System.out.println(String.join(System.lineSeparator(), Modes.gameCommand(home, game, Modes.vanillaHome(), true, 12))); }
                else System.out.println(String.join(System.lineSeparator(), Engine.command(home, game, 12)));
            } catch (Exception e) { System.out.println("FAILED: " + e); }
            return;
        }
        Look.init();
        SwingUtilities.invokeLater(() -> new Launcher(Paths.home()).show());
    }

    /** The developer build: runs from the working copy (F:\\cairn-build), where updates are made rather than fetched. */
    private final boolean dev;

    Launcher(Path home) {
        this.home = home;
        this.cfg = Paths.load(home);
        this.dev = Boolean.getBoolean("cairn.dev") || java.nio.file.Files.isRegularFile(home.resolve("Dev.ps1"));
    }

    void show() {
        frame = Look.frame(dev ? "Cairn360 Dev" : "Cairn360", 1040, 640);
        Look.Backdrop root = new Look.Backdrop(new BorderLayout());
        root.setBorder(BorderFactory.createLineBorder(new Color(0x2C, 0x2D, 0x33)));
        root.add(Look.titleBar(frame, dev ? "Developer build" : "Launcher"), BorderLayout.NORTH);

        JPanel middle = new JPanel(new BorderLayout(16, 0));
        middle.setOpaque(false);
        middle.setBorder(new EmptyBorder(6, 20, 14, 20));
        JPanel left = new JPanel(new BorderLayout(0, 12));
        left.setOpaque(false);
        JPanel tops = new JPanel();
        tops.setOpaque(false);
        tops.setLayout(new BoxLayout(tops, BoxLayout.Y_AXIS));
        tops.add(left(updateBanner()));
        tops.add(left(creditBanner()));
        left.add(tops, BorderLayout.NORTH);
        left.add(newsCard(), BorderLayout.CENTER);
        middle.add(left, BorderLayout.CENTER);
        middle.add(sideCard(), BorderLayout.EAST);
        root.add(middle, BorderLayout.CENTER);
        root.add(bottomBar(), BorderLayout.SOUTH);

        frame.setContentPane(root);
        readMods();
        checkGame();
        modeChanged();
        if (System.getProperty("cairn.snapshotMode") != null && modeBox != null) { modeBox.setSelectedItem(System.getProperty("cairn.snapshotMode")); modeChanged(); }
        if (System.getProperty("cairn.snapshotUpdate") != null) {
            try { Updater.Plan p = Updater.check(home); if (p != null) showPlan(p); } catch (Exception e) { System.out.println("update check: " + e); }
        }
        if (Look.snapshot(frame, System.getProperty("cairn.snapshot"))) {
            String pop = System.getProperty("cairn.snapshotMods");
            if (pop != null) { JPopupMenu m = modsPopup(); m.setSize(m.getPreferredSize()); m.addNotify(); m.validate(); java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(m.getWidth(), m.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB); Graphics2D g = img.createGraphics(); m.paint(g); g.dispose(); try { javax.imageio.ImageIO.write(img, "png", new File(pop)); } catch (Exception e) { System.out.println(e); } }
            System.exit(0);
        }
        frame.setVisible(true);
        if (!dev) checkForUpdate(false);
        if (!Paths.isCairn(home)) Look.message(frame, "Cairn360 isn't here", "This launcher couldn't find the Cairn360 engine beside it (" + home + "). Run Cairn360 Setup to install it, then start Cairn360 from its shortcut.", true);
    }

    /** The last version sent out from this working copy. */
    private String publishedText() {
        for (String l : Paths.lines(home.resolve("dist/updates/manifest.txt"))) if (l.startsWith("version=")) return "Working copy  \u00B7  last sent out: " + l.substring(8);
        return "Working copy  \u00B7  nothing sent out yet";
    }

    // ---------------------------------------------------------------- updates
    private JComponent updateBanner() {
        updBanner = new JPanel(new BorderLayout(16, 6)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                java.awt.Shape s = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1, getHeight() - 1, 16, 16);
                g2.setPaint(new GradientPaint(0, 0, new Color(0x3A, 0x26, 0x1B, 240), getWidth(), 0, new Color(0x24, 0x1E, 0x1C, 240)));
                g2.fill(s);
                g2.setColor(new Color(0xE0, 0x8A, 0x52, 150)); g2.draw(s);
                g2.dispose();
            }
        };
        updBanner.setOpaque(false);
        updBanner.setBorder(new EmptyBorder(14, 20, 14, 16));
        JPanel words = new JPanel(new BorderLayout(0, 4));
        words.setOpaque(false);
        updTitle = Look.label(" ", 17f, Font.BOLD, Look.TEXT);
        updText = Look.label(" ", 13.5f, Font.PLAIN, Look.DIM);
        words.add(updTitle, BorderLayout.NORTH);
        words.add(updText, BorderLayout.CENTER);
        updProgress = new Look.Progress();
        updProgress.setVisible(false);
        words.add(updProgress, BorderLayout.SOUTH);
        updBanner.add(words, BorderLayout.CENTER);
        updButton = new Look.Button("Update now", true);
        updButton.setFont(Look.font(Font.BOLD, 15f));
        updButton.setBorder(new EmptyBorder(10, 22, 10, 22));
        updButton.addActionListener(e -> runUpdate());
        JPanel bw = new JPanel(new GridBagLayout()); bw.setOpaque(false); bw.add(updButton);
        updBanner.add(bw, BorderLayout.EAST);
        updBanner.setVisible(false);
        return updBanner;
    }

    /** Looks for an update in the background; "said" shows a message when there's none (the Check button). */
    private void checkForUpdate(boolean said) {
        if (updating) return;
        new Thread(() -> {
            Updater.Plan plan; String err = null;
            try { plan = Updater.check(home); } catch (Exception e) { plan = null; err = e.getMessage(); }
            Updater.Plan p = plan; String error = err;
            SwingUtilities.invokeLater(() -> {
                updPlan = p;
                if (p != null) showPlan(p);
                else {
                    updBanner.setVisible(false);
                    if (said) {
                        String src = Updater.source(home);
                        if (error != null) Look.message(frame, "Couldn't check for updates", (src.isEmpty() ? "" : "From: " + src + "\n\n") + error, true);
                        else if (src.isEmpty()) Look.message(frame, "No update source", "This copy of Cairn360 hasn't been told where its updates come from (update.properties).", false);
                        else Look.message(frame, "Up to date", "You have the latest Cairn360: version " + Updater.installed(home).version() + ".", false);
                    }
                }
                frame.getContentPane().revalidate();
                frame.getContentPane().repaint();
            });
        }, "cairn update check").start();
    }
    void showPlan(Updater.Plan p) {
        updPlan = p;
        updTitle.setText("Update available:  version " + p.remote().version());
        String notes = p.remote().notes().replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>");
        updText.setText("<html><div style='width:430px'>" + (notes.isBlank() ? "" : notes + "<br>") + "<span style='color:#8F8A83'>" + p.fetch().size() + " file" + (p.fetch().size() == 1 ? "" : "s") + " to fetch, " + Paths.size(p.bytes()) + "</span></div></html>");
        updButton.setVisible(true);
        updBanner.setVisible(true);
    }

    private void runUpdate() {
        Updater.Plan p = updPlan;
        if (p == null || updating) return;
        updating = true;
        updButton.setVisible(false);
        updProgress.setVisible(true);
        play.setEnabled(false);
        updTitle.setText("Updating to version " + p.remote().version() + "...");
        new Thread(() -> {
            try {
                boolean restart = Updater.apply(home, p, (done, total, name) -> SwingUtilities.invokeLater(() -> {
                    updProgress.set(total > 0 ? done / (double) total : 1);
                    updText.setText(Paths.size(done) + " of " + Paths.size(total) + "   \u00B7   " + (name.length() > 60 ? "..." + name.substring(name.length() - 60) : name));
                }));
                SwingUtilities.invokeLater(() -> {
                    if (restart) {
                        updTitle.setText("Restarting the launcher to finish...");
                        try { Updater.runFinisher(home); } catch (Exception e) { Look.message(frame, "Restart it yourself", "Close and start Cairn360 again to finish the update.", false); }
                        System.exit(0);
                    }
                    updating = false;
                    updBanner.setVisible(false);
                    versionLabel.setText("Version " + Updater.installed(home).version());
                    readMods(); checkGame();
                    Look.message(frame, "Updated", "Cairn360 is now version " + p.remote().version() + ".", false);
                    frame.getContentPane().revalidate();
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    updating = false;
                    updProgress.setVisible(false); updButton.setVisible(true); checkGame();
                    updTitle.setText("Update available:  version " + p.remote().version());
                    Look.message(frame, "The update didn't finish", String.valueOf(e.getMessage()), true);
                });
            }
        }, "cairn update").start();
    }

    // ---------------------------------------------------------------- what's new
    private JComponent newsCard() {
        Look.Card card = new Look.Card();
        card.setLayout(new BorderLayout(0, 12));
        card.add(Look.label("What's new", 22f, Font.BOLD, Look.TEXT), BorderLayout.NORTH);
        JPanel list = new JPanel();
        list.setOpaque(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        List<String> lines = Paths.lines(home.resolve("news.txt"));
        if (lines.isEmpty()) lines = Paths.lines(home.resolve("launcher/news.txt"));
        if (lines.isEmpty()) lines = List.of("# Welcome to Cairn360", "A new engine for Project Zomboid, running on your own game files.", "- Your saves, mods and settings stay where they are.");
        for (String l : lines) {
            if (l.isBlank()) { list.add(Box.createVerticalStrut(8)); continue; }
            JComponent c;
            if (l.startsWith("# ")) {
                c = Look.label(l.substring(2), 18f, Font.BOLD, Look.COPPER);
                ((JLabel) c).setBorder(new EmptyBorder(10, 0, 4, 0));
            } else if (l.startsWith("## ")) {
                c = Look.label(l.substring(3), 12f, Font.PLAIN, Look.FAINT);
            } else {
                boolean bullet = l.startsWith("- ");
                String body = (bullet ? l.substring(2) : l).replace("&", "&amp;").replace("<", "&lt;");
                JLabel t = Look.label("<html><table cellpadding=0 cellspacing=0><tr>" + (bullet ? "<td valign=top width=16 style='color:#E08A52'>•</td>" : "")
                        + "<td width=" + (bullet ? 600 : 616) + ">" + body + "</td></tr></table></html>", 14.5f, Font.PLAIN, bullet ? Look.TEXT : Look.DIM);
                t.setBorder(new EmptyBorder(2, bullet ? 2 : 0, 2, 0));
                c = t;
            }
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            list.add(c);
        }
        JPanel holder = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); return new Dimension(100, d.height); }
        };
        holder.setOpaque(false);
        holder.add(list, BorderLayout.NORTH);
        card.add(Look.scroll(holder), BorderLayout.CENTER);
        return card;
    }

    // ---------------------------------------------------------------- the side: your game, quick links
    private JComponent sideCard() {
        Look.Card card = new Look.Card();
        card.setPreferredSize(new Dimension(300, 100));
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.add(left(Look.label("Your game", 18f, Font.BOLD, Look.TEXT)));
        card.add(Box.createVerticalStrut(6));
        gameStatus = Look.label(" ", 13.5f, Font.PLAIN, Look.DIM);
        card.add(left(gameStatus));
        card.add(Box.createVerticalStrut(18));
        card.add(left(Look.label("Folders", 18f, Font.BOLD, Look.TEXT)));
        card.add(Box.createVerticalStrut(8));
        card.add(left(link("Mods: drop mods in here", () -> open(home.resolve("editor/mods")))));
        card.add(left(link("Saves", () -> open(home.resolve("editor/saves")))));
        card.add(left(link("Your Zomboid folder", () -> open(Path.of(System.getProperty("user.home"), "Zomboid")))));
        card.add(left(link("Project Zomboid (game files)", () -> { Path g = Path.of(gameField.getText().trim()); if (Paths.isGame(g)) open(g); })));
        card.add(left(link("Last run's log", () -> open(home.resolve("editor/shots/area.log")))));
        card.add(Box.createVerticalStrut(18));
        if (dev) {
            // the working copy: build it, try it, send it out
            card.add(left(Look.label("Developer", 18f, Font.BOLD, Look.COPPER)));
            card.add(Box.createVerticalStrut(6));
            versionLabel = Look.label(publishedText(), 13.5f, Font.PLAIN, Look.DIM);
            card.add(left(versionLabel));
            card.add(left(link("Publish an update...", () -> DevConsole.publish(frame, home, () -> versionLabel.setText(publishedText())))));
            card.add(left(link("Rebuild the engine", () -> DevConsole.run(frame, home, "Rebuilding the engine", null, "build"))));
            card.add(left(link("Quick test run", () -> DevConsole.run(frame, home, "Quick test run", null, "test", "launcher"))));
            card.add(left(link("Open the build folder", () -> open(home))));
        } else {
            card.add(left(Look.label("Updates", 18f, Font.BOLD, Look.TEXT)));
            card.add(Box.createVerticalStrut(6));
            versionLabel = Look.label("Version " + Updater.installed(home).version(), 13.5f, Font.PLAIN, Look.DIM);
            card.add(left(versionLabel));
            card.add(left(link("Check for updates now", () -> checkForUpdate(true))));
        }
        card.add(Box.createVerticalGlue());
        if (dev) return card;
        footer = Look.label("<html><div style='width:215px'>Unofficial. Cairn360 uses your own copy of Project Zomboid and never changes its files.</div></html>", 11.5f, Font.PLAIN, Look.FAINT);
        card.add(left(footer));
        return card;
    }
    private static JComponent left(JComponent c) { c.setAlignmentX(Component.LEFT_ALIGNMENT); return c; }
    private JComponent link(String text, Runnable act) {
        JLabel l = Look.label("›  " + text, 14.5f, Font.PLAIN, Look.DIM);
        l.setBorder(new EmptyBorder(4, 0, 4, 0));
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { l.setForeground(Look.COPPER_HI); }
            @Override public void mouseExited(MouseEvent e) { l.setForeground(Look.DIM); }
            @Override public void mouseClicked(MouseEvent e) { act.run(); }
        });
        return l;
    }
    private void open(Path p) {
        try { Files.createDirectories(Files.isDirectory(p) || !p.toString().contains(".") ? p : p.getParent()); Desktop.getDesktop().open(p.toFile()); }
        catch (Exception e) { Look.message(frame, "Couldn't open it", p + "\n" + e.getMessage(), true); }
    }

    // ---------------------------------------------------------------- the bottom: game folder, mods, memory, play
    private JComponent bottomBar() {
        JPanel bar = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                g2.setColor(new Color(0x12, 0x13, 0x16, 235));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(Look.EDGE);
                g2.drawLine(0, 0, getWidth(), 0);
                g2.dispose();
            }
        };
        bar.setOpaque(false);
        bar.setBorder(new EmptyBorder(14, 20, 16, 20));
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = 0; c.anchor = GridBagConstraints.WEST; c.insets = new Insets(0, 0, 4, 10);

        c.gridx = 0; bar.add(Look.label("PROJECT ZOMBOID FOLDER", 11f, Font.BOLD, Look.FAINT), c);
        int k = dev ? 1 : 0;
        if (dev) { c.gridx = 3; bar.add(Look.label("PLAY WITH", 11f, Font.BOLD, Look.FAINT), c); }
        c.gridx = 3 + k; bar.add(Look.label("MODS", 11f, Font.BOLD, Look.FAINT), c);
        c.gridx = 4 + k; bar.add(Look.label("MEMORY", 11f, Font.BOLD, Look.FAINT), c);

        c.gridy = 1; c.insets = new Insets(0, 0, 0, 10); c.fill = GridBagConstraints.HORIZONTAL;
        String remembered = cfg.getProperty("game", "");
        if (remembered.isBlank()) remembered = Paths.lines(home.resolve("gamepath.txt")).stream().findFirst().orElse("").trim();
        gameField = Look.field(remembered);
        gameField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { checkGame(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { checkGame(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { checkGame(); }
        });
        c.gridx = 0; c.weightx = 1; bar.add(gameField, c);
        c.weightx = 0; c.fill = GridBagConstraints.NONE;
        Look.Button browse = new Look.Button("Browse", false);
        browse.addActionListener(e -> browseGame());
        c.gridx = 1; bar.add(browse, c);
        Look.Button find = new Look.Button("Find", false);
        find.setToolTipText("Look for Project Zomboid in Steam and on every drive");
        find.addActionListener(e -> { Path g = Paths.findGame(null); if (g != null) gameField.setText(g.toString()); else Look.message(frame, "Not found", "Project Zomboid wasn't found through Steam or in the usual places. Use Browse: in Steam, right-click Project Zomboid, Manage, Browse local files, and choose that folder.", true); });
        c.gridx = 2; bar.add(find, c);

        modsButton = new Look.Button("Mods", false);
        modsButton.arrow = true;
        modsButton.setBorder(new EmptyBorder(9, 16, 9, 36));
        modsButton.addActionListener(e -> showMods());
        if (dev) {
            modeBox = new JComboBox<>();
            styleCombo(modeBox);
            modeBox.setPreferredSize(new Dimension(170, 38));
            fillModes(cfg.getProperty("mode", Modes.CAIRN));
            modeBox.addActionListener(e -> modeChanged());
            modeBox.setToolTipText("What PLAY starts");
            c.gridx = 3; bar.add(modeBox, c);
        }
        c.gridx = 3 + k; bar.add(modsButton, c);

        long ram = totalRamGB();
        List<String> mems = new ArrayList<>();
        for (int g : new int[]{4, 6, 8, 10, 12, 16, 20, 24, 32}) if (ram <= 0 || g <= Math.max(4, ram - 2)) mems.add(g + " GB");
        memory = new JComboBox<>(mems.toArray(new String[0]));
        styleCombo(memory);
        String want = cfg.getProperty("memoryGB", String.valueOf(Math.min(12, Math.max(4, ram > 0 ? ram / 2 : 8))));
        memory.setSelectedItem(want + " GB");
        if (memory.getSelectedIndex() < 0) memory.setSelectedIndex(Math.max(0, mems.size() / 2));
        memory.setToolTipText("How much memory the engine may use (your PC has " + (ram > 0 ? ram + " GB" : "an unknown amount") + ")");
        c.gridx = 4 + k; bar.add(memory, c);

        play = new Look.Button("PLAY", true);
        play.setPreferredSize(new Dimension(190, 58));
        play.addActionListener(e -> play());
        c.gridx = 5 + k; c.gridheight = 2; c.gridy = 0; c.insets = new Insets(0, 10, 0, 0); c.anchor = GridBagConstraints.EAST;
        bar.add(play, c);
        return bar;
    }

    private static void styleCombo(JComboBox<String> box) {
        box.setFont(Look.font(Font.PLAIN, 14f));
        box.setForeground(Look.TEXT);
        box.setBackground(Look.FIELD);
        box.setBorder(BorderFactory.createLineBorder(Look.EDGE));
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean f) {
                JLabel c = (JLabel) super.getListCellRendererComponent(l, v, i, sel, f);
                c.setBorder(new EmptyBorder(6, 10, 6, 10));
                c.setBackground(sel ? Look.COPPER_LO : Look.PANEL_SOLID);
                c.setForeground(Look.TEXT);
                return c;
            }
        });
        box.setUI(new javax.swing.plaf.basic.BasicComboBoxUI() {
            @Override protected JButton createArrowButton() {
                JButton b = new JButton() {
                    @Override protected void paintComponent(Graphics g) { Graphics2D g2 = Look.smooth(g.create()); Look.chevron(g2, getWidth() / 2f, getHeight() / 2f, Look.DIM); g2.dispose(); }
                };
                b.setContentAreaFilled(false); b.setBorderPainted(false); b.setFocusPainted(false);
                return b;
            }
            @Override public void paintCurrentValueBackground(Graphics g, Rectangle r, boolean focus) { g.setColor(Look.FIELD); g.fillRect(r.x, r.y, r.width, r.height); }
        });
        box.setPreferredSize(new Dimension(104, 38));
    }

    private void browseGame() {
        JFileChooser fc = new JFileChooser(gameField.getText().isBlank() ? null : new File(gameField.getText()));
        fc.setDialogTitle("Choose your Project Zomboid folder (the one with projectzomboid.jar in it)");
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) gameField.setText(fc.getSelectedFile().getAbsolutePath());
    }

    private void checkGame() {
        if (gameField == null || gameStatus == null) return;
        String t = gameField.getText().trim();
        if (t.isEmpty()) {
            Path found = Paths.findGame(null);
            if (found != null) { gameField.setText(found.toString()); return; }
        }
        String why = t.isEmpty() ? "Choose the Project Zomboid folder below." : Paths.whyNotGame(Path.of(t));
        if (why == null) {
            gameStatus.setText("<html><span style='color:#7FC47A'>●</span>&nbsp; Project Zomboid found<br><span style='color:#6F6B66'>" + shorten(t).replace("&", "&amp;").replace("<", "&lt;") + "</span></html>");
            cfg.setProperty("game", t);
            Paths.save(home, cfg);
            try { Files.writeString(home.resolve("gamepath.txt"), t + System.lineSeparator()); } catch (Exception ignored) { }
        } else gameStatus.setText("<html><span style='color:#E06A5A'>●</span>&nbsp; " + why + "</html>");
        if (play != null) play.setEnabled(why == null && Paths.isCairn(home));
    }
    /** A long folder as its drive and its last two folders: C:\...\common\ProjectZomboid. */
    private static String shorten(String s) {
        Path p = Path.of(s);
        int n = p.getNameCount();
        if (n <= 3) return s;
        return p.getRoot() + "...\\" + p.getName(n - 2) + "\\" + p.getName(n - 1);
    }

    // ---------------------------------------------------------------- mods
    private void readMods() {
        mods.clear(); enabled.clear();
        Path dir = home.resolve("editor/mods");
        try (var st = Files.list(dir)) {
            st.filter(Files::isDirectory).forEach(p -> {
                String folder = p.getFileName().toString();
                if (folder.startsWith(".")) return;
                mods.add(new String[]{folder, modName(p, folder)});
            });
        } catch (Exception ignored) { }
        mods.sort((a, b) -> a[1].compareToIgnoreCase(b[1]));
        java.util.Map<String, Integer> seen = new java.util.HashMap<>();
        for (String[] m : mods) seen.merge(m[1].toLowerCase(), 1, Integer::sum);
        for (String[] m : mods) if (seen.get(m[1].toLowerCase()) > 1) m[1] = m[1] + "   · " + m[0];
        for (String l : Paths.lines(dir.resolve("enabled.txt"))) if (!l.isBlank()) enabled.add(l.trim());
        updateModsButton();
    }
    private static String modName(Path p, String folder) {
        for (String rel : new String[]{"mod.info", "42/mod.info", "42.0/mod.info", "common/mod.info"}) {
            for (String l : Paths.lines(p.resolve(rel))) if (l.toLowerCase().startsWith("name=")) return l.substring(5).trim();
        }
        try (var st = Files.list(p)) {
            for (Path sub : st.toList()) for (String l : Paths.lines(sub.resolve("mod.info"))) if (l.toLowerCase().startsWith("name=")) return l.substring(5).trim();
        } catch (Exception ignored) { }
        return folder;
    }
    private void updateModsButton() {
        long on = mods.stream().filter(m -> enabled.contains(m[0])).count();
        if (modsButton != null) modsButton.setText("Mods   " + on + " on of " + mods.size());
    }
    private void saveMods() {
        try {
            List<String> keep = new ArrayList<>();
            for (String[] m : mods) if (enabled.contains(m[0])) keep.add(m[0]);
            Files.write(home.resolve("editor/mods/enabled.txt"), keep, StandardCharsets.UTF_8);
        } catch (Exception e) { Look.message(frame, "Mods not saved", e.getMessage(), true); }
        updateModsButton();
    }
    private void showMods() {
        JPopupMenu pop = modsPopup();
        pop.show(modsButton, 0, -pop.getPreferredSize().height - 6);
    }
    private JPopupMenu modsPopup() {
        readMods();
        JPopupMenu pop = new JPopupMenu();
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Look.PANEL_SOLID);
        p.setBorder(new EmptyBorder(12, 14, 12, 14));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Look.label("Mods", 16f, Font.BOLD, Look.TEXT), BorderLayout.WEST);
        JTextField filter = Look.field("");
        filter.putClientProperty("hint", "Search mods");
        filter.setToolTipText("Search");
        filter.setPreferredSize(new Dimension(170, 32));
        head.add(filter, BorderLayout.EAST);
        p.add(head, BorderLayout.NORTH);
        JPanel list = new JPanel();
        list.setOpaque(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        Runnable fill = () -> {
            list.removeAll();
            String q = filter.getText().trim().toLowerCase();
            for (String[] m : mods) {
                if (!q.isEmpty() && !m[1].toLowerCase().contains(q) && !m[0].toLowerCase().contains(q)) continue;
                list.add(modRow(m));
            }
            if (mods.isEmpty()) list.add(Look.label("No mods yet. Drop mod folders into the Mods folder.", 13f, Font.PLAIN, Look.DIM));
            list.revalidate(); list.repaint();
        };
        fill.run();
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { fill.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { fill.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { fill.run(); }
        });
        JScrollPane sp = Look.scroll(list);
        sp.setPreferredSize(new Dimension(420, Math.min(380, Math.max(60, mods.size() * 38 + 10))));
        p.add(sp, BorderLayout.CENTER);
        JPanel foot = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        foot.setOpaque(false);
        Look.Button none = new Look.Button("All off", false);
        none.addActionListener(e -> { enabled.clear(); saveMods(); fill.run(); });
        Look.Button folder = new Look.Button("Open mods folder", false);
        folder.addActionListener(e -> open(home.resolve("editor/mods")));
        foot.add(none); foot.add(Box.createHorizontalStrut(8)); foot.add(folder);
        p.add(foot, BorderLayout.SOUTH);
        pop.add(p);
        SwingUtilities.invokeLater(filter::requestFocusInWindow);
        return pop;
    }
    private JComponent modRow(String[] m) {
        JPanel row = new JPanel(new BorderLayout(10, 0)) {
            boolean hover;
            { addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                @Override public void mouseClicked(MouseEvent e) { if (!enabled.remove(m[0])) enabled.add(m[0]); saveMods(); repaint(); }
            }); }
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                if (hover) { g2.setColor(new Color(255, 255, 255, 14)); g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8); }
                // the switch
                boolean on = enabled.contains(m[0]);
                int sx = getWidth() - 46, sy = getHeight() / 2 - 9;
                g2.setColor(on ? Look.COPPER : new Color(0x3A, 0x3B, 0x42));
                g2.fill(new RoundRectangle2D.Float(sx, sy, 36, 18, 18, 18));
                g2.setColor(on ? Color.WHITE : Look.DIM);
                g2.fillOval(on ? sx + 20 : sx + 2, sy + 2, 14, 14);
                g2.dispose();
            }
        };
        row.setOpaque(false);
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        row.setBorder(new EmptyBorder(6, 8, 6, 56));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel name = Look.label(m[1], 14f, Font.PLAIN, Look.TEXT);
        row.add(name, BorderLayout.CENTER);
        if (!m[1].equals(m[0])) row.setToolTipText("Folder: " + m[0]);
        return row;
    }

    // ---------------------------------------------------------------- play
    private static long totalRamGB() {
        try {
            var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            return Math.round(os.getTotalMemorySize() / 1073741824.0);
        } catch (Throwable t) { return -1; }
    }

    private void play() {
        Path game = Path.of(gameField.getText().trim());
        String why = Paths.whyNotGame(game);
        if (why != null) { Look.message(frame, "Project Zomboid not found", why, true); return; }
        String mem = String.valueOf(memory.getSelectedItem()).replace(" GB", "").trim();
        cfg.setProperty("memoryGB", mem);
        Paths.save(home, cfg);
        String mode = mode();
        List<String> cmd;
        Path log = home.resolve("editor/shots/area.log");
        Path workDir = home;
        if (mode.equals(Modes.VIEWPOINT)) {
            Path vp = viewpointPath();
            String vwhy = vp == null ? "Choose your Viewpoint mod first (PLAY WITH, " + CHOOSE_VP + ")." : Modes.whyNotViewpoint(vp);
            if (vwhy != null) { Look.message(frame, "Viewpoint isn't ready", vwhy, true); return; }
            try { cmd = Engine.command(home, game, Integer.parseInt(mem), Modes.vpStyleArgs(home)); }
            catch (Exception e) { Look.message(frame, "Viewpoint style didn't start", String.valueOf(e.getMessage()), true); return; }
        } else if (!mode.equals(Modes.CAIRN)) {
            try {
                if (false) {
                    Path vp = viewpointPath();
                    String vwhy = vp == null ? "Choose your Viewpoint mod first (PLAY WITH, " + CHOOSE_VP + ")." : Modes.whyNotViewpoint(vp);
                    if (vwhy != null) { Look.message(frame, "Viewpoint isn't ready", vwhy, true); return; }
                    if (!Modes.zombieBuddyReady(game)) { Look.message(frame, "ZombieBuddy is needed", "Viewpoint runs through ZombieBuddy, and this Project Zomboid doesn't load it yet. Install ZombieBuddy into the game with its own installer, then try again.", true); return; }
                    Modes.prepareViewpoint(vp, home);
                    cmd = Modes.gameCommand(home, game, Modes.viewpointHome(), false, Integer.parseInt(mem));
                    log = Modes.viewpointHome().resolve("launch.log");
                } else {
                    Modes.prepareVanilla();
                    cmd = Modes.gameCommand(home, game, Modes.vanillaHome(), true, Integer.parseInt(mem));
                    log = Modes.vanillaHome().resolve("launch.log");
                }
                workDir = game;
            } catch (Exception e) { Look.message(frame, mode + " didn't start", String.valueOf(e.getMessage()), true); return; }
        } else cmd = Engine.command(home, game, Integer.parseInt(mem));
        Path logFile = log;
        try {
            Files.createDirectories(log.getParent());
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(workDir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
            pb.environment().put("CAIRN_GAME_PATH", game.toString());
            Process pr = pb.start();
            play.setEnabled(false);
            play.setText("RUNNING");
            frame.setState(Frame.ICONIFIED);
            new Thread(() -> {
                int code;
                try { code = pr.waitFor(); } catch (InterruptedException e) { code = -1; }
                int done = code;
                SwingUtilities.invokeLater(() -> {
                    play.setText("PLAY"); checkGame();
                    frame.setState(Frame.NORMAL); frame.toFront();
                    if (done != 0) {
                        List<String> tail = Paths.lines(logFile);
                        String last = String.join("\n", tail.subList(Math.max(0, tail.size() - 6), tail.size()));
                        Look.message(frame, mode + " stopped with an error", "Exit code " + done + ". The full log is in " + logFile + ".\n\n" + last, true);
                    }
                });
            }, "cairn wait").start();
        } catch (Exception e) {
            Look.message(frame, mode + " didn't start", e.getMessage(), true);
        }
    }

    // ---------------------------------------------------------------- other engines (developer build)
    private String mode() { return modeBox == null || modeBox.getSelectedItem() == null ? Modes.CAIRN : String.valueOf(modeBox.getSelectedItem()); }
    private Path viewpointPath() { String v = cfg.getProperty("viewpoint", ""); return v.isBlank() ? null : Path.of(v); }

    /** Cairn360 and Vanilla always; Viewpoint only once you've pointed the launcher at your copy of it. */
    private void fillModes(String want) {
        if (modeBox == null) return;
        modeBox.removeAllItems();
        modeBox.addItem(Modes.CAIRN);
        Path vp = viewpointPath();
        if (vp != null && Modes.whyNotViewpoint(vp) == null) modeBox.addItem(Modes.VIEWPOINT);
        modeBox.addItem(Modes.VANILLA);
        modeBox.addItem(CHOOSE_VP);
        modeBox.setSelectedItem(want);
        if (modeBox.getSelectedIndex() < 0) modeBox.setSelectedIndex(0);
    }

    private void modeChanged() {
        if (modeBox == null) return;
        String m = mode();
        if (m.equals(CHOOSE_VP)) {                 // not a mode: pick the file, then show Viewpoint (or go back)
            SwingUtilities.invokeLater(() -> { if (!chooseViewpoint()) modeBox.setSelectedItem(lastMode); });
            return;
        }
        lastMode = m;
        cfg.setProperty("mode", m);
        Paths.save(home, cfg);
        boolean cairn = m.equals(Modes.CAIRN) || m.equals(Modes.VIEWPOINT);
        if (modsButton != null) {
            modsButton.setEnabled(cairn);
            modsButton.setToolTipText(cairn ? null : "These are Cairn360's mods: " + m + " has its own");
            if (cairn) updateModsButton(); else modsButton.setText(m.equals(Modes.VIEWPOINT) ? "Its own mods" : "No mods");
        }
        if (creditBanner != null) {
            boolean vp = m.equals(Modes.VIEWPOINT);
            if (vp) showCredit();
            else if (m.equals(Modes.VANILLA)) {
                creditPoster.setIcon(null); creditPoster.setVisible(false);
                creditText.setText("<html><div style='width:470px'><b style='font-size:13pt'>Vanilla Project Zomboid, offline</b><br>"
                        + "The game's own engine with no mods and no Steam, started straight from its Java. It keeps its own saves and settings "
                        + "(AppData\\Local\\Cairn360\\modes\\vanilla), so your usual Zomboid folder is left as it is.</div></html>");
            }
            creditForget.setVisible(m.equals(Modes.VIEWPOINT));
            boolean banner = !m.equals(Modes.CAIRN);
            creditBanner.setVisible(banner);
            creditWrap.setVisible(banner);
            frame.getContentPane().revalidate(); frame.getContentPane().repaint();
        }
    }

    private JComponent creditBanner() {
        creditBanner = new JPanel(new BorderLayout(16, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                java.awt.Shape sh = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1, getHeight() - 1, 16, 16);
                g2.setPaint(new GradientPaint(0, 0, new Color(0x1E, 0x2A, 0x33, 240), getWidth(), 0, new Color(0x1C, 0x1E, 0x24, 240)));
                g2.fill(sh);
                g2.setColor(new Color(0x6F, 0xA8, 0xD0, 150)); g2.draw(sh);
                g2.dispose();
            }
        };
        creditBanner.setOpaque(false);
        creditBanner.setBorder(new EmptyBorder(12, 14, 12, 16));
        creditPoster = new JLabel();
        creditBanner.add(creditPoster, BorderLayout.WEST);
        creditText = Look.label(" ", 13.5f, Font.PLAIN, Look.TEXT);
        creditText.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        creditText.setToolTipText(Modes.VP_URL);
        creditText.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { if (mode().equals(Modes.VIEWPOINT)) try { Desktop.getDesktop().browse(java.net.URI.create(Modes.VP_URL)); } catch (Exception ignored) { } }
        });
        creditBanner.add(creditText, BorderLayout.CENTER);
        creditForget = new Look.Button("Forget", false);
        creditForget.setToolTipText("Take Viewpoint off the list (your file isn't touched)");
        creditForget.addActionListener(e -> forgetViewpoint());
        JPanel fw = new JPanel(new GridBagLayout()); fw.setOpaque(false); fw.add(creditForget);
        creditBanner.add(fw, BorderLayout.EAST);
        creditBanner.setVisible(false);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(new EmptyBorder(0, 0, 12, 0));
        wrap.add(creditBanner);
        wrap.setVisible(false);
        creditWrap = wrap;
        return wrap;
    }

    /** Who made Viewpoint, with its own poster from your copy of it: it isn't part of Cairn360. */
    private void showCredit() {
        Path vp = viewpointPath();
        byte[] png = vp == null ? null : Modes.poster(vp);
        if (png != null) {
            try {
                java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
                int h = 96, w = Math.max(1, img.getWidth() * h / Math.max(1, img.getHeight()));
                creditPoster.setIcon(new ImageIcon(img.getScaledInstance(w, h, Image.SCALE_SMOOTH)));
                creditPoster.setVisible(true);
            } catch (Exception e) { creditPoster.setVisible(false); }
        } else creditPoster.setVisible(false);
        creditText.setText("<html><div style='width:330px'><b style='font-size:13pt'>Viewpoint style</b><br>"
                + "Cairn360's own first person, played the way Project Viewpoint plays: O, Shift+O and Insert+O for the camera, "
                + "Delete for its settings and looks. Inspired by Project Viewpoint, made by ellu and norkus; none of their code is used.<br>"
                + "<span style='color:#6FA8D0'>Project Viewpoint on the Steam Workshop \u203A</span></div></html>");
    }

    private boolean chooseViewpoint() {
        JFileChooser fc = new JFileChooser(viewpointPath() == null ? null : viewpointPath().toFile());
        fc.setDialogTitle("Choose your Viewpoint mod: its folder or Viewpoint.zip");
        fc.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Viewpoint folder or zip", "zip"));
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return false;
        Path p = fc.getSelectedFile().toPath();
        String why = Modes.whyNotViewpoint(p);
        if (why != null) { Look.message(frame, "That isn't Viewpoint", why, true); return false; }
        cfg.setProperty("viewpoint", p.toString());
        Paths.save(home, cfg);
        fillModes(Modes.VIEWPOINT);
        modeChanged();
        return true;
    }

    private void forgetViewpoint() {
        cfg.remove("viewpoint");
        Paths.save(home, cfg);
        fillModes(Modes.CAIRN);
        modeChanged();
        Look.message(frame, "Viewpoint forgotten", "It's gone from the list. Its Zomboid folder (saves, settings) is still in " + Modes.viewpointHome() + " if you want it again.", false);
    }
}
