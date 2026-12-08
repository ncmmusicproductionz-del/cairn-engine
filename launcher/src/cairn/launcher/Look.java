package cairn.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.Random;

/** Cairn360's look for the launcher and the installer: dark slate, warm copper, soft edges. All drawn here; no art files. */
final class Look {
    private Look() {}

    static final Color BG = new Color(0x14, 0x15, 0x18), PANEL = new Color(0x1C, 0x1D, 0x22, 236), PANEL_SOLID = new Color(0x1C, 0x1D, 0x22),
            EDGE = new Color(255, 255, 255, 26), TEXT = new Color(0xEE, 0xEA, 0xE4), DIM = new Color(0xA9, 0xA4, 0x9C), FAINT = new Color(0x6F, 0x6B, 0x66),
            COPPER = new Color(0xE0, 0x8A, 0x52), COPPER_HI = new Color(0xF0, 0xA0, 0x68), COPPER_LO = new Color(0xB5, 0x66, 0x38),
            GOOD = new Color(0x7F, 0xC4, 0x7A), BAD = new Color(0xE0, 0x6A, 0x5A), FIELD = new Color(0x26, 0x27, 0x2D);

    static Font font(int style, float size) {
        for (String n : new String[]{"Segoe UI", "Dialog"}) {
            Font f = new Font(n, style, Math.round(size));
            if (f.getFamily().equals(n) || n.equals("Dialog")) return f.deriveFont(style, size);
        }
        return new Font("Dialog", style, Math.round(size));
    }

    static void init() {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        try { UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName()); } catch (Exception ignored) { }
        UIManager.put("ToolTip.background", PANEL_SOLID);
        UIManager.put("ToolTip.foreground", TEXT);
        UIManager.put("ToolTip.border", BorderFactory.createLineBorder(EDGE));
        UIManager.put("ScrollBar.thumb", new Color(255, 255, 255, 40));
        UIManager.put("PopupMenu.border", BorderFactory.createLineBorder(new Color(0x34, 0x35, 0x3B)));
        UIManager.put("PopupMenu.background", PANEL_SOLID);
        UIManager.put("ProgressBar.selectionForeground", TEXT);
    }

    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g2;
    }

    // ---------------------------------------------------------------- the backdrop: dusk over contour lines, a cairn on the hill
    private static BufferedImage backdrop;
    private static int bw, bh;
    static void paintBackdrop(Graphics g, int w, int h) {
        if (backdrop == null || bw != w || bh != h) { backdrop = makeBackdrop(w, h); bw = w; bh = h; }
        g.drawImage(backdrop, 0, 0, null);
    }
    private static BufferedImage makeBackdrop(int w, int h) {
        BufferedImage img = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = smooth(img.getGraphics());
        g.setPaint(new GradientPaint(0, 0, new Color(0x1E, 0x1A, 0x1C), 0, h, new Color(0x0E, 0x0F, 0x12)));
        g.fillRect(0, 0, w, h);
        // a low warm glow on the horizon
        RadialGradientPaint glow = new RadialGradientPaint(new Point(w * 3 / 4, h * 2 / 3), Math.max(w, h) * 0.7f,
                new float[]{0f, 1f}, new Color[]{new Color(0xE0, 0x8A, 0x52, 46), new Color(0, 0, 0, 0)});
        g.setPaint(glow);
        g.fillRect(0, 0, w, h);
        // contour lines: rolling hills, like a survey map
        Random r = new Random(360);
        g.setStroke(new BasicStroke(1.1f));
        for (int k = 0; k < 26; k++) {
            float base = h * 0.28f + k * h * 0.032f;
            Path2D p = new Path2D.Float();
            float a = r.nextFloat() * 6f, b = r.nextFloat() * 6f;
            for (int x = -10; x <= w + 10; x += 8) {
                float y = base + (float) (Math.sin(x * 0.006 + a) * 22 + Math.sin(x * 0.017 + b) * 9 + Math.sin(x * 0.0023 + k) * 30);
                if (x == -10) p.moveTo(x, y); else p.lineTo(x, y);
            }
            int alpha = 10 + (k % 5 == 0 ? 14 : 0);
            g.setColor(k % 5 == 0 ? new Color(0xE0, 0x8A, 0x52, alpha) : new Color(255, 255, 255, alpha));
            g.draw(p);
        }
        // a vignette
        RadialGradientPaint v = new RadialGradientPaint(new Point(w / 2, h / 2), Math.max(w, h) * 0.75f,
                new float[]{0.55f, 1f}, new Color[]{new Color(0, 0, 0, 0), new Color(0, 0, 0, 150)});
        g.setPaint(v);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }

    /** The Cairn360 mark: a stack of stones, the top one copper. */
    static void paintMark(Graphics2D g, float x, float y, float s) {
        float[][] stones = {{0.5f, 0.86f, 0.46f, 0.15f}, {0.47f, 0.69f, 0.38f, 0.14f}, {0.53f, 0.53f, 0.3f, 0.13f}, {0.49f, 0.38f, 0.22f, 0.12f}};
        for (int i = 0; i < stones.length; i++) {
            float[] st = stones[i];
            float cw = st[2] * s, ch = st[3] * s;
            Shape stone = new RoundRectangle2D.Float(x + st[0] * s - cw / 2, y + st[1] * s - ch / 2, cw, ch, ch, ch);
            g.setColor(i == stones.length - 1 ? COPPER : new Color(0xC9, 0xC2, 0xB8, 235 - i * 18));
            g.fill(stone);
        }
    }
    /** "CAIRN360" in the house style: white CAIRN, copper 360. */
    static void paintWordmark(Graphics2D g, int x, int y, float size) {
        g.setFont(font(Font.BOLD, size));
        g.setColor(TEXT);
        g.drawString("CAIRN", x, y);
        int w = g.getFontMetrics().stringWidth("CAIRN");
        g.setColor(COPPER);
        g.drawString("360", x + w + Math.round(size * 0.06f), y);
    }

    static BufferedImage icon(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = smooth(img.getGraphics());
        g.setColor(BG);
        g.fill(new RoundRectangle2D.Float(0, 0, size, size, size * 0.24f, size * 0.24f));
        paintMark(g, 0, 0, size);
        g.dispose();
        return img;
    }

    // ---------------------------------------------------------------- parts
    /** A panel with soft rounded corners and a hairline edge, slightly see-through over the backdrop. */
    static class Card extends JPanel {
        Card() { setOpaque(false); setBorder(new EmptyBorder(18, 20, 18, 20)); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g.create());
            Shape s = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1, getHeight() - 1, 16, 16);
            g2.setColor(PANEL); g2.fill(s);
            g2.setColor(EDGE); g2.draw(s);
            g2.dispose();
        }
    }

    /** A button: copper when it's the main thing to do, quiet otherwise. */
    /** A small downward chevron, drawn (fonts don't all have the arrow characters). */
    static void chevron(Graphics2D g, float cx, float cy, Color c) {
        g.setColor(c);
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new java.awt.geom.Line2D.Float(cx - 5, cy - 2.5f, cx, cy + 2.5f));
        g.draw(new java.awt.geom.Line2D.Float(cx, cy + 2.5f, cx + 5, cy - 2.5f));
    }
    static class Button extends JButton {
        final boolean primary;
        boolean arrow;
        private boolean hover, down;
        Button(String text, boolean primary) {
            super(text);
            this.primary = primary;
            setFont(font(Font.BOLD, primary ? 20f : 14f));
            setForeground(primary ? new Color(0x1A, 0x12, 0x0D) : TEXT);
            setContentAreaFilled(false); setBorderPainted(false); setFocusPainted(false); setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(primary ? 14 : 9, primary ? 34 : 16, primary ? 14 : 9, primary ? 34 : 16));
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; down = false; repaint(); }
                @Override public void mousePressed(MouseEvent e) { down = true; repaint(); }
                @Override public void mouseReleased(MouseEvent e) { down = false; repaint(); }
            });
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g.create());
            int w = getWidth(), h = getHeight();
            Shape s = new RoundRectangle2D.Float(0, 0, w - 1, h - 1, 10, 10);
            boolean on = isEnabled();
            if (primary) {
                Color top = !on ? new Color(0x5A, 0x48, 0x3E) : down ? COPPER_LO : hover ? COPPER_HI : COPPER;
                Color bottom = !on ? new Color(0x4A, 0x3B, 0x33) : down ? COPPER_LO.darker() : COPPER_LO;
                g2.setPaint(new GradientPaint(0, 0, top, 0, h, bottom));
                g2.fill(s);
                g2.setColor(new Color(255, 255, 255, on ? 70 : 20));
                g2.drawLine(8, 1, w - 9, 1);
            } else {
                g2.setColor(down ? new Color(255, 255, 255, 30) : hover ? new Color(255, 255, 255, 22) : new Color(255, 255, 255, 12));
                g2.fill(s);
                g2.setColor(hover ? new Color(0xE0, 0x8A, 0x52, 160) : EDGE);
                g2.draw(s);
            }
            g2.dispose();
            setForeground(primary ? (on ? new Color(0x1A, 0x12, 0x0D) : new Color(0x9A, 0x90, 0x88)) : (on ? TEXT : FAINT));
            super.paintComponent(g);
            if (arrow) { Graphics2D g3 = smooth(g.create()); chevron(g3, getWidth() - 18, getHeight() / 2f, DIM); g3.dispose(); }
        }
    }

    static JLabel label(String text, float size, int style, Color c) {
        JLabel l = new JLabel(text);
        l.setFont(font(style, size));
        l.setForeground(c);
        return l;
    }

    /** A text field in the dark style. */
    static JTextField field(String text) {
        JTextField f = new JTextField(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g.create());
                g2.setColor(FIELD);
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8));
                g2.setColor(hasFocus() ? new Color(0xE0, 0x8A, 0x52, 170) : EDGE);
                g2.draw(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8));
                g2.dispose();
                super.paintComponent(g);
                Object hint = getClientProperty("hint");
                if (hint != null && getText().isEmpty() && !hasFocus()) {
                    Graphics2D g3 = smooth(g.create());
                    g3.setColor(FAINT); g3.setFont(getFont());
                    g3.drawString(hint.toString(), getInsets().left, getHeight() / 2 + g3.getFontMetrics().getAscent() / 2 - 2);
                    g3.dispose();
                }
            }
        };
        f.setOpaque(false);
        f.setForeground(TEXT);
        f.setCaretColor(COPPER);
        f.setSelectionColor(new Color(0xE0, 0x8A, 0x52, 120));
        f.setFont(font(Font.PLAIN, 14f));
        f.setBorder(new EmptyBorder(8, 10, 8, 10));
        return f;
    }

    /** A thin copper progress bar. */
    static class Progress extends JComponent {
        double value;
        Progress() { setPreferredSize(new Dimension(100, 10)); }
        void set(double v) { value = Math.max(0, Math.min(1, v)); repaint(); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g.create());
            int w = getWidth(), h = getHeight();
            g2.setColor(FIELD);
            g2.fill(new RoundRectangle2D.Float(0, 0, w, h, h, h));
            g2.setPaint(new GradientPaint(0, 0, COPPER_HI, 0, h, COPPER_LO));
            g2.fill(new RoundRectangle2D.Float(0, 0, (float) (w * value), h, h, h));
            g2.dispose();
        }
    }

    static JScrollPane scroll(Component c) {
        JScrollPane sp = new JScrollPane(c);
        sp.setOpaque(false); sp.getViewport().setOpaque(false);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getVerticalScrollBar().setUnitIncrement(14);
        sp.getVerticalScrollBar().setPreferredSize(new Dimension(8, 8));
        sp.getVerticalScrollBar().setOpaque(false);
        sp.getVerticalScrollBar().setUI(new javax.swing.plaf.basic.BasicScrollBarUI() {
            @Override protected void configureScrollBarColors() { thumbColor = new Color(255, 255, 255, 46); trackColor = new Color(0, 0, 0, 0); }
            @Override protected JButton createDecreaseButton(int o) { JButton b = new JButton(); b.setPreferredSize(new Dimension(0, 0)); return b; }
            @Override protected JButton createIncreaseButton(int o) { JButton b = new JButton(); b.setPreferredSize(new Dimension(0, 0)); return b; }
            @Override protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
                Graphics2D g2 = smooth(g.create()); g2.setColor(thumbColor); g2.fillRoundRect(r.x + 1, r.y, r.width - 2, r.height, 6, 6); g2.dispose();
            }
            @Override protected void paintTrack(Graphics g, JComponent c, Rectangle r) { }
        });
        return sp;
    }

    /** A borderless window you can drag by its top, with its own close and minimise buttons. */
    static JFrame frame(String title, int w, int h) {
        JFrame f = new JFrame(title);
        f.setUndecorated(true);
        f.setSize(w, h);
        f.setLocationRelativeTo(null);
        f.setIconImages(java.util.List.of(icon(16), icon(32), icon(48), icon(256)));
        f.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        try { f.setShape(new RoundRectangle2D.Double(0, 0, w, h, 14, 14)); } catch (Exception ignored) { }
        return f;
    }
    /** The strip across the top: the wordmark, a subtitle, minimise and close; drags the window. */
    static JComponent titleBar(JFrame f, String subtitle) {
        JPanel bar = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g.create());
                paintMark(g2, 18, 6, 42);
                paintWordmark(g2, 66, 37, 24f);
                g2.setFont(font(Font.PLAIN, 13f));
                g2.setColor(DIM);
                g2.drawString(subtitle, 66 + g2.getFontMetrics(font(Font.BOLD, 24f)).stringWidth("CAIRN360") + 16, 36);
                g2.dispose();
            }
        };
        bar.setOpaque(false);
        bar.setPreferredSize(new Dimension(10, 54));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 12));
        right.setOpaque(false);
        right.add(windowButton("–", () -> f.setState(Frame.ICONIFIED)));
        right.add(windowButton("✕", () -> f.dispatchEvent(new java.awt.event.WindowEvent(f, java.awt.event.WindowEvent.WINDOW_CLOSING))));
        bar.add(right, BorderLayout.EAST);
        Point[] grab = new Point[1];
        bar.addMouseListener(new MouseAdapter() { @Override public void mousePressed(MouseEvent e) { grab[0] = e.getPoint(); } });
        bar.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseDragged(MouseEvent e) { if (grab[0] != null) { Point p = f.getLocation(); f.setLocation(p.x + e.getX() - grab[0].x, p.y + e.getY() - grab[0].y); } }
        });
        return bar;
    }
    private static JButton windowButton(String text, Runnable act) {
        JButton b = new JButton(text) {
            boolean hover;
            { addMouseListener(new MouseAdapter() { @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); } @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); } }); }
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g.create());
                boolean close = text.equals("✕");
                if (hover) { g2.setColor(close ? new Color(0xC4, 0x45, 0x3A) : new Color(255, 255, 255, 28)); g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8); }
                g2.setColor(hover ? TEXT : DIM);
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                if (close) { g2.draw(new java.awt.geom.Line2D.Float(cx - 5, cy - 5, cx + 5, cy + 5)); g2.draw(new java.awt.geom.Line2D.Float(cx + 5, cy - 5, cx - 5, cy + 5)); }
                else g2.draw(new java.awt.geom.Line2D.Float(cx - 6, cy + 1, cx + 6, cy + 1));
                g2.dispose();
            }
        };
        b.setFont(font(Font.PLAIN, 14f));
        b.setForeground(DIM);
        b.setContentAreaFilled(false); b.setBorderPainted(false); b.setFocusPainted(false);
        b.setPreferredSize(new Dimension(38, 30));
        b.addActionListener(e -> act.run());
        return b;
    }

    /** A window's whole background: the backdrop. */
    static class Backdrop extends JPanel {
        Backdrop(LayoutManager lm) { super(lm); setOpaque(true); }
        @Override protected void paintComponent(Graphics g) { paintBackdrop(g, getWidth(), getHeight()); }
    }

    /** -Dcairn.snapshot=file.png: the window drawn into a picture without showing it (for checking the look). */
    static boolean snapshot(JFrame f, String file) {
        if (file == null) return false;
        try {
            f.addNotify(); f.validate();
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(f.getWidth(), f.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            f.getContentPane().paint(g);
            g.dispose();
            javax.imageio.ImageIO.write(img, "png", new java.io.File(file));
        } catch (Exception e) { System.out.println("snapshot: " + e); }
        return true;
    }

    /** A small message box in the same style. */
    static void message(Component owner, String title, String text, boolean bad) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(owner), title, Dialog.ModalityType.APPLICATION_MODAL);
        d.setUndecorated(true);
        JPanel p = new JPanel(new BorderLayout(0, 14)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g.create());
                g2.setColor(PANEL_SOLID); g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(bad ? BAD : COPPER); g2.fillRect(0, 0, getWidth(), 3);
                g2.dispose();
            }
        };
        p.setBorder(new EmptyBorder(20, 24, 18, 24));
        p.add(label(title, 18f, Font.BOLD, TEXT), BorderLayout.NORTH);
        JTextArea t = new JTextArea(text);
        t.setLineWrap(true); t.setWrapStyleWord(true); t.setEditable(false); t.setOpaque(false);
        t.setForeground(DIM); t.setFont(font(Font.PLAIN, 14f));
        t.setColumns(34);
        p.add(t, BorderLayout.CENTER);
        Button ok = new Button("OK", false);
        ok.addActionListener(e -> d.dispose());
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0)); south.setOpaque(false); south.add(ok);
        p.add(south, BorderLayout.SOUTH);
        d.setContentPane(p);
        d.pack();
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
    }
}
