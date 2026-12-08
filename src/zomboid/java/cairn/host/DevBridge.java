package cairn.host;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Developer bridge (test runs only): a tiny HTTP server on 127.0.0.1 so tools (the pz-dev MCP server) can
 * drive the running game. OFF unless the game was started with -Dcairn.devbridge=1 (the test runner does
 * that); never in a normal Steam start. Every request needs the token written to Zomboid/cairn/devbridge.txt
 * (with the port). Requests:
 *   POST /lua      body = Lua code; it runs on the game's main thread (CairnDev.lua) and the reply is its result
 *   GET  /status   is the bridge up, is a game loaded, frames
 * Lua does the work, so everything the game's Lua can do is available, and nothing runs off the main thread.
 */
public final class DevBridge {
    private DevBridge() { }

    private static HttpServer server;
    private static String token;
    private static final AtomicLong ids = new AtomicLong();
    /** Waiting requests: id -> code (taken by CairnDev.lua each tick). */
    private static final ConcurrentLinkedQueue<long[]> queue = new ConcurrentLinkedQueue<>();
    private static final Map<Long, String> code = new ConcurrentHashMap<>();
    private static final Map<Long, String> replies = new ConcurrentHashMap<>();
    private static final Map<Long, CountDownLatch> waits = new ConcurrentHashMap<>();

    public static boolean wanted() { return "1".equals(System.getProperty("cairn.devbridge")); }

    /** Starts the bridge once, when the game was launched for testing. */
    public static synchronized void start() {
        if (server != null || !wanted()) return;
        try {
            byte[] b = new byte[18];
            new SecureRandom().nextBytes(b);
            token = java.util.HexFormat.of().formatHex(b);
            int port = Integer.getInteger("cairn.devbridge.port", 8377);
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
            server.createContext("/status", ex -> handle(ex, false));
            server.createContext("/lua", ex -> handle(ex, true));
            server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "cairn-devbridge");
                t.setDaemon(true);
                return t;
            }));
            server.start();
            String base = zombie.ZomboidFileSystem.instance.getCacheDir();
            File f = new File(base, "cairn" + File.separator + "devbridge.txt");
            f.getParentFile().mkdirs();
            Files.writeString(f.toPath(), "port=" + port + "\ntoken=" + token + "\n");
            CairnHost.log("dev bridge on 127.0.0.1:" + port + " (test runs only; token in " + f + ")");
        } catch (Throwable t) {
            CairnHost.log("dev bridge could not start: " + t);
            server = null;
        }
    }

    private static void handle(HttpExchange ex, boolean lua) throws IOException {
        try {
            if (!token.equals(ex.getRequestHeaders().getFirst("X-Cairn-Token"))) { reply(ex, 403, "bad token"); return; }
            if (!lua) {
                boolean inGame = zombie.characters.IsoPlayer.getInstance() != null;
                reply(ex, 200, "bridge up; game loaded: " + inGame + "; waiting: " + queue.size());
                return;
            }
            String body;
            try (InputStream in = ex.getRequestBody()) { body = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
            long id = ids.incrementAndGet();
            CountDownLatch done = new CountDownLatch(1);
            waits.put(id, done);
            code.put(id, body);
            queue.add(new long[]{id});
            if (!done.await(20, TimeUnit.SECONDS)) {
                waits.remove(id); code.remove(id);
                reply(ex, 504, "no answer in 20 s (is the game paused on a menu, or not loaded?)");
                return;
            }
            String r = replies.remove(id);
            reply(ex, 200, r == null ? "" : r);
        } catch (Throwable t) {
            reply(ex, 500, String.valueOf(t));
        }
    }

    private static void reply(HttpExchange ex, int status, String text) throws IOException {
        byte[] out = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(status, out.length);
        try (OutputStream o = ex.getResponseBody()) { o.write(out); }
    }

    /** Lua (CairnDev.lua, main thread): the next request as "id\ncode", or "" when none. */
    public static String next() {
        long[] n = queue.poll();
        if (n == null) return "";
        String c = code.remove(n[0]);
        return c == null ? "" : n[0] + "\n" + c;
    }

    /** Lua: the answer to request id. */
    public static void reply(long id, String text) {
        replies.put(id, text == null ? "" : text);
        CountDownLatch l = waits.remove(id);
        if (l != null) l.countDown();
    }
}
