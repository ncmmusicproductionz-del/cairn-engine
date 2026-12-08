package cairn.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The developer build's console: runs Dev.bat (build, test, publish) and shows what it says as it goes. */
final class DevConsole {
    private DevConsole() {}

    static void run(JFrame owner, Path home, String title, Runnable after, String... args) {
        JDialog d = new JDialog(owner, title, Dialog.ModalityType.MODELESS);
        d.setUndecorated(true);
        JPanel p = new JPanel(new BorderLayout(0, 12)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                g2.setColor(Look.PANEL_SOLID); g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(Look.COPPER); g2.fillRect(0, 0, getWidth(), 3);
                g2.dispose();
            }
        };
        p.setBorder(new EmptyBorder(18, 22, 16, 22));
        JLabel head = Look.label(title, 18f, Font.BOLD, Look.TEXT);
        p.add(head, BorderLayout.NORTH);
        JTextArea out = new JTextArea(18, 76);
        out.setEditable(false);
        out.setBackground(new Color(0x10, 0x11, 0x14));
        out.setForeground(new Color(0xC9, 0xC4, 0xBC));
        out.setFont(new Font("Consolas", Font.PLAIN, 13));
        out.setBorder(new EmptyBorder(8, 10, 8, 10));
        JScrollPane sp = Look.scroll(out);
        sp.getViewport().setOpaque(true);
        sp.getViewport().setBackground(out.getBackground());
        p.add(sp, BorderLayout.CENTER);
        Look.Button close = new Look.Button("Working...", false);
        close.setEnabled(false);
        close.addActionListener(e -> d.dispose());
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0)); south.setOpaque(false); south.add(close);
        p.add(south, BorderLayout.SOUTH);
        d.setContentPane(p);
        d.pack();
        d.setLocationRelativeTo(owner);
        d.setVisible(true);

        List<String> cmd = new ArrayList<>(List.of("cmd", "/c", home.resolve("Dev.bat").toString()));
        cmd.addAll(List.of(args));
        new Thread(() -> {
            int code;
            try {
                Process pr = new ProcessBuilder(cmd).directory(home.toFile()).redirectErrorStream(true).start();
                try (var r = new java.io.BufferedReader(new java.io.InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; (line = r.readLine()) != null; ) {
                        String l = line;
                        SwingUtilities.invokeLater(() -> { out.append(l + "\n"); out.setCaretPosition(out.getDocument().getLength()); });
                    }
                }
                code = pr.waitFor();
            } catch (Exception e) {
                code = -1;
                String m = e.toString();
                SwingUtilities.invokeLater(() -> out.append(m + "\n"));
            }
            int c = code;
            SwingUtilities.invokeLater(() -> {
                head.setText(title + (c == 0 ? "  ·  done" : "  ·  stopped with an error"));
                head.setForeground(c == 0 ? Look.GOOD : Look.BAD);
                close.setText("Close"); close.setEnabled(true);
                if (c == 0 && after != null) after.run();
            });
        }, "cairn dev").start();
    }

    /** Asks what changed, then publishes the working build as an update. */
    static void publish(JFrame owner, Path home, Runnable after) {
        JDialog d = new JDialog(owner, "Publish an update", Dialog.ModalityType.APPLICATION_MODAL);
        d.setUndecorated(true);
        JPanel p = new JPanel(new BorderLayout(0, 12)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = Look.smooth(g.create());
                g2.setColor(Look.PANEL_SOLID); g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(Look.COPPER); g2.fillRect(0, 0, getWidth(), 3);
                g2.dispose();
            }
        };
        p.setBorder(new EmptyBorder(20, 24, 18, 24));
        p.add(Look.label("Publish an update", 20f, Font.BOLD, Look.TEXT), BorderLayout.NORTH);
        JPanel mid = new JPanel();
        mid.setOpaque(false);
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
        JLabel l1 = Look.label("<html><div style='width:460px'>Builds the working copy and sends it to every installed launcher. Players see your note above their news, then fetch only the files that changed. Edit launcher\\news.txt first to change their news panel.</div></html>", 13.5f, Font.PLAIN, Look.DIM);
        l1.setAlignmentX(0); mid.add(l1);
        mid.add(Box.createVerticalStrut(14));
        JLabel l2 = Look.label("WHAT CHANGED", 11f, Font.BOLD, Look.FAINT); l2.setAlignmentX(0); mid.add(l2);
        mid.add(Box.createVerticalStrut(4));
        JTextField notes = Look.field("");
        notes.putClientProperty("hint", "e.g. Hills: smoother jumps; A-Life helicopters land");
        notes.setAlignmentX(0); notes.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        mid.add(notes);
        mid.add(Box.createVerticalStrut(10));
        JLabel l3 = Look.label("VERSION (blank: the next one)", 11f, Font.BOLD, Look.FAINT); l3.setAlignmentX(0); mid.add(l3);
        mid.add(Box.createVerticalStrut(4));
        JTextField ver = Look.field("");
        ver.setAlignmentX(0); ver.setMaximumSize(new Dimension(160, 40));
        mid.add(ver);
        p.add(mid, BorderLayout.CENTER);
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        south.setOpaque(false);
        Look.Button cancel = new Look.Button("Cancel", false);
        cancel.addActionListener(e -> d.dispose());
        Look.Button go = new Look.Button("Publish", true);
        go.setFont(Look.font(Font.BOLD, 15f));
        go.addActionListener(e -> {
            String n = notes.getText().trim();
            if (n.isEmpty()) { notes.requestFocus(); return; }
            d.dispose();
            String v = ver.getText().trim();
            if (v.isEmpty()) run(owner, home, "Publishing an update", after, "publish", n);
            else run(owner, home, "Publishing version " + v, after, "publish", n, v);
        });
        south.add(cancel); south.add(go);
        p.add(south, BorderLayout.SOUTH);
        d.setContentPane(p);
        d.pack();
        d.setSize(Math.max(560, d.getWidth()), d.getHeight());
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
    }
}
