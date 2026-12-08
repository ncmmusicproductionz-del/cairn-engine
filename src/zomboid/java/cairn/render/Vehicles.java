package cairn.render;

import static org.lwjgl.opengl.GL33.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Matrix4f;

/** Parked cars from the map's own parking stalls, built from the game's vehicle scripts. Driving is Cairn's own simple model. */
final class Vehicles {
    static final String[] WANTED = {"CarNormal", "SmallCar", "SmallCar02", "CarStationWagon", "ModernCar", "ModernCar02", "SUV", "OffRoad", "PickUpTruck", "PickUpVan", "Van", "CarTaxi", "SportsCar", "CarLuxury", "StepVan"};
    static final float[][] PAINT = {{0.55f, 0.1f, 0.08f}, {0.12f, 0.2f, 0.45f}, {0.7f, 0.7f, 0.68f}, {0.12f, 0.12f, 0.13f}, {0.2f, 0.32f, 0.2f}, {0.62f, 0.52f, 0.3f}};

    /** One model a mod vehicle's part shows (a rotor, a door, glass, an armour plate): where it sits in the vehicle. */
    static final class PartModel {
        String part, model; Characters.Mesh mesh; int tex; float scale = 1f; boolean glass;
        float[] off = new float[3], rot = new float[3];
    }
    static final class Kind {
        /** Its parts' models; the parts whose models start hidden (setAllModelsVisible = false); each part's Lua init. */
        final List<PartModel> partModels = new ArrayList<>();
        final Set<String> hiddenParts = new HashSet<>();
        final Map<String, String> partInit = new java.util.LinkedHashMap<>();
        /** No engine to drive it on the road (engineForce = 0: a mod's helicopter): nobody gets in to drive, no wheels drawn. */
        boolean noDrive;
        String id, file, shell, mask, paintLook;
        float scale = 1.82f, meshScale = 0.008f, offY = 0.27f, halfW = 0.9f, halfL = 2.2f, top = 7f, seatX = 0.32f, seatZ = 0.16f, wheelR = 0.27f;
        float[][] wheels = new float[0][];
        Characters.Mesh mesh;
        final int[] tex = new int[PAINT.length];
        /** A mod's vehicle (from its scripts): drawn with its own skins and wheel models, never parked at random. */
        boolean modded;
        /** How high the seat is (the script's passenger offset y), for where the rider sits. */
        float seatY = -1f;
        /** Hand-set corrections to where you sit (metres: across, up, along), from the seat studio's vehicle_seats.txt. */
        float seatAdjX, seatAdjY, seatAdjZ;
        /** ...and how far the seat leans you back (degrees, negative = reclined), turning about your hips. */
        float seatAdjPitch;
        /** From the script: the tank's (or battery pack's) capacity, and the vehicle's own engine sounds. */
        float tankCapacity = 40f;
        String engineSound, startSound, stopSound;
        int seats = 2;
        /** The vehicle script's own model turn (degrees x, y, z) and shift: how a mod says its model faces. */
        float[] modelRotate = {0f, 0f, 0f}, modelOffset = {0f, 0f, 0f};
        String[] skins = new String[0];
        int[] skinTex = new int[0];
        Characters.Mesh[] wheelModels = new Characters.Mesh[0];
        int[] wheelModelTex = new int[0];
        float[] wheelCx = new float[0];
    }
    static final class Car {
        Kind kind; float x, z, yaw, speed, fuel, body = 100f, steer, spin; int paint; String id; boolean engine;
        /** The body on its springs: nose up (+) or down, leaning left or right, and how fast each is moving. */
        float pitch, roll, pitchV, rollV;
        /** A shove it's still sliding from, in tiles a second. */
        float pushX, pushZ;
        /** A mod's own top speed for this one vehicle (tiles a second); below zero = the kind's. */
        float topOverride = -1f;
        float top() { return topOverride > 0f ? topOverride : kind.top; }
        /** How hard the driver is pressing on, -1..1 (for mods' getThrottle). */
        float throttle;
        /** Its parts' models a mod has shown or hidden ("part/model" -> shown), and each part's looping animation now. */
        final Map<String, Boolean> modelVis = new HashMap<>();
        final Map<String, String> partAnim = new HashMap<>();
        /** Held up by a mod (a helicopter in flight): the world height of its body, or below zero when on the ground. */
        float air = -1f;
        /** Up in the air, clear of people and walls. */
        boolean aloft() { return air >= 0f && air - Ground.at(x, z) > 1.5f; }
        /** Off a jump: the height of its base (NaN on the ground) and how fast it's going up; on the ground, the height of
         *  what it's sitting on above the ground (a crate's top), the climb rate it has, and the surface height last frame. */
        float jumpY = Float.NaN, vy, onTop, lastSurf = Float.NaN;
        boolean flying() { return !Float.isNaN(jumpY); }
        float baseY() { return air >= 0f ? air : flying() ? jumpY : Ground.at(x, z) + onTop; }
    }

    final Map<String, Kind> kinds = new HashMap<>();
    final List<Kind> usable = new ArrayList<>();
    final List<Car> cars = new ArrayList<>();
    final List<int[]> stalls = new ArrayList<>();
    final Set<String> seen = new HashSet<>();
    Car driving, near;
    Characters.Mesh wheelMesh;
    int wheelTex;
    private long nextSpawn;
    private float noiseWait;
    private boolean ready;

    /** Reads what the vehicle scripts say about each kind of car. */
    void read(Characters people) throws Exception {
        Path root = people.media.resolve("scripts/generated/vehicles");
        StringBuilder all = new StringBuilder();
        try (var st = Files.walk(root)) {
            for (Path f : (Iterable<Path>) st.filter(p -> p.toString().endsWith(".txt"))::iterator) all.append(Files.readString(f, StandardCharsets.ISO_8859_1)).append('\n');
        }
        String t = all.toString();
        for (String id : WANTED) {
            String body = block(t, "vehicle\\s+" + id), tpl = block(t, "template\\s+vehicle\\s+" + id);
            if (body == null) continue;
            if (tpl == null) tpl = body;
            Kind k = new Kind();
            k.id = id;
            k.file = prop(body, "file");
            String sc = prop(body, "scale");
            if (!sc.isEmpty()) k.scale = Float.parseFloat(sc);
            String off = prop(body, "offset");
            if (!off.isEmpty()) k.offY = Float.parseFloat(off.split("\\s+")[1]);
            String ext = prop(body, "extents");
            if (ext.isEmpty()) ext = prop(tpl, "extents");
            if (!ext.isEmpty()) { String[] e = ext.split("\\s+"); k.halfW = Float.parseFloat(e[0]) * k.scale / 2f; k.halfL = Float.parseFloat(e[2]) * k.scale / 2f; }
            k.shell = firstIn(tpl + body, "texture\\s*=\\s*(Vehicles/[^,\\s]*)");
            k.mask = prop(tpl, "textureMask");
            if (k.mask.isEmpty()) k.mask = prop(body, "textureMask");
            String ms = prop(tpl, "maxSpeed");
            if (!ms.isEmpty()) k.top = Math.max(12f, Math.min(26f, Float.parseFloat(ms) * 0.22f));
            Matcher seat = Pattern.compile("passenger\\s+FrontLeft\\s*\\{\\s*position\\s+inside\\s*\\{\\s*offset\\s*=\\s*(\\S+)\\s+(\\S+)\\s+([^,\\s]+)").matcher(body);
            if (seat.find()) { k.seatX = Float.parseFloat(seat.group(1)) * k.scale; k.seatZ = Float.parseFloat(seat.group(3)) * k.scale; }
            Matcher w = Pattern.compile("wheel\\s+(\\w+)\\s*\\{[^}]*?offset\\s*=\\s*(\\S+)\\s+(\\S+)\\s+([^,\\s]+)[^}]*?radius\\s*=\\s*([^,\\s]+)").matcher(tpl);
            List<float[]> wl = new ArrayList<>();
            while (w.find()) { wl.add(new float[]{Float.parseFloat(w.group(2)) * k.scale, Float.parseFloat(w.group(3)) * k.scale, Float.parseFloat(w.group(4)) * k.scale}); k.wheelR = Float.parseFloat(w.group(5)) * k.scale; }
            k.wheels = wl.toArray(new float[0][]);
            String modelBlock = block(t, "model\\s+" + k.file);
            if (modelBlock == null) continue;
            String msh = prop(modelBlock, "mesh");
            String mesc = prop(modelBlock, "scale");
            if (!mesc.isEmpty()) k.meshScale = Float.parseFloat(mesc);
            if (msh.isEmpty() || k.shell.isEmpty()) continue;
            k.mesh = people.modelFile(msh);
            if (k.mesh == null) continue;
            String base = k.shell.endsWith("shell") ? k.shell.substring(0, k.shell.length() - 5) : k.shell;
            k.paintLook = base + "_blue";
            kinds.put(id, k);
            usable.add(k);
        }
        try { readMods(people, t); } catch (Exception e) { System.out.println("mod vehicles not read: " + e); }
        loadSeatAdjustments();
        wheelMesh = people.wheel();
        wheelTex = people.texture("Vehicles/vehicle_wheel");
        ready = !usable.isEmpty();
        System.out.println("vehicles: " + usable.size() + " kinds ready, wheels " + (wheelMesh != null));
        Path lua = people.media.resolve("maps/Muldraugh, KY/objects.lua");
        if (Files.isRegularFile(lua)) {
            Matcher m = Pattern.compile("name = \"(\\w*)\", type = \"ParkingStall\", x = (\\d+), y = (\\d+), z = 0, width = (\\d+), height = (\\d+)").matcher(Files.readString(lua, StandardCharsets.ISO_8859_1));
            while (m.find()) {
                String n = m.group(1);
                if (n.contains("burnt") || n.contains("traffic") || n.contains("junkyard")) continue;
                stalls.add(new int[]{Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5))});
            }
        }
        System.out.println("vehicles: " + stalls.size() + " parking stalls on the map");
    }

    /** Vehicles that enabled mods add in their scripts (an e-bike...): spawned on request, not parked at random. */
    private void readMods(Characters people, String gameText) throws Exception {
        StringBuilder mod = new StringBuilder();
        for (Path f : Mods.scriptFiles()) mod.append(Files.readString(f, StandardCharsets.ISO_8859_1)).append('\n');
        String mt = mod.toString().replaceAll("(?s)/\\*.*?\\*/", "");
        if (mt.isBlank()) return;
        String both = mt + "\n" + gameText;
        Matcher vm = Pattern.compile("(?m)^\\s*vehicle\\s+(\\w+)\\s*\\R?\\s*\\{").matcher(mt);
        while (vm.find()) {
            String id = vm.group(1);
            if (kinds.containsKey(id)) continue;
            try {
                String body = block(mt, "vehicle\\s+" + id);
                if (body == null) continue;
                Kind k = new Kind();
                k.id = id; k.modded = true; k.scale = 1f; k.meshScale = 1f; k.offY = 0f;
                k.file = prop(body, "file");
                String sc = prop(body, "scale");
                if (!sc.isEmpty()) k.scale = Float.parseFloat(sc.replace("f", ""));
                // the vehicle's model { offset = x y z, rotate = x y z }: the game turns and shifts the model by these
                String vmodel = block(body, "model");
                if (vmodel != null) {
                    for (String[] f : new String[][]{{"rotate", "r"}, {"offset", "o"}}) {
                        String v = prop(vmodel, f[0]);
                        if (v.isEmpty()) continue;
                        String[] n = v.replace("f", "").trim().split("\s+");
                        float[] into = f[1].equals("r") ? k.modelRotate : k.modelOffset;
                        for (int q = 0; q < Math.min(3, n.length); q++) try { into[q] = Float.parseFloat(n[q]); } catch (NumberFormatException ignored) { }
                    }
                }
                String ext = prop(body, "extents");
                if (!ext.isEmpty()) { String[] e = ext.split("\\s+"); k.halfW = Float.parseFloat(e[0]) * k.scale / 2f; k.halfL = Float.parseFloat(e[2]) * k.scale / 2f; }
                String ef = prop(body, "engineForce");
                try { if (!ef.isEmpty() && Float.parseFloat(ef.replace("f", "")) <= 0f) k.noDrive = true; } catch (NumberFormatException ignored) { }
                String ms = prop(body, "maxSpeed");
                if (!ms.isEmpty()) k.top = Math.max(6f, Math.min(26f, Float.parseFloat(ms.replace("f", "")) * 0.22f));
                Matcher seat = Pattern.compile("passenger\\s+FrontLeft\\s*\\{.*?position\\s+inside\\s*\\{\\s*offset\\s*=\\s*(\\S+)\\s+(\\S+)\\s+([^,\\s]+)", Pattern.DOTALL).matcher(body);
                if (seat.find()) { k.seatX = Float.parseFloat(seat.group(1)) * k.scale; k.seatY = Float.parseFloat(seat.group(2)) * k.scale; k.seatZ = Float.parseFloat(seat.group(3)) * k.scale; }
                String tank = block(body, "part\\s+GasTank");
                if (tank != null) { String cap = firstIn(tank, "capacity\\s*=\\s*([0-9.]+)"); if (!cap.isEmpty()) k.tankCapacity = Float.parseFloat(cap); }
                String snd = block(body, "sound");
                if (snd != null) {
                    k.engineSound = prop(snd, "engine"); k.startSound = prop(snd, "engineStart"); k.stopSound = prop(snd, "engineTurnOff");
                    if (k.engineSound.isEmpty()) k.engineSound = null;
                }
                String seats = prop(body, "seats");
                if (!seats.isEmpty()) try { k.seats = Integer.parseInt(seats.trim()); } catch (NumberFormatException ignored) { }
                // skins: each skin { texture = Vehicles/... }
                List<String> skins = new ArrayList<>();
                Matcher sk = Pattern.compile("skin\\s*\\{\\s*texture\\s*=\\s*([^,\\s}]+)").matcher(body);
                while (sk.find()) skins.add(sk.group(1));
                if (skins.isEmpty()) { String tx = firstIn(body, "texture\\s*=\\s*(Vehicles/[^,\\s]*)"); if (!tx.isEmpty()) skins.add(tx); }
                k.skins = skins.toArray(new String[0]);
                k.skinTex = new int[k.skins.length];
                // wheels, and the model each wheel's part draws
                Map<String, String> wheelFile = new HashMap<>();
                Matcher pm = Pattern.compile("part\\s+\\w+\\s*\\{[^{}]*?wheel\\s*=\\s*(\\w+)[^{}]*?model\\s+\\w+\\s*\\{\\s*file\\s*=\\s*([^,\\s}]+)").matcher(body);
                while (pm.find()) wheelFile.put(pm.group(1), pm.group(2));
                Matcher w = Pattern.compile("wheel\\s+(\\w+)\\s*\\{[^}]*?offset\\s*=\\s*(\\S+)\\s+(\\S+)\\s+([^,\\s]+)[^}]*?radius\\s*=\\s*([^,\\s]+)").matcher(body);
                List<float[]> wl = new ArrayList<>();
                List<Characters.Mesh> wm = new ArrayList<>();
                List<Integer> wt = new ArrayList<>();
                List<Float> wc = new ArrayList<>();
                while (w.find()) {
                    wl.add(new float[]{Float.parseFloat(w.group(2)) * k.scale, Float.parseFloat(w.group(3)) * k.scale, Float.parseFloat(w.group(4).replace("f", "")) * k.scale});
                    k.wheelR = Float.parseFloat(w.group(5).replace("f", "")) * k.scale;
                    Characters.Mesh mesh = null; int tex = 0; float cx = 0f;
                    String wf = wheelFile.get(w.group(1));
                    String wb = wf == null ? null : block(both, "model\\s+" + wf);
                    if (wb != null && !wf.toLowerCase(java.util.Locale.ROOT).contains("hidden")) {
                        mesh = people.modelFile(prop(wb, "mesh"));
                        String wtx = prop(wb, "texture");
                        if (!wtx.isEmpty()) tex = people.texture(wtx);
                        if (mesh != null && mesh.bindPos != null) {
                            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                            for (int i = 0; i < mesh.bindPos.length; i += 3) { lo = Math.min(lo, mesh.bindPos[i]); hi = Math.max(hi, mesh.bindPos[i]); }
                            cx = (lo + hi) / 2f;
                        }
                    }
                    wm.add(mesh); wt.add(tex); wc.add(cx);
                }
                k.wheels = wl.toArray(new float[0][]);
                k.wheelModels = wm.toArray(new Characters.Mesh[0]);
                k.wheelModelTex = wt.stream().mapToInt(Integer::intValue).toArray();
                k.wheelCx = new float[wc.size()];
                for (int i = 0; i < wc.size(); i++) k.wheelCx[i] = wc.get(i);
                readParts(people, k, body, both);
                String modelBlock = block(both, "model\\s+" + k.file);
                if (modelBlock == null) { System.out.println("mod vehicle " + id + ": no model " + k.file); continue; }
                String mesc = prop(modelBlock, "scale");
                if (!mesc.isEmpty()) k.meshScale = Float.parseFloat(mesc.replace("f", ""));
                k.mesh = people.modelFile(prop(modelBlock, "mesh"));
                if (k.mesh == null) continue;
                kinds.put(id, k);
                System.out.println("mod vehicle ready: " + id + " (" + k.skins.length + " skins, " + k.wheels.length + " wheels)");
            } catch (Exception e) { System.out.println("mod vehicle " + id + " not read: " + e); }
        }
    }

    /** The mod vehicles there are, by script name. */
    List<String> modKinds() { List<String> l = new ArrayList<>(); for (Kind k : kinds.values()) if (k.modded) l.add(k.id); java.util.Collections.sort(l); return l; }

    /** A vehicle by its script name ("Base.AtomicEBike_Commuter" or "AtomicEBike_Commuter"), placed at x, z if there's room. */
    Car spawn(String script, int skin, float x, float z, float yaw, RiverMap map) {
        String id = script.contains(".") ? script.substring(script.lastIndexOf('.') + 1) : script;
        Kind k = kinds.get(id);
        if (k == null) return null;
        Car c = new Car();
        c.kind = k; c.id = "mod:" + id + ":" + System.nanoTime();
        c.paint = k.modded ? Math.floorMod(skin, Math.max(1, k.skins.length)) : Math.floorMod(skin, PAINT.length);
        c.x = x; c.z = z; c.yaw = yaw; c.fuel = 0.7f; c.body = 100f;
        if (map != null && !free(c, map, x, z, yaw)) return null;
        if (inside(x, z, Math.max(k.halfW, 0.3f))) return null;
        cars.add(c);
        seen.add(c.id);
        return c;
    }

    /** A vehicle a mod puts in the air (a helicopter): no checks against walls or other cars. */
    Car spawnAir(String script, float x, float z, float yaw, float y) {
        String id = script.contains(".") ? script.substring(script.lastIndexOf('.') + 1) : script;
        Kind k = kinds.get(id);
        if (k == null) return null;
        Car c = new Car();
        c.kind = k; c.id = "mod:" + id + ":" + System.nanoTime();
        c.x = x; c.z = z; c.yaw = yaw; c.fuel = 0.7f; c.body = 100f; c.air = y;
        cars.add(c);
        seen.add(c.id);
        return c;
    }

    /** The parts of a mod vehicle that show models of their own (not its wheels): each model's mesh and place. */
    private void readParts(Characters people, Kind k, String body, String both) {
        Matcher pm = Pattern.compile("\\bpart\\s+(\\w+)\\s*\\{").matcher(body);
        Set<String> done = new HashSet<>();
        while (pm.find()) {
            String pid = pm.group(1);
            if (!done.add(pid)) continue;
            String pb = block(body, "part\\s+" + pid);
            if (pb == null || pb.matches("(?s).*\\bwheel\\s*=.*")) continue;
            if (pb.matches("(?s).*setAllModelsVisible\\s*=\\s*false.*")) k.hiddenParts.add(pid);
            String init = firstIn(pb, "\\binit\\s*=\\s*([\\w.]+)");
            if (!init.isEmpty()) k.partInit.put(pid, init);
            Matcher mm = Pattern.compile("\\bmodel\\s+(\\w+)\\s*\\{([^{}]*)\\}").matcher(pb);
            while (mm.find()) {
                String inner = mm.group(2), file = prop(inner, "file");
                if (file.isEmpty()) continue;
                String mb = block(both, "model\\s+" + file);
                if (mb == null) continue;
                PartModel m = new PartModel();
                m.part = pid; m.model = mm.group(1);
                try {
                    m.mesh = people.modelFile(prop(mb, "mesh"));
                    String tx = prop(mb, "texture");
                    if (!tx.isEmpty()) m.tex = people.texture(tx);
                } catch (Exception e) { System.out.println("mod vehicle " + k.id + " part " + pid + ": " + e); continue; }
                if (m.mesh == null) continue;
                String ms = prop(mb, "scale");
                float fs = 1f;
                try { if (!ms.isEmpty()) fs = Float.parseFloat(ms.replace("f", "")); String ps = prop(inner, "scale"); if (!ps.isEmpty()) fs *= Float.parseFloat(ps.replace("f", "")); } catch (NumberFormatException ignored) { }
                m.scale = fs;
                m.glass = prop(mb, "shader").toLowerCase(java.util.Locale.ROOT).contains("glass") || pid.toLowerCase(java.util.Locale.ROOT).contains("blur");
                for (String[] f : new String[][]{{"offset", "o"}, {"rotate", "r"}}) {
                    String v = prop(inner, f[0]);
                    if (v.isEmpty()) continue;
                    String[] n = v.replace("f", "").trim().split("\\s+");
                    float[] into = f[1].equals("o") ? m.off : m.rot;
                    for (int q = 0; q < Math.min(3, n.length); q++) try { into[q] = Float.parseFloat(n[q]); } catch (NumberFormatException ignored) { }
                }
                k.partModels.add(m);
            }
        }
        if (!k.partModels.isEmpty()) System.out.println("mod vehicle " + k.id + ": " + k.partModels.size() + " part models");
    }

    private static String block(String t, String head) {
        Matcher m = Pattern.compile("(?m)^\\s*" + head + "\\s*\\R?\\s*\\{").matcher(t);
        if (!m.find()) return null;
        int depth = 0;
        for (int i = m.end() - 1; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return t.substring(m.end(), i);
        }
        return null;
    }
    private static String prop(String body, String key) {
        Matcher m = Pattern.compile("(?m)^\\s*" + key + "\\s*=\\s*([^,\\r\\n]+)").matcher(body);
        return m.find() ? m.group(1).trim() : "";
    }
    private static String firstIn(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1).trim() : "";
    }

    void reset() { cars.clear(); seen.clear(); driving = null; near = null; }

    /** Fills the stalls near you, the same way every time for each stall. */
    void spawnNear(float px, float pz, RiverMap map) {
        if (!ready || Duel.on || System.currentTimeMillis() < nextSpawn) return;
        nextSpawn = System.currentTimeMillis() + 1500;
        for (int[] s : stalls) {
            if (Math.abs(s[0] - px) > 130 || Math.abs(s[1] - pz) > 130) continue;
            String id = s[0] + "," + s[1];
            if (!seen.add(id)) continue;
            Random r = new Random(s[0] * 73856093L ^ s[1] * 19349663L);
            boolean along = s[2] > s[3];
            int spots = Math.max(1, Math.min(6, (along ? s[2] : s[3]) / 6));
            int across = Math.max(1, Math.min(6, (along ? s[3] : s[2]) / 3));
            int tries = Math.max(spots, across);
            for (int n = 0; n < tries; n++) {
                if (r.nextFloat() > 0.4f) continue;
                Kind k = usable.get(r.nextInt(usable.size()));
                Car c = new Car();
                c.kind = k; c.id = id + "#" + n; c.paint = r.nextInt(PAINT.length);
                float f = (n + 0.5f) / tries;
                boolean longWay = spots >= across;
                if (along) { c.x = s[0] + (longWay ? f * s[2] : s[2] / 2f); c.z = s[1] + (longWay ? s[3] / 2f : f * s[3]); c.yaw = longWay ? (float) (Math.PI / 2) : 0f; }
                else { c.x = s[0] + (longWay ? s[2] / 2f : f * s[2]); c.z = s[1] + (longWay ? f * s[3] : s[3] / 2f); c.yaw = longWay ? 0f : (float) (Math.PI / 2); }
                if (r.nextBoolean()) c.yaw += (float) Math.PI;
                c.fuel = 0.15f + r.nextFloat() * 0.8f;
                c.body = 55f + r.nextFloat() * 45f;
                if (!free(c, map, c.x, c.z, c.yaw)) continue;
                cars.add(c);
            }
        }
    }

    private boolean free(Car c, RiverMap map, float x, float z, float yaw) {
        float sy = (float) Math.sin(yaw), cy = (float) Math.cos(yaw), w = c.kind.halfW - 0.1f, l = c.kind.halfL - 0.1f;
        for (float a = -1f; a <= 1.01f; a += 0.5f) for (float b : new float[]{-1f, 1f}) {
            float fx = x + sy * l * a + cy * w * b, fz = z + cy * l * a - sy * w * b;
            if (map.blockedAt(fx, fz, 0.06f, 0)) return false;
        }
        for (float b : new float[]{-0.5f, 0f, 0.5f}) for (float a : new float[]{-1f, 1f}) {
            if (map.blockedAt(x + sy * l * a + cy * w * b, z + cy * l * a - sy * w * b, 0.06f, 0)) return false;
        }
        return true;
    }

    /** A parked car of a kind whose name has this word in it (bus, van, truck...), for a mod's map. */
    Car park(String word, float x, float z, float yawDeg, int paint) {
        if (!ready || usable.isEmpty()) return null;
        String w = word.toLowerCase(java.util.Locale.ROOT);
        Kind k = null;
        for (Kind q : usable) if (q.id.toLowerCase(java.util.Locale.ROOT).contains(w)) { k = q; break; }
        if (k == null) { System.out.println("no vehicle like " + word + ": " + usable.stream().map(q -> q.id).toList()); return null; }
        Car c = new Car();
        c.kind = k; c.id = "mod:" + word + ":" + x + "," + z; c.paint = Math.floorMod(paint, PAINT.length);
        c.x = x; c.z = z; c.yaw = (float) Math.toRadians(yawDeg); c.fuel = 0f; c.body = 100f;
        cars.add(c);
        seen.add(c.id);
        return c;
    }

    /** Is this point inside a car? */
    boolean inside(float x, float z, float r) {
        for (Car c : cars) {
            if (c == driving || c.aloft()) continue;
            float dx = x - c.x, dz = z - c.z;
            if (Math.abs(dx) > 6f || Math.abs(dz) > 6f) continue;
            float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw);
            float along = dx * sy + dz * cy, side = dx * cy - dz * sy;
            if (Math.abs(along) < c.kind.halfL + r && Math.abs(side) < c.kind.halfW + r) return true;
        }
        return false;
    }

    /** The car you could get into from here. */
    void findNear(float px, float pz) {
        near = null;
        float best = 1.5f;
        for (Car c : cars) {
            if (c.aloft() || c.kind.noDrive) continue;
            float dx = px - c.x, dz = pz - c.z;
            if (Math.abs(dx) > 6f || Math.abs(dz) > 6f) continue;
            float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw);
            float along = Math.abs(dx * sy + dz * cy) - c.kind.halfL, side = Math.abs(dx * cy - dz * sy) - c.kind.halfW;
            float d = Math.max(0f, Math.max(along, side));
            if (d < best) { best = d; near = c; }
        }
    }

    /** Cars you've opened this game (by id); about three in eight start locked, the same ones every time. */
    final Set<String> unlocked = new HashSet<>();
    boolean locked(Car c) { return c != null && c.id != null && !c.id.startsWith("mod:") && !unlocked.contains(c.id) && (c.id.hashCode() & 7) < 3; }

    void enter(Car c) {
        if (locked(c)) {
            Inventory inv = TestArea.inv;
            if (inv.hasItem("Base.CarKey")) { unlocked.add(c.id); TestArea.menu.toast("You unlock the car with your key."); Sound.play("lightswitch", 0.5f); }
            else if (inv.hasItem("Base.Crowbar")) { unlocked.add(c.id); TestArea.menu.toast("You force the door with the crowbar. That was loud."); Sound.play("smashwindow", 0.6f); TestArea.makeNoise(c.x, c.z, 25f); }
            else { TestArea.menu.toast("It's locked. You need its key, or a crowbar to force the door."); return; }
        }
        driving = c;
        if (c.kind.modded && c.kind.startSound != null && !c.kind.startSound.isEmpty()) Sound.play(c.kind.startSound, 0.6f);
        else Sound.play("doorclose", 0.7f);
        c.engine = c.fuel > 0f && c.body > 0f;
        if (!c.engine) TestArea.menu.toast(c.fuel <= 0f ? "The tank's empty." : "It won't start: too badly damaged.");
        place();
        TestArea.flashlight = false;
    }

    /** Back out through whichever side has room. */
    void leave(RiverMap map) {
        Car c = driving;
        if (c == null) return;
        float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw);
        driving = null;
        for (float b : new float[]{1f, -1f}) {
            float ox = c.x + cy * (c.kind.halfW + 0.5f) * b, oz = c.z - sy * (c.kind.halfW + 0.5f) * b;
            if (!map.blockedAt(ox, oz, 0.28f, 0) && !inside(ox, oz, 0.2f)) {
                TestArea.px = ox; TestArea.pz = oz;
                if (c.kind.modded && c.kind.stopSound != null && !c.kind.stopSound.isEmpty()) Sound.play(c.kind.stopSound, 0.6f); else Sound.play("dooropen", 0.7f);
                Sound.loop("IdleEngine", 0f);
                if (c.kind.engineSound != null) Sound.loop(c.kind.engineSound, 0f);
                c.speed = 0f; c.engine = false; c.throttle = 0f;
                return;
            }
        }
        driving = c;
        TestArea.menu.toast("There's no room to get out here.");
    }

    void nextSpawnNow() { nextSpawn = 0L; }

    // ---------------------------------------------------------------- where you sit
    static Path seatFile() { return Mods.dir == null ? Path.of("vehicle_seats.txt") : Mods.dir.getParent().resolve("vehicle_seats.txt"); }
    /** Per-vehicle seat corrections set by hand in the seat studio (id = across up along, metres). */
    void loadSeatAdjustments() {
        Path f = seatFile();
        if (!Files.isRegularFile(f)) return;
        int n = 0;
        try {
            for (String line : Files.readAllLines(f)) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] kv = line.split("=", 2);
                Kind k = kinds.get(kv[0].trim());
                if (k == null || kv.length < 2) continue;
                String[] v = kv[1].trim().split("\s+");
                k.seatAdjX = Float.parseFloat(v[0]); k.seatAdjY = Float.parseFloat(v[1]); k.seatAdjZ = Float.parseFloat(v[2]);
                k.seatAdjPitch = v.length > 3 ? Float.parseFloat(v[3]) : 0f;
                n++;
            }
        } catch (Exception e) { System.out.println("vehicle seats not read: " + e); }
        System.out.println("vehicle seats: " + n + " set by hand");
    }
    /** How high your hips sit in a vehicle above the ground under you: a mod's seat height, else a car seat's; plus any hand-set change. */
    static float hipHeight(Kind k) { return (k.modded && k.seatY >= 0f ? k.seatY + 0.08f : 0.47f) + k.seatAdjY; }
    /**
     * Where to draw you so your hips are at the seat with the seat's lean applied about them: {x, y, z, tilt}
     * (x and z from the seat point px/pz, y above the ground; tilt for Characters.tiltX).
     */
    static float[] driverPlace(Kind k, Characters ch, Characters.Mesh body, Characters.Clip c, float t, float px, float pz, float yaw) {
        org.joml.Vector3f hip = ch.boneAt(body, c, t, "Bip01_Pelvis").mul(ch.unit);
        float tilt = (float) Math.toRadians(k.seatAdjPitch);
        org.joml.Vector3f flat = new org.joml.Matrix4f().rotateY(yaw).transformDirection(new org.joml.Vector3f(hip));
        org.joml.Vector3f leaned = new org.joml.Matrix4f().rotateY(yaw).rotateX(tilt).transformDirection(new org.joml.Vector3f(hip));
        return new float[]{px + flat.x - leaned.x, hipHeight(k) - ch.footY - leaned.y, pz + flat.z - leaned.z, tilt};
    }
    /** The height to draw you at so your hips (in this clip) are at the seat. */
    static float sitY(Kind k, Characters ch, Characters.Mesh body, Characters.Clip c, float t) {
        float hip = ch.boneAt(body, c, t, "Bip01_Pelvis").y * ch.unit + ch.footY;
        return hipHeight(k) - hip;
    }
    void placeDriver() { if (driving != null) place(); }
    void spawnNow(float px, float pz, RiverMap map) { nextSpawn = 0L; spawnNear(px, pz, map); }

    private void place() {
        Car c = driving;
        float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw);
        float sx = c.kind.seatX + c.kind.seatAdjX, sz = c.kind.seatZ + c.kind.seatAdjZ;
        TestArea.px = c.x + sy * sz + cy * sx;
        TestArea.pz = c.z + cy * sz - sy * sx;
        TestArea.level = 0; TestArea.playerZ = 0f;
    }

    /** One step of driving. forward and turn are -1 to 1. Returns how much the car turned. */
    float drive(float forward, float turn, boolean brake, float dt, RiverMap map) {
        Car c = driving;
        if (c == null) return 0f;
        float accel = 6.5f, top = c.top();
        c.throttle = c.engine ? forward : 0f;
        float speedWas = c.speed;
        settle(dt, map);
        if (!c.engine) forward = 0f;
        if (c.engine) {
            c.fuel = Math.max(0f, c.fuel - dt * (0.0004f + Math.abs(c.speed) * 0.00022f));
            if (c.fuel <= 0f) { c.engine = false; TestArea.menu.toast("You've run out of fuel."); }
        }
        if (brake) c.speed -= Math.signum(c.speed) * Math.min(Math.abs(c.speed), 11f * dt);
        else if (forward != 0f && Math.signum(forward) != Math.signum(c.speed) && Math.abs(c.speed) > 0.4f) c.speed += forward * 14f * dt;
        else c.speed += forward * accel * dt;
        if (forward == 0f) c.speed -= Math.signum(c.speed) * Math.min(Math.abs(c.speed), 1.4f * dt);
        // shaped ground (the Hills mod): a climb holds the car back, a drop lets it run on
        if (Ground.on() && c.air < 0f) {
            float sy0 = (float) Math.sin(c.yaw), cy0 = (float) Math.cos(c.yaw), l = Math.max(0.5f, c.kind.halfL);
            float grade = (Ground.at(c.x + sy0 * l, c.z + cy0 * l) - Ground.at(c.x - sy0 * l, c.z - cy0 * l)) / (2f * l);
            grade = Math.max(-1.2f, Math.min(1.2f, grade));
            c.speed -= grade * 5.5f * dt;
        }
        c.speed = Math.max(-top * 0.4f, Math.min(top, c.speed));
        c.steer += (turn - c.steer) * Math.min(1f, dt * 6f);
        float dyaw = c.steer * Math.signum(c.speed) * Math.min(Math.abs(c.speed), 7f) * dt * 0.17f;
        float ny = c.yaw + dyaw;
        float nx = c.x + (float) Math.sin(ny) * c.speed * dt, nz = c.z + (float) Math.cos(ny) * c.speed * dt;
        boolean hitCar = false;
        Car struck = null;
        for (Car o : cars) {
            if (o == c || Math.abs(o.x - nx) > 8f || Math.abs(o.z - nz) > 8f) continue;
            boolean before = hitCar;
            if (Math.hypot(o.x - nx, o.z - nz) < (o.kind.halfW + c.kind.halfW) * 1.05f) hitCar = true;
            float sy = (float) Math.sin(ny), cy = (float) Math.cos(ny);
            float ahead = c.speed >= 0f ? c.kind.halfL : -c.kind.halfL;
            float fx = nx + sy * ahead - o.x, fz = nz + cy * ahead - o.z;
            float oy = o.yaw, a = fx * (float) Math.sin(oy) + fz * (float) Math.cos(oy), s = fx * (float) Math.cos(oy) - fz * (float) Math.sin(oy);
            if (Math.abs(a) < o.kind.halfL && Math.abs(s) < o.kind.halfW) hitCar = true;
            if (hitCar && !before) struck = o;
        }
        if (struck != null && Math.abs(c.speed) > 1f) {
            // what you hit takes some of your speed and slides: it rocks on its springs and is knocked a little round
            float sy0 = (float) Math.sin(ny), cy0 = (float) Math.cos(ny);
            struck.pushX += sy0 * c.speed * 0.45f; struck.pushZ += cy0 * c.speed * 0.45f;
            float side = (struck.x - c.x) * cy0 - (struck.z - c.z) * sy0;
            struck.yaw += Math.signum(side) * Math.min(0.12f, Math.abs(c.speed) * 0.008f);
            struck.rollV += Math.signum(side) * Math.min(1.2f, Math.abs(c.speed) * 0.09f);
            struck.pitchV += 0.3f;
            struck.body = Math.max(0f, struck.body - c.speed * c.speed * 0.03f);
        }
        map.vaultFeet = Math.max(0f, c.baseY() - Ground.at(nx, nz));
        boolean clear;
        try { clear = free(c, map, nx, nz, ny); } finally { map.vaultFeet = 0f; }
        if (c.flying() && c.jumpY - Ground.at(nx, nz) > 1.3f) hitCar = false;   // flying over the cars below
        if (Math.abs(c.speed) > 0.01f && (hitCar || !clear)) {
            float hit = Math.abs(c.speed);
            if (hit > 1.5f) {
                Sound.any("VehicleCrash", 2, 1, Math.min(1f, hit * 0.07f));
                c.body = Math.max(0f, c.body - hit * hit * 0.07f);
                TestArea.makeNoise(c.x, c.z, 25f);
                if (hit > 14f) { TestArea.hp -= (hit - 10f) * 2.5f; TestArea.hurt = 1f; TestArea.menu.toast("You hit it hard!"); }
                if (c.body <= 0f && c.engine) { c.engine = false; TestArea.menu.toast("The engine has died."); }
            }
            c.pitchV -= Math.signum(c.speed) * Math.min(2.2f, hit * 0.16f);      // the nose dives into what it hit
            c.speed *= -0.15f;
            dyaw = 0f;
        } else { c.x = nx; c.z = nz; c.yaw = ny; }
        vertical(c, dt, map);
        // ---- the body on its springs: it squats under power, dives under the brakes, and leans out of a bend
        if (dt > 0f) {
            float along = (c.speed - speedWas) / dt, across = c.speed * dyaw / dt;
            float wantPitch = Math.max(-0.075f, Math.min(0.075f, along * 0.0075f));
            float wantRoll = Math.max(-0.09f, Math.min(0.09f, -across * 0.0065f));
            // rough ground under the wheels
            if (Math.abs(c.speed) > 1f && rough(map, c.x, c.z)) { c.pitchV += (float) Math.sin(c.spin * 0.9f) * Math.min(0.5f, Math.abs(c.speed) * 0.035f) * dt * 20f; c.rollV += (float) Math.sin(c.spin * 0.53f + 1f) * Math.min(0.5f, Math.abs(c.speed) * 0.03f) * dt * 20f; }
            spring(c, wantPitch, wantRoll, dt);
        }
        c.spin += c.speed * dt / Math.max(0.1f, c.kind.wheelR);
        place();
        // ---- whoever's in the road
        float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw);
        for (float[] q : TestArea.zs) {
            float dx = q[0] - c.x, dz = q[1] - c.z;
            if (Math.abs(dx) > 5f || Math.abs(dz) > 5f) continue;
            float along = dx * sy + dz * cy, side = dx * cy - dz * sy;
            if (Math.abs(along) > c.kind.halfL + 0.2f || Math.abs(side) > c.kind.halfW + 0.2f) continue;
            float v = Math.abs(c.speed);
            if (v > 2f) {
                q[3] -= v * 0.45f;
                c.speed *= 0.93f;
                c.body = Math.max(0f, c.body - v * 0.08f);
                Sound.play("bathit", Math.min(1f, v * 0.12f));
                q[4] = 0.2f;
                if (q[3] <= 0f) TestArea.killZombie(q);
                else { q[0] += (side >= 0 ? 1 : -1) * cy * (c.kind.halfW + 0.5f) + sy * c.speed * 0.15f; q[1] += (side >= 0 ? -1 : 1) * sy * (c.kind.halfW + 0.5f) + cy * c.speed * 0.15f; }
            }
        }
        // ---- what it sounds like
        // a mod vehicle with its own engine sound (an e-bike's hum) plays that; its Lua may add more
        String engineLoop = c.kind.modded && c.kind.engineSound != null ? c.kind.engineSound : "IdleEngine";
        Sound.loop(engineLoop, c.engine ? 0.28f + Math.abs(c.speed) * 0.03f : 0f);
        noiseWait -= dt;
        if (c.engine && noiseWait <= 0f) { noiseWait = 1f; TestArea.makeNoise(c.x, c.z, 18f + Math.abs(c.speed) * 1.5f); }
        return dyaw;
    }

    /** Grass, dirt and sand: ground that shakes a car about. */
    private static boolean rough(RiverMap map, float x, float z) {
        int[] t = map.tilesAt((int) Math.floor(x), (int) Math.floor(z), 0);
        if (t == null || t.length == 0 || t[0] < 0 || t[0] >= map.names.size()) return true;
        String n = map.names.get(t[0]);
        return n.startsWith("blends_natural") || n.startsWith("floors_exterior_natural") || n.startsWith("vegetation");
    }
    private static void spring(Car c, float wantPitch, float wantRoll, float dt) {
        float step = Math.min(dt, 0.033f);
        c.pitchV += ((wantPitch - c.pitch) * 70f - c.pitchV * 9f) * step; c.pitch += c.pitchV * step;
        c.rollV += ((wantRoll - c.roll) * 70f - c.rollV * 9f) * step; c.roll += c.rollV * step;
        c.pitch = Math.max(-0.16f, Math.min(0.16f, c.pitch)); c.roll = Math.max(-0.16f, Math.min(0.16f, c.roll));
    }
    /** Cars that were shoved slide to a stop and rock back level. */
    void settle(float dt, RiverMap map) {
        for (Car o : cars) {
            if (o == driving || o.air >= 0f) continue;   // one a mod holds in the air stays as it's put
            if (o.pushX != 0f || o.pushZ != 0f) {
                float nx = o.x + o.pushX * dt, nz = o.z + o.pushZ * dt;
                if (free(o, map, nx, nz, o.yaw)) { o.x = nx; o.z = nz; } else { o.pushX *= -0.2f; o.pushZ *= -0.2f; }
                float k = (float) Math.exp(-dt * 3.5f);
                o.pushX *= k; o.pushZ *= k;
                if (Math.hypot(o.pushX, o.pushZ) < 0.05f) { o.pushX = 0f; o.pushZ = 0f; }
            }
            if (o.pitch != 0f || o.roll != 0f || o.pitchV != 0f || o.rollV != 0f) {
                spring(o, 0f, 0f, dt);
                if (Math.abs(o.pitch) + Math.abs(o.roll) + Math.abs(o.pitchV) + Math.abs(o.rollV) < 0.002f) { o.pitch = o.roll = o.pitchV = o.rollV = 0f; }
            }
        }
    }

    /** Draw only this car (the seat studio's export), or null for all. */
    Car only;
    /** Parked and driven cars, with paint and glass. Called inside the people pass. */
    void draw(Characters people, float px, float pz, int top) throws Exception {
        for (int pass = 0; pass < 2; pass++) {
            for (Car c : cars) {
                if (only != null && c != only) continue;
                if (Math.abs(c.x - px) > TestArea.BUILD_R - 2 || Math.abs(c.z - pz) > TestArea.BUILD_R - 2) continue;
                Kind k = c.kind;
                if (k.modded) { if (pass == 0) drawMod(people, c); continue; }
                if (k.tex[c.paint] == 0) k.tex[c.paint] = people.carTexture(k.shell, k.paintLook, k.mask, PAINT[c.paint], c.body);
                float lift = c.baseY(), ground = k.wheelR + 0.05f + lift;
                // on shaped ground: each wheel on the ground under it, the body leaning to match
                float cy = (float) Math.cos(c.yaw), sy = (float) Math.sin(c.yaw), slopePitch = 0f, slopeRoll = 0f;
                float[] wl = new float[k.wheels.length];
                if (Ground.on() && k.wheels.length > 0 && !c.flying() && c.onTop <= 0.05f) {
                    float front = 0f, back = 0f, left = 0f, right = 0f, fz = 0f, bz = 0f, side = 0f;
                    int nf = 0, nb = 0, nl = 0, nr = 0;
                    for (int i = 0; i < k.wheels.length; i++) {
                        float[] w = k.wheels[i];
                        float wx = c.x + w[0] * cy + w[2] * sy, wz = c.z - w[0] * sy + w[2] * cy;
                        wl[i] = Ground.at(wx, wz) - lift;
                        if (w[2] > 0f) { front += wl[i]; fz += w[2]; nf++; } else { back += wl[i]; bz += w[2]; nb++; }
                        if (w[0] > 0f) { left += wl[i]; side += w[0]; nl++; } else { right += wl[i]; nr++; }
                    }
                    if (nf > 0 && nb > 0 && fz / nf - bz / nb > 0.1f) slopePitch = (float) Math.atan2(front / nf - back / nb, fz / nf - bz / nb);
                    if (nl > 0 && nr > 0 && side > 0f) slopeRoll = -(float) Math.atan2(left / nl - right / nr, 2f * side / nl);
                    ground += (front + back) / Math.max(1, nf + nb);
                }
                if (c.flying()) slopePitch = slopeOf(c)[0];
                Matrix4f m = new Matrix4f().translate(c.x, ground + k.offY * k.scale, c.z).rotateY(c.yaw + (float) Math.PI).rotateX(c.pitch + slopePitch).rotateZ(c.roll + slopeRoll).rotateX((float) (-Math.PI / 2)).scale(k.meshScale * k.scale);
                people.drawCar(k.mesh, k.tex[c.paint], m, pass == 1);
                if (pass == 0 && wheelMesh != null) for (int wi = 0; wi < k.wheels.length; wi++) {
                    float[] w = k.wheels[wi];
                    float steer = w[2] > 0f ? c.steer * 0.45f : 0f;
                    Matrix4f wm = new Matrix4f().translate(c.x, k.wheelR + 0.03f + lift, c.z).rotateY(c.yaw).translate(w[0], wl[wi], w[2]).rotateY(steer).rotateX(c.spin).scale(0.3f, k.wheelR, k.wheelR);
                    people.drawCar(wheelMesh, wheelTex, wm, false);
                }
            }
        }
    }

    static final float GRAVITY = 16f;
    /** Up and down: a vehicle follows the ground (or the top of what it's driven onto) until the ground falls away faster
     *  than gravity would bring it down (a crest, a ramp's lip): then it flies with the climb it had, and lands on the
     *  ground or on top of whatever low thing it comes down on (a crate, a low wall). */
    static void vertical(Car c, float dt, RiverMap map) {
        if (dt <= 0f) return;      // the world is paused
        if (c.air >= 0f || dt <= 0f) return;
        float g = Ground.at(c.x, c.z);
        float above = c.flying() ? c.jumpY - g : c.onTop;
        float top = map.tileTop((int) Math.floor(c.x), (int) Math.floor(c.z), 0);
        float surf = g + (top > 0f && top < 50f && top <= above + 0.15f ? top : 0f);
        if (c.flying()) {
            c.vy -= GRAVITY * dt;
            c.jumpY += c.vy * dt;
            if (c.jumpY <= surf) {
                float hit = -c.vy;
                c.jumpY = Float.NaN; c.onTop = surf - g; c.lastSurf = surf; c.vy = 0f;
                c.pitchV -= Math.min(2.5f, hit * 0.12f);
                if (hit > 4f) Sound.any("VehicleCrash", 2, 1, Math.min(0.8f, hit * 0.04f));
                if (hit > 10f) c.body = Math.max(0f, c.body - (hit - 10f) * 3f);
            }
            return;
        }
        float was = Float.isNaN(c.lastSurf) ? surf : c.lastSurf;
        boolean lip = c.vy > 1f && Math.abs(c.speed) > 3f && surf < was + c.vy * dt - GRAVITY * dt * dt * 0.5f - 0.03f;
        boolean edge = surf < was - 0.25f;   // off the end of a crate or a bank
        if (lip || edge) {
            c.jumpY = was + Math.max(0f, c.vy) * dt;
            c.vy = Math.max(0f, c.vy) - GRAVITY * dt;
            c.onTop = 0f; c.lastSurf = Float.NaN;
            return;
        }
        float rise = (surf - was) / dt;
        c.vy += (rise - c.vy) * Math.min(1f, dt * 10f);
        c.onTop = surf - g; c.lastSurf = surf;
    }

    /** How the ground under a vehicle leans: {nose up, lean, how much higher its middle sits than the ground at its centre}. */
    static float[] slopeOf(Car c) {
        if (c.flying()) return new float[]{(float) Math.atan2(c.vy, Math.max(2f, Math.abs(c.speed))) * 0.7f * Math.signum(c.speed == 0f ? 1f : c.speed), 0f, 0f};
        if (!Ground.on() || c.air >= 0f || c.onTop > 0.05f) return new float[3];
        float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw), l = Math.max(0.4f, c.kind.halfL), w = Math.max(0.3f, c.kind.halfW);
        float mid = Ground.at(c.x, c.z);
        float front = Ground.at(c.x + sy * l, c.z + cy * l), back = Ground.at(c.x - sy * l, c.z - cy * l);
        float left = Ground.at(c.x + cy * w, c.z - sy * w), right = Ground.at(c.x - cy * w, c.z + sy * w);
        float pitch = (float) Math.atan2(front - back, 2f * l), roll = -(float) Math.atan2(left - right, 2f * w);
        float avg = (front + back + left + right) / 4f;
        return new float[]{pitch, roll, Math.max(0f, avg - mid)};
    }
    /** The ground height under one of a vehicle's wheels (at its own place in the vehicle). */
    static float wheelY(Car c, float wx, float wz, float lift) {
        if (!Ground.on() || c.air >= 0f || c.flying() || c.onTop > 0.05f) return lift;
        float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw);
        return Ground.at(c.x + wx * cy + wz * sy, c.z - wx * sy + wz * cy);
    }

    private void drawMod(Characters people, Car c) throws Exception {
        Kind k = c.kind;
        int si = Math.max(0, Math.min(k.skinTex.length - 1, c.paint));
        if (k.skinTex.length > 0 && k.skinTex[si] == 0) k.skinTex[si] = people.texture(k.skins[si]);
        int tex = k.skinTex.length > 0 ? k.skinTex[si] : 0;
        float lift = c.baseY();
        float[] sl = slopeOf(c);
        lift += sl[2];
        // Cairn's rule for every vehicle: it drives along +z of its script (where its front wheels are, "front = true");
        // like the game's cars, the model is turned half round to face that way; model { rotate } in a mod's script adds to it
        // vehicle model files face -z (the game turns every vehicle model half round, as Cairn does for the game's cars)
        Matrix4f m = new Matrix4f().translate(c.x, lift, c.z).rotateY(c.yaw + (float) Math.PI).rotateX(c.pitch + sl[0]).rotateZ(-c.roll + sl[1])
                .translate(k.modelOffset[0] * k.scale, k.modelOffset[1] * k.scale, k.modelOffset[2] * k.scale)
                .rotateY((float) Math.toRadians(k.modelRotate[1])).rotateX((float) Math.toRadians(k.modelRotate[0])).rotateZ((float) Math.toRadians(k.modelRotate[2]))
                .scale(k.meshScale * k.scale);
        people.drawCar(k.mesh, tex, m, false);
        // its parts' models (rotors, doors, glass, a mod's armour): where the script puts them, the ones that are showing
        if (!k.partModels.isEmpty()) {
            float t = (float) (System.nanoTime() % 1_000_000_000_000L / 1e9);
            for (int pass = 0; pass < 2; pass++) for (PartModel pm : k.partModels) {
                if (pm.glass != (pass == 1)) continue;   // glass and blurs after the solid ones
                Boolean vis = c.modelVis.get(pm.part + "/" + pm.model);
                if (vis == null) vis = !k.hiddenParts.contains(pm.part);
                if (!vis) continue;
                Matrix4f pmx = new Matrix4f().translate(c.x, lift, c.z).rotateY(c.yaw + (float) Math.PI).rotateX(c.pitch + sl[0]).rotateZ(-c.roll + sl[1])
                        .translate(k.modelOffset[0] * k.scale, k.modelOffset[1] * k.scale, k.modelOffset[2] * k.scale)
                        .translate(-pm.off[0] * k.scale, pm.off[1] * k.scale, -pm.off[2] * k.scale)
                        .rotateY((float) Math.toRadians(k.modelRotate[1] + pm.rot[1])).rotateX((float) Math.toRadians(k.modelRotate[0] + pm.rot[0])).rotateZ((float) Math.toRadians(k.modelRotate[2] + pm.rot[2]));
                // a looping part animation (a rotor's "Run"): Cairn turns the part about its hub
                if (c.partAnim.containsKey(pm.part)) {
                    float spin = t * 28f;
                    if (pm.part.toLowerCase(java.util.Locale.ROOT).contains("tail")) pmx.rotateX(spin); else pmx.rotateY(spin);
                }
                pmx.scale(k.meshScale * pm.scale * k.scale);
                people.drawCar(pm.mesh, pm.tex != 0 ? pm.tex : tex, pmx, pm.glass);
            }
        }
        for (int wi = 0; wi < (k.noDrive ? 0 : k.wheels.length); wi++) {
            float[] w = k.wheels[wi];
            boolean own = wi < k.wheelModels.length && k.wheelModels[wi] != null;
            if (!own && k.wheelModels.length > 0) continue;   // a mod's hidden balance wheel
            float steer = w[2] > 0f ? c.steer * 0.45f : 0f;
            if (own) {
                // the wheel model sits off to one side in its file: centre it where the game would draw it
                float cx = k.wheelCx[wi], at = w[0] - Math.signum(w[0]) * Math.abs(cx);
                Matrix4f wm = new Matrix4f().translate(c.x, wheelY(c, at, w[2], lift) + k.wheelR, c.z).rotateY(c.yaw).translate(at, 0f, w[2]).rotateY(steer).rotateX(c.spin).translate(-cx, 0f, 0f).scale(k.meshScale * k.scale);
                people.drawCar(k.wheelModels[wi], k.wheelModelTex[wi] != 0 ? k.wheelModelTex[wi] : tex, wm, false);
            } else if (wheelMesh != null) {
                Matrix4f wm = new Matrix4f().translate(c.x, wheelY(c, w[0], w[2], lift) + k.wheelR, c.z).rotateY(c.yaw).translate(w[0], 0f, w[2]).rotateY(steer).rotateX(c.spin).scale(0.3f, k.wheelR, k.wheelR);
                people.drawCar(wheelMesh, wheelTex, wm, false);
            }
        }
    }

    void save(Properties p) {
        StringBuilder b = new StringBuilder();
        for (Car c : cars) if (c.air < 0f) b.append(b.length() == 0 ? "" : ";").append(c.kind.id).append(',').append(c.x).append(',').append(c.z).append(',').append(c.yaw).append(',').append(c.fuel).append(',').append(c.body).append(',').append(c.paint).append(',').append(c.id.replace(',', '_'));
        p.setProperty("cars", b.toString());
        p.setProperty("carsSeen", String.join(";", seen));
        p.setProperty("carsUnlocked", String.join(";", unlocked));
        p.setProperty("driving", driving == null ? "" : driving.id.replace(',', '_'));
    }

    void load(Properties p) {
        reset();
        for (String s : p.getProperty("carsSeen", "").split(";")) if (!s.isEmpty()) seen.add(s);
        unlocked.clear();
        for (String s : p.getProperty("carsUnlocked", "").split(";")) if (!s.isEmpty()) unlocked.add(s);
        String drv = p.getProperty("driving", "");
        for (String s : p.getProperty("cars", "").split(";")) {
            String[] a = s.split(",");
            if (a.length < 8 || !kinds.containsKey(a[0])) continue;
            Car c = new Car();
            c.kind = kinds.get(a[0]); c.x = Float.parseFloat(a[1]); c.z = Float.parseFloat(a[2]); c.yaw = Float.parseFloat(a[3]); c.fuel = Float.parseFloat(a[4]); c.body = Float.parseFloat(a[5]); c.paint = Integer.parseInt(a[6]); c.id = a[7];
            cars.add(c);
            if (a[7].equals(drv)) { driving = c; c.engine = c.fuel > 0f && c.body > 0f; }
        }
    }
}
