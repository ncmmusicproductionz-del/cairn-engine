package cairn.render;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Local multiplayer: one player hosts on their PC, others on the same network (or with the port forwarded) join by
 * address. Each player sends where they are and what they're doing twenty times a second; the host passes it on to
 * everyone, so every player sees the others walk, run and fight, and chat goes to all. Zombies, loot and doors are
 * still each player's own: only the players themselves are shared for now.
 *
 * The protocol is lines of text over TCP:  P id name x z level yaw state  |  C id name text  |  H x z (the host's spot,
 * sent to a player when they join)  |  B id (that player left).
 */
final class Net {
    static final int PORT = 16380;

    /** Another player, as last heard. */
    static final class Remote {
        final int id; String name = "Player";
        float x, z, level, yaw, shownX, shownZ, shownYaw; int state; long heard; float t;
        Remote(int id) { this.id = id; }
    }

    static final Map<Integer, Remote> others = new ConcurrentHashMap<>();
    static volatile String status = "";
    static volatile boolean hosting, joined;
    static volatile float[] hostSpot;            // where the host stands, for a player who just joined
    private static ServerSocket server;
    private static final List<Peer> peers = new CopyOnWriteArrayList<>();
    private static Peer toHost;
    private static int nextId = 2;
    private static int myId = 1;
    private static float sendIn;

    private static final class Peer {
        final Socket s; final OutputStream out; int id;
        Peer(Socket s) throws Exception { this.s = s; this.out = s.getOutputStream(); s.setTcpNoDelay(true); }
        synchronized boolean send(String line) {
            try { out.write((line + "\n").getBytes(StandardCharsets.UTF_8)); out.flush(); return true; }
            catch (Exception e) { return false; }
        }
        void close() { try { s.close(); } catch (Exception ignored) { } }
    }

    static boolean active() { return hosting || joined; }

    /** Starts hosting on this PC. Returns what to tell the player. */
    static String host() {
        if (active()) return status;
        try {
            server = new ServerSocket(PORT);
            hosting = true; myId = 1;
            Thread t = new Thread(Net::acceptLoop, "net host");
            t.setDaemon(true); t.start();
            status = "Hosting on " + addresses() + "  (port " + PORT + ")";
        } catch (Exception e) {
            status = "Couldn't host: " + e.getMessage();
        }
        return status;
    }

    /** Joins a host by address (name or number, optionally :port). */
    static String join(String address) {
        if (active()) return status;
        String a = address.trim();
        int port = PORT;
        int colon = a.lastIndexOf(':');
        if (colon > 0) { try { port = Integer.parseInt(a.substring(colon + 1)); a = a.substring(0, colon); } catch (NumberFormatException ignored) { } }
        try {
            Socket s = new Socket();
            s.connect(new java.net.InetSocketAddress(a, port), 4000);
            toHost = new Peer(s);
            joined = true;
            toHost.send("HELLO " + clean(TestArea.character));
            Thread t = new Thread(() -> readLoop(toHost, false), "net join");
            t.setDaemon(true); t.start();
            status = "Joined " + a;
        } catch (Exception e) {
            status = "Couldn't join " + a + ": " + e.getMessage();
        }
        return status;
    }

    static void stop() {
        hosting = false; joined = false;
        for (Peer p : peers) p.close();
        peers.clear();
        if (toHost != null) toHost.close();
        toHost = null;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        server = null;
        others.clear();
        status = "";
    }

    private static void acceptLoop() {
        while (hosting && server != null) {
            try {
                Socket s = server.accept();
                Peer p = new Peer(s);
                p.id = nextId++;
                peers.add(p);
                p.send("ID " + p.id);
                p.send(String.format(Locale.ROOT, "H %.2f %.2f", TestArea.px, TestArea.pz));
                Thread t = new Thread(() -> readLoop(p, true), "net player " + p.id);
                t.setDaemon(true); t.start();
            } catch (Exception e) {
                if (hosting) status = "Host stopped: " + e.getMessage();
            }
        }
    }

    private static void readLoop(Peer p, boolean atHost) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.s.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.length() > 600) continue;
                if (atHost) {
                    if (line.startsWith("HELLO ")) {
                        String nm = clean(line.substring(6));
                        heard("C 0 Cairn " + nm + " joined.");
                        sendAll("C 0 Cairn " + nm + " joined.", null);
                        continue;
                    }
                    // a player's own lines carry their id, set here so nobody can speak for someone else
                    if (line.startsWith("P ") || line.startsWith("C ")) {
                        String[] f = line.split(" ", 3);
                        if (f.length < 3) continue;
                        String fixed = f[0] + " " + p.id + " " + f[2];
                        heard(fixed);
                        sendAll(fixed, p);
                    }
                } else {
                    if (line.startsWith("ID ")) { try { myId = Integer.parseInt(line.substring(3).trim()); } catch (NumberFormatException ignored) { } continue; }
                    heard(line);
                }
            }
        } catch (Exception ignored) {
        } finally {
            p.close();
            if (atHost) {
                peers.remove(p);
                Remote r = others.remove(p.id);
                String bye = "C 0 Cairn " + (r == null ? "A player" : r.name) + " left.";
                heard(bye);
                sendAll("B " + p.id, null);
                sendAll(bye, null);
            } else if (joined) {
                joined = false;
                others.clear();
                status = "Lost the connection to the host.";
                TestArea.chat.bad(status);
            }
        }
    }

    private static void sendAll(String line, Peer except) {
        for (Peer q : peers) if (q != except && !q.send(line)) { peers.remove(q); q.close(); }
    }

    /** A line from the network, for this player. */
    private static void heard(String line) {
        try {
            if (line.startsWith("P ")) {
                String[] f = line.split(" ");
                if (f.length < 9) return;
                int id = Integer.parseInt(f[1]);
                if (id == myId) return;
                Remote r = others.computeIfAbsent(id, Remote::new);
                r.name = f[2].replace('_', ' ');
                r.x = Float.parseFloat(f[3]); r.z = Float.parseFloat(f[4]); r.level = Float.parseFloat(f[5]);
                r.yaw = Float.parseFloat(f[6]); r.state = Integer.parseInt(f[7]);
                if (r.heard == 0) { r.shownX = r.x; r.shownZ = r.z; r.shownYaw = r.yaw; }
                r.heard = System.currentTimeMillis();
            } else if (line.startsWith("C ")) {
                String[] f = line.split(" ", 4);
                if (f.length < 4) return;
                TestArea.chat.say("<" + f[2].replace('_', ' ') + "> " + f[3]);
            } else if (line.startsWith("H ")) {
                String[] f = line.split(" ");
                hostSpot = new float[]{Float.parseFloat(f[1]), Float.parseFloat(f[2])};
            } else if (line.startsWith("B ")) {
                others.remove(Integer.parseInt(line.substring(2).trim()));
            }
        } catch (Exception ignored) { }
    }

    /** Every frame in the world: send where this player is, ease the others toward where they were last heard. */
    static void frame(float dt, float px, float pz, float level, float yaw, int state) {
        if (!active()) return;
        sendIn -= dt;
        if (sendIn <= 0f) {
            sendIn = 0.05f;
            String me = String.format(Locale.ROOT, "P %d %s %.3f %.3f %.2f %.3f %d x", myId, clean(TestArea.character), px, pz, level, yaw, state);
            if (hosting) sendAll(me, null);
            else if (toHost != null) toHost.send(me);
        }
        long now = System.currentTimeMillis();
        float k = 1f - (float) Math.exp(-dt * 12f);
        for (Remote r : others.values()) {
            if (now - r.heard > 5000) { others.remove(r.id); continue; }
            r.shownX += (r.x - r.shownX) * k;
            r.shownZ += (r.z - r.shownZ) * k;
            float d = (float) Math.atan2(Math.sin(r.yaw - r.shownYaw), Math.cos(r.yaw - r.shownYaw));
            r.shownYaw += d * k;
            r.t += dt;
        }
    }

    /** Chat typed by this player: to everyone. */
    static void chat(String text) {
        if (!active()) return;
        String line = "C " + myId + " " + clean(TestArea.character) + " " + text.replace('\n', ' ');
        if (hosting) sendAll(line, null);
        else if (toHost != null) toHost.send(line);
    }

    private static String clean(String s) { return (s == null || s.isBlank() ? "Player" : s.trim()).replace(' ', '_'); }

    /** This PC's addresses on the local network, for telling friends where to join. */
    static String addresses() {
        List<String> got = new ArrayList<>();
        try {
            for (NetworkInterface n : java.util.Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isVirtual()) continue;
                for (InetAddress a : java.util.Collections.list(n.getInetAddresses()))
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) got.add(a.getHostAddress());
            }
        } catch (Exception ignored) { }
        return got.isEmpty() ? "this PC" : String.join(" or ", got);
    }

    private Net() {}
}
