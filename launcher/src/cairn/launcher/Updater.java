package cairn.launcher;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;

/**
 * Updates for an installed Cairn360. An update source (a folder or a web address) holds manifest.txt (the version,
 * notes, and every file's fingerprint) and files/ (the files themselves). The launcher compares that list with the
 * one it was installed with, fetches only what changed, checks each file's fingerprint, and puts it in place. Its own
 * files (Cairn360.exe, app, runtime) are put in place just after it closes, and then it starts again.
 *
 * Publishing: Updater publish <payload folder> <update folder> <version|auto> <notes>.
 */
public final class Updater {
    static final String MANIFEST = "manifest.txt", INSTALLED = "installed.manifest";

    /** version, notes, and path -> {sha256, size}. Paths use forward slashes. */
    record Manifest(String version, String notes, Map<String, String[]> files) {
        static Manifest parse(String text) {
            String version = "0", notes = "";
            Map<String, String[]> files = new LinkedHashMap<>();
            for (String l : text.split("\\R")) {
                if (l.startsWith("version=")) version = l.substring(8).trim();
                else if (l.startsWith("notes=")) notes = l.substring(6).replace("\\n", "\n");
                else if (l.startsWith("file ")) {
                    String[] p = l.split(" ", 4);    // file <sha256> <size> <path>
                    if (p.length == 4) files.put(p[3], new String[]{p[1], p[2]});
                }
            }
            return new Manifest(version, notes, files);
        }
        String text() {
            StringBuilder b = new StringBuilder("version=").append(version).append('\n').append("notes=").append(notes.replace("\n", "\\n")).append('\n');
            for (var e : files.entrySet()) b.append("file ").append(e.getValue()[0]).append(' ').append(e.getValue()[1]).append(' ').append(e.getKey()).append('\n');
            return b.toString();
        }
    }

    /** What an update would do: the new version, its notes, the files to fetch and the files to remove. */
    record Plan(Manifest remote, List<String> fetch, List<String> remove, long bytes) {
        boolean any() { return !fetch.isEmpty() || !remove.isEmpty(); }
    }

    // ---------------------------------------------------------------- which files are the player's own (never touched)
    static boolean theirs(String rel) {
        return rel.startsWith("editor/saves/") || rel.startsWith("editor/builds/") || rel.startsWith("editor/mods/") || rel.startsWith("editor/shots/areahome/")
                || rel.equals("launcher.properties") || rel.equals("gamepath.txt") || rel.equals(INSTALLED) || rel.equals("update.properties")
                || rel.startsWith(".update/") || rel.equals("editor/shots/area.log");
    }
    /** The launcher's own files: they can't be replaced while it's running. */
    static boolean selfFile(String rel) {
        return rel.equals("Cairn360.exe") || rel.startsWith("app/") || rel.startsWith("runtime/");
    }

    // ---------------------------------------------------------------- where updates come from
    static String source(Path home) {
        Properties p = Paths.load(home);
        String s = p.getProperty("updateSource", "");
        if (s.isBlank()) {
            Properties u = new Properties();
            try (var in = Files.newInputStream(home.resolve("update.properties"))) { u.load(in); } catch (IOException ignored) { }
            s = u.getProperty("source", "");
        }
        return s.trim();
    }
    private static boolean web(String src) { return src.startsWith("http://") || src.startsWith("https://"); }
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build();

    static InputStream open(String src, String rel) throws IOException {
        if (web(src)) {
            String base = src.endsWith("/") ? src : src + "/";
            String enc = String.join("/", Arrays.stream(rel.split("/")).map(s -> java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20")).toList());
            try {
                HttpResponse<InputStream> r = HTTP.send(HttpRequest.newBuilder(URI.create(base + enc)).timeout(Duration.ofMinutes(5)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                if (r.statusCode() != 200) throw new IOException("the update server answered " + r.statusCode() + " for " + rel);
                return r.body();
            } catch (InterruptedException e) { throw new IOException("stopped"); }
        }
        return Files.newInputStream(Path.of(src).resolve(rel));
    }

    static Manifest installed(Path home) {
        try { return Manifest.parse(Files.readString(home.resolve(INSTALLED))); } catch (IOException e) { return new Manifest("0", "", new LinkedHashMap<>()); }
    }

    /** Looks for an update: null if there's no source or nothing new. */
    static Plan check(Path home) throws IOException {
        String src = source(home);
        if (src.isEmpty()) return null;
        Manifest remote;
        try (InputStream in = open(src, MANIFEST)) { remote = Manifest.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)); }
        Manifest local = installed(home);
        List<String> fetch = new ArrayList<>(), remove = new ArrayList<>();
        long bytes = 0;
        for (var e : remote.files().entrySet()) {
            String rel = e.getKey();
            if (theirs(rel)) continue;
            String[] have = local.files().get(rel);
            boolean missing = !Files.isRegularFile(home.resolve(rel));
            if (have == null || !have[0].equals(e.getValue()[0]) || missing) { fetch.add(rel); bytes += Long.parseLong(e.getValue()[1]); }
        }
        for (String rel : local.files().keySet()) if (!remote.files().containsKey(rel) && !theirs(rel)) remove.add(rel);
        Plan plan = new Plan(remote, fetch, remove, bytes);
        return plan.any() || !remote.version().equals(local.version()) ? plan : null;
    }

    interface Progress { void at(long done, long total, String name); }

    /** Fetches and puts the update in place. True if the launcher must restart to finish (its own files changed). */
    static boolean apply(Path home, Plan plan, Progress pr) throws Exception {
        String src = source(home);
        Path stage = home.resolve(".update/files");
        deleteTree(home.resolve(".update"));
        Files.createDirectories(stage);
        long done = 0;
        // 1. fetch everything first, checking each file: nothing changes until the whole update is here and sound
        for (String rel : plan.fetch()) {
            String[] want = plan.remote().files().get(rel);
            Path to = stage.resolve(rel);
            Files.createDirectories(to.getParent());
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = open(src, "files/" + rel); var out = Files.newOutputStream(to)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) { out.write(buf, 0, n); md.update(buf, 0, n); done += n; pr.at(done, plan.bytes(), rel); }
            }
            if (!HexFormat.of().formatHex(md.digest()).equals(want[0])) throw new IOException("a downloaded file didn't match its fingerprint: " + rel + ". Nothing was changed; try again.");
        }
        // 2. put it in place; the launcher's own files wait for it to close
        boolean self = false;
        for (String rel : plan.fetch()) {
            if (selfFile(rel)) { self = true; continue; }
            Path to = home.resolve(rel);
            Files.createDirectories(to.getParent());
            Files.move(stage.resolve(rel), to, StandardCopyOption.REPLACE_EXISTING);
        }
        for (String rel : plan.remove()) if (!selfFile(rel)) Files.deleteIfExists(home.resolve(rel));
        Files.writeString(home.resolve(INSTALLED), plan.remote().text());
        if (self) writeFinisher(home, plan);
        else deleteTree(home.resolve(".update"));
        return self;
    }

    /** A small script that waits for the launcher to close, puts its new files in place and starts it again. */
    private static void writeFinisher(Path home, Plan plan) throws IOException {
        long pid = ProcessHandle.current().pid();
        StringBuilder ps = new StringBuilder();
        ps.append("$ErrorActionPreference='SilentlyContinue'\n");
        ps.append("$h='").append(home.toString().replace("'", "''")).append("'\n");
        ps.append("Wait-Process -Id ").append(pid).append(" -Timeout 60\n");
        ps.append("Start-Sleep -Milliseconds 400\n");
        for (String rel : plan.remove()) if (selfFile(rel)) ps.append("Remove-Item -LiteralPath (Join-Path $h '").append(rel.replace("'", "''")).append("') -Force\n");
        ps.append("robocopy (Join-Path $h '.update\\files') $h /E /MOVE /R:20 /W:1 /NFL /NDL /NJH /NJS /NP | Out-Null\n");
        ps.append("Remove-Item -LiteralPath (Join-Path $h '.update') -Recurse -Force\n");
        ps.append("Start-Process -FilePath (Join-Path $h 'Cairn360.exe') -WorkingDirectory $h\n");
        Files.writeString(home.resolve(".update/finish.ps1"), ps.toString());
    }
    static void runFinisher(Path home) throws IOException {
        new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", home.resolve(".update/finish.ps1").toString())
                .directory(home.toFile()).start();
    }

    static void deleteTree(Path p) {
        if (!Files.exists(p)) return;
        try (var st = Files.walk(p)) { st.sorted(Comparator.reverseOrder()).forEach(f -> { try { Files.delete(f); } catch (IOException ignored) { } }); } catch (IOException ignored) { }
    }

    // ---------------------------------------------------------------- making manifests and publishing
    static String sha(Path f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(f)) { byte[] buf = new byte[1 << 16]; for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n); }
        return HexFormat.of().formatHex(md.digest());
    }
    static Manifest scan(Path root, String version, String notes) throws Exception {
        Map<String, String[]> files = new TreeMap<>();
        try (var st = Files.walk(root)) {
            for (Path f : st.filter(Files::isRegularFile).toList()) {
                String rel = root.relativize(f).toString().replace('\\', '/');
                if (theirs(rel)) continue;
                files.put(rel, new String[]{sha(f), String.valueOf(Files.size(f))});
            }
        }
        return new Manifest(version, notes, files);
    }
    static String nextVersion(String v) {
        String[] p = v.split("\\.");
        try { p[p.length - 1] = String.valueOf(Integer.parseInt(p[p.length - 1]) + 1); return String.join(".", p); } catch (Exception e) { return v + ".1"; }
    }

    /** manifest <payload> <version>: the list an install starts with. publish <payload> <updates> <version|auto> <notes>. */
    public static void main(String[] a) throws Exception {
        if (a.length >= 3 && a[0].equals("manifest")) {
            Path payload = Path.of(a[1]);
            Manifest m = scan(payload, a[2], a.length > 3 ? a[3] : "");
            Files.writeString(payload.resolve(INSTALLED), m.text());
            System.out.println("manifest: " + m.files().size() + " files, version " + a[2]);
            return;
        }
        if (a.length >= 4 && a[0].equals("publish")) {
            Path payload = Path.of(a[1]), out = Path.of(a[2]);
            Files.createDirectories(out.resolve("files"));
            Manifest old = Files.isRegularFile(out.resolve(MANIFEST)) ? Manifest.parse(Files.readString(out.resolve(MANIFEST))) : new Manifest("1.0", "", Map.of());
            String version = a[3].equals("auto") ? nextVersion(old.version()) : a[3];
            Manifest m = scan(payload, version, a.length > 4 ? a[4] : "");
            int copied = 0; long bytes = 0;
            for (var e : m.files().entrySet()) {
                String[] was = old.files().get(e.getKey());
                Path to = out.resolve("files").resolve(e.getKey());
                if (was != null && was[0].equals(e.getValue()[0]) && Files.isRegularFile(to)) continue;
                Files.createDirectories(to.getParent());
                Files.copy(payload.resolve(e.getKey()), to, StandardCopyOption.REPLACE_EXISTING);
                copied++; bytes += Long.parseLong(e.getValue()[1]);
            }
            for (String rel : old.files().keySet()) if (!m.files().containsKey(rel)) Files.deleteIfExists(out.resolve("files").resolve(rel));
            Files.writeString(out.resolve(MANIFEST), m.text());
            // the install the installer hands out starts at this version too
            Files.writeString(payload.resolve(INSTALLED), m.text());
            System.out.printf("published %s: %d files changed (%s) of %d%n", version, copied, Paths.size(bytes), m.files().size());
            return;
        }
        if (a.length >= 2 && a[0].equals("apply")) {     // for checks: update an install with no windows
            Path home = Path.of(a[1]);
            Plan p = check(home);
            if (p == null) { System.out.println("up to date: " + installed(home).version()); return; }
            System.out.printf("update %s -> %s: fetch %d (%s), remove %d%n", installed(home).version(), p.remote().version(), p.fetch().size(), Paths.size(p.bytes()), p.remove().size());
            boolean restart = apply(home, p, (d, t, n) -> { });
            System.out.println("applied; now " + installed(home).version() + (restart ? "; launcher files wait in .update for a restart" : ""));
            return;
        }
        System.out.println("Updater manifest <payload> <version>  |  publish <payload> <updates folder> <version|auto> <notes>  |  apply <install>");
    }
}
