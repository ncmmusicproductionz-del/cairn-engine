package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.pack.PackDiscovery;
import cairn.asset.swap.SwapService;
import cairn.frame.ActorList;
import cairn.frame.FrameSnapshot;
import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
import cairn.host.CairnSettings;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import cairn.view.MouseLook;
import cairn.view.ViewMode;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Random;

import static cairn.render.GlSmokeTest.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Cairn360's test area: a small walkable place drawn by the real renderer, outside the game.
 * Settings are read live from the player's files but only ever written to the private copy
 * under -Duser.home, so nothing here can change the player's settings.
 */
public final class TestArea {
    /** The size everything is laid out in. The real picture can be any size: RW by RH. */
    static final int W = 1600, H = 900;
    static int RW = W, RH = H, gameTex;
    static boolean fullscreen, fullscreenWanted, fsChecked;
    static void cursorAt(long w, double[] x, double[] y) {
        glfwGetCursorPos(w, x, y);
        int[] ww = new int[1], wh = new int[1];
        glfwGetWindowSize(w, ww, wh);
        if (ww[0] > 0 && wh[0] > 0) { x[0] *= W / (double) ww[0]; y[0] *= H / (double) wh[0]; }
    }
    private static Path windowFile() { return realHome.resolve("cairn/cairn_window.txt"); }
    static void setFullscreen(long w, boolean on) {
        fullscreen = on;
        if (on) {
            long mon = glfwGetPrimaryMonitor();
            org.lwjgl.glfw.GLFWVidMode vm = glfwGetVideoMode(mon);
            glfwSetWindowMonitor(w, mon, 0, 0, vm.width(), vm.height(), vm.refreshRate());
        } else {
            glfwSetWindowMonitor(w, 0, 80, 60, W, H, GLFW_DONT_CARE);
        }
        try { Files.createDirectories(windowFile().getParent()); Files.writeString(windowFile(), on ? "fullscreen" : "window"); } catch (Exception e) { System.out.println("window choice not saved: " + e); }
        if (menu != null) menu.fullscreenShown = on;
    }
    /** The window changed size: the picture follows it. */
    static void matchWindow(long w) {
        int[] fw = new int[1], fh = new int[1];
        glfwGetFramebufferSize(w, fw, fh);
        if (fw[0] <= 0 || fh[0] <= 0 || (fw[0] == RW && fh[0] == RH)) return;
        RW = fw[0]; RH = fh[0];
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, RW, RH, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindTexture(GL_TEXTURE_2D, 0);
        System.out.printf("picture now %d x %d%n", RW, RH);
    }
    static CairnRenderer renderer;
    static CameraRig rig;
    static Path mod;
    static int gameFbo;
    static float orthoHalf = H * 0.5f * (float) Math.sqrt(2) / 128f;
    // A Riverside street, in the game's own world coordinates
    static float PX0 = 6443.5f, PZ0 = 5565.5f;
    static AssetRegistry assets;
    static RiverMap map;
    static Characters people;
    static Characters.Look playerLook;
    static Characters.Look[] zombieLooks;
    static Characters.Clip cIdle, cWalk, cRun, cAttack, zWalk, zIdle, zAttack;
    static float clipTime, attackTime = -1f;
    static boolean hasPeople, inWorld;
    static GameMenu menu;
    static Inventory inv;
    static Characters.Clip zFall, zDeath, zStagger, zLunge;
    static Characters.Clip[] zWalks, zSprints, zHits;
    static final Characters.Anim heroAnim = new Characters.Anim();
    static final java.util.Map<float[], Characters.Anim> zAnims = new java.util.IdentityHashMap<>();
    /** The speed feet are really going at: from how far the person actually moved. */
    static float footRate(Characters.Anim a, float x, float z, float dt, Characters.Mesh body, Characters.Clip c) {
        if (dt > 0f) {
            float v = Float.isNaN(a.lastX) ? 0f : (float) Math.hypot(x - a.lastX, z - a.lastZ) / dt;
            if (v > 25f) v = 0f;          // moved by a cut, not by feet
            a.speed += (v - a.speed) * Math.min(1f, dt * 10f);
            a.lastX = x; a.lastZ = z;
        }
        if (!c.loop || a.speed < 0.2f) return 1f;
        return Math.max(0.45f, Math.min(2.4f, a.speed / people.groundSpeed(body, c)));
    }
    static long window;
    static Characters.Mesh bodyMale, bodyFemale, hairMale, hairFemale;
    // drawn inside out: what's nearest the skin first
    static final List<String> LAYERS = List.of("underwear", "underwearbottom", "underweartop", "socks", "shoes", "tanktop", "tshirt", "shortsleeveshirt", "shirt", "sweater", "pants", "pants_skinny", "shortpants", "skirt", "longskirt", "dress", "longdress", "jacket", "jacketsuit", "jacket_bulky");

    /** Rebuilds how the player looks from the body and everything they're wearing. */
    /** The clothes someone was wearing when it happened: a top, trousers and shoes from the game's own wardrobe, dirtied. */
    static void dressAny(Characters.Look l, boolean fem, java.util.Random r, Characters.Mesh body) throws Exception {
        float dirt = 0.62f + r.nextFloat() * 0.18f;
        float[] tint = {dirt, dirt * 0.94f, dirt * 0.86f};
        float grow = 0.002f;
        for (String[] want : new String[][]{{"tshirt", "shirt", "sweater"}, {"pants"}, {"shoes"}}) {
            List<Inventory.Item> from = new ArrayList<>();
            java.util.Set<String> seenC = new java.util.HashSet<>();
            for (Inventory.Item it : inv.items.values()) {
                if (it.clothing.isEmpty() || !seenC.add(it.clothing)) continue;
                String loc = it.location.replace("base:", "").toLowerCase(java.util.Locale.ROOT);
                for (String w : want) if (loc.equals(w)) from.add(it);
            }
            from.sort(java.util.Comparator.comparing(it -> it.clothing));
            for (int tries = 0; tries < 8 && !from.isEmpty(); tries++) {
                Inventory.ClothingDef d = inv.clothing(from.get(r.nextInt(from.size())).clothing);
                String model = fem ? d.female : d.male;
                if (!d.bases.isEmpty()) {
                    int t = people.texture(d.bases.get(r.nextInt(d.bases.size())));
                    if (t == 0) continue;
                    l.add(body, t, true, tint, 0f, null);
                    break;
                }
                if (model.isEmpty() || d.textures.isEmpty() || d.isStatic) continue;
                Characters.Mesh m = people.modelFile(model);
                int t = people.texture(d.textures.get(r.nextInt(d.textures.size())));
                if (m == null || t == 0) continue;
                l.add(m, t, false, tint, grow, null);
                grow += 0.0025f;
                break;
            }
        }
    }
    /** A piece of the game's clothing with a shape of its own, put on a look. */
    static void dress(Characters.Look l, String clothing, boolean fem) throws Exception {
        Inventory.ClothingDef d = inv.clothing(clothing);
        String model = fem ? d.female : d.male;
        if (model.isEmpty()) return;
        Characters.Mesh m = people.modelFile(model);
        int t = d.textures.isEmpty() ? 0 : people.texture(d.textures.get(0));
        if (m == null || t == 0) return;
        boolean attached = d.isStatic && !d.bone.isEmpty();
        l.add(m, t, false, null, attached ? 0f : 0.004f, attached ? d.bone : null);
    }
    /** A body: its skin, its clothes (painted on and shaped), then hair and beard. */
    static Characters.Look buildLook(boolean fem, int skin, List<Inventory.Stack> worn, String hair, int hairColour, String beard) throws Exception {
        Characters.Look l = new Characters.Look();
        String skinTex = (fem ? "Body/FemaleBody0" : "Body/MaleBody0") + (Math.floorMod(skin, 5) + 1);
        int skinT = people.texture(skinTex);
        if (skinT == 0) skinT = people.texture(fem ? "Body/FemaleBody01" : "Body/MaleBody01");
        l.add(fem ? bodyFemale : bodyMale, skinT, false, new float[]{0.95f, 0.9f, 0.88f}, 0f, null);
        List<Inventory.Stack> order = new ArrayList<>(worn);
        order.sort(java.util.Comparator.comparingInt(st -> { int i = LAYERS.indexOf(st.item.location.replace("base:", "")); return i < 0 ? 99 : i; }));
        float grow = 0.002f;
        // first what's painted on the skin, then what has its own shape
        for (Inventory.Stack st : order) {
            Inventory.ClothingDef d = inv.clothing(st.item.clothing);
            if (d.bases.isEmpty()) continue;
            int t = people.texture(d.bases.get(Math.floorMod(st.variant, d.bases.size())));
            if (t != 0) l.add(fem ? bodyFemale : bodyMale, t, true, st.tint, 0f, null);
        }
        for (Inventory.Stack st : order) {
            Inventory.ClothingDef d = inv.clothing(st.item.clothing);
            String model = fem ? d.female : d.male;
            if (model.isEmpty()) continue;
            Characters.Mesh m = people.modelFile(model);
            if (m == null) continue;
            int t = d.textures.isEmpty() ? 0 : people.texture(d.textures.get(Math.floorMod(st.variant, d.textures.size())));
            if (t == 0 && !d.bases.isEmpty()) t = people.texture(d.bases.get(Math.floorMod(st.variant, d.bases.size())));
            if (t == 0) continue;
            boolean attached = d.isStatic && !d.bone.isEmpty();
            l.add(m, t, false, st.tint, attached ? 0f : grow, attached ? d.bone : null);
            if (!attached) grow += 0.0025f;
        }
        boolean hatOn = false;
        for (Inventory.Stack s2 : order) if (s2.item.location.toLowerCase(java.util.Locale.ROOT).contains("hat")) hatOn = true;
        float[] hc = Inventory.HAIR[Math.floorMod(hairColour, Inventory.HAIR.length)];
        people.putHair(l, fem, hair, hatOn, hc);
        if (!fem) people.putBeard(l, beard, hc);
        return l;
    }
    static void refreshLook() throws Exception {
        inv.lookChanged = false;
        boolean fem = inv.female;
        if (inv.hairStyle.isEmpty() || people.hair(fem, inv.hairStyle) == null) { inv.hairStyle = people.anyHair(fem, rnd); inv.hairColour = rnd.nextInt(Inventory.HAIR.length - 1); }
        Characters.Look l = buildLook(fem, inv.skin, inv.worn, inv.hairStyle, inv.hairColour, inv.beard);
        if (inv.equipped != null && !inv.equipped.item.weaponSprite.isEmpty() && !inv.equipped.item.ranged && !ridingShown) {
            String[] wm = people.weaponModel(inv.equipped.item.weaponSprite);
            if (wm == null) System.out.println("no model script for " + inv.equipped.item.weaponSprite);
            else {
                Characters.Mesh mesh = people.modelFile(wm[0]);
                int wt = people.texture(wm[1]);
                if (mesh != null && wt != 0) {
                    l.add(mesh, wt, false, null, 0f, wm[2]);
                    // weapons are made in metres, the body isn't
                    l.attachScale.put(l.meshes.size() - 1, inv.equipped.item.ranged ? 2f : 1f);
                    float lo = 1e9f, hi = -1e9f;
                    if (mesh.bindPos != null) for (int k = 1; k < mesh.bindPos.length; k += 3) { lo = Math.min(lo, mesh.bindPos[k]); hi = Math.max(hi, mesh.bindPos[k]); }
                    System.out.printf("weapon %s: %s height in file %.3f, unit %.5f, bones %d%n", inv.equipped.item.weaponSprite, wm[0], hi - lo, people.unit, mesh.bones == null ? -1 : mesh.bones.length);
                }
            }
        }
        playerLook = l;
    }
    static StaticBatch[] latest = new StaticBatch[1];
    static String character = "Survivor", professionName = "", locationName = "";
    static int presetIndex, dayNumber = 1;
    static float hour = 9f, dayMinutes = 120f;
    static Path saveFile;
    static long nextCellCheck;
    static int clicksSeen;
    static boolean builtVanilla;
    static Path lookFile;
    static void saveLookChoice() {
        try { Files.writeString(lookFile, map.vanillaLook ? "vanilla" : "cairn"); } catch (Exception e) { System.out.println("look not saved: " + e); }
    }
    static boolean invLeft, invRight;
    /** The game's own front end (its main menu and the screens it opens) is up in place of Cairn's title. */
    static volatile boolean frontShown;
    static boolean frontBroken;
    /** Cairn's world-create screen asked for a mod's game-menu panel (Crossed's difficulty cards): show it, Esc closes. */
    static volatile boolean frontRequested;
    static boolean syncFrontEnd() {
        boolean want = !inWorld && menu.screen == GameMenu.Screen.TITLE && !cairnMenu.open && !frontBroken && Cairn.frontEnd != null
                && CairnSettings.flag("luaMenus", false);
        if (frontRequested && !inWorld) want = true;
        if (want != frontShown) {
            boolean ok = Cairn.frontEnd == null || Cairn.frontEnd.show(want);
            // a screen half-built (one of its panels needs data Cairn doesn't have yet) still draws:
            // the game's main menu is up, so keep it rather than dropping back to Cairn's title
            if (want && !ok && Cairn.frontEnd != null && Cairn.frontEnd.visible()) ok = true;
            if (want && !ok) { frontBroken = true; want = false; frontRequested = false; System.out.println("game main menu failed: using Cairn's"); }
            frontShown = want;
            if (frontShown && frontRequested) Cairn.frontEnd.call("eval", "CrossedDifficultyScreen and CrossedDifficultyScreen.open()");
            if (!frontShown) frontRequested = false;
        }
        return frontShown;
    }
    /** The game's own inventory window is showing (it stands in for Cairn's while the setting is on); broken = it failed, so Cairn's is used. */
    static boolean luaInvShown, luaInvBroken;
    static void syncLuaInv() {
        // closed with the window's own close button: Cairn's inventory is closed too
        if (luaInvShown && inv.open && Cairn.luaInventoryVisible != null && !Cairn.luaInventoryVisible.getAsBoolean()) inv.open = false;
        boolean want = inv.open && !luaInvBroken && Cairn.luaInventory != null && CairnSettings.flag("luaInventory", true);
        if (want == luaInvShown) return;
        if (Cairn.luaInventory != null) {
            boolean ok = Cairn.luaInventory.test(want);
            if (want && !ok) { luaInvBroken = true; want = false; Cairn.luaInventory.test(false); System.out.println("game inventory window failed: using Cairn's"); }
        }
        luaInvShown = want;
    }
    static int[] doorNear, testDoor, testStair, windowNear, testWindow, switchNear;
    static float velX, velZ;
    static Characters.Clip cClimb;
    /** A jump in first person: metres off the ground and speed up. Only how high you are drawn; walking is unchanged. */
    static float jumpH, jumpV;
    static boolean jumpWas;
    static float climbT = -1f, climbFromX, climbFromZ, climbToX, climbToZ, climbFromH;
    static int climbToLevel, climbFall;

    /** Works a window: open, close or smash it. */
    static void workWindow(int[] w, boolean smash) {
        if (map.barricades.containsKey(RiverMap.windowKey(w[0], w[1], level, w[2] == 1))) { menu.toast("It's barricaded. Shift+X takes a plank off."); return; }
        String sprite = map.windowSprite(w[0], w[1], level, w[2] == 1);
        if (sprite == null) { menu.toast("There's no glass here: just climb through."); return; }
        String k = RiverMap.windowKey(w[0], w[1], level, w[2] == 1);
        int st = map.windowStates.getOrDefault(k, 0);
        if (smash) {
            if (st == 2) return;
            if (st == 1) { map.windowStates.remove(k); menu.toast("Closed the window."); builtLit = -1f; return; }
            if (map.windowVariant(sprite, 2) == null) { menu.toast("This window won't break."); return; }
            map.windowStates.put(k, 2);
            attackTime = 0f;
            menu.toast("You smashed the window. Zombies will hear that.");
            Sound.play("smashwindow", 0.9f);
            makeNoise(px, pz, 30f);
        } else {
            if (st != 0) return;
            if (!map.windowCanOpen(sprite)) { menu.toast("It's stuck. Press G to smash it."); return; }
            map.windowStates.put(k, 1);
            Sound.play("scrapingWood", 0.5f);
            makeNoise(px, pz, 5f);
        }
        builtLit = -1f;
    }

    /** Starts climbing through a window, falling if there's nothing to land on. */
    static void climbWindow(int[] w) {
        if (map.barricades.containsKey(RiverMap.windowKey(w[0], w[1], level, w[2] == 1))) { menu.toast("It's barricaded."); return; }
        boolean north = w[2] == 1;
        float toX, toZ;
        if (north) { toX = w[0] + 0.5f; toZ = pz < w[1] ? w[1] + 0.5f : w[1] - 0.5f; }
        else { toX = px < w[0] ? w[0] + 0.5f : w[0] - 0.5f; toZ = w[1] + 0.5f; }
        int tl = level;
        int tx = (int) Math.floor(toX), tz = (int) Math.floor(toZ);
        while (tl > 0 && !map.hasFloor(tx, tz, tl)) tl--;
        if (map.blockedAt(toX, toZ, 0.2f, tl)) { menu.toast("Something's in the way."); return; }
        climbFromX = px; climbFromZ = pz; climbFromH = playerZ; climbToX = toX; climbToZ = toZ;
        climbToLevel = tl; climbFall = level - tl; climbT = 0f;
        fx = toX - px; fz = toZ - pz;
        float fl = Math.max(0.01f, (float) Math.hypot(fx, fz)); fx /= fl; fz /= fl;
        wasSmashed = map.windowState(w[0], w[1], level, north) == 2;
    }
    static boolean wasSmashed;
    static final Needs needs = new Needs();
    static final Health health = new Health();
    static final World world = new World();
    static final Skills skills = new Skills();
    static final Crafting crafting = new Crafting();
    static final Vehicles vehicles = new Vehicles();
    static final Land land = new Land();
    static float landWait, fpsCheck, fpsLimit;
    static boolean vsyncNow;
    static long frameStart = System.nanoTime();

    /** A swig from a bottle: clean if it came from a tap or was boiled. */
    static void drinkBottle(Inventory.Stack st) {
        if (st.ammo <= 0) return;
        st.ammo--;
        needs.thirst = Math.max(0f, needs.thirst - 0.3f);
        Sound.play("PZ_DrinkingFromBottle", 0.6f);
        if (!st.cooked) { health.sick = Math.min(1f, health.sick + 0.25f); menu.toast("That water wasn't clean."); }
        if (st.ammo == 0) st.cooked = false;
    }
    static boolean cleanWaterHere() {
        return waterNear && map.within(px, pz, level, 1.5f, map.cleanWater, world.waterOn(dayNumber) ? null : map.noWaterLeft);
    }
    /** A drink from whatever's here. Taps and rain barrels are safe; ponds and rivers can make you ill. */
    static void drinkHere() {
        boolean clean = cleanWaterHere();
        fillBottles(clean);
        needs.thirst = Math.max(0f, needs.thirst - 0.3f);
        Sound.play("PZ_DrinkingFromTap", 0.6f);
        if (clean) menu.toast(needs.thirst <= 0f ? "You drank your fill." : "You had a drink.");
        else { health.sick = Math.min(1f, health.sick + 0.2f); menu.toast("That water isn't clean. It might make you ill: boil what you can."); }
    }
    /** Fills every empty bottle you're carrying. */
    static void fillBottles(boolean clean) {
        int n = 0;
        for (Inventory.Stack st : inv.carried) if (Land.isBottle(st.item) && st.ammo < 5) { if (st.ammo > 0 && st.cooked != clean) st.cooked = false; else st.cooked = clean; st.ammo = 5; n++; }
        if (n > 0) { Sound.play("PZ_GetWater", 0.5f); menu.toast(n == 1 ? "You filled a bottle." : "You filled " + n + " bottles."); }
    }
    static float reloadLeft, gunFlash, gunKick;
    static boolean triggerHeld;
    static Inventory.Stack reloading;
    static Characters.Clip cWalkHand, cWalkRifle, cAimHand, cAimRifle, cShootHand, cShootRifle;
    static final java.util.Map<String, Integer> looseRounds = new java.util.HashMap<>();
    static int shotsFired, shotsHit;
    static float[] paneData = new float[0];

    /** The item that holds rounds for a gun's ammo type. */
    static String ammoItem(String type) {
        String t = type.replace("base:", "").toLowerCase(java.util.Locale.ROOT);
        if (t.contains("shotgun")) return inv.items.containsKey("Base.ShotgunShells") ? "Base.ShotgunShells" : null;
        String digits = t.replaceAll("\\D", "");
        for (String id : new String[]{"Base.Bullets" + digits, "Base." + digits + "Bullets", "Base.Bullets" + digits + "mm"}) if (inv.items.containsKey(id)) return id;
        return null;
    }
    static int roundsCarried(String type) {
        String item = ammoItem(type);
        int n = looseRounds.getOrDefault(type, 0);
        if (item == null) return n;
        for (Inventory.Stack st : inv.carried) {
            if (st.item.id.equals(item)) n += Math.max(1, st.item.count);
            else if (st.item.id.equalsIgnoreCase(item + "Box")) n += 30;
        }
        return n;
    }
    /** Takes rounds out of what you're carrying. */
    static int takeRounds(String type, int want) {
        int got = 0, have = looseRounds.getOrDefault(type, 0);
        String item = ammoItem(type);
        while (got < want) {
            if (have > 0) { int t = Math.min(have, want - got); have -= t; got += t; continue; }
            Inventory.Stack found = null;
            if (item != null) for (Inventory.Stack st : inv.carried) if (st.item.id.equals(item) || st.item.id.equalsIgnoreCase(item + "Box")) { found = st; break; }
            if (found == null) break;
            inv.carried.remove(found);
            have += found.item.id.equals(item) ? Math.max(1, found.item.count) : 30;
        }
        looseRounds.put(type, have);
        return got;
    }
    /** The fullest magazine in your pockets for this gun, or null. */
    static Inventory.Stack bestMagazine(Inventory.Stack gun) {
        Inventory.Stack best = null;
        for (Inventory.Stack st : inv.carried) if (st.item.magazine() && st.item.gunTypes.contains(gun.item.id) && (best == null || st.ammo > best.ammo)) best = st;
        return best;
    }
    /** Pushes loose rounds into a magazine you're holding. */
    static void loadMagazine(Inventory.Stack mag) {
        int room = mag.item.clip - mag.ammo;
        if (room <= 0) { menu.toast("The magazine is full."); return; }
        int got = takeRounds(mag.item.ammoType, room);
        if (got <= 0) { menu.toast("You've no rounds for this."); Sound.play("stormy9mmClick", 0.6f); return; }
        mag.ammo += got;
        gain("Reloading", 0.5f);
        Sound.play("stormy9mmClipLoad", 0.6f);
        menu.toast("Loaded " + got + " into the magazine (" + mag.ammo + "/" + mag.item.clip + ").");
    }
    /** Swaps the gun's magazine for a fuller one from your pockets; the old one, with what's left in it, goes back. */
    static boolean swapMagazine(Inventory.Stack gun, Inventory.Stack mag) {
        Inventory.Item type = mag.item;
        if (gun.ammo > 0) { Inventory.Stack old = new Inventory.Stack(type); old.ammo = gun.ammo; inv.carried.add(old); }
        gun.ammo = mag.ammo;
        inv.carried.remove(mag);
        swingCd = Math.max(swingCd, 1.1f);
        Sound.play("stormy9mmClipEject", 0.7f);
        menu.toast("New magazine in (" + gun.ammo + " rounds).");
        return true;
    }
    static void reload() {
        Inventory.Stack gun = inv.equipped;
        if (gun != null && gun.item.magazine()) { loadMagazine(gun); return; }
        if (gun == null || !gun.item.ranged || reloadLeft > 0f) return;
        Inventory.Stack mag = bestMagazine(gun);
        if (mag != null && mag.ammo > gun.ammo) { swapMagazine(gun, mag); gain("Reloading", 2f); return; }
        if (gun.ammo >= gun.item.clip) { menu.toast("It's already full."); return; }
        if (roundsCarried(gun.item.ammoType) <= 0) { menu.toast("You've no rounds for this."); Sound.play("stormy9mmClick", 0.6f); return; }
        reloading = gun;
        boolean oneByOne = Guns.oneAtATime(gun.item);
        reloadLeft = oneByOne ? Math.max(0.45f, 0.75f - 0.03f * skills.of("Reloading")) : Math.max(1.5f, 2.3f - 0.08f * skills.of("Reloading"));
        Guns.reloadTotal = reloadLeft;
        boolean shells = gun.item.reloadKind.contains("shotgun");
        Sound.play(shells ? "stormyShotgunInsertRound" : gun.item.reloadKind.contains("bolt") ? "stormyRifleInsertRound" : "stormy9mmClipEject", 0.7f);
    }
    static void killZombie(float[] q) {
        if (Boolean.getBoolean("cairn.npccheck") && Npcs.of(q) != null) { System.out.println("CHECK npc body killed in the engine (hp " + q[3] + ")"); new Throwable().getStackTrace(); for (StackTraceElement el : java.util.Arrays.copyOf(new Throwable().getStackTrace(), 5)) System.out.println("CHECK   " + el); }
        q[17] += 1f;   // a new life for this row: mods holding the old zombie see it dead
        kills++;
        Mods.zombieKilled(q[0], q[1]);
        Sound.at((int) q[5] % zombieLooks.length >= 2 ? Sound.pick("PZ_Female_zombie_Death_0", 4, 1) : Sound.pick("PZ_MaleDeath_0", 7, 1), q[0], q[1], 0.7f, 30f);
        boolean wasDown = ZombieDown.down(q);
        inv.addCorpse(q[0], q[1], q[7], (int) q[5], (int) q[5] % zombieLooks.length >= 2, (int) q[8]);
        Mods.deadBodySpawn(q[0], q[1]);   // Zomboid's OnDeadBodySpawn (Crossed's corpse decor listens)
        // killed on the ground: the body is already down, so it doesn't play the standing death fall
        if (wasDown && !inv.corpses.isEmpty()) inv.falling.remove(inv.corpses.get(inv.corpses.size() - 1));
        ZombieDown.forget(q);
        spawn(q);
    }
    /** How far a shot can stray right now, in degrees. */
    static float spreadDegrees() {
        Inventory.Stack gun = inv.equipped;
        if (gun == null || !gun.item.ranged) return 0f;
        float base = 6f * 50f / Math.max(20f, gun.item.hitChance);
        float move = !moving ? 0f : running ? 5f : 1.6f;
        float aim = aiming ? (aimFirst ? 0.14f : 0.35f) : 1f;
        return (base + move) * aim * (1f - 0.06f * skills.of("Aiming")) + spreadNow;
    }

    /** Pulling the trigger: each bullet flies its own line and stops at the first thing it meets. */
    static void shoot(boolean first) {
        Inventory.Stack gun = inv.equipped;
        boolean oneAtATime = Guns.oneAtATime(gun.item);
        if (reloadLeft > 0f && oneAtATime && gun.ammo > 0 && !triggerHeld) { reloadLeft = 0f; reloading = null; }
        if (reloadLeft > 0f || swingCd > 0f) return;
        if (!gun.item.autoFire && triggerHeld) return;
        triggerHeld = true;
        if (gun.ammo <= 0) {
            swingCd = 0.3f; Sound.play("stormy9mmClick", 0.7f);
            if (roundsCarried(gun.item.ammoType) > 0) reload(); else menu.toast("Out of ammo.");
            return;
        }
        gun.ammo--;
        if (Mods.unlimitedAmmo) gun.ammo = Math.max(gun.ammo, 1);
        shotsFired++;
        swingCd = Math.max(0.09f, gun.item.recoil / 60f * (1f - 0.02f * skills.of("Aiming")));
        GunModels.Model gunModel = GunModels.of(people, gun.item);
        if (gunModel.style.equals("pump") || gunModel.style.equals("bolt") || gunModel.style.equals("lever")) swingCd = Math.max(swingCd, 0.72f);
        Guns.fired(gunModel, gun.ammo == 0);
        attackTime = 0f; gunFlash = 0.06f; gunKick = 1f;
        String kind = gun.item.reloadKind;
        boolean shotgun = kind.contains("shotgun");
        Sound.play(shotgun ? "stormyShotgunFire" : kind.contains("bolt") ? "stormyRifleFire" : gun.item.weaponSprite.contains("Revolver") ? "stormyRevolverFire" : "stormy9mmFire", 0.85f, 0f, 0.97f + rnd.nextFloat() * 0.06f);
        if (shotgun) { cycleSound = "stormyShotgunPump"; cycleWait = 0.3f; }
        else if (kind.contains("nomag")) { cycleSound = "stormyRifleCock"; cycleWait = 0.3f; }
        makeNoise(px, pz, Math.min(70f, gun.item.soundRadius * 0.5f));
        gain("Aiming", 0.6f);
        float eye = playerZ * CameraRig.LEVEL_HEIGHT + (first ? 1.4f : 1.3f);
        float reachOut = first ? 1.25f : 0.65f;
        float ox = px + fx * reachOut, oz = pz + fz * reachOut;
        if (first) eye -= 0.12f;
        if (Guns.placed) { ox = Guns.muzzle.x; eye = Guns.muzzle.y; oz = Guns.muzzle.z; }
        fxFlash.add(new float[]{ox, eye, oz, (shotgun ? 0.2f : 0.13f) * (first ? 0.55f : 1f), 0.05f});
        float heading = (float) Math.atan2(fx, fz), range = Math.max(4f, gun.item.range);
        float spread = (float) Math.toRadians(spreadDegrees()) + (shotgun ? 0.09f : 0f);
        int pellets = shotgun ? 7 : 1;
        for (int p = 0; p < pellets; p++) {
            float ang = heading + (float) (rnd.nextGaussian() * spread * 0.5);
            float dx = (float) Math.sin(ang), dz = (float) Math.cos(ang);
            // the first wall along the line
            float wall = range;
            float lx = px, lz = pz;
            for (float t = 0.5f; t <= range; t += 0.5f) {
                float nx = px + dx * t, nz = pz + dz * t;
                if (!map.sees(lx, lz, nx, nz, level)) { wall = t; break; }
                lx = nx; lz = nz;
            }
            // the nearest zombie before it
            float[] who = null; float bestT = wall, off = 0f;
            for (float[] q : zs) {
                if (Math.abs(q[9] - playerZ) > 0.8f) continue;
                float qx = q[0] - px, qz = q[1] - pz, t = qx * dx + qz * dz;
                if (t <= 0f || t >= bestT) continue;
                float side = Math.abs(qx * dz - qz * dx);
                if (side > 0.42f) continue;
                who = q; bestT = t; off = side;
            }
            float duelT = Duel.onLine(px, pz, dx, dz, bestT);
            if (duelT > 0f) {
                fxLines.add(new float[]{ox, eye, oz, px + dx * duelT, eye - 0.1f, pz + dz * duelT, 1f, 0.85f, 0.45f, 0.05f, 0.05f});
                spark(px + dx * duelT, eye - 0.15f, pz + dz * duelT, 0.55f, 0.04f, 0.03f, 10);
                shotsHit++;
                Duel.botHit();
                continue;
            }
            Horses.Horse shotHorse = Horses.onLine(px, pz, dx, dz, bestT);
            if (shotHorse != null) {
                float at = (shotHorse.x - px) * dx + (shotHorse.z - pz) * dz;
                fxLines.add(new float[]{ox, eye, oz, px + dx * at, eye - 0.1f, pz + dz * at, 1f, 0.85f, 0.45f, 0.05f, 0.05f});
                Horses.hit(shotHorse, gun.item.minDmg + rnd.nextFloat() * Math.max(0f, gun.item.maxDmg - gun.item.minDmg));
                continue;
            }
            Animals.Animal shotAnimal = Animals.onLine(px, pz, dx, dz, bestT);
            if (shotAnimal != null) {
                float at = (shotAnimal.x - px) * dx + (shotAnimal.z - pz) * dz;
                fxLines.add(new float[]{ox, eye, oz, px + dx * at, eye - 0.1f, pz + dz * at, 1f, 0.85f, 0.45f, 0.05f, 0.05f});
                float adm = gun.item.minDmg + rnd.nextFloat() * Math.max(0f, gun.item.maxDmg - gun.item.minDmg);
                Animals.hit(shotAnimal, adm * 2f);
                gain("Aiming", 1f);
                continue;
            }
            float ex = px + dx * bestT, ez = pz + dz * bestT;
            fxLines.add(new float[]{ox, eye, oz, ex, eye - 0.1f, ez, 1f, 0.85f, 0.45f, 0.05f, 0.05f});
            if (who == null) {
                if (bestT < range) spark(ex, eye - 0.1f, ez, 0.8f, 0.75f, 0.6f, 4);
                continue;
            }
            shotsHit++;
            float dmg = gun.item.minDmg + rnd.nextFloat() * Math.max(0f, gun.item.maxDmg - gun.item.minDmg);
            dmg *= 1f + 0.04f * skills.of("Aiming");
            if (shotgun) dmg *= (bestT < 3f ? 0.6f : bestT < 7f ? 0.3f : 0.13f);
            // a shot through the middle is the killing kind
            if (off < 0.09f || rnd.nextFloat() * 100f < gun.item.crit * 0.4f) { dmg *= Math.max(1.5f, gun.item.critMul); headshots++; }
            who[3] -= dmg;
            who[4] = 0.16f; who[11] = 2f; who[14] = 6f; who[17] = 0.22f;
            spark(ex, eye - 0.15f, ez, 0.55f, 0.04f, 0.03f, 8);
            Sound.at("bathit", who[0], who[1], 0.35f, 24f);
            gain("Aiming", 2f);
            if (who[3] <= 0f) killZombie(who);
        }
        spreadNow = Math.min(9f, spreadNow + (aiming ? 0.8f : 1.6f));
        // the kick up the barrel
        if (first) MouseLook.reset((float) Math.atan2(MouseLook.forwardX(), MouseLook.forwardY()) + (rnd.nextFloat() - 0.5f) * 0.012f, Math.min(1.2f, MouseLook.pitch() + (shotgun ? 0.05f : 0.018f)));
    }
    static int headshots;
    static void spark(float x, float y, float z, float r, float g, float b, int n) {
        for (int i = 0; i < n; i++) {
            float a = rnd.nextFloat() * 6.28f, up = rnd.nextFloat() * 0.3f, len = 0.08f + rnd.nextFloat() * 0.2f;
            fxLines.add(new float[]{x, y, z, x + (float) Math.cos(a) * len, y + up, z + (float) Math.sin(a) * len, r, g, b, 0.14f, 0.14f});
        }
    }
    /** Flashes, tracers and sparks, in the people pass. */
    static void drawGunFx(float dt) {
        float fireNear = 1e9f;
        for (Land.Fire f : land.fires) {
            if (Math.hypot(f.x - px, f.z - pz) > 60f) continue;
            fireNear = Math.min(fireNear, (float) Math.hypot(f.x - px, f.z - pz));
            for (int k = 0; k < 16; k++) {
                float a = rnd.nextFloat() * 6.28f, up = rnd.nextFloat(), off = (1f - up) * 0.2f * rnd.nextFloat();
                float sway = (float) Math.sin(time * 9f + k) * 0.03f * up;
                fxFlash.add(new float[]{f.x + (float) Math.cos(a) * off + sway, f.level * CameraRig.LEVEL_HEIGHT + 0.14f + up * 0.55f, f.z + (float) Math.sin(a) * off, 0.13f - up * 0.09f, 0.001f, up});
            }
        }
        Sound.loop("campfire", fireNear < 16f ? 0.5f * (1f - fireNear / 16f) : 0f);
        if (inv.equipped != null && inv.equipped.item.ranged) {
            GunModels.Model gm = GunModels.of(people, inv.equipped.item);
            for (float[] mg : Guns.mags) {
                org.joml.Matrix4f mx = new org.joml.Matrix4f().translate(mg[0], mg[1], mg[2]).rotateY(mg[4]).translate(0f, -gm.magY, -gm.magZ);
                GunModels.drawPart(people, gm, "mag", mx);
            }
        }
        for (float[] c : Guns.brass) {
            float l = 0.02f;
            fxLines.add(new float[]{c[0], c[1], c[2], c[0] + c[3] * 0.012f + l, c[1] + c[4] * 0.012f, c[2] + c[5] * 0.012f, 0.9f, 0.68f, 0.25f, 0.016f, 0.016f});
        }
        int need = (fxLines.size() * 2 + fxFlash.size() * 6) * 7;
        if (fxData.length < need) fxData = new float[need + 700];
        int n = 0;
        for (var it = fxLines.iterator(); it.hasNext(); ) {
            float[] l = it.next();
            float a = Math.max(0f, l[9] / l[10]);
            for (int e = 0; e < 2; e++) {
                fxData[n++] = l[e * 3]; fxData[n++] = l[e * 3 + 1]; fxData[n++] = l[e * 3 + 2];
                fxData[n++] = l[6]; fxData[n++] = l[7]; fxData[n++] = l[8]; fxData[n++] = a;
            }
            l[9] -= dt;
            if (l[9] <= 0f) it.remove();
        }
        int lines = n / 7;
        float rx = -fz, rz = fx;
        for (var it = fxFlash.iterator(); it.hasNext(); ) {
            float[] f = it.next();
            float s = f[3];
            float[][] tri = {{f[0] - rx * s, f[1], f[2] - rz * s}, {f[0] + rx * s, f[1], f[2] + rz * s}, {f[0], f[1] + s, f[2]}, {f[0], f[1] - s * 0.7f, f[2]}, {f[0] + rx * s * 0.7f, f[1], f[2] + rz * s * 0.7f}, {f[0] - rx * s * 0.7f, f[1], f[2] - rz * s * 0.7f}};
            boolean flame = f.length > 5;
            float cr = 1f, cg = flame ? 0.62f - f[5] * 0.42f : 0.8f, cb = flame ? 0.14f - f[5] * 0.1f : 0.35f, ca = flame ? 0.5f - f[5] * 0.25f : 0.95f;
            for (float[] v : tri) { fxData[n++] = v[0]; fxData[n++] = v[1]; fxData[n++] = v[2]; fxData[n++] = cr; fxData[n++] = cg; fxData[n++] = cb; fxData[n++] = ca; }
            f[4] -= dt;
            if (f[4] <= 0f) it.remove();
        }
        people.drawFx(fxData, lines, n / 7 - lines);
    }
    /** Sets something down just ahead of you. */
    /** Light it, throw it where you're facing: it bursts into a patch of fire. */
    static void throwMolotov(Inventory.Stack st) {
        boolean flame = false;
        for (Inventory.Stack s0 : inv.carried) if (s0.item.tags.contains("startfire")) flame = true;
        if (!flame) { menu.toast("You need a lighter or matches to light it."); return; }
        inv.carried.remove(st);
        if (inv.equipped == st) inv.equipped = null;
        float reach = 7f, x = px + fx * reach, z = pz + fz * reach;
        for (float d = 1f; d <= reach; d += 0.5f) if (map.blockedAt(px + fx * d, pz + fz * d, 0.1f, level)) { x = px + fx * (d - 0.6f); z = pz + fz * (d - 0.6f); break; }
        Sound.play("MolotovCocktailThrow", 0.8f);
        int n = Living.startFire(x, z, level, 1);
        menu.toast(n > 0 ? "Fire!" : "It smashed, but nothing caught.");
    }
    static void placeItem(Inventory.Stack st) {
        float x = px + fx * 0.75f, z = pz + fz * 0.75f;
        if (map.blockedAt(x, z, 0.02f, level)) { x = px; z = pz; }
        inv.carried.remove(st);
        inv.worn.remove(st);
        if (inv.equipped == st) inv.equipped = null;
        st.wx = x; st.wz = z; st.wyaw = (float) Math.atan2(fx, fz);
        inv.floorBox((int) Math.floor(x), (int) Math.floor(z), level).items.add(st);
        Sound.play("PZ_PutInBag", 0.4f);
    }
    static final java.util.Map<String, Object[]> itemLook = new java.util.HashMap<>();
    /** Whatever's lying around, as the game's own small 3D models. */
    static void drawItems() {
        inv.lying(px, pz, 24f, o -> {
            Inventory.Stack st = (Inventory.Stack) o[3];
            float x = (Float) o[0], z = (Float) o[1], lv = (Float) o[2], yaw = (Float) o[4];
            if (lv > topShown) return;
            if (st.item.ranged) {     // a gun lies on its side
                GunModels.Model gm = GunModels.of(people, st.item);
                Guns.drawGun(people, gm, new org.joml.Matrix4f().translate(x, lv * CameraRig.LEVEL_HEIGHT + Ground.at(x, z) + 0.03f, z).rotateY(yaw).rotateZ((float) (Math.PI / 2)).translate(-0.02f, -0.02f, -0.1f), null);
                return;
            }
            Object[] look = itemLook.computeIfAbsent(st.item.worldModel + "|" + st.item.weaponSprite, k -> {
                try {
                    String[] m = st.item.worldModel.isEmpty() ? null : people.itemModel(st.item.worldModel);
                    if (m == null && !st.item.weaponSprite.isEmpty()) m = people.itemModel(st.item.weaponSprite);
                    if (m == null) m = people.itemModel(st.item.id.replace("Base.", ""));
                    if (m == null) return new Object[0];
                    Characters.Mesh mesh = people.modelFile(m[0]);
                    int tex = people.texture(m[1]);
                    if (mesh == null || tex == 0) return new Object[0];
                    float sc = 1f;
                    try { sc = Float.parseFloat(m[2]); } catch (NumberFormatException noScale) { sc = 1f; }
                    float[] b = people.bounds(mesh);
                    // files come in metres or in centimetres: find out which, and keep people's scale
                    float big = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2]));
                    if (big > 2f) sc = 0.01f;
                    sc *= people.unit;
                    System.out.printf("item %s: mesh %s size %.3f, drawn %.3f%n", st.item.id, m[0], big, big * sc);
                    return new Object[]{mesh, tex, sc, b};
                } catch (Exception e) { return new Object[0]; }
            });
            if (look.length == 0) return;
            Characters.Mesh mesh = (Characters.Mesh) look[0];
            float sc = (Float) look[2]; float[] b = (float[]) look[3];
            float h = b[4] - b[1], wid = Math.max(b[3] - b[0], b[5] - b[2]);
            org.joml.Matrix4f mx = new org.joml.Matrix4f().translate(x, lv * CameraRig.LEVEL_HEIGHT + Ground.at(x, z) + 0.01f, z).rotateY(yaw);
            if (h > wid * 1.4f) {          // long things lie down
                mx.translate(0f, -b[0] * sc, 0f).rotateZ((float) (Math.PI / 2)).translate(0f, -(b[1] + h / 2f) * sc, 0f);
            } else mx.translate(0f, -b[1] * sc, 0f);
            mx.scale(sc);
            people.drawCar(mesh, (Integer) look[1], mx, false);
        });
    }
    static float lootFactor = 1f, needsFactor = 1f, zombieSpeed = 1f;
    static boolean skillsOpen, craftOpen, craftLeft, powerWas = true, waterWas = true;
    static int craftScroll, craftFor = -1;
    static float craftBusy, craftTotal, practice;
    static Crafting.Recipe craftNow;
    static final CairnMenu cairnMenu = new CairnMenu();
    static final Chat chat = new Chat();
    static float f7Held;
    static boolean f7Fired, cairnLeft;
    static boolean panel() { return healthOpen || skillsOpen || craftOpen || buildOpen || worldMap.open || cairnMenu.open || chat.open || VpStyle.open || Cairn.modWindowOpen || Cooking.open; }
    static ViewMode vpWant;
    static float realDt;
    static boolean vpLeft, vpMidWas, vpHotLeft;
    static final Works works = new Works();
    static boolean buildOpen, buildLeft, placeLeft, placeRight;
    static int buildScroll;
    /** OG mode: Cairn's engine showing the game's own pictures from the game's own camera, like OpenMW with the original look. */
    static boolean og;
    static void setOg(boolean on) {
        og = on;
        map.og = on;
        map.plants3d = !on;
        map.vanillaLook = on || Files.isRegularFile(lookFile) && readLook().equals("vanilla");
        menu.vanilla = map.vanillaLook;
        builtLit = -1f;
    }
    private static String readLook() { try { return Files.readString(lookFile).trim(); } catch (Exception e) { return ""; } }
    static void buildScreen(double mx, double my, boolean click, float wheelNow) {
        float x0 = W / 2f - 560f, y0 = H / 2f - 340f, w = 1120f, h = 680f;
        quad(x0, y0, x0 + w, y0 + h, 0.07f, 0.07f, 0.08f, 0.96f);
        menu.text("Build", x0 + 26, y0 + 14, 30, false, 0.95f, 0.93f, 0.9f);
        menu.text(Controls.of("build") + ": close", x0 + w - 110, y0 + 22, 18, false, 0.7f, 0.68f, 0.64f);
        List<Works.Buildable> list = new ArrayList<>();
        for (Works.Buildable b : works.buildables) if (works.canBuild(b)) list.add(b);
        int ready = list.size();
        for (Works.Buildable b : works.buildables) if (!works.canBuild(b)) list.add(b);
        menu.text(ready + " you can build now, out of " + works.buildables.size(), x0 + 150, y0 + 22, 18, false, 0.75f, 0.73f, 0.7f);
        int rows = 13;
        buildScroll = Math.max(0, Math.min(Math.max(0, list.size() - rows), buildScroll - Math.round(wheelNow)));
        float y = y0 + 66;
        for (int i = buildScroll; i < Math.min(list.size(), buildScroll + rows); i++) {
            Works.Buildable b = list.get(i);
            boolean can = i < ready, hot = mx >= x0 + 16 && mx <= x0 + w - 16 && my >= y && my <= y + 42;
            quad(x0 + 16, y, x0 + w - 16, y + 42, hot && can ? 0.3f : 0.12f, hot && can ? 0.21f : 0.12f, hot && can ? 0.15f : 0.14f, 1f);
            float a = can ? 1f : 0.55f;
            menu.text(b.label.length() > 34 ? b.label.substring(0, 32) + "..." : b.label, x0 + 28, y + 6, 20, false, 0.95f * a, 0.93f * a, 0.9f * a);
            StringBuilder need = new StringBuilder();
            if (!b.skill.isEmpty() && !works.skilled(b)) need.append(b.skill).append(' ').append(b.level).append(", ");
            for (Crafting.Input in : b.recipe.in) need.append(need.length() == 0 ? "" : ", ").append(in.text);
            String nd = need.length() > 74 ? need.substring(0, 72) + "..." : need.toString();
            menu.text(nd, x0 + 400, y + 10, 16, false, 0.72f * a, 0.7f * a, 0.66f * a);
            if (hot && click && can) { works.begin(b); buildOpen = false; if (System.getProperty("cairn.robot") != null) System.out.println("ROBOT: build list clicked " + b.id); }
            y += 46f;
        }
    }
    static final WorldMap worldMap = new WorldMap();
    static float[] travelWanted;
    static int trips;

    /** How long a trip takes, in words. */
    static String tripWords(float tiles) {
        float h = tiles / (vehicles.driving != null ? 40000f : 5000f);
        return (h < 1f ? Math.round(h * 60f) + " minutes" : String.format("%.1f hours", h)) + (vehicles.driving != null ? " by car" : " on foot");
    }

    /** Goes somewhere else on the map: time passes and you get hungrier on the way. */
    static void travel(float[] to) throws Exception {
        for (float[] q : zs) if (q[11] >= 2f && Math.hypot(q[0] - px, q[1] - pz) < 16f) { menu.toast("You can't leave with zombies on your heels."); return; }
        Vehicles.Car car = vehicles.driving;
        if (level != 0 && car == null) { menu.toast("Get back down to the ground first."); return; }
        while (building) Thread.sleep(10);
        splash("Travelling...");
        map.loadAround(to[0], to[1], Math.max(300, BUILD_R + 60));
        float fx0 = to[0], fz0 = to[1], bx = Float.NaN, bz = 0f;
        // the nearest place you can actually stand
        s1:
        for (int r = 0; r < 240; r += 2) for (int k = 0; k < Math.max(1, 6 * r); k++) {
            double a = k * Math.PI * 2 / Math.max(1, 6 * r);
            float x = (float) Math.floor(fx0 + Math.cos(a) * r) + 0.5f, z = (float) Math.floor(fz0 + Math.sin(a) * r) + 0.5f;
            // on foot: clear of every edge round the tile, so you never arrive standing in a fence
            if (map.blockedAt(x, z, car != null ? 2.2f : 0.6f, 0) || map.inside(x, z, 0) || vehicles.inside(x, z, 0.6f)) continue;
            bx = x; bz = z; break s1;
        }
        if (Float.isNaN(bx)) { menu.toast("There's no way to get there."); return; }
        float tiles = (float) Math.hypot(bx - px, bz - pz);
        float hours = tiles / (car != null ? 40000f : 5000f);
        hour += hours;
        while (hour >= 24f) { hour -= 24f; dayNumber++; }
        period = periodFor(hour);
        needs.update(0f, hours, false, true, 0f);
        hp = Math.max(1f, Math.min(100f, hp + health.update(0f, hours)));
        land.tick(hours, false, world.airTemp(dayNumber, hour, weather), world.date(dayNumber)[0], inv, world.powerOn(dayNumber), rnd);
        if (car != null) car.fuel = Math.max(0f, car.fuel - tiles * 0.00002f);
        float keepZoom = zoom, keepTurn = turn;
        map.forgetFar(bx, bz, 3);
        locationName = worldMap.nearestTown(bx, bz);
        vehicles.nextSpawnNow();
        level = 0; playerZ = 0f;
        enterWorld(bx, bz);
        px = bx; pz = bz;
        zoom = keepZoom; turn = keepTurn;
        if (car != null) { car.x = bx; car.z = bz; car.speed = 0f; vehicles.placeDriver(); }
        flow();
        for (float[] q : zs) if (Npcs.of(q) == null) spawn(q);   // a mod's people stay where they are: the mod moves or removes them
        worldMap.marker = null;
        trips++;
        menu.toast("You reached " + locationName + ". It took " + (hours < 1f ? Math.round(hours * 60f) + " minutes." : String.format("%.1f hours.", hours)));
        Runtime rt = Runtime.getRuntime();
        System.out.printf("TRAVEL to (%.0f, %.0f), %s, %.1f hours, %d MB used%n", bx, bz, locationName, hours, (rt.totalMemory() - rt.freeMemory()) / 1048576);
    }

    /** Number keys: your weapons in a steady order; the same key again puts it away. */
    static void pickWeapon(int n) {
        List<Inventory.Stack> weapons = new ArrayList<>();
        for (Inventory.Stack st : inv.carried) if (st.item.weapon() || st.item.ranged) weapons.add(st);
        weapons.sort(java.util.Comparator.comparing(st -> st.item.name));
        if (n >= weapons.size()) { menu.toast(weapons.isEmpty() ? "You aren't carrying a weapon." : "You've only got " + weapons.size() + " weapon" + (weapons.size() == 1 ? "." : "s.")); return; }
        Inventory.Stack st = weapons.get(n);
        reloadLeft = 0f; reloading = null;
        inv.equipped = inv.equipped == st ? null : st;
        Sound.play("PZ_PutInBag", 0.35f);
        menu.toast(inv.equipped == null ? "Put away: " + st.item.name : "Holding: " + st.item.name);
    }

    /** Practice, with a word and a sound when it pays off. */
    static void gain(String skill, float amount) {
        if (skills.gain(skill, amount)) { Sound.play("levelup", 0.5f); menu.toast(skill + " went up to level " + skills.of(skill) + "!"); }
    }

    /** Carpentry on a door or window: one more plank, or one off. */
    static void barricade(int[] edge, boolean isWindow, boolean remove) {
        String k = isWindow ? RiverMap.windowKey(edge[0], edge[1], level, edge[2] == 1) : RiverMap.doorKey(edge[0], edge[1], level, edge[2] == 1);
        int n = map.barricades.getOrDefault(k, 0);
        Inventory.Stack hammer = null, plank = null, nails = null;
        for (Inventory.Stack st : inv.carried) {
            if (hammer == null && st.item.canBarricade) hammer = st;
            if (plank == null && st.item.id.equals("Base.Plank")) plank = st;
            if (nails == null && st.item.id.equals("Base.Nails")) nails = st;
        }
        if (hammer == null) { menu.toast("You need a hammer for that."); return; }
        if (remove) {
            if (n == 0) return;
            if (n == 1) map.barricades.remove(k); else map.barricades.put(k, n - 1);
            inv.carried.add(new Inventory.Stack(inv.items.get("Base.Plank")));
            Sound.play("crackwood", 0.7f);
        } else {
            if (n >= 4) { menu.toast("It can't take any more planks."); return; }
            if (plank == null || nails == null) { menu.toast("You need a plank and nails."); return; }
            inv.carried.remove(plank); inv.carried.remove(nails);
            map.barricades.put(k, n + 1);
            Sound.play("hammernail", 0.8f);
            gain("Woodwork", 8f);
            makeNoise(px, pz, 14f * skills.noise());
        }
        builtLit = -1f;
    }

    /** Levels and how close each is to the next. */
    static void skillsScreen() {
        float x0 = W / 2f - 420f, y0 = H / 2f - 345f, w = 840f, h = 690f;
        quad(x0, y0, x0 + w, y0 + h, 0.07f, 0.07f, 0.08f, 0.95f);
        menu.text(character + ", " + professionName, x0 + 26, y0 + 16, 28, false, 0.95f, 0.93f, 0.9f);
        menu.text(Controls.of("skills") + ": close", x0 + w - 110, y0 + 22, 18, false, 0.7f, 0.68f, 0.64f);
        float y = y0 + 70;
        for (String sk : Skills.SHOWN) {
            menu.text(sk.replaceAll("([a-z])([A-Z])", "$1 $2"), x0 + 30, y, 20, false, 0.9f, 0.88f, 0.84f);
            int lv = skills.of(sk);
            for (int i = 0; i < 10; i++) {
                float bx = x0 + 240 + i * 42;
                quad(bx, y + 4, bx + 38, y + 24, 0.18f, 0.18f, 0.2f, 1f);
                if (i < lv) quad(bx, y + 4, bx + 38, y + 24, 0.94f, 0.6f, 0.37f, 1f);
                else if (i == lv) quad(bx, y + 4, bx + 38 * skills.progress(sk), y + 24, 0.55f, 0.38f, 0.25f, 1f);
            }
            menu.text(String.valueOf(lv), x0 + 672, y, 20, false, 0.8f, 0.78f, 0.74f);
            y += 34f;
        }
        String t = skills.traits.isEmpty() ? "No traits" : "Traits: " + String.join(", ", new java.util.TreeSet<>(skills.traits));
        menu.text(t.length() > 90 ? t.substring(0, 88) + "..." : t, x0 + 30, y0 + h - 40, 17, false, 0.75f, 0.73f, 0.7f);
    }

    /** What your hands can make from what you're carrying. */
    static void craftScreen(double mx, double my, boolean click, float wheelNow) {
        float x0 = W / 2f - 560f, y0 = H / 2f - 340f, w = 1120f, h = 680f;
        quad(x0, y0, x0 + w, y0 + h, 0.07f, 0.07f, 0.08f, 0.96f);
        menu.text("Crafting", x0 + 26, y0 + 14, 30, false, 0.95f, 0.93f, 0.9f);
        menu.text(Controls.of("craft") + ": close", x0 + w - 110, y0 + 22, 18, false, 0.7f, 0.68f, 0.64f);
        List<Crafting.Recipe> can = new ArrayList<>();
        String[] benchName = new String[1];
        java.util.Set<String> benches = works.tagsNear(px, pz, level, benchName);
        for (Crafting.Recipe r : crafting.all) {
            if (!crafting.known(r, skills) || !crafting.canMake(r, inv.carried)) continue;
            if (!r.station.isEmpty() && java.util.Collections.disjoint(r.station, benches)) continue;
            can.add(r);
        }
        if (benchName[0] != null) menu.text("At: " + benchName[0], x0 + 800, y0 + 22, 18, false, 0.94f, 0.6f, 0.37f);
        menu.text(can.size() + " you can make now, out of " + crafting.all.size() + " recipes read from the game", x0 + 200, y0 + 22, 18, false, 0.75f, 0.73f, 0.7f);
        int rows = 13;
        craftScroll = Math.max(0, Math.min(Math.max(0, can.size() - rows), craftScroll - Math.round(wheelNow)));
        float y = y0 + 66;
        if (can.isEmpty()) menu.text("Nothing yet. Carry more: planks, tools, food, cloth...", x0 + 30, y, 22, false, 0.75f, 0.73f, 0.7f);
        for (int i = craftScroll; i < Math.min(can.size(), craftScroll + rows); i++) {
            Crafting.Recipe r = can.get(i);
            boolean hot = mx >= x0 + 16 && mx <= x0 + w - 16 && my >= y && my <= y + 42;
            quad(x0 + 16, y, x0 + w - 16, y + 42, hot ? 0.3f : 0.12f, hot ? 0.21f : 0.12f, hot ? 0.15f : 0.14f, 1f);
            menu.text(r.label.length() > 44 ? r.label.substring(0, 42) + "..." : r.label, x0 + 28, y + 6, 20, false, 0.95f, 0.93f, 0.9f);
            StringBuilder need = new StringBuilder();
            for (Crafting.Input in : r.in) need.append(need.length() == 0 ? "" : ", ").append(in.text);
            String nd = need.length() > 62 ? need.substring(0, 60) + "..." : need.toString();
            menu.text(nd, x0 + 480, y + 10, 16, false, 0.72f, 0.7f, 0.66f);
            if (hot && click && craftNow == null) { craftNow = r; craftTotal = craftBusy = r.seconds; Sound.play("PZ_Hammer", 0.3f); }
            y += 46f;
        }
        if (craftNow != null) {
            float by = y0 + h - 40;
            menu.text("Making: " + craftNow.label, x0 + 26, by - 2, 18, false, 0.94f, 0.6f, 0.37f);
            quad(x0 + 480, by, x0 + w - 26, by + 18, 0.18f, 0.18f, 0.2f, 1f);
            quad(x0 + 480, by, x0 + 480 + (w - 506) * (1f - craftBusy / Math.max(0.01f, craftTotal)), by + 18, 0.94f, 0.6f, 0.37f, 1f);
        }
    }
    static boolean healthOpen, healthLeft, sneaking;
    static float stepWait, breathWait, thumpWait, rightXNow = 1f, rightZNow;
    static int lastIll;
    static final float[] hordeAngle = {0.4f, 2.0f, 3.5f, 5.1f};
    static final float[][] hordeCentre = new float[4][2];
    static Path soundFile;

    /** A noise in the world: zombies in earshot come to look, and close ones know exactly where. */
    static void makeNoise(float x, float z, float radius) {
        Mods.worldSound(x, z, radius);   // mods hear it too (Zomboid's OnWorldSound)
        Animals.scare(x, z, radius * 1.4f);
        Horses.scare(x, z, radius * 1.2f);
        if (!zombiesOn) return;
        for (float[] q : zs) {
            float d = (float) Math.hypot(q[0] - x, q[1] - z), r = radius;
            if ((int) q[8] != level) r *= 0.7f;
            else if (!map.sees(q[0], q[1], x, z, level)) r *= 0.6f;
            if (d >= r || q[11] >= 2f) continue;
            q[11] = 1f; q[12] = x; q[13] = z; q[14] = 12f;
            if (d < r * 0.4f && (int) q[8] == level) { q[11] = 2f; q[14] = 6f; }
        }
    }

    /** How far off a zombie can spot you right now. */
    static float sightRange() {
        float r = period == 2 ? (flashlight ? 14f : 8f) : period == 1 ? 13f : 20f;
        if (weather > 0) r *= 0.8f;
        if (sneaking) r *= 0.55f;
        if (running) r *= 1.2f;
        return r * skills.seen();
    }

    static void useBandage(Inventory.Stack st) {
        if (!health.bandage()) { menu.toast("You have no wounds to dress."); return; }
        inv.carried.remove(st);
        if (inv.equipped == st) inv.equipped = null;
        Sound.play("PZ_ClothesRipping", 0.5f);
        gain("Doctor", 5f);
        menu.toast("You dressed a wound with " + st.item.name + ".");
    }

    /** Wounds, what they are, and the dressings you've got. */
    static void healthScreen(double mx, double my, boolean click) {
        float x0 = W / 2f - 500f, y0 = H / 2f - 300f, w = 1000f, h = 600f;
        quad(x0, y0, x0 + w, y0 + h, 0.07f, 0.07f, 0.08f, 0.95f);
        menu.text("Health", x0 + 28, y0 + 18, 30, false, 0.95f, 0.93f, 0.9f);
        menu.text(Controls.of("health") + ": close", x0 + w - 110, y0 + 24, 18, false, 0.7f, 0.68f, 0.64f);
        // ---- the body, coloured by what's wrong with it
        float[][] shape = {{70, 0, 130, 60}, {88, 60, 112, 78}, {60, 78, 140, 200}, {28, 80, 58, 190}, {142, 80, 172, 190}, {22, 192, 56, 228}, {144, 192, 178, 228}, {62, 202, 98, 330}, {102, 202, 138, 330}, {52, 332, 98, 362}, {102, 332, 148, 362}};
        float[][] colour = {{0.42f, 0.44f, 0.42f}, {0.9f, 0.9f, 0.86f}, {0.9f, 0.78f, 0.3f}, {0.9f, 0.45f, 0.15f}, {0.8f, 0.1f, 0.08f}};
        float bx = x0 + 60, by = y0 + 90;
        for (int p = 0; p < shape.length; p++) {
            float[] c = colour[health.partState(p)], sh = shape[p];
            quad(bx + sh[0], by + sh[1], bx + sh[2], by + sh[3], c[0], c[1], c[2], 1f);
        }
        menu.text(String.format("Health %d%%", Math.round(Math.max(0f, hp))), x0 + 60, y0 + 480, 22, false, 0.92f, 0.9f, 0.86f);
        // ---- the list
        Inventory.Stack dressing = null; int dressings = 0;
        for (Inventory.Stack st : inv.carried) if (st.item.canBandage) { dressings++; if (dressing == null) dressing = st; }
        float lx = x0 + 320, ly = y0 + 84;
        if (health.wounds.isEmpty()) menu.text("No wounds.", lx, ly, 22, false, 0.75f, 0.73f, 0.7f);
        Health.Wound act = null;
        int shown = 0;
        for (Health.Wound wd : health.wounds) {
            if (shown++ >= 9) break;
            String line = Health.PARTS[wd.part] + ": " + Health.KINDS[wd.kind] + (wd.bleeding() ? ", bleeding" : wd.bandaged ? ", dressed" : "");
            menu.text(line, lx, ly, 22, false, wd.bleeding() ? 1f : 0.9f, wd.bleeding() ? 0.55f : 0.88f, wd.bleeding() ? 0.45f : 0.84f);
            if (!wd.bandaged && dressing != null) {
                float bxx = x0 + w - 170;
                boolean hot = mx >= bxx && mx <= bxx + 140 && my >= ly - 2 && my <= ly + 34;
                quad(bxx, ly - 2, bxx + 140, ly + 34, hot ? 0.72f : 0.25f, hot ? 0.43f : 0.25f, hot ? 0.24f : 0.27f, 1f);
                menu.text("Bandage", bxx + 30, ly + 2, 20, false, 0.95f, 0.93f, 0.9f);
                if (hot && click) act = wd;
            }
            ly += 44f;
        }
        if (act != null) {
            act.bandaged = true;
            gain("Doctor", 5f);
            inv.carried.remove(dressing);
            Sound.play("PZ_ClothesRipping", 0.5f);
        }
        String have = dressings == 0 ? "You have nothing to dress wounds with. Rip spare clothes in the inventory, or search bathrooms." : "Dressings you're carrying: " + dressings;
        menu.text(have, lx, y0 + h - 52, 18, false, 0.8f, 0.78f, 0.74f);
    }
    static boolean waterNear, bedNear, riverNear;
    static Characters.Clip cArmsBat, cArmsOne, cArmsNone, cWalkArmed, cRunArmed;
    static Inventory.Stack shownWeapon;
    static float testSwing = -1f;
    static boolean aimFirst, aiming;
    static float lastDt = 0.016f, testFx, testFz;
    static float rifleOff(boolean r) { return r ? 0.06f : 0.02f; }
    static boolean middleDown;
    static double middleX;
    static boolean magThrown;
    static float aimZoom, aimX, aimZ, spreadNow, cycleWait;
    static String cycleSound;
    static final java.util.List<float[]> fxLines = new java.util.ArrayList<>();    // x0 y0 z0 x1 y1 z1 r g b life full
    static final java.util.List<float[]> fxFlash = new java.util.ArrayList<>();    // x y z size life
    static float[] fxData = new float[7 * 400];
    static long nextBuildCheck;
    static int saveFarm;
    static boolean robotAimed;
    static String worksSave;
    private static void give(String id, int n) { for (int i = 0; i < n; i++) { Inventory.Item it = inv.items.get(id); if (it == null) { System.out.println("CHECK no item " + id); return; } inv.carried.add(new Inventory.Stack(it)); } }
    private static Works.Buildable named(String id) { for (Works.Buildable b : works.buildables) if (b.id.equals(id)) return b; return null; }
    private static void finishBusy() { if (land.busyDone != null) { Runnable r = land.busyDone; land.busyDone = null; land.busyLabel = null; r.run(); } }
    /** Builds a loom and a wall, works at it, moves a bed, saves and loads. */
    static void worksStep(int k) {
        if (k < 2) return;
        zombiesOn = false; zs = new float[0][18]; hour = 11f;
        switch (k) {
            case 2 -> {
                robotGrass(); zoom = 0.5f; fx = 0f; fz = 1f;
                System.out.printf("CHECK works: %d to build, %d station pictures, %d recipes, %d of them at workstations%n", works.buildables.size(), works.stationOf.size(), crafting.all.size(), crafting.all.stream().filter(r -> !r.station.isEmpty()).count());
                Works.Buildable loom = named("SimpleLoom");
                System.out.println("CHECK loom known " + (loom != null) + (loom == null ? "" : ", needs " + loom.skill + " " + loom.level + ", faces " + loom.faces.keySet()));
                give("Base.Hammer", 1); give("Base.Saw", 1); give("Base.Log", 4); give("Base.LongStick", 5); give("Base.RippedSheets", 4); give("Base.Rope", 4); give("Base.Thread", 25);
                System.out.println("CHECK can't build unskilled: " + !works.canBuild(loom));
                for (int g2 = 0; g2 < 400; g2++) gain("Woodwork", 50f);
                System.out.println("CHECK Woodwork level " + skills.of("Woodwork") + ", can build " + works.canBuild(loom));
                works.begin(loom);
            }
            case 3 -> {
                int[] at = works.tile(); boolean was = map.blockedAt(at[0] + 0.5f, at[1] + 0.5f, 0.05f, 0);
                int c0 = inv.carried.size();
                works.confirm(land); finishBusy();
                System.out.printf("CHECK built at %d,%d: carrying %d to %d, solid before %s now %s, tile %s%n", at[0], at[1], c0, inv.carried.size(), was, map.blockedAt(at[0] + 0.5f, at[1] + 0.5f, 0.05f, 0), java.util.Arrays.toString(map.tilesAt(at[0], at[1], 0)));
                String[] nm = new String[1];
                System.out.println("CHECK near it: " + works.tagsNear(px, pz, 0, nm) + " " + nm[0]);
                Crafting.Recipe weave = null; for (Crafting.Recipe r : crafting.all) if (r.id.equals("WeaveBurlap") || (weave == null && r.station.contains("Weaving"))) weave = r;
                if (weave != null) {
                    boolean could = crafting.canMake(weave, inv.carried);
                    int b4 = inv.carried.size(); if (could) crafting.make(weave, inv);
                    System.out.printf("CHECK %s at the loom: can %s, carrying %d to %d, wants %s%n", weave.id, could, b4, inv.carried.size(), weave.station);
                }
                float tx = px; px += 40f; String[] n2 = new String[1]; System.out.println("CHECK away from it: " + works.tagsNear(px, pz, 0, n2)); px = tx;
            }
            case 4 -> { craftOpen = true; }
            case 5 -> { craftOpen = false; buildOpen = true; }
            case 6 -> {
                buildOpen = false;
                // a wall
                Works.Buildable wall = null; for (Works.Buildable b : works.buildables) if (b.id.toLowerCase().contains("wall") && (wall == null || b.id.toLowerCase().contains("carpentry"))) wall = b;
                System.out.println("CHECK wall " + (wall == null ? "none" : wall.id + " " + wall.skill + " " + wall.level + " " + wall.faces.keySet()));
                if (wall != null) {
                    for (int g2 = 0; g2 < 400; g2++) gain(wall.skill.isEmpty() ? "Woodwork" : wall.skill, 50f);
                    works.cancel();
                    for (Crafting.Input in : wall.recipe.in) { if (!in.items.isEmpty()) give(in.items.iterator().next(), in.count); }
                    for (Crafting.Input in : wall.recipe.in) if (!in.tags.isEmpty()) for (Inventory.Item it : new java.util.HashSet<>(inv.items.values())) { boolean hits = false; for (String tg : in.tags) if (it.tags.contains(tg)) hits = true; if (hits) { give(it.id, in.count); break; } }
                    System.out.println("CHECK can build the wall " + works.canBuild(wall));
                    px -= 2f; fx = 0f; fz = 1f;
                    works.begin(wall);
                    int[] at = works.tile();
                    works.confirm(land); finishBusy();
                    System.out.printf("CHECK wall edges at %d,%d now %d%n", at[0], at[1], map.edgesAt(at[0], at[1], 0));
                }
            }
            case 7 -> {
                // a sofa: more than one tile, and no container to empty
                works.cancel();
                inv.carried.clear(); inv.equipped = null; inv.worn.clear();
                int[] sofa = null; String sofaName = null;
                find:
                for (int r = 0; r < 240; r++) for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
                    if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
                    int[] t = map.tilesAt((int) px + a, (int) pz + b, 0);
                    if (t != null) for (int id : t) if (map.isMoveable(id) && map.names.get(id).startsWith("furniture_seating") && map.gridPos.containsKey(map.names.get(id)) && map.pickWeight.getOrDefault(map.names.get(id), 999f) < 200f && map.containerOf(id) == null) { sofa = new int[]{(int) px + a, (int) pz + b, 0, id}; sofaName = map.names.get(id); break find; }
                }
                System.out.println("CHECK sofa " + sofaName + " at " + java.util.Arrays.toString(sofa) + (sofaName == null ? "" : ", tool " + map.pickTool.get(sofaName) + ", weight " + map.pickWeight.get(sofaName)));
                if (sofa != null) {
                    float sx2 = sofa[0] + 0.5f, sz2 = sofa[1] + 1.5f;
                    if (map.blockedAt(sx2, sz2, 0.2f, 0)) sz2 = sofa[1] - 0.5f;
                    if (map.blockedAt(sx2, sz2, 0.2f, 0)) { sx2 = sofa[0] + 1.5f; sz2 = sofa[1] + 0.5f; }
                    px = sx2; pz = sz2; playerZ = 0f;
                    System.out.println("CHECK no tool: "); works.pickUp(sofa, land); System.out.println("CHECK started without a tool: " + (land.busyDone != null));
                    land.busyDone = null; land.busyLabel = null;
                    give("Base.Hammer", 1); give("Base.Screwdriver", 1); give("Base.Wrench", 1); give("Base.Crowbar", 1);
                    int c0 = inv.carried.size();
                    boolean was = map.blockedAt(sofa[0] + 0.5f, sofa[1] + 0.5f, 0.05f, 0);
                    works.pickUp(sofa, land); finishBusy();
                    Inventory.Stack got = inv.carried.size() > c0 ? inv.carried.get(inv.carried.size() - 1) : null;
                    System.out.printf("CHECK picked up: carrying %d to %d, %s, %.1f kg; tile solid %s to %s%n", c0, inv.carried.size(), got == null ? "nothing" : got.item.name + " [" + got.item.id + "]", got == null ? 0f : got.item.weight, was, map.blockedAt(sofa[0] + 0.5f, sofa[1] + 0.5f, 0.05f, 0));
                    if (got != null) {
                        works.beginMove(got);
                        int tries = 0;
                        float[][] dirs = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};
                        while (works.active() && tries < 4) { fx = dirs[tries][0]; fz = dirs[tries][1]; works.confirm(land); tries++; }
                        System.out.println("CHECK put down after " + tries + " tries: still carrying " + inv.carried.contains(got));
                    }
                }
                builtLit = -1f;
            }
            case 8 -> {
                saveGame(); worksSave = map.editsText();
                System.out.println("CHECK edits " + worksSave.length() + " chars");
                map.setEdits("");
                System.out.println("CHECK after clearing: " + map.editsText().length());
                map.setEdits(worksSave);
                System.out.println("CHECK restored same: " + worksSave.length() + " vs " + map.editsText().length());
                builtLit = -1f;
            }
            case 9 -> { menu.action = "vanilla"; zoom = 1.3f; robotGrass(); }
            case 10 -> { System.out.println("CHECK OG: og " + og + ", vanilla " + map.vanillaLook + ", shaders off " + (!cairn.render.ext.ArfLink.status().isEmpty())); turn = 0f; }
            case 11 -> { int[] pole = map.nearestPole((int) px, (int) pz, 150); if (pole != null) { px = pole[0] + 2.5f; pz = pole[1] + 2.5f; level = 0; playerZ = 0f; } builtLit = -1f; }
            case 12 -> { menu.action = "vanilla"; }
            default -> { }
        }
    }
    /** Puts the free camera somewhere, looking at something. */
    static void flyTo(float ex, float ey, float ez, float tx, float ty, float tz) {
        dirX = ex; dirY = ey; dirZ = ez;
        float dx = tx - ex, dy = ty - ey, dz = tz - ez, l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        dirYaw = (float) Math.atan2(dx, dz); dirPitch = (float) Math.asin(dy / Math.max(0.01f, l));
    }
    private static final String[] SURVEY_TOWNS = {"Riverside", "Rosewood", "Muldraugh", "West Point"};
    /** A flight round several towns with the director's camera, to look for anything wrong. */
    static void surveyStep(int i, long win) {
        if (i < 0 || i >= SURVEY_TOWNS.length * 7) return;
        zombiesOn = false; zs = new float[0][18]; hour = 11f; dirFov = 55f;
        int town = i / 7, view = i % 7;
        if (view == 0) {
            director = false;
            if (map.vanillaLook) menu.action = "look";
            if (town > 0 || true) for (WorldMap.Place p : worldMap.towns) if (p.name().toLowerCase(java.util.Locale.ROOT).startsWith(SURVEY_TOWNS[town].toLowerCase(java.util.Locale.ROOT))) {
                try { travel(new float[]{p.x(), p.z()}); } catch (Exception e) { System.out.println("CHECK no travel: " + e); }
                System.out.printf("CHECK survey %s at (%.0f, %.0f)%n", p.name(), px, pz);
                map.wallAudit((int) px, (int) pz, 50);
                map.cardAudit((int) px, (int) pz, 50);
                break;
            }
            enterDirector(win);
        }
        director = true;
        float h = 22f;
        if (System.getProperty("cairn.far") != null) {
            System.out.printf("CHECK town %d view %d: radius %d, %.0f fps, world %s vertices%n", town, view, BUILD_R, fpsShown, latest[0] == null ? "?" : String.valueOf(latest[0].vertexCount));
            if (town == 1 && view == 3) cairnMenu.setKey("lodDistance", "200");
            if (town == 2 && view == 0) cairn.host.CairnSettings.set("lodDistance", "40");
            if (town == 2 && view == 3) { cairn.host.CairnSettings.set("lodDistance", "96"); }
            if (town == 3 && view == 0) { cairnMenu.setKey("farWorld", "false"); }
            if (town == 3 && view == 3) { cairn.host.CairnSettings.set("farWorld", "true"); cairn.host.CairnSettings.set("lodDistance", "56"); }
            if (town == 3 && view == 6) { director = false; cairnMenu.open = true; cairnMenu.showTab("Engine"); }
        }
        if (System.getProperty("cairn.far") != null && view >= 4) {
            if (view == 4) { flyTo(px - 4f, 1.7f, pz + 20f, px + 60f, 3f, pz - 80f); return; }
            if (view == 5) { flyTo(px - 60f, 70f, pz + 60f, px + 400f, 0f, pz - 400f); return; }
            flyTo(px - 300f, 700f, pz + 300f, px + 1200f, 0f, pz - 1200f); return;
        }
        switch (view) {
            case 0 -> flyTo(px - 30f, h + 8f, pz + 30f, px, 1f, pz);
            case 1 -> flyTo(px + 26f, h, pz - 26f, px, 1f, pz);
            case 2, 3 -> {
                int[] w = map.outdoorWallNear((int) px, (int) pz, 60, view == 2, 0);
                System.out.println("CHECK outdoor wall " + java.util.Arrays.toString(w));
                if (w == null) flyTo(px + 30f, 6f, pz + 12f, px, 2f, pz);
                else if (view == 2) flyTo(w[0] + 3f, 3.5f, w[1] - 9f, w[0], 1.6f, w[1]);
                else flyTo(w[0] - 9f, 3.5f, w[1] + 3f, w[0], 1.6f, w[1]);
            }
            default -> {
                int[] pole = map.nearestPole((int) px, (int) pz, 110);
                if (pole == null) { System.out.println("CHECK no pole in " + SURVEY_TOWNS[town]); flyTo(px, 40f, pz + 20f, px, 0f, pz); break; }
                float top = pole[2] * CameraRig.LEVEL_HEIGHT + 1.25f;
                System.out.println("CHECK pole top height " + top);
                if (view == 4) { System.out.println("CHECK pole at " + pole[0] + "," + pole[1] + " z" + pole[2]); flyTo(pole[0] + 3.2f, top + 0.9f, pole[1] + 3.6f, pole[0] + 0.5f, top, pole[1] + 0.5f); }
                if (view == 5) flyTo(pole[0] - 3.2f, top + 0.6f, pole[1] + 2.4f, pole[0] + 0.5f, top, pole[1] + 0.5f);
                if (view == 6) { menu.action = "look"; flyTo(pole[0] + 3.2f, top + 0.9f, pole[1] + 3.6f, pole[0] + 0.5f, top, pole[1] + 0.5f); }
            }
        }
    }
    // ---- the first-person check: your hands and body with each kind of thing, then the camera flown round them and the world
    static final String[] FP_ITEMS = {"", "Base.BaseballBat", "Base.KitchenKnife", "Base.Axe", "Base.Crowbar", "Base.Hammer", "Base.Pistol", "Base.Revolver", "Base.Shotgun", "Base.AssaultRifle", "Base.HuntingRifle"};
    static final String[] FP_THINGS = {"appliances_cooking", "furniture_bedding", "furniture_seating", "fixtures_bathroom", "location_shop", "trashcontainers", "fencing", "lighting_outdoor", "street_decoration", "fixtures_doors", "fixtures_windows", "fixtures_stairs"};
    static final int FP_SHOTS = 11 * 3 + 7 + 7 * 4 + 3 + 2 * FP_THINGS.length;
    static ViewMode fpWant;
    // ---- the tour: every way of looking, in open country and in five towns
    static final String[] TOUR_TOWNS = {"Riverside", "Rosewood", "Muldraugh", "West Point", "Louisville"};
    static final String[] TOUR_VIEWS = {"isometric", "third person", "first person", "high angle", "top down", "street level"};
    static final int TOUR_SHOTS = 5 + TOUR_TOWNS.length * 6;
    /** A patch of open grass near here, wide enough to see animals in. */
    static float[] openField(float cx, float cz) {
        float[] best = null; int bestN = 0;
        for (int r = 0; r < 160; r += 4) for (int k = 0; k < Math.max(1, r * 2); k++) {
            double ang = k * Math.PI * 2 / Math.max(1, r * 2);
            float x = (float) Math.floor(cx + Math.cos(ang) * r) + 0.5f, z = (float) Math.floor(cz + Math.sin(ang) * r) + 0.5f;
            int n = 0;
            for (int a = -6; a <= 6; a += 2) for (int b = -6; b <= 6; b += 2) if (!map.blockedAt(x + a, z + b, 0.4f, 0) && !map.inside(x + a, z + b, 0) && !vehicles.inside(x + a, z + b, 0.5f)) n++;
            if (n > bestN) { bestN = n; best = new float[]{x, z}; if (n >= 49) return best; }
        }
        return best;
    }
    static void tourTo(String town) {
        for (WorldMap.Place p : worldMap.towns) if (p.name().toLowerCase(java.util.Locale.ROOT).startsWith(town.toLowerCase(java.util.Locale.ROOT))) {
            director = false;
            try { travel(new float[]{p.x(), p.z()}); } catch (Exception e) { System.out.println("CHECK no travel: " + e); }
            System.out.printf("CHECK tour: %s at (%.0f, %.0f)%n", p.name(), px, pz);
            return;
        }
        System.out.println("CHECK tour: no town called " + town + " on the map. Towns: " + worldMap.towns.stream().map(WorldMap.Place::name).toList());
    }
    /** The 1v1 mod, seen every way: overhead, the street, first person with the camo, the bot up close. */
    static void duelStep(int i, long win) throws Exception {
        float cx = 0f, cz = 0f;
        for (float[] c : Duel.cover) { cx += c[0]; cz += c[1]; }
        if (!Duel.cover.isEmpty()) { cx /= Duel.cover.size(); cz /= Duel.cover.size(); }
        String label;
        switch (i) {
            case 0 -> {
                System.out.printf("CHECK duel on %s, bot at %.0f,%.0f, you at %.0f,%.0f, %d cover, ammo unlimited %s, camo tex %d, cars %d%n", Duel.on, Duel.bots.isEmpty() ? 0f : Duel.bots.get(0).x, Duel.bots.isEmpty() ? 0f : Duel.bots.get(0).z, px, pz, Duel.cover.size(), Mods.unlimitedAmmo, GunModels.camoTex, vehicles.cars.size());
                System.out.println("CHECK holding: " + (inv.equipped == null ? "nothing" : inv.equipped.item.id + " ammo " + inv.equipped.ammo));
                director = false; fx = 1f; fz = 0f; fpWant = ViewMode.THIRD; label = "atomic town, third person";
            }
            case 1 -> { if (!director) enterDirector(win); director = true; flyTo(cx, 75f, cz + 0.5f, cx, 0f, cz); label = "atomic town, top down"; }
            case 2 -> { if (!director) enterDirector(win); director = true; flyTo(cx - 30f, 26f, cz + 34f, cx, 0f, cz); label = "atomic town, high angle"; }
            case 3 -> { if (!director) enterDirector(win); director = true; flyTo(cx - 30f, 1.7f, cz + 0.5f, cx + 20f, 1.5f, cz + 0.5f); label = "atomic town, street level"; }
            case 4 -> {
                director = false; fpWant = ViewMode.FIRST;
                Duel.Bot db = Duel.bots.get(0);
                float a = (float) Math.atan2(db.x - px, db.z - pz);
                fx = (float) Math.sin(a); fz = (float) Math.cos(a);
                MouseLook.reset(a, -0.02f); label = "first person, camo " + Duel.CAMOS[Duel.camo];
            }
            case 5 -> {
                if (!director) enterDirector(win); director = true;
                Duel.bots.get(0).moving = false; Duel.bots.get(0).aimT = 0.5f;
                flyTo(Duel.bots.get(0).x + 3.2f, 1.8f, Duel.bots.get(0).z + 2.4f, Duel.bots.get(0).x, 1.1f, Duel.bots.get(0).z); label = "the bot up close";
            }
            case 6 -> {
                director = false; fpWant = ViewMode.THIRD;
                Duel.botHit(); label = "a hit: banner, hit marker, kill feed";
            }
            default -> { Duel.camo = 1; director = false; fpWant = ViewMode.FIRST; label = "first person, camo AURORA"; }
        }
        System.out.printf("CHECK v%02d = %s%n", i + 2, label);
    }
    static float[] roomAt;
    /** Inside a real house: every way round in first person, then third person, then a close look at a door. */
    static int[] inDoor, inSwitch;
    static void indoorStep(int i, long win) throws Exception {
        if (i >= 11) { System.out.println("CHECK indoor shots done"); System.exit(0); }
        if (i == 0) {
            // the tile deepest inside a house near here: rooms all round it, a floor above, somewhere to stand
            float[] best = null; int bestN = -1;
            int cx = (int) px, cz = (int) pz;
            for (int x = cx - 90; x <= cx + 90; x++) for (int z = cz - 90; z <= cz + 90; z++) {
                if (!map.room(x, z, 0) || map.blockedAt(x + 0.5f, z + 0.5f, 0.35f, 0)) continue;
                String want = System.getProperty("cairn.indoorRoom", "livingroom");
                if (!map.roomNameAt(x, z, 0).equals(want)) continue;
                int n = 0;
                for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++)
                    if (map.room(x + dx, z + dz, 0) && !map.roomNameAt(x + dx, z + dz, 0).equals("all")) n += map.roomNameAt(x + dx, z + dz, 0).equals(want) ? 2 : 1;
                n -= (int) (Math.hypot(x - cx, z - cz) / 8);
                if (n > bestN) { bestN = n; best = new float[]{x + 0.5f, z + 0.5f}; }
            }
            if (best != null) { px = best[0]; pz = best[1]; }
            roomAt = new float[]{px, pz};
            zombiesOn = false; zs = new float[0][18]; hour = 13f; level = 0; playerZ = 0f;
            float dBest = 1e9f;
            for (int x = (int) px - 12; x <= (int) px + 12; x++) for (int z = (int) pz - 12; z <= (int) pz + 12; z++) for (int nn = 0; nn < 2; nn++) {
                if (map.doorSprite(x, z, 0, nn == 1) == null) continue;
                // an inside door first: rooms on both sides
                boolean both = map.room(x, z, 0) && (nn == 1 ? map.room(x, z - 1, 0) : map.room(x - 1, z, 0));
                float d = (float) Math.hypot(x - px, z - pz) + (both ? 0f : 6f);
                if (d < dBest) { dBest = d; inDoor = new int[]{x, z, nn}; }
            }
            for (int r = 0; r < 16 && inSwitch == null; r++) for (int x = (int) px - r; x <= (int) px + r && inSwitch == null; x++) for (int z = (int) pz - r; z <= (int) pz + r; z++) {
                int[] t = map.tilesAt(x, z, 0);
                if (t == null) continue;
                for (int id : t) if (map.names.get(id).matches("lighting_indoor_01_[0-7]")) { inSwitch = new int[]{x, z, id}; break; }
                if (inSwitch != null) break;
            }
            System.out.printf("CHECK indoors at %.1f,%.1f (score %d), room %s, door %s, switch %s%n", px, pz, bestN, map.roomNameAt((int) px, (int) pz, 0),
                    inDoor == null ? "none" : inDoor[0] + "," + inDoor[1] + (inDoor[2] == 1 ? "N" : "W") + " " + map.doorSprite(inDoor[0], inDoor[1], 0, inDoor[2] == 1),
                    inSwitch == null ? "none" : inSwitch[0] + "," + inSwitch[1] + " " + map.names.get(inSwitch[2]));
        }
        String label;
        if (i < 4) {
            float a = (float) (i * Math.PI / 2);
            fx = (float) Math.sin(a); fz = (float) Math.cos(a);
            director = false; fpWant = ViewMode.FIRST; MouseLook.reset(a, -0.12f);
            label = "indoors, first person, facing " + new String[]{"south", "east", "north", "west"}[i];
        } else if (i == 4) { director = false; fpWant = ViewMode.THIRD; label = "indoors, third person"; }
        else if (i == 5) { director = false; fpWant = ViewMode.ISO; label = "indoors, isometric cutaway"; }
        else {
            if (!director) enterDirector(win);
            director = true;
            if (i == 6) { flyTo(px + 2.5f, 1.6f, pz + 2.5f, px - 1f, 1.0f, pz - 1f); label = "indoors, low corner"; }
            else if (i <= 8 && inDoor != null) {
                boolean n = inDoor[2] == 1;
                float mx = inDoor[0] + (n ? 0.5f : 0f), mz = inDoor[1] + (n ? 0f : 0.5f);
                // from whichever side of the door is indoors
                boolean plus = map.room(inDoor[0], inDoor[1], 0);
                float s = plus ? 1f : -1f;
                String k = RiverMap.doorKey(inDoor[0], inDoor[1], 0, n);
                if (i == 8) map.openDoors.add(k); else map.openDoors.remove(k);
                builtLit = -1f;
                flyTo(mx + (n ? 1.1f : 2.3f * s), 1.5f, mz + (n ? 2.3f * s : 1.1f), mx, 1.0f, mz);
                label = i == 7 ? "a door, shut" : "the same door, open";
            }
            else if (i == 10 && inDoor != null) {
                boolean n = inDoor[2] == 1;
                float mx = inDoor[0] + (n ? 0.5f : 0f), mz = inDoor[1] + (n ? 0f : 0.5f);
                float s = map.room(inDoor[0], inDoor[1], 0) ? 1f : -1f;
                map.openDoors.add(RiverMap.doorKey(inDoor[0], inDoor[1], 0, n));
                swingDoor(inDoor[0], inDoor[1], 0, n, true, 0.5f);
                builtLit = -1f;
                flyTo(mx + (n ? 1.1f : 2.3f * s), 1.5f, mz + (n ? 2.3f * s : 1.1f), mx, 1.0f, mz);
                label = "the door half way through its swing";
            }
            else if (inSwitch != null) {
                int[] sw = map.nearestSwitch(inSwitch[0] + 0.5f, inSwitch[1] + 0.5f, 0, 1.6f);
                float[] wp = sw == null ? new float[]{inSwitch[0] + 0.5f, inSwitch[1] + 0.5f} : RiverMap.switchPlace(sw[0], sw[1], sw[2]);
                // straight out from the wall it's on, a pace back and a little to one side
                int sd = sw == null ? 0 : sw[2];
                float ox = sd == 1 ? 1f : sd == 2 ? -1f : 0f, oz = sd == 0 ? 1f : sd == 3 ? -1f : 0f;
                dirFov = 50f;
                flyTo(wp[0] + ox * 1.25f + oz * 0.35f, 1.2f, wp[1] + oz * 1.25f + ox * 0.35f, wp[0], 0.45f * CameraRig.LEVEL_HEIGHT, wp[1]);
                label = "a light switch";
            }
            else label = "nothing to show";
        }
        System.out.printf("CHECK v%02d = %s%n", i + 2, label);
    }
    static float[] towerAt;
    /** Louisville's tallest tower, from every side and from its own top floor. */
    static void towerStep(int i, long win) throws Exception {
        if (i >= 8) { RiverMap.DEBUG_TWIN.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(25).forEach(e -> System.out.println("TWIN " + e.getValue() + " " + e.getKey())); System.out.println("CHECK tower shots done"); System.exit(0); }
        zombiesOn = false; zs = new float[0][18]; hour = 13f; weather = 0;
        if (i == 0) {
            px = 49 * 256 + 128.5f; pz = 5 * 256 + 128.5f; level = 0; playerZ = 0f;
            map.loadAround(px, pz, 200); map.loadOpenDoorArt(); builtLit = -1f;
            // the highest floor anywhere near, and the middle of it
            int topZ = 0; long sx = 0, sz = 0, n = 0;
            for (int z = RiverMap.LEVELS - 1; z > 0 && n == 0; z--) {
                for (int x = 49 * 256; x < 50 * 256; x++) for (int y = 5 * 256; y < 6 * 256; y++) { int[] t = map.tilesAt(x, y, z); if (t != null && t.length > 0) { sx += x; sz += y; n++; } }
                if (n > 0) topZ = z;
            }
            towerAt = n == 0 ? new float[]{px, pz, 0} : new float[]{sx / (float) n, sz / (float) n, topZ};
            int floors = 0, tilesUp = 0;
            for (int z = 0; z <= topZ; z++) { int c = 0; for (int x = (int) towerAt[0] - 20; x <= towerAt[0] + 20; x++) for (int y = (int) towerAt[1] - 20; y <= towerAt[1] + 20; y++) { int[] t = map.tilesAt(x, y, z); if (t != null && t.length > 0) c++; } if (c > 0) floors++; tilesUp += c; }
            System.out.printf("CHECK tower at %.0f,%.0f: top floor %d, %d floors with tiles, %d tiles in all%n", towerAt[0], towerAt[1], topZ, floors, tilesUp);
            px = towerAt[0] + 30.5f; pz = towerAt[1] + 30.5f;
            for (int r = 0; r < 40 && map.blockedAt(px, pz, 0.3f, 0); r++) { px += 1f; pz += 0.5f; }
        }
        float tx = towerAt[0], tz = towerAt[1], th = towerAt[2] * CameraRig.LEVEL_HEIGHT;
        if (!director) enterDirector(win);
        director = true;
        String label;
        float[][] from = {{34, 0.5f, 34}, {34, 0.55f, 34}, {-34, 0.6f, 30}, {30, 0.6f, -34}, {-32, 0.7f, -32}, {30, 1.15f, 30}, {36, 0.05f, 16}, {14, 0.5f, 14}};
        dirFov = 75f;
        float[] f = from[i];
        flyTo(tx + f[0], Math.max(3f, th * f[1]), tz + f[2], tx, i == 5 ? th * 0.9f : i == 6 ? th * 0.45f : th * 0.5f, tz);
        label = i == 0 ? "the tower, as it loads" : i == 5 ? "the tower's roof from above" : i == 6 ? "the tower from the street" : i == 7 ? "the tower's walls close up" : "the tower from side " + i;
        System.out.printf("CHECK v%02d = %s%n", i + 2, label);
    }
    /** Counts wrong outside walls in a spread of towns. */
    static void wallAudit() throws Exception {
        int[][] towns = {{6050, 5340}, {12772, 1529}, {10620, 9400}, {11900, 6900}, {8100, 11650}, {12500, 2200}, {13100, 1900}, {10100, 12750}};
        String[] called = {"Riverside", "Louisville towers", "Muldraugh", "West Point", "Rosewood", "Louisville centre", "Louisville east", "March Ridge"};
        for (int k = 0; k < towns.length; k++) {
            map.loadAround(towns[k][0], towns[k][1], 170); map.loadOpenDoorArt();
            System.out.println("CHECK audit " + called[k] + ": " + map.auditWalls(towns[k][0] - 150, towns[k][1] - 150, towns[k][0] + 150, towns[k][1] + 150));
        }
        System.out.println("CHECK audit done"); System.exit(0);
    }
    /** -Dcairn.gatecheck: real garage doors and fence gates near the start, each shot shut and then open. */
    static final java.util.List<int[]> gateList = new java.util.ArrayList<>();
    static void gateStep(int i, long win) throws Exception {
        zombiesOn = false; zs = new float[0][18]; hour = 12f; weather = 0;
        if (i == 0) {
            int cx = (int) px, cy = (int) pz, R = Integer.getInteger("cairn.gateR", 160);
            map.loadAround(px, pz, R + 20); map.loadOpenDoorArt();
            java.util.Set<String> seenKind = new java.util.HashSet<>();
            for (int r = 0; r < R && gateList.size() < 6; r++) for (int x = cx - r; x <= cx + r; x++) for (int y = cy - r; y <= cy + r; y++) {
                if (Math.max(Math.abs(x - cx), Math.abs(y - cy)) != r || gateList.size() >= 6) continue;
                for (int nn = 0; nn < 2; nn++) {
                    String sp = map.doorSprite(x, y, 0, nn == 1);
                    if (sp == null) continue;
                    String kind = sp.contains("garage") || "".equals(map.tileValues.getOrDefault(sp, java.util.Map.of()).get("GarageDoor")) || map.tileValues.getOrDefault(sp, java.util.Map.of()).containsKey("GarageDoor") ? "garage"
                            : sp.startsWith("fixtures_doors_fences") ? "gate" : map.wholeDoors.contains(sp) ? "double" : null;
                    if (kind == null) continue;
                    String sheet = kind + ":" + sp.replaceAll("_\\d+$", "");
                    if (!seenKind.add(sheet)) continue;
                    gateList.add(new int[]{x, y, nn, kind.equals("garage") ? 0 : kind.equals("gate") ? 1 : 2});
                    System.out.println("CHECK gate found " + kind + " " + sp + " at " + x + "," + y + (nn == 1 ? " north" : " west"));
                }
            }
            if (gateList.isEmpty()) { System.out.println("CHECK gate BAD: none within " + R); System.exit(0); }
            if (!director) enterDirector(win);
            director = true;
            return;
        }
        int k = (i - 1) / 2;
        if (k >= gateList.size()) { System.out.println("CHECK gate shots done"); System.exit(0); }
        int[] g = gateList.get(k);
        boolean n = g[2] == 1, open = i % 2 == 0;
        String key = RiverMap.doorKey(g[0], g[1], 0, n);
        if (open) map.openDoors.add(key); else map.openDoors.remove(key);
        map.spreadDoor(g[0], g[1], 0, n, open);
        builtLit = -1f;
        if (!director) enterDirector(win);
        director = true;
        float cxp = g[0] + (n ? 0.5f : 0f), czp = g[1] + (n ? 0f : 0.5f);
        float ox = n ? 2.5f : 6.5f, oz = n ? 6.5f : 2.5f;
        if (Boolean.getBoolean("cairn.gateInside")) { ox = -ox; oz = -oz; }
        flyTo(cxp + ox, 4.2f + Ground.at(cxp + ox, czp + oz), czp + oz, cxp, 1.0f + Ground.at(cxp, czp), czp);
        System.out.printf("CHECK v%02d = %s %s at %d,%d%n", i + 2, new String[]{"garage", "gate", "double door"}[g[3]], open ? "OPEN" : "shut", g[0], g[1]);
    }
    static void tourStep(int i, long win) throws Exception {
        if (System.getProperty("cairn.windcheck") != null) {
            // the same view of a garden, three times over: only the wind should change between them
            if (i >= 3) { System.out.println("CHECK wind shots done"); System.exit(0); }
            zombiesOn = false; zs = new float[0][18]; hour = 13f; weather = 0;
            if (!director) enterDirector(win);
            director = true; flyTo(px + 9f, 5f + Ground.at(px + 9f, pz + 9f), pz + 9f, px, 1.5f + groundHere(), pz); time += 0.9f;      // the clock only runs in play
            System.out.printf("CHECK v%02d = the garden, look %d%n", i + 2, i + 1);
            return;
        }
        if (System.getProperty("cairn.gatecheck") != null) { gateStep(i, win); return; }
        if (System.getProperty("cairn.wallaudit") != null) { wallAudit(); return; }
        if (System.getProperty("cairn.towercheck") != null) { towerStep(i, win); return; }
        if (System.getProperty("cairn.indoorcheck") != null) { indoorStep(i, win); return; }
        if (System.getProperty("cairn.duelcheck") != null) { duelStep(i, win); return; }
        if (i < 0 || i >= TOUR_SHOTS) return;
        if (i >= Integer.getInteger("cairn.tourShots", TOUR_SHOTS)) { System.out.println("CHECK tour cut short"); System.exit(0); }
        zombiesOn = i >= 5; hour = 11.5f; weather = 0; flashlight = false; dirFov = 55f;
        String label;
        if (i < 5) {
            // animals, in open country
            if (i == 0) {
                System.out.println("CHECK music at the title: " + Music.mood());
                System.out.println("CHECK hair: " + inv.hairStyle + " colour " + inv.hairColour);
                tourTo("Riverside");
                float[] f = openField(px, pz);
                if (f != null) { px = f[0]; pz = f[1]; }
                level = 0; playerZ = 0f; zs = new float[0][18];
                Animals.list.clear(); Animals.maxAlive = 0;
                int k = 0;
                for (Animals.Species sp : Animals.ALL) {
                    double ang = k++ * Math.PI * 2 / Animals.ALL.length;
                    float x = px + (float) Math.cos(ang) * 4f, z = pz + (float) Math.sin(ang) * 4f;
                    Animals.Animal a = Animals.spawnAt(sp, x, z);
                    System.out.println("CHECK animal " + sp.name + ": " + (a != null ? "standing at " + Math.round(x) + "," + Math.round(z) : "NOT LOADED"));
                }
                fx = 0f; fz = -1f;
                fpWant = ViewMode.THIRD;
                label = "animals, third person";
            } else if (i == 1) {
                if (!director) enterDirector(win);
                director = true; flyTo(px + 6.5f, 2.2f, pz + 6.5f, px, 0.5f, pz);
                label = "animals, close angle";
            } else if (i == 2) {
                director = false; fpWant = ViewMode.ISO; label = "animals, isometric";
            } else if (i == 3) {
                // walk at them: they run; then a shot drops one, and it can be butchered
                for (Animals.Animal a : Animals.list) a.calm = 0f;
                Animals.scare(px, pz, 30f);
                Animals.Animal tgt = Animals.nearest(px, pz, 40f, true);
                boolean hit = Animals.hit(tgt, 999f);
                System.out.println("CHECK shot one: " + (tgt == null ? "none" : tgt.sp.name) + ", down " + hit + ", running now " + Animals.list.stream().filter(a -> a.state == 2).count());
                if (tgt != null) { px = tgt.x + 0.9f; pz = tgt.z; }
                System.out.println("CHECK by the body: [" + Animals.prompt() + "]");
                give("Base.KitchenKnife", 1);
                int c0 = inv.carried.size();
                Animals.interact(); finishBusy();
                System.out.println("CHECK butchered: carrying " + c0 + " to " + inv.carried.size() + ", " + inv.carried.get(inv.carried.size() - 1).item.name);
                if (!director) enterDirector(win);
                director = true; flyTo(px + 14f, 9f, pz + 14f, px, 0.4f, pz);
                label = "animals running";
            } else {
                director = false; Animals.maxAlive = 9; fpWant = ViewMode.FIRST; MouseLook.reset((float) Math.atan2(fx, fz), -0.1f);
                label = "open field, first person";
            }
        } else {
            int k = i - 5, town = k / 6, v = k % 6;
            if (v == 0) {
                tourTo(TOUR_TOWNS[town]);
                System.out.println("CHECK music in the world: " + Music.mood() + ", animals around " + Animals.list.size());
                level = 0; playerZ = 0f;
                fpWant = ViewMode.ISO;
            }
            switch (v) {
                case 1 -> { director = false; fpWant = ViewMode.THIRD; }
                case 2 -> { director = false; fpWant = ViewMode.FIRST; MouseLook.reset((float) Math.atan2(fx, fz), -0.05f); }
                case 3 -> { if (!director) enterDirector(win); director = true; flyTo(px - 40f, 34f, pz + 40f, px, 0f, pz); }
                case 4 -> { if (!director) enterDirector(win); director = true; flyTo(px, 70f, pz + 0.5f, px, 0f, pz); }
                case 5 -> { if (!director) enterDirector(win); director = true; flyTo(px + 14f, 1.7f, pz - 3f, px - 30f, 1.2f, pz + 6f); }
                default -> { director = false; }
            }
            label = TOUR_TOWNS[town] + ", " + TOUR_VIEWS[v];
        }
        System.out.printf("CHECK v%02d = %s%n", i + 2, label);
    }
    static int liveZombieKills;
    static float[] liveZombie;
    /** The new parts of the game, one at a time: fire, books, generators, snow, saving them, the frame rate. */
    /** Magazines: load one from loose rounds, then swap it into a gun. */
    static void magCheck() {
        try {
            Inventory.Item found = null;
            for (Inventory.Item it : inv.items.values()) if (it.magazine() && it.gunTypes.contains("Base.Pistol")) { found = it; break; }
            final Inventory.Item magItem = found;
            Inventory.Item gunItem = inv.items.get("Base.Pistol");
            if (magItem == null || gunItem == null) { System.out.println("CHECK magazines: no pistol magazine in the game's items BAD"); return; }
            final String ammoId = ammoItem(magItem.ammoType);
            if (ammoId == null) { System.out.println("CHECK magazines: no rounds item for " + magItem.ammoType + " BAD"); return; }
            Inventory.Stack savedHeld = inv.equipped;
            inv.carried.removeIf(st -> st.item == magItem || st.item.id.equals(ammoId));
            give(ammoId, 30);
            Inventory.Stack gun = new Inventory.Stack(gunItem); gun.ammo = 3;
            Inventory.Stack mag = new Inventory.Stack(magItem);
            inv.equipped = mag; reloadLeft = 0f;
            reload();
            boolean loaded = mag.ammo > 0 && mag.ammo <= magItem.clip;
            System.out.println("CHECK magazines: loose rounds load into a magazine " + (loaded ? "ok" : "BAD") + " (" + mag.ammo + "/" + magItem.clip + ")");
            inv.carried.add(mag); inv.equipped = gun; swingCd = 0f;
            int before = mag.ammo;
            reload();
            boolean swapped = gun.ammo == before && !inv.carried.contains(mag);
            Inventory.Stack old = null; for (Inventory.Stack st : inv.carried) if (st.item == magItem) old = st;
            System.out.println("CHECK magazines: the fuller magazine swaps in " + (swapped ? "ok" : "BAD") + ", the old one comes back with " + (old == null ? "nothing BAD" : old.ammo + " rounds " + (old.ammo == 3 ? "ok" : "BAD")));
            inv.carried.removeIf(st -> st.item == magItem || st.item.id.equals(ammoId));
            inv.equipped = savedHeld;
            swingCd = 0f;
        } catch (Exception e) { System.out.println("CHECK magazines: BAD " + e); }
    }

    /** Car locks, the crowbar, the key, and the trunk at the tail. */
    static void carCheck() {
        try {
            Vehicles.Car lc = null;
            for (int n = 0; n < 300 && lc == null; n++) { Vehicles.Car t = new Vehicles.Car(); t.id = "t" + n; if (vehicles.locked(t)) lc = t; }
            if (lc == null || vehicles.usable.isEmpty()) { System.out.println("CHECK car lock: no locked car found BAD"); return; }
            lc.kind = vehicles.usable.get(0); lc.x = px + 3f; lc.z = pz; lc.yaw = 0f; lc.fuel = 1f; lc.body = 100f;
            vehicles.cars.add(lc);
            vehicles.enter(lc);
            boolean stayedOut = vehicles.driving == null;
            System.out.println("CHECK car lock: locked car turns you away without a key or crowbar " + (stayedOut ? "ok" : "BAD"));
            give("Base.Crowbar", 1);
            vehicles.enter(lc);
            boolean in = vehicles.driving == lc;
            System.out.println("CHECK car lock: a crowbar forces it " + (in ? "ok" : "BAD") + ", stays unlocked " + (!vehicles.locked(lc) ? "ok" : "BAD"));
            vehicles.driving = null; lc.engine = false;
            float sx = px, sz = pz;
            px = lc.x - (float) Math.sin(lc.yaw) * lc.kind.halfL; pz = lc.z - (float) Math.cos(lc.yaw) * lc.kind.halfL - 0.5f;
            inv.refreshNear(px, pz, 0);
            boolean trunk = inv.nearestBox != null && inv.nearestBox.label.equals("Trunk");
            System.out.println("CHECK car trunk: standing at the tail finds the trunk " + (trunk ? "ok" : "BAD") + (trunk ? ", " + inv.nearestBox.items.size() + " items inside" : ""));
            px = sx; pz = sz;
            vehicles.cars.remove(lc);
            inv.boxes.remove("car:" + lc.id);
        } catch (Exception e) { System.out.println("CHECK car lock: BAD " + e); }
    }

    /** -Dcairn.ebikecheck: a mod's options page, its Spawn button and the vehicle it makes, seen live. */
    static void ebikeStep(int i) {
        switch (i) {
            case 0 -> {
                robotGrass(); zs = new float[0][18];
                System.out.println("CHECK mod options pages: " + ModOptions.pages.stream().map(p -> p.id + "(" + p.options.size() + ")").toList());
                System.out.println("CHECK mod vehicles: " + vehicles.modKinds());
                int before = vehicles.cars.size();
                fx = 1f; fz = 0f;
                for (ModOptions.Page p : ModOptions.pages) for (ModOptions.Option o : p.options)
                    if (o.type.equals("button") && o.onClick != null) { System.out.println("CHECK pressing " + p.id + "." + o.id); ModOptions.run(o.onClick); }
                Vehicles.Car made = vehicles.cars.size() > before ? vehicles.cars.get(vehicles.cars.size() - 1) : null;
                System.out.println("CHECK spawn button made a vehicle: " + (made != null ? "ok " + made.kind.id + " at " + made.x + "," + made.z + " (you " + px + "," + pz + ")" : "BAD"));
                if (made != null) { camYawWant = made; }
            }
            case 1 -> { menu.openModOptions(); }
            case 2 -> { menu.screen = null; }
            default -> { }
        }
    }
    static Vehicles.Car camYawWant;

    /** -Dcairn.itemcheck: mods' items given, held, drawn in the hand, their right-click actions, and eating. */
    static void itemStep(int i) {
        zombiesOn = false;
        String[] ids = System.getProperty("cairn.itemcheck").split(",");
        if (i == 0) {
            hour = 11f; robotGrass(); zs = new float[0][18];
            for (String id : ids) {
                boolean known = inv.items.containsKey(id);
                give(id, 1);
                Inventory.Stack st = null; for (Inventory.Stack s2 : inv.carried) if (s2.item.id.equals(id)) st = s2;
                System.out.println("CHECK item " + id + ": known " + known + ", given " + (st != null) + (st == null ? "" : ", name " + st.item.name + ", model [" + st.item.worldModel + "]"));
                if (st == null) continue;
                boolean held = Cairn.holdItem(id);
                Object[] look = lookOfItem(st);
                String[] m = st.item.worldModel.isEmpty() ? null : people.itemModel(st.item.worldModel);
                System.out.println("CHECK   held " + (held ? "ok" : "BAD") + ", hand model " + (look.length > 0 ? "ok" : "BAD") + " (" + (m == null ? "?" : m[0] + " / " + m[1]) + ")");
                java.util.List<ItemActions.Action> acts = ItemActions.forItem(id);
                System.out.println("CHECK   right-click from mods: " + acts.stream().map(x -> x.label).toList());
                for (ItemActions.Action x : acts) { System.out.println("CHECK   running '" + x.label + "'"); ModOptions.run(x.run); }
                inv.equipped = null;
            }
            for (String id : ids) for (Inventory.Stack s2 : new java.util.ArrayList<>(inv.carried)) if (s2.item.id.equals(id) && s2.item.food()) {
                float before = inv.food[0];
                inv.eat(s2);
                System.out.println("CHECK   eating " + id + ": eaten " + before + " -> " + inv.food[0] + ", gone from pockets " + !inv.carried.contains(s2));
            }
        }
        int k = i - 1;
        if (k >= 0 && k < ids.length) {
            robotGrass(); director = false; fpWant = ViewMode.FIRST; fx = 1f; fz = 0f; hour = 12f;
            give(ids[k], 1); Cairn.holdItem(ids[k]);
            System.out.println("CHECK shot v" + String.format("%02d", i + 2) + ": first person, holding " + ids[k]);
        }
    }

    /** -Dcairn.skatecheck=ITEM: a ride-on item a mod drives through animation variables (a skateboard): held, does the
     *  mod switch its riding state on, and does Cairn's walk and run speed follow the mod's own speed variables? */
    static void skateStep(int i) {
        zombiesOn = false; zs = new float[0][18]; hour = 12f; director = false;
        String id = System.getProperty("cairn.skatecheck");
        switch (i) {
            case 0 -> {
                robotGrass();
                // onto pavement: where a board rolls, and nothing tall to hide it
                int cx0 = (int) Math.floor(px), cz0 = (int) Math.floor(pz);
                search:
                for (int r = 1; r < 90; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                    int x = cx0 + dx, z = cz0 + dz;
                    boolean street = false;
                    for (String sn : Cairn.spritesAt(x, z, 0)) if (sn.startsWith("blends_street")) street = true;
                    boolean open = true;
                    for (int ox = -5; ox <= 5 && open; ox++) for (int oz = -5; oz <= 5 && open; oz++) if (map.edgesAt(x + ox, z + oz, 0) != 0 || map.blockedAt(x + 0.5f + ox, z + 0.5f + oz, 0.3f, 0)) open = false;
                    if (street && open && !map.inside(x + 0.5f, z + 0.5f, 0) && !map.blockedAt(x + 0.5f, z + 0.5f, 0.3f, 0) && !map.blockedAt(x + 0.5f, z + 2.5f, 0.3f, 0)) { px = x + 0.5f; pz = z + 0.5f; System.out.println("CHECK on pavement at " + x + "," + z); break search; }
                }
                System.out.println("CHECK before: walk x" + AnimVars.speedScale(false) + ", run x" + AnimVars.speedScale(true));
                give(id, 1);
                System.out.println("CHECK " + id + " given " + (inv.hasItem(id) ? "ok" : "BAD") + ", held " + (Cairn.holdItem(id) ? "ok" : "BAD"));
                fpWant = ViewMode.THIRD;
            }
            case 1, 2 -> {
                java.util.Map<String, Object> v = new java.util.TreeMap<>(AnimVars.vars);
                v.keySet().removeIf(k -> !k.toLowerCase(java.util.Locale.ROOT).contains("skate"));
                float w = AnimVars.speedScale(false); String ws = AnimVars.stateNow;
                float r = AnimVars.speedScale(true); String rs = AnimVars.stateNow;
                System.out.println("CHECK mod's variables: " + v);
                System.out.println("CHECK riding state on: " + (AnimVars.truth(AnimVars.vars.get("SkateboardActive")) ? "ok" : "BAD"));
                System.out.printf("CHECK walk x%.2f (%s), run x%.2f (%s): %s%n", w, ws, r, rs, ws != null && w != 1f ? "ok" : "BAD");
                System.out.println("CHECK animation " + (i == 1 ? "riding" : "standing") + ": " + AnimVars.animFor(i == 1, false) + " -> " + (modClip(AnimVars.animFor(i == 1, false)) != null ? "ok" : "BAD"));
                fpMove(i == 1, false);
                fx = 0f; fz = 1f;
                if (i == 2) fpWant = ViewMode.ISO;      // from above: the board under your feet
            }
            case 3 -> { fpMove(false, false); inv.equipped = null; }
            case 4 -> System.out.println("CHECK board put away: walk x" + AnimVars.speedScale(false) + " " + (AnimVars.speedScale(false) == 1f ? "ok" : "BAD"));
            default -> { }
        }
    }

    /** -Dcairn.posecheck: sitting on a chair or bench, against a wall, on the ground, an emote, lying down; and how many of
     *  the mods' NPC poses have an animation. */
    static void poseStep(int i) {
        zombiesOn = false; zs = new float[0][18]; hour = 12f; director = false; weather = 0;
        ViewMode[] views = {ViewMode.THIRD, ViewMode.FIRST, ViewMode.ISO};
        switch (i) {
            case 0 -> {
                robotGrass();
                int found = 0, missing = 0;
                for (java.util.Map.Entry<String, String[]> e : AnimVars.bumps.entrySet()) { if (modClip(e.getValue()[0], true) != null) found++; else missing++; }
                System.out.println("CHECK mod NPC poses with an animation: " + found + " of " + (found + missing) + (missing == 0 ? " ok" : " BAD"));
                // an outdoor seat with open ground round it
                int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
                float[] spot = null;
                search:
                for (int r = 1; r < 120; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = cx + dx, z = cz + dz;
                    if (map.inside(x + 0.5f, z + 0.5f, 0)) continue;
                    for (String sp : Cairn.spritesAt(x, z, 0)) if (Poses.isSeat(sp) && openAround(x, z, 3)) {
                        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (!map.blockedAt(x + d[0] + 0.5f, z + d[1] + 0.5f, 0.25f, 0)) {
                            spot = new float[]{x + d[0] + 0.5f, z + d[1] + 0.5f, x, z};
                            System.out.printf("CHECK outdoor seat: %s at %d,%d (Facing %s)%n", sp, x, z, Cairn.spriteValue(sp, "Facing"));
                            break search;
                        }
                    }
                }
                if (spot == null) { System.out.println("CHECK outdoor seat: none found near BAD"); return; }
                px = spot[0]; pz = spot[1]; level = 0; playerZ = 0f;
                fx = spot[2] + 0.5f - px; fz = spot[3] + 0.5f - pz; float fl = (float) Math.hypot(fx, fz); fx /= fl; fz /= fl;
                System.out.println("CHECK facing the seat " + (Poses.facingSeat() != null ? "ok" : "BAD") + ", pressing " + Controls.of("interact"));
                fakeKey = Controls.k("interact");
                fpWant = ViewMode.THIRD;
            }
            case 1, 2, 3 -> {
                if (i == 1) System.out.println("CHECK on the bench after E: " + Poses.describe() + (Poses.kind.equals("chair") ? " ok" : " BAD"));
                fpWant = views[i - 1]; System.out.println("CHECK shot v" + String.format("%02d", i + 2) + ": on the bench, " + views[i - 1]);
            }
            case 4 -> { fakeKey = Controls.k("interact"); fpWant = ViewMode.THIRD; }
            case 5 -> {
                System.out.println("CHECK E got you up: " + Poses.describe() + (!Poses.active() ? " ok" : " BAD"));
                // an outside wall with open ground in front of it
                int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
                search:
                for (int r = 1; r < 80; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                    int x = cx + dx, z = cz + dz;
                    if ((map.edgesAt(x, z, 0) & 1) != 0 && !map.inside(x + 0.5f, z + 0.5f, 0) && openAround(x, z + 2, 2)) { px = x + 0.5f; pz = z + 0.35f; fx = 0f; fz = 1f; break search; }
                }
                chat.submit("/sit");
                System.out.println("CHECK typed /sit by an outside wall: " + Poses.describe() + (Poses.kind.equals("wall") ? " ok" : " BAD"));
            }
            case 6, 7, 8 -> { fpWant = views[i - 6]; System.out.println("CHECK shot v" + String.format("%02d", i + 2) + ": against the wall, " + views[i - 6]); }
            case 9 -> {
                Poses.clear();
                // open grass, nothing within four tiles
                int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
                search:
                for (int r = 2; r < 80; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                    int x = cx + dx, z = cz + dz;
                    if (!map.inside(x + 0.5f, z + 0.5f, 0) && openAround(x, z, 4)) { px = x + 0.5f; pz = z + 0.5f; break search; }
                }
                chat.submit("/sit");
                System.out.println("CHECK typed /sit in the open: " + Poses.describe() + (Poses.kind.equals("ground") ? " ok" : " BAD"));
                fpWant = ViewMode.THIRD;
            }
            case 10, 11 -> fpWant = views[i - 9];
            case 12 -> { Poses.clear(); chat.submit("/sleep"); fpWant = ViewMode.THIRD; System.out.println("CHECK typed /sleep: " + Poses.describe()); }
            case 13 -> fpWant = ViewMode.ISO;
            case 14 -> { Poses.clear(); chat.submit("/emote wave"); fpWant = ViewMode.THIRD; System.out.println("CHECK typed /emote wave: " + Poses.describe()); }
            case 15 -> { chat.submit("/emote salute"); System.out.println("CHECK typed /emote salute: " + Poses.describe()); }
            default -> { }
        }
    }
    /** No walls, fences or solid things within this many tiles of x, z (outdoors). */
    static boolean openAround(int x, int z, int r) {
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            if (dx == 0 && dz == 0) continue;
            if (map.inside(x + dx + 0.5f, z + dz + 0.5f, 0) || (map.edgesAt(x + dx, z + dz, 0) & 4) != 0) return false;
        }
        return true;
    }

    /** -Dcairn.designcheck: a designer build (walls, a door, a crate, an upstairs floor and wall) checked live. */
    static void designStep(int i) {
        zombiesOn = false; zs = new float[0][18]; hour = 12f; director = false; weather = 0;
        int X = 6470, Y = 5590;
        switch (i) {
            case 0 -> {
                level = 0; playerZ = 0f; px = X + 2.5f; pz = Y + 2.5f; fx = 0f; fz = -1f;
                System.out.println("CHECK build loaded: " + map.placedWalls.size() + " walls, " + map.placedFloors.size() + " floors, " + map.placed.size() + " objects " + (map.placedWalls.size() == 9 ? "ok" : "BAD"));
                System.out.println("CHECK built wall blocks: " + ((map.edgesAt(X + 1, Y, 0) & 1) != 0 ? "ok" : "BAD") + ", side wall " + ((map.edgesAt(X, Y + 1, 0) & 2) != 0 ? "ok" : "BAD"));
                System.out.println("CHECK built wall has its picture: " + (map.nameId.get("walls_commercial_01_29") != null ? "ok" : "BAD"));
                inv.refreshNear(px - 1f, pz - 1f, 0);
                RiverMap.PlacedObject crate = map.placed.isEmpty() ? null : map.placed.get(0);
                Inventory.Box b = inv.nearestBox;
                System.out.println("CHECK crate is a container: " + (map.containerOfName("carpentry_01_16") != null ? "ok" : "BAD") + ", opened: " + (b == null ? "none BAD" : b.label + " with " + b.items.size() + " items" + (b.items.isEmpty() ? " (empty roll)" : " ok")));
                fpWant = ViewMode.THIRD;
            }
            case 1 -> {
                boolean before = map.doorOpen(X + 4, Y, 0, true);
                toggleDoor(new int[]{X + 4, Y, 1});
                boolean after = map.doorOpen(X + 4, Y, 0, true);
                System.out.println("CHECK built door: shut " + !before + ", E opens it " + (after ? "ok" : "BAD") + ", way through when open " + (after && (map.edgesAt(X + 4, Y, 0) & 1) == 0 ? "ok" : "BAD"));
                px = X + 4.5f; pz = Y + 1.8f; fz = -1f;
            }
            case 2 -> {
                System.out.println("CHECK upstairs wall blocks on level 1: " + ((map.edgesAt(X + 1, Y + 1, 1) & 1) != 0 ? "ok" : "BAD") + ", not on the ground: " + ((map.edgesAt(X + 1, Y + 1, 0) & 1) == 0 ? "ok" : "BAD"));
                fpWant = ViewMode.ISO;
            }
            default -> { }
        }
    }

    /** -Dcairn.portalcheck: Apiture's portal gun fired twice, then walked through: are you moved from A to B? */
    static float[] portalA;
    static void portalStep(int i) {
        zombiesOn = false; hour = i >= 4 ? 23f : 12f; director = false; fpWant = ViewMode.THIRD;
        switch (i) {
            case 0 -> {
                robotGrass(); zs = new float[0][18];
                for (ModOptions.Page pg : ModOptions.pages) for (ModOptions.Option o : pg.options) if ("portals3D".equals(o.id)) { o.set(true); System.out.println("CHECK mod option '" + o.name + "' switched on"); }
                give("ZombieBuddy.PortalGun", 1);
                System.out.println("CHECK portal gun given " + (inv.hasItem("ZombieBuddy.PortalGun") ? "ok" : "BAD") + ", held " + (Cairn.holdItem("ZombieBuddy.PortalGun") ? "ok" : "BAD"));
                fx = 1f; fz = 0f; swingCd = 0f;
                portalA = Cairn.aimPoint();
                System.out.printf("CHECK you at (%.1f, %.1f); aiming east at (%.1f, %.1f); swinging (portal 1)%n", px, pz, portalA[0], portalA[1]);
                swing();
            }
            case 1 -> {
                fx = -1f; fz = 0f;
                System.out.printf("CHECK facing west, aiming at (%.1f, %.1f); pressing G (portal 2)%n", Cairn.aimPoint()[0], Cairn.aimPoint()[1]);
                Mods.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_G); Mods.keyReleased(org.lwjgl.glfw.GLFW.GLFW_KEY_G);
            }
            case 2 -> {
                int lying = 0;
                for (Inventory.Box bx : inv.boxes.values()) for (Inventory.Stack st : bx.items) if (st.item.id.contains("Portal3D")) lying++;
                System.out.println("CHECK seen in the world: " + WorldFx.markerCount() + " ground markers, " + WorldFx.lightCount() + " lights, " + lying + " 3D portal models"
                        + (WorldFx.markerCount() >= 2 && WorldFx.lightCount() >= 2 ? " ok" : " BAD"));
                float sx = px, sz = pz;
                portalB = new float[]{sx, sz};
                // step onto portal 1: the tile 6 east (the mod moves you from there if a portal is on it)
                float tx = (float) Math.floor(portalA[0]) + 0.5f, tz = (float) Math.floor(portalA[1]) + 0.5f;
                px = tx; pz = tz;
                System.out.printf("CHECK walked onto the portal 1 spot (%.1f, %.1f)%n", px, pz);
            }
            case 3 -> System.out.printf("CHECK after a moment you're at (%.1f, %.1f): %s%n", px, pz,
                    Math.hypot(px - (float) (Math.floor(portalA[0]) + 0.5f), pz - (float) (Math.floor(portalA[1]) + 0.5f)) > 3f ? "MOVED through the portal ok" : "still on portal 1 BAD");
            case 4 -> {
                // night, standing back from the portal you came out of: its light and ring
                px += 4f; fx = -1f; fz = 0f;
                System.out.println("CHECK shot v06: night, looking at portal 2 from 4 tiles east");
            }
            default -> { }
        }
    }
    static float[] portalB;

    /** -Dcairn.ridecheck=<vehicle script>: a vehicle spawned, entered and ridden: does it go the way it points,
     *  do the keys steer the right way, and does the rider face forward? */
    static float[] rideStart;
    static float rideFuel, rideTop;
    static void rideStep(int i) {
        zombiesOn = false; hour = 12f; director = false;
        String script = System.getProperty("cairn.ridecheck");
        switch (i) {
            case 0 -> {
                robotGrass(); zs = new float[0][18];
                fx = 1f; fz = 0f;
                boolean made = Cairn.spawnVehicle(script, 0);
                Vehicles.Car c = made ? vehicles.cars.get(vehicles.cars.size() - 1) : null;
                System.out.println("CHECK spawned " + script + ": " + (c != null ? "ok" : "BAD"));
                if (c == null) return;
                c.yaw = (float) (Math.PI / 2);   // pointing east (+x)
                vehicles.enter(c);
                System.out.println("CHECK riding: " + (vehicles.driving == c ? "ok" : "BAD"));
                rideStart = new float[]{c.x, c.z};
                for (int n = 0; n < 16; n++) vehicles.drive(1f, 0f, false, 0.05f, map);   // W held a moment
                float dx = c.x - rideStart[0], dz = c.z - rideStart[1];
                System.out.printf("CHECK W: moved (%.2f, %.2f) - %s; rider faces (%.2f, %.2f) - %s%n", dx, dz,
                        dx > 0.5f && Math.abs(dz) < Math.abs(dx) * 0.2f ? "forward along the way it points ok" : "BAD",
                        (float) Math.sin(c.yaw), (float) Math.cos(c.yaw), "the way it points ok");
                fpWant = ViewMode.THIRD;
                System.out.println("CHECK shot v03: riding, seen from behind (the handlebars should be ahead of the rider)");
            }
            case 1 -> {
                Vehicles.Car c = vehicles.driving;
                if (c == null) return;
                float y0 = c.yaw;
                for (int n = 0; n < 30; n++) vehicles.drive(1f, -1f, false, 0.05f, map);   // W + D (D is ms = +1, drive gets -ms)
                float hx = (float) Math.sin(c.yaw), hz = (float) Math.cos(c.yaw);
                // facing east (+x), your right is +z on screen-north-up maps? use the game's own rule: right = (-fwdZ, fwdX)
                float rx = -(float) Math.cos(y0), rz = (float) Math.sin(y0);
                float toRight = hx * rx + hz * rz;
                System.out.printf("CHECK W+D: heading turned %s (%.2f toward your right)%n", toRight > 0.05f ? "right ok" : "BAD", toRight);
                fpWant = ViewMode.THIRD;
                System.out.println("CHECK shot v04: after steering right, from behind");
                // the mod's own mechanics from here: its battery (the tank part), ride modes (its key) and motor sound
                rideFuel = c.fuel;
                System.out.printf("CHECK mod mechanics: charge %.4f, top speed %.1f km/h, engine %s; pressing the mod's ride-mode key (Insert)%n", c.fuel, Cairn.vehicleMaxSpeed(c), c.engine ? "on" : "off");
                Mods.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_INSERT); Mods.keyReleased(org.lwjgl.glfw.GLFW.GLFW_KEY_INSERT);
                c.yaw = (float) (Math.PI / 2); c.speed = c.top();   // rolling on, so the mod sees distance covered
            }
            case 2 -> {
                Vehicles.Car c = vehicles.driving;
                if (c == null) return;
                System.out.printf("CHECK after the mode key: top speed %.1f km/h; speed now %.1f km/h%n", Cairn.vehicleMaxSpeed(c), Cairn.vehicleSpeedKmh(c));
                rideTop = Cairn.vehicleMaxSpeed(c);
                Mods.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_INSERT); Mods.keyReleased(org.lwjgl.glfw.GLFW.GLFW_KEY_INSERT);
                c.speed = c.top();
            }
            case 3 -> {
                Vehicles.Car c = vehicles.driving;
                if (c == null) return;
                System.out.printf("CHECK after a second press: top speed %.1f km/h (%s)%n", Cairn.vehicleMaxSpeed(c), Math.abs(Cairn.vehicleMaxSpeed(c) - rideTop) > 0.5f ? "ride modes change the top speed ok" : "unchanged BAD");
                System.out.printf("CHECK charge now %.4f (was %.4f): %s%n", c.fuel, rideFuel, c.fuel < rideFuel ? "the battery drains as you ride ok" : "no drain BAD");
                System.out.println("CHECK motor sound: " + (Cairn.soundLooping("AtomicEBike_Motor") ? "the mod's motor loop is playing ok" : "not playing") + ", idle loop " + Cairn.soundLooping("AtomicEBike_Idle"));
                c.speed = c.top();
            }
            case 4 -> {
                Vehicles.Car c = vehicles.driving;
                if (c == null) return;
                vehicles.driving = null; c.speed = 0f; c.yaw = (float) (Math.PI / 2);   // parked pointing east
                // stand south of it, looking north at its side: east (its front) is on the right of the screen
                px = c.x; pz = c.z + 4.5f; fx = 0f; fz = -1f;
                fpWant = ViewMode.THIRD;
                System.out.println("CHECK shot v05: off the bike, its side; it points east, so its front should be on the RIGHT");
            }
            default -> { }
        }
    }

    /** -Dcairn.tilecheck=<sprite,sprite>: sprites from mods' own tile sheets put on the map and looked at. */
    static void tileStep(int i) {
        zombiesOn = false; hour = 12f; director = false; fpWant = ViewMode.THIRD;
        if (i != 0) return;
        robotGrass(); zs = new float[0][18];
        fx = 1f; fz = 0f;
        String[] names = System.getProperty("cairn.tilecheck").split(",");
        int tx = (int) Math.floor(px) + 3, tz = (int) Math.floor(pz) - names.length / 2;
        for (int k = 0; k < names.length; k++) {
            String n = names[k];
            boolean known = Cairn.tileKnown(n), added = Cairn.addTile(tx, tz + k * 2, 0, n);
            boolean there = Cairn.spritesAt(tx, tz + k * 2, 0).contains(n);
            System.out.println("CHECK mod tile " + n + ": picture " + (known ? "ok" : "BAD") + ", placed " + (added && there ? "ok" : "BAD")
                    + ", name '" + Cairn.tileName(n) + "', solid " + Cairn.spriteHas(n, "solid") + ", door " + (Cairn.spriteHas(n, "doorN") || Cairn.spriteHas(n, "doorW")));
        }
        System.out.println("CHECK shot v03: the placed mod tiles, 3 tiles east of you");
    }

    /** -Dcairn.vaultcheck: in first person, a fence stops you on the ground and a jump clears it; a prop can be climbed onto. */
    static void vaultStep(int i) {
        zombiesOn = false; hour = 12f; director = false; fpWant = ViewMode.FIRST;
        if (i != 0) return;
        zs = new float[0][18];
        viewNow = ViewMode.FIRST; level = 0; playerZ = 0f;
        int cx0 = (int) Math.floor(px), cz0 = (int) Math.floor(pz);
        int[] fence = null, prop = null;
        for (int r = 2; r < 60 && (fence == null || prop == null); r++) for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
            if (Math.abs(dx) != r && Math.abs(dy) != r) continue;
            int x = cx0 + dx, y = cz0 + dy;
            if (fence == null) {
                float top = map.edgeTop(x, y, 0, true);
                // a fence on the north edge with open ground either side of it
                if (top == 1.0f && !map.blockedAt(x + 0.5f, y - 0.7f, 0.25f, 0) && !map.blockedAt(x + 0.5f, y + 0.7f, 0.25f, 0)) fence = new int[]{x, y};
            }
            if (prop == null && (map.edgesAt(x, y, 0) & 4) != 0) {
                float top = map.tileTop(x, y, 0);
                if (top > 0.4f && top <= 1.2f && !map.blockedAt(x + 0.5f, y + 1.7f, 0.25f, 0)) prop = new int[]{x, y};
            }
        }
        { int shown = 0, total = 0;
          for (int y = cz0 - 40; y <= cz0 + 40 && shown < 6; y++) for (int x = cx0 - 40; x <= cx0 + 40 && shown < 6; x++) {
            int[] t = map.tilesAt(x, y, 0);
            if (t == null) continue;
            for (int id : t) if ((map.flags[id] & (RiverMap.FENCE_N | RiverMap.FENCE_W)) != 0) { total++; if (shown++ < 6) System.out.printf("CHECK fence sprite %s flags %x north-top %.1f west-top %.1f at %d,%d%n", map.names.get(id), map.flags[id], map.edgeTop(x, y, 0, true), map.edgeTop(x, y, 0, false), x, y); }
          }
          System.out.println("CHECK fence-flagged sprites seen: " + total); }
        System.out.println("CHECK found a hoppable fence " + (fence != null ? "ok at " + fence[0] + "," + fence[1] : "BAD") + " and a prop " + (prop != null ? "ok at " + prop[0] + "," + prop[1] + ", " + String.format("%.2f", map.tileTop(prop[0], prop[1], 0)) + " m tall" : "BAD"));
        if (fence != null) {
            px = fence[0] + 0.5f; pz = fence[1] + 0.7f; jumpH = 0f; jumpV = 0f; fx = 0f; fz = -1f;
            for (int k = 0; k < 30; k++) move(0f, -0.1f);
            boolean stopped = pz > fence[1] + 0.05f;
            System.out.printf("CHECK on the ground the fence stops you: %s (z %.2f, fence at %d)%n", stopped ? "ok" : "BAD", pz, fence[1]);
            px = fence[0] + 0.5f; pz = fence[1] + 0.7f; jumpH = 1.1f; jumpV = 0f;
            for (int k = 0; k < 30; k++) move(0f, -0.1f);
            System.out.printf("CHECK jumping clears it: %s (z %.2f)%n", pz < fence[1] - 0.2f ? "ok" : "BAD", pz);
            viewNow = ViewMode.THIRD;
            px = fence[0] + 0.5f; pz = fence[1] + 0.7f; jumpH = 1.1f;
            for (int k = 0; k < 30; k++) move(0f, -0.1f);
            System.out.printf("CHECK third person doesn't vault: %s (z %.2f)%n", pz > fence[1] + 0.05f ? "ok" : "BAD", pz);
            viewNow = ViewMode.FIRST;
        }
        if (prop != null) {
            float top = map.tileTop(prop[0], prop[1], 0);
            px = prop[0] + 0.5f; pz = prop[1] + 1.55f; jumpH = 0f; jumpV = 0f;
            for (int k = 0; k < 30; k++) move(0f, -0.06f);
            boolean stopped = pz > prop[1] + 1f;
            System.out.printf("CHECK walking into the %.2f m prop: %s (z %.2f)%n", top, top > STEP_UP ? (stopped ? "stopped ok" : "BAD") : (stopped ? "stopped" : "stepped over ok"), pz);
            px = prop[0] + 0.5f; pz = prop[1] + 1.55f; jumpH = top + 0.05f; jumpV = 0f;
            for (int k = 0; k < 30; k++) move(0f, -0.06f);
            float floor = map.platformAt(px, pz, 0, jumpH + STEP_UP);
            System.out.printf("CHECK hopping on: %s (z %.2f, platform %.2f m)%n", pz < prop[1] + 0.9f && floor >= top - 0.01f ? "standing on it ok" : "BAD", pz, floor);
        }
        px = cx0 + 0.5f; pz = cz0 + 0.5f; jumpH = 0f; jumpV = 0f;
    }

    /** -Dcairn.wintercheck: mid-December, snow lying on arrival, deep, slowing you, thick on the roofs. */
    static void winterStep(int i) {
        zombiesOn = false; director = false; zs = new float[0][18];
        switch (i) {
            case 0 -> {
                world.startMonth = 11; world.startDay = 15; dayNumber = 1; hour = 11f; weather = 0;
                Living.snowCover = 0f; Living.snowDepth = 0f; Living.forceSnow = false;
                Living.seedWinter();
                System.out.printf("CHECK December: snow already down on arrival: cover %.2f, depth %.2f m %s%n", Living.snowCover, Living.snowDepth, Living.snowCover >= 0.8f && Living.snowDepth >= 0.25f ? "ok" : "BAD");
                robotGrass(); level = 0; playerZ = 0f;
                float slow = Living.snowSlow();
                System.out.printf("CHECK deep snow slows you outdoors: x%.2f %s%n", slow, slow < 0.85f && slow >= 0.6f ? "ok" : "BAD");
                weather = 1; Living.forceSnow = true;
                float d0 = Living.snowDepth;
                for (int h = 0; h < 12; h++) Living.stepSnow(1f);
                System.out.printf("CHECK twelve hours of snowfall: depth %.2f -> %.2f m %s%n", d0, Living.snowDepth, Living.snowDepth > d0 ? "ok" : "BAD");
                Living.forceSnow = false; weather = 0;
                month7 = -1;
                world.startMonth = 6; world.startDay = 9; Living.snowCover = 0f; Living.snowDepth = 0f;
                float before = Living.snowCover;
                for (int h = 0; h < 5; h++) Living.stepSnow(1f);
                System.out.printf("CHECK July: no snow lies: cover %.2f %s%n", Living.snowCover, Living.snowCover <= before + 0.001f ? "ok" : "BAD");
                world.startMonth = 11; world.startDay = 15; Living.seedWinter(); weather = 0; hour = 12f; Living.stepSnow(0f);
                fpWant = ViewMode.ISO; System.out.println("CHECK shot v02: December from above, roofs and ground");
            }
            case 1 -> { fpWant = ViewMode.FIRST; hour = 12f; fx = 1f; fz = 0f; System.out.println("CHECK shot v03: December in first person"); }
            case 2 -> { fpWant = ViewMode.THIRD; hour = 12f; System.out.println("CHECK shot v04: December from behind"); }
            default -> { }
        }
    }
    static int month7;

    static void liveStep(int i, long win) throws Exception {
        if (System.getProperty("cairn.wintercheck") != null) { winterStep(i); return; }
        if (System.getProperty("cairn.vaultcheck") != null) { vaultStep(i); return; }
        if (System.getProperty("cairn.tilecheck") != null) { tileStep(i); return; }
        if (System.getProperty("cairn.ridecheck") != null) { rideStep(i); return; }
        if (System.getProperty("cairn.portalcheck") != null) { portalStep(i); return; }
        if (System.getProperty("cairn.itemcheck") != null) { itemStep(i); return; }
        if (System.getProperty("cairn.skatecheck") != null) { skateStep(i); return; }
        if (System.getProperty("cairn.posecheck") != null) { poseStep(i); return; }
        if (System.getProperty("cairn.executioncheck") != null) {   // Crossed's execution: a downed player and its attacker
            if (i == 0) {
                zombiesOn = true; hp = 25f;
                zs = new float[1][18]; spawn(zs[0]);
                zs[0][0] = px - 0.6f; zs[0][1] = pz; zs[0][11] = 2f; zs[0][14] = 30f;
                if (Cairn.frontEnd != null) Cairn.frontEnd.call("eval", "_G.__pu = 0; Events.OnPlayerUpdate.Add(function(p) _G.__pu = _G.__pu + 1 end)");
                System.out.println("CHECK exec: low health, a zombie on you");
            } else if (i == 5) {
                if (Cairn.frontEnd != null) Cairn.frontEnd.call("eval", "local p=getSpecificPlayer(0); print('CHECK exec dragDown=' .. tostring(p:isDeathDragDown()) .. ' attacker=' .. tostring(p:getAttackedBy() ~= nil) .. ' hp=' .. tostring(p:getHealth()) .. ' pu=' .. tostring(_G.__pu))");
            } else if (i == 3) {
                if (Cairn.frontEnd != null) Cairn.frontEnd.call("eval", "local p=getSpecificPlayer(0); print('CHECKG busy=' .. tostring(_G.CrossedVirusFatalBusy) .. ' sbox=' .. tostring(SandboxVars and SandboxVars.Crossed and SandboxVars.Crossed.Executions) .. ' hidden=' .. tostring(CrossedCore.isHidden(p)))");
            }
            return;
        }
        if (System.getProperty("cairn.eventcheck") != null) {   // OnDeadBodySpawn and OnClothingUpdated reach the mods
            if (i == 0) {
                if (Cairn.frontEnd != null) Cairn.frontEnd.call("eval", "Events.OnDeadBodySpawn.Add(function(b) print('CHECK event deadbody ' .. tostring(b:getX())) end); Events.OnClothingUpdated.Add(function(p) print('CHECK event clothing') end)");
                zs = new float[1][18]; spawn(zs[0]); zs[0][3] = 0f; killZombie(zs[0]);
                System.out.println("CHECK event: body spawned");
            } else if (i == 1) {
                inv.wear(inv.carried.get(0));
                System.out.println("CHECK event: clothes changed");
            }
            return;
        }
        if (System.getProperty("cairn.decorcheck") != null) {   // Crossed's decor: createRandomDeadBody makes a corpse
            if (i == 0 && Cairn.frontEnd != null) {
                int before = inv.corpses.size();
                Cairn.frontEnd.call("eval", "createRandomDeadBody(getSpecificPlayer(0):getCurrentSquare(), true)");
                System.out.println("CHECK decor corpses " + before + " -> " + inv.corpses.size());
            }
            return;
        }
        if (System.getProperty("cairn.carcheck") != null) {   // Crossed's vehicle assault: zombies at a car you're in
            if (i == 0) {
                robotGrass(); zombiesOn = true; hour = 12f;
                java.util.List<String> kinds = Cairn.vehicleKinds();
                System.out.println("CHECK car kinds: " + kinds.subList(0, Math.min(6, kinds.size())));
                boolean made = Cairn.spawnVehicle(kinds.isEmpty() ? "Vehicles/vehicle_van" : kinds.get(0), 0);
                Vehicles.Car c = made ? vehicles.cars.get(vehicles.cars.size() - 1) : null;
                if (c == null) { System.out.println("CHECK car: none"); return; }
                vehicles.enter(c);
                zs = new float[4][18];
                for (int k = 0; k < zs.length; k++) {
                    spawn(zs[k]);
                    zs[k][0] = c.x + (k - 1.5f) * 0.8f; zs[k][1] = c.z + 1.2f; zs[k][11] = 2f; zs[k][14] = 30f; zs[k][8] = 0; zs[k][9] = 0;
                }
                System.out.println("CHECK car: driving " + (vehicles.driving == c) + ", 4 zombies at its side, body " + c.body);
            } else if (i == 3 || i == 6) {
                Vehicles.Car c = vehicles.driving;
                System.out.println("CHECK car: body " + (c == null ? "none" : c.body));
            }
            return;
        }
        if (System.getProperty("cairn.firecheck") != null) {   // Crossed's molotov: IsoFireManager lights a fire
            if (i == 0 && Cairn.frontEnd != null) {
                Cairn.frontEnd.call("eval", "IsoFireManager.StartFire(getCell(), getSpecificPlayer(0):getCurrentSquare(), true, 90, 500)");
                System.out.println("CHECK fires: " + Cairn.burningFires());
            }
            return;
        }
        if (System.getProperty("cairn.fencecheck") != null) {   // Crossed's high-fence climb: a zombie and a tall fence
            if (i == 0) {
                zombiesOn = true;
                int fx = 0, fz = 0, fdx = 0, fdz = 0;
                outer:
                for (int r = 1; r <= 16 && fx == 0; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = (int) Math.floor(px) + dx, z = (int) Math.floor(pz) + dz;
                    for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                        if (map.tallFenceBetween(x, z, 0, d[0], d[1]) && map.hasFloor(x + d[0], z + d[1], 0)) { fx = x; fz = z; fdx = d[0]; fdz = d[1]; break outer; }
                }
                if (fx == 0) {
                    System.out.println("CHECK fence: no tall fence near player");
                    zs = new float[1][18]; spawn(zs[0]); zs[0][0] = px; zs[0][1] = pz;
                    Cairn.setZombieCollision(zs[0], "N");
                    if (Cairn.frontEnd != null) Cairn.frontEnd.call("eval", "local z=getCell():getZombieList():get(0); print('CHECK coll N=' .. tostring(z:isCollidedN()) .. ' E=' .. tostring(z:isCollidedE()) .. ' frame=' .. tostring(z:isCollidedThisFrame()))");
                    return;
                }
                System.out.println("CHECK fence: tall fence at " + fx + "," + fz + " dir " + fdx + "," + fdz);
                zs = new float[1][18]; spawn(zs[0]);
                zs[0][0] = fx + fdx + 0.5f; zs[0][1] = fz + fdz + 0.5f; zs[0][8] = 0; zs[0][9] = map.heightAt(zs[0][0], zs[0][1], 0);
                zs[0][11] = 2f; zs[0][14] = 60f; zs[0][2] = 1f;
                px = fx + 0.5f - fdx * 1.2f; pz = fz + 0.5f - fdz * 1.2f;
                System.out.println("CHECK fence: zombie at " + zs[0][0] + "," + zs[0][1] + ", you at " + px + "," + pz);
            } else if (i == 3 || i == 5) {
                if (zs.length > 0) System.out.println("CHECK fence: zombie at " + zs[0][0] + "," + zs[0][1] + " coll=" + Cairn.zombieCollision(zs[0]));
            }
            return;
        }
        if (System.getProperty("cairn.bloodcheck") != null) {   // Crossed's decor: addBloodSplat draws a splat on the ground
            if (i == 0 && Cairn.frontEnd != null) {
                Cairn.frontEnd.call("eval", "addBloodSplat(" + px + "," + pz + ",0,1.4)");
                System.out.println("CHECK blood splats: " + Cairn.bloodSplats());
            }
            return;
        }
        if (System.getProperty("cairn.infectioncheck") != null) {   // Crossed's infection: expose, then isInfected(), then the fatal overlay
            if (i == 0 && Cairn.frontEnd != null) {
                Cairn.frontEnd.call("eval", "local p=getSpecificPlayer(0); local bd=p:getBodyDamage(); bd:setInfected(false); local ok=CrossedInfectionSystem.expose(p,'bite',0); local md=p:getModData(); if md.CrossedInfection then md.CrossedInfection.startHour=0; md.CrossedInfection.durationMinutes=1 end; print('CHECK infection exposed ' .. tostring(ok) .. ', infected ' .. tostring(bd:isInfected()))");
            } else if (i == 4 && Cairn.frontEnd != null) {
                Cairn.frontEnd.call("eval", "print('CHECK virus overlay ' .. tostring(CrossedVirusFatal and CrossedVirusFatal.isOverlayActive and CrossedVirusFatal.isOverlayActive()))");
            } else if (i == 8 && Cairn.frontEnd != null) {
                Cairn.frontEnd.call("eval", "local p=getSpecificPlayer(0); local sq=p:getSquare(); local l=sq and sq:getStaticMovingObjects(); local n=l and l:size() or 0; print('CHECK corpse list ' .. tostring(n) .. ' dead=' .. tostring(p:isDead())); for j=0,n-1 do local o=l:get(j); print('CHECK obj ' .. tostring(o and o.__kind) .. ' player=' .. tostring(o and o:isPlayer()) .. ' z=' .. tostring(o and o:getZ()) .. ' at ' .. tostring(o and o:getX()) .. ',' .. tostring(o and o:getY()) .. ' you ' .. tostring(p:getX()) .. ',' .. tostring(p:getY())) end");
            }
            return;
        }
        if (System.getProperty("cairn.sandboxcheck") != null) {   // the world-create screen with a mod's own box on it
            if (i == 0) {
                menu.screen = GameMenu.Screen.SANDBOX;
                menu.crossedBoxOpen = true;
                System.out.println("CHECK sandbox screen: Crossed " + Mods.isOn("Crossed") + ", preset " + menu.sbZombies + ", sandbox Zombies " + SandboxOpts.get("Zombies"));
            } else if (i == 1) {
                System.out.println("CHECK sandbox box: still open " + menu.crossedBoxOpen);
            }
            return;
        }
        if (System.getProperty("cairn.spawncheck") != null) {   // the spawn menu: its lists, search, and getting an item from it
            hp = 100f; director = false; zombiesOn = false; zs = new float[0][18];
            switch (i) {
                case 0 -> { robotGrass(); System.out.println("CHECK spawn lists: " + Cairn.itemIds().size() + " items, " + Cairn.vehicleKinds().size() + " vehicle kinds"); }
                case 1 -> { int before = inv.carried.size(); menu.spawnQuery = "hammer"; menu.screen = GameMenu.Screen.SPAWN; Cairn.give("Base.Hammer", 1); System.out.println("CHECK spawn item: pockets " + before + " -> " + inv.carried.size() + (inv.carried.size() > before ? " ok" : " BAD")); }
                case 2 -> { System.out.println("CHECK spawn menu open: " + menu.isOpen() + " on " + menu.screen + " (search '" + menu.spawnQuery + "')"); menu.screen = null; }
                default -> { }
            }
            return;
        }
        if (System.getProperty("cairn.menucheck") != null) {    // the game's own menus on the title, one screen a step
            String[] screens = {"MAIN", "soloScreen", "sandOptions", "charCreationProfession", "charCreationMain", "mapSpawnSelect", "mainOptions", "loadScreen", "modSelect", "MAIN"};
            if (Cairn.frontEnd != null && i >= 0 && i < screens.length) { System.out.println("CHECK menu screen " + screens[i]); Cairn.frontEnd.call("open", screens[i]); }
            if (Cairn.frontEnd != null && i == 0) for (String code : System.getProperty("cairn.menueval", "").split(";;")) if (!code.isBlank()) Cairn.frontEnd.call("eval", code);
            return;
        }
        if (System.getProperty("cairn.quietcheck") != null) {   // the world just runs: nothing moved, nothing cleared (for watching mods' NPCs live)
            hp = 100f; director = false;
            int alive = 0, held = 0, talking = 0;
            for (float[] q : zs) { Npcs.Npc n = Npcs.of(q); if (n == null) continue; alive++; if (!n.held.isEmpty()) held++; if (n.sayT > 0f) talking++; }
            System.out.println("CHECK quiet step " + i + ": " + alive + " people, " + held + " holding something, " + talking + " talking, " + zs.length + " bodies in all, " + Math.round(fpsShown) + " fps (" + Perf.text() + "), view " + viewNow + ", detail " + BUILD_R + ", hills " + Ground.on() + ", far " + farOn());
            if (System.getProperty("cairn.cookcheck") != null) Cooking.check(i);
            if (System.getProperty("cairn.horsecheck") != null) Horses.check(i);
            // -Dcairn.seatstudio=1: every vehicle with you in the driving seat, written out for Blender (step 3)
            if (System.getProperty("cairn.seatstudio") != null && i == 3) { director = false; SeatStudio.export(); }
            // -Dcairn.handstudio=1: every weapon and tool in your hands in first person, written out for Blender (step 3)
            if (System.getProperty("cairn.handstudio") != null && i == 3) { director = false; SeatStudio.exportHands(); }
            if (System.getProperty("cairn.bindexport") != null && i == 3) SeatStudio.exportBind(System.getProperty("cairn.bindexport"));
            if (System.getProperty("cairn.mapexport") != null && i == 3) MapExport.export(System.getProperty("cairn.mapexport"));
            // -Dcairn.placetest=x,z,level;sx,sz;...;dumpfile: an outpost round the house at x,z and trading stations at each sx,sz
            if (System.getProperty("cairn.placetest") != null && i == 3) {
                String[] parts = System.getProperty("cairn.placetest").split(";");
                String[] o = parts[0].split(",");
                if (o[0].equals("here")) o = new String[]{String.valueOf(px), String.valueOf(pz), o[1]};
                System.out.printf("CHECK outpost at %.1f, %.1f%n", Float.parseFloat(o[0]), Float.parseFloat(o[1]));
                int k = Places.fortify("test.outpost", Float.parseFloat(o[0]), Float.parseFloat(o[1]), Integer.parseInt(o[2]));
                System.out.println("CHECK outpost pieces: " + k);
                for (int j = 1; j < parts.length - 1; j++) { String[] t = parts[j].split(","); System.out.println("CHECK station " + j + ": " + Places.station("test.post." + j, Float.parseFloat(t[0]), Float.parseFloat(t[1])) + " pieces"); }
                try { java.nio.file.Files.writeString(java.nio.file.Path.of(parts[parts.length - 1]), Places.dump()); } catch (Exception e) { System.out.println("dump: " + e); }
                director = false; px = Float.parseFloat(o[0]); pz = Float.parseFloat(o[1]) + 8f;
            }
            // -Dcairn.prostest=<grade>: all four limbs lost and that grade of prosthetic fitted (from step 3)
            if (System.getProperty("cairn.prostest") != null && i == 3) {
                director = false; zombiesOn = false;
                for (String l : new String[]{"LArm", "RArm", "LLeg", "RLeg"}) { Cairn.setLimbLost(l, true); Cairn.setProsthetic(l, System.getProperty("cairn.prostest")); }
                System.out.println("CHECK prosthetics fitted: " + Prosthetics.fitted);
            }
            // -Dcairn.racetest=1: one person of each race body in a row in front of you (step 3)
            if (System.getProperty("cairn.racetest") != null && i == 3) {
                director = false; zombiesOn = false; hour = 12f; zs = new float[0][18];
                // somewhere open: nothing indoors or solid for a few metres ahead
                search:
                for (int r = 0; r <= 90; r += 3) for (int k = 0; k < 24; k++) {
                    float x = px + (float) Math.cos(k * Math.PI / 12) * r, z = pz + (float) Math.sin(k * Math.PI / 12) * r;
                    boolean ok = true;
                    for (float dx = -3f; dx <= 3f && ok; dx += 1f) for (float dz = -1f; dz <= 6f && ok; dz += 1f) ok = !map.inside(x + dx, z + dz, 0) && !map.blockedAt(x + dx, z + dz, 0.4f, 0);
                    if (ok) { px = x; pz = z; fx = 0f; fz = 1f; MouseLook.reset(0f, -0.05f); break search; }
                }
                String[] ks = System.getProperty("cairn.racetest").equals("outfits")
                        ? new String[]{"outfit_raider", "horned,outfit_raider", "outfit_trader", "iron,outfit_guard", "swarm,outfit_squad"}
                        : new String[]{"rustwalker", "iron", "swarm", "horned", ""};
                float rx = -fz, rz = fx;
                for (int k = 0; k < ks.length; k++) {
                    float x = px + fx * 3.2f + rx * (k - 2) * 1.1f, z = pz + fz * 3.2f + rz * (k - 2) * 1.1f;
                    Object h = Cairn.spawnZombieAt(x, z);
                    Npcs.Npc n = Cairn.npc(h);
                    if (n == null) continue;
                    n.passive = true; n.human = true; n.kit = ks[k].isEmpty() ? null : ks[k];
                    n.held = k == 0 ? "Base.LeadPipe" : k == 3 ? "Base.Axe" : "";
                }
                System.out.println("CHECK races spawned: " + String.join(", ", ks));
                if (System.getProperty("cairn.playerkit") != null) { Cairn.setPlayerKit(System.getProperty("cairn.playerkit")); fpHold("Base.Axe"); }
            }
            if (System.getProperty("cairn.prostest") != null && i == 5) { fpHold("Base.BaseballBat"); MouseLook.reset((float) Math.atan2(fx, fz), -0.75f); }
            // -Dcairn.aimcheck=1: a pistol held and aimed, the mouse off to one side (look at the reticle in each view)
            if (System.getProperty("cairn.aimcheck") != null) {
                if (i == 3) { director = false; zombiesOn = false; fpHold("Base.Pistol"); }
                if (i >= 3 && i <= 7) {
                    forceAim = 1f;
                    int[] ww = new int[1], wh = new int[1]; glfwGetWindowSize(win, ww, wh);
                    glfwSetCursorPos(win, ww[0] * 0.64, wh[0] * 0.42);
                    System.out.println("CHECK aim: view " + viewNow + ", aiming " + aiming + ", gun " + (inv.equipped == null ? "none" : inv.equipped.item.id));
                }
                if (i == 8) forceAim = -1f;
            }
            // -Dcairn.worldeval=lua;;lua: run Lua in the world at step 3 (open a mod's window, call a mod's function...)
            if (i == 3 && Cairn.frontEnd != null) for (String code : System.getProperty("cairn.worldeval", "").split(";;")) if (!code.isBlank()) Cairn.frontEnd.call("eval", code);
            // -Dcairn.solidlist=1: which plant and ground tiles count as solid (what you can't walk or drive through)
            if (i == 3 && System.getProperty("cairn.solidlist") != null) {
                java.util.TreeMap<String, Integer> byPrefix = new java.util.TreeMap<>();
                for (String n : map.props.keySet()) {
                    String l = n.toLowerCase(java.util.Locale.ROOT);
                    if (!(l.startsWith("vegetation") || l.startsWith("e_") || l.startsWith("f_") || l.startsWith("blends") || l.startsWith("d_plants") || l.contains("grass") || l.contains("bush"))) continue;
                    if ((map.classify(n) & RiverMap.SOLID) == 0) continue;
                    byPrefix.merge(n.lastIndexOf('_') > 0 ? n.substring(0, n.lastIndexOf('_')) : n, 1, Integer::sum);
                }
                System.out.println("CHECK solid plant tiles: " + byPrefix);
            }
            // -Dcairn.grasswalk=1: stand on open grass and walk 8 tiles each way: how far you get, and what stopped you
            if (i == 4 && System.getProperty("cairn.grasswalk") != null) {
                robotGrass();
                float sx = px, sz = pz;
                System.out.println("CHECK grass walk from " + sx + "," + sz + " underfoot " + Cairn.spritesAt((int) Math.floor(px), (int) Math.floor(pz), 0));
                float[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (float[] d : dirs) {
                    px = sx; pz = sz; level = 0;
                    float got = 0f;
                    for (int k = 0; k < 80; k++) { float bx = px, bz = pz; move(d[0] * 0.1f, d[1] * 0.1f); float m = (float) Math.hypot(px - bx, pz - bz); if (m < 0.02f) break; got += m; }
                    int tx = (int) Math.floor(px + d[0] * 0.6f), tz = (int) Math.floor(pz + d[1] * 0.6f);
                    if (got < 7.9f) for (int ny = -1; ny <= 1; ny++) for (int nx = -1; nx <= 1; nx++) { int ex = (int) Math.floor(px) + nx, ez = (int) Math.floor(pz) + ny; int eb = map.edgesAt(ex, ez, 0); if (eb != 0) System.out.println("CHECK grass walk   near " + ex + "," + ez + " edges " + eb + " " + Cairn.spritesAt(ex, ez, 0)); }
                    System.out.printf("CHECK grass walk dir %.0f,%.0f: %.1f tiles%s%n", d[0], d[1], got, got < 7.9f ? " stopped by " + Cairn.spritesAt(tx, tz, 0) + " edges " + map.edgesAt(tx, tz, 0) + " car " + vehicles.inside(px + d[0] * 0.4f, pz + d[1] * 0.4f, 0.25f) : "");
                }
                px = sx; pz = sz;
            }
            // -Dcairn.hilldrive=1 (with the Hills mod on): a car pointed up the steepest way, throttle held: how it climbs
            if (i == 5 && System.getProperty("cairn.hilldrive") != null && Ground.on()) {
                // a spot at the foot of a real slope, with open ground ahead
                float bestRise = 0f; float[] spot = null;
                for (int dz = -150; dz <= 150 && spot == null; dz += 4) for (int dx = -150; dx <= 150; dx += 4) {
                    float sx2 = px + dx + 0.5f, sz2 = pz + dz + 0.5f;
                    if (map.blockedAt(sx2, sz2, 1.2f, 0) || map.inside(sx2, sz2, 0)) continue;
                    for (int a8 = 0; a8 < 8; a8++) {
                        float ang = (float) (a8 * Math.PI / 4), ux = (float) Math.sin(ang), uz = (float) Math.cos(ang);
                        float rise = Ground.at(sx2 + ux * 10f, sz2 + uz * 10f) - Ground.at(sx2, sz2);
                        boolean open = true;
                        for (int k = 1; k <= 14 && open; k++) if (map.blockedAt(sx2 + ux * k, sz2 + uz * k, 1.0f, 0)) open = false;
                        if (open && rise > bestRise && rise < 6f) { bestRise = rise; spot = new float[]{sx2, sz2}; }
                    }
                    if (bestRise > 2.5f) break;
                }
                if (spot != null) { px = spot[0]; pz = spot[1]; }
                System.out.println("CHECK hill drive: slope found " + bestRise + " up in 10 tiles");
                float best = -1e9f, hx = 0f, hz = 1f;
                for (int a8 = 0; a8 < 16; a8++) { float ang = (float) (a8 * Math.PI / 8); float g = Ground.at(px + (float) Math.sin(ang) * 6f, pz + (float) Math.cos(ang) * 6f); if (g > best) { best = g; hx = (float) Math.sin(ang); hz = (float) Math.cos(ang); } }
                vehicles.cars.clear();
                Vehicles.Car hc = null;
                for (Vehicles.Kind kk : vehicles.usable) { hc = vehicles.spawn(kk.id, 0, px, pz, (float) Math.atan2(hx, hz), map); if (hc != null) break; }
                if (hc == null) System.out.println("CHECK hill drive: no car would fit here");
                else {
                    vehicles.driving = hc; hc.engine = true; hc.fuel = 1f;
                    float maxAir = 0f;
                    System.out.printf("CHECK hill drive: %s from %.1f,%.1f ground %.2f, uphill %.2f in 6 tiles%n", hc.kind.id, hc.x, hc.z, Ground.at(hc.x, hc.z), best - Ground.at(hc.x, hc.z));
                    for (int k = 1; k <= 150; k++) {
                        vehicles.drive(1f, 0f, false, 1f / 30f, map);
                        if (hc.flying()) maxAir = Math.max(maxAir, hc.jumpY - Ground.at(hc.x, hc.z));
                        if (k % 25 == 0) { float[] sl = Vehicles.slopeOf(hc); System.out.printf("CHECK hill drive t=%.1fs at %.1f,%.1f ground %.2f speed %.1f nose %.0f deg%n", k / 30f, hc.x, hc.z, Ground.at(hc.x, hc.z), hc.speed, Math.toDegrees(sl[0])); }
                    }
                    System.out.printf("CHECK hill drive: highest off the ground %.2f%n", maxAir);
                    px = hc.x; pz = hc.z;
                }
            }
            // -Dcairn.hilltop=1: the Hills mod puts you on the highest hill near you (at step 4), and you turn a quarter each step after
            if (System.getProperty("cairn.hilltop") != null) {
                if (i == 4) { Mods.command("hills", new String[]{"on"}); System.out.printf("CHECK hilltop: at %.0f,%.0f, ground %.1f%n", px, pz, Ground.at(px, pz)); }
                if (i > 4) { float t2 = fx; fx = -fz; fz = t2; MouseLook.reset((float) Math.atan2(fx, fz), -0.05f); }
            }
            // -Dcairn.hour=H: the time of day from step 3 (and it stays there)
            if (i >= 3 && System.getProperty("cairn.hour") != null) hour = Float.parseFloat(System.getProperty("cairn.hour"));
            // -Dcairn.arfpack=NAME: at step 3, F8 (cycle the packs) until that pack is the one on, as a player would
            String wantPack = System.getProperty("cairn.arfpack");
            if (i == 3 && wantPack != null) {
                for (int k = 0; k < 40 && !(atomics.shaders.AtomicShaders.isEnabled() && wantPack.equals(atomics.shaders.AtomicShaders.selected())); k++) cairn.render.ext.ArfLink.cycle();
                System.out.println("CHECK arf pack: " + (atomics.shaders.AtomicShaders.isEnabled() ? atomics.shaders.AtomicShaders.selected() : "off"));
            }
            if (i == 4 && System.getProperty("cairn.arfcheck") != null) { System.out.println("CHECK arf: wanted " + cairn.render.ext.ArfLink.wanted() + ", shaders on " + atomics.shaders.AtomicShaders.isEnabled() + " (" + atomics.shaders.AtomicShaders.selected() + "), arf active " + atomics.arf.Arf.active() + ", status [" + cairn.render.ext.ArfLink.status() + "]"); }
            // -Dcairn.swimcheck=1: to the nearest water's edge (step 4), then walk in and swim out a little each step
            if (System.getProperty("cairn.swimcheck") != null) {
                if (i == 4) {
                    int bx = (int) px, bz = (int) pz; float best = 1e9f; int[] edge = null;
                    for (int dz = -160; dz <= 160; dz++) for (int dx = -160; dx <= 160; dx++) {
                        int x = bx + dx, z = bz + dz;
                        if (!map.waterAt(x, z, 0)) continue;
                        for (int[] d4 : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                            int lx = x + d4[0], lz = z + d4[1];
                            if (map.waterAt(lx, lz, 0) || map.blockedAt(lx + 0.5f, lz + 0.5f, 0.3f, 0)) continue;
                            float dd = dx * dx + dz * dz;
                            if (dd < best) { best = dd; edge = new int[]{lx, lz, -d4[0], -d4[1]}; }
                        }
                    }
                    if (edge != null) { px = edge[0] + 0.5f; pz = edge[1] + 0.5f; fx = edge[2]; fz = edge[3]; level = 0; playerZ = 0f; MouseLook.reset((float) Math.atan2(fx, fz), -0.25f); }
                    System.out.println("CHECK swim: water's edge " + (edge == null ? "not found" : edge[0] + "," + edge[1]));
                } else if (i > 4) {
                    for (int k = 0; k < 15; k++) move(fx * 0.1f, fz * 0.1f);
                    System.out.printf("CHECK swim step %d: at %.1f,%.1f swimming %s, sunk %.2f, rings %d%n", i, px, pz, swimming, swimDepth, ripples.size());
                    int ax = (int) Math.floor(px + fx * 0.8f), az = (int) Math.floor(pz + fz * 0.8f);
                    map.swimOK = true; boolean bl = map.blockedAt(px + fx * 0.4f, pz + fz * 0.4f, 0.28f, 0); map.swimOK = false;
                    if (i == 5) System.out.println("CHECK swim ahead " + ax + "," + az + ": edges " + map.edgesAt(ax, az, 0) + ", water " + map.waterAt(ax, az, 0) + ", blocked (swimming) " + bl + ", car " + vehicles.inside(px + fx * 0.4f, pz + fz * 0.4f, 0.25f) + " " + Cairn.spritesAt(ax, az, 0));
                }
            }
            // -Dcairn.travel=N: from step 5, go N tiles straight ahead each step (the world rebuilds around you as you go)
            String tr = System.getProperty("cairn.travel");
            if (tr != null && i >= 5) {
                float n = Float.parseFloat(tr), l = (float) Math.max(1e-3, Math.hypot(fx, fz));
                float nx = px + fx / l * n, nz = pz + fz / l * n;
                if (!map.blockedAt(nx, nz, 0.3f, 0)) { px = nx; pz = nz; level = 0; playerZ = 0f; }
                else { float t2 = fx; fx = -fz; fz = t2; }      // turn rather than stop
            }
            // -Dcairn.view=iso|third|first|overview: watch from that view (from step 4)
            String vw = System.getProperty("cairn.view");
            if (vw != null && i >= 4) fpWant = switch (vw.toLowerCase(java.util.Locale.ROOT)) { case "iso" -> ViewMode.ISO; case "first" -> ViewMode.FIRST; case "overview" -> ViewMode.OVERVIEW; default -> ViewMode.THIRD; };
            // -Dcairn.goto=x,y: partway through, stand somewhere else (near a place A-Life has seeded people)
            String go = System.getProperty("cairn.goto");
            if (go != null && i == 8) {
                String[] g = go.split(",");
                float gx = Float.parseFloat(g[0].trim()), gz = Float.parseFloat(g[1].trim());
                Cairn.setPlayerPos(gx, gz, 0);
                if (g.length >= 4) { fx = Float.parseFloat(g[2].trim()); fz = Float.parseFloat(g[3].trim()); }   // and which way to face
                System.out.println("CHECK quiet: moved to " + gx + "," + gz);
            }
            if (i == 3 && alive > 0) { for (float[] q : zs) if (Npcs.of(q) != null) { fx = q[0] - px; fz = q[1] - pz; float l = (float) Math.hypot(fx, fz); if (l > 0.01f) { fx /= l; fz /= l; } break; } fpWant = ViewMode.THIRD; }
            return;
        }
        if (System.getProperty("cairn.zedcheck") != null) {   // Crossed's zombie animation sets: variables and the clip they pick
            hp = 100f; hour = 12f; director = false; weather = 0; zombiesOn = true;
            if (i == 0) {
                robotGrass(); fpWant = ViewMode.THIRD; fx = 0f; fz = -1f;
                zs = new float[6][18];
                for (int k = 0; k < zs.length; k++) {
                    spawn(zs[k]);
                    zs[k][0] = px + (k - 2.5f) * 1.3f; zs[k][1] = pz - 4f; zs[k][2] = 0f; zs[k][3] = 300f;
                    zs[k][8] = level; zs[k][9] = playerZ; zs[k][11] = 0f;
                }
                System.out.println("CHECK zed: " + zs.length + " zombies in front of the camera");
            } else if (i == 3) {
                // an armed zombie pressed against you: the attack stages (wind-up, swing) come from Crossed's sets
                float[] q = zs[0];
                q[0] = px - 0.7f; q[1] = pz; q[11] = 2f; q[14] = 6f;
                Cairn.setZombieHand(new Object[]{q, q[17]}, 0, "Base.BaseballBat");
                Cairn.setZombieVarRow(q, "Weapon", "2handed");
                Cairn.setZombieVarRow(q, "AttackType", "bite");
                for (String oc : new String[]{"start", "success", "fail"}) {
                    Cairn.setZombieVarRow(q, "AttackOutcome", oc);
                    ZedAnims.State atk = ZedAnims.pick("attack", Cairn.zombieVars(q));
                    System.out.println("CHECK attack " + oc + ": " + (atk == null ? "none" : atk.anim));
                }
            } else if (i == 2 || i == 5) {
                for (int k = 0; k < Math.min(3, zs.length); k++) {
                    java.util.Map<String, Object> v = Cairn.zombieVars(zs[k]);
                    ZedAnims.State idle = ZedAnims.pick("idle", v), walk = ZedAnims.pick("walktoward", v);
                    System.out.println("CHECK zed " + k + " holds " + Cairn.zombieHeldItem(zs[k]) + ", sprinter " + Cairn.isSprinter(new Object[]{zs[k], zs[k][17]}) + " speed " + zs[k][2] + ", vars " + v + " -> idle " + (idle == null ? "none" : idle.anim) + ", walk " + (walk == null ? "none" : walk.anim));
                }
            }
            return;
        }
        if (System.getProperty("cairn.fightcheck") != null) {   // knockdowns, floor attacks, weapon swings, the aiming reticle
            hp = 100f; hour = 12f; director = false; weather = 0;
            float[] q = zs.length > 0 ? zs[0] : null;
            switch (i) {
                case 0 -> {
                    robotGrass(); fpWant = ViewMode.THIRD; fx = 1f; fz = 0f;
                    zombiesOn = true; zs = new float[1][18]; spawn(zs[0]); q = zs[0];
                    q[0] = px + 1.1f; q[1] = pz; q[3] = 50f; q[7] = (float) Math.atan2(-1f, 0f); q[8] = level; q[9] = playerZ;
                    Inventory.Item bat = inv.items.get("Base.BaseballBat");
                    inv.equipped = new Inventory.Stack(bat); inv.carried.add(inv.equipped);
                    for (String id : new String[]{"Base.BaseballBat", "Base.Hammer", "Base.Axe", "Base.KitchenKnife", "Base.SpearCrafted", "Base.Pistol", "Base.AssaultRifle", null}) {
                        Inventory.Item w = id == null ? null : inv.items.get(id);
                        Characters.Clip up = swingClip(w, false), down = swingClip(w, true);
                        System.out.println("CHECK swing " + (id == null ? "fists" : id) + " (" + (w == null ? "-" : w.swingAnim) + "): " + (up == null ? "NONE" : up.name) + " / on floor " + (down == null ? "NONE" : down.name));
                    }
                }
                case 1 -> { ZombieDown.knock(q, false); System.out.println("CHECK knocked down: " + ZombieDown.down(q)); }
                case 2 -> { target = 0; swingCd = 0f; swing(); System.out.println("CHECK swing at a downed zombie: clip " + cAttack.name + ", lying " + ZombieDown.lying(q) + ", its health " + q[3]); }
                case 3 -> { ZombieDown.Down d = ZombieDown.rows.get(q); if (d != null) d.lie = 0f; System.out.println("CHECK still down before getting up: " + ZombieDown.down(q)); }
                case 5 -> {
                    System.out.println("CHECK got up again: " + (!ZombieDown.down(q) ? "ok" : "BAD (still down)"));
                    fpWant = ViewMode.THIRD; fx = q[0] - px; fz = q[1] - pz;
                    forceAim = 1f;
                    System.out.println("CHECK reticle pictures: circle " + (Cairn.imageSize("media/ui/Reticle/aimCircle08.png") != null) + ", crosshair " + (Cairn.imageSize("media/ui/Reticle/crosshair00.png") != null) + ", target " + (Cairn.imageSize("media/ui/Reticle/targetReticle00.png") != null));
                }
                case 7 -> forceAim = -1f;
                default -> { }
            }
            return;
        }
        if (System.getProperty("cairn.invcheck") != null) {     // the game's own inventory window
            zombiesOn = false; zs = new float[0][18]; hour = 12f; director = false; weather = 0;
            switch (i) {
                case 0 -> {
                    Cairn.give("Base.Hammer", 1); Cairn.give("Base.WaterBottle", 1);
                    // stand beside furniture with a container, so the loot side has something in it
                    int cx = (int) Math.floor(PX0), cz = (int) Math.floor(PZ0);
                    boolean put = false;
                    search:
                    for (int r = 0; r < 60; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                        if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                        int x = cx + dx, z = cz + dz;
                        int[] t = map.tilesAt(x, z, 0);
                        if (t == null) continue;
                        for (int id : t) if (map.containerOf(id) != null) {
                            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (!map.blockedAt(x + d[0] + 0.5f, z + d[1] + 0.5f, 0.25f, 0)) {
                                px = x + d[0] + 0.5f; pz = z + d[1] + 0.5f; level = 0; playerZ = 0f;
                                fx = -d[0]; fz = -d[1];
                                System.out.println("CHECK beside container: " + map.containerOf(id) + " at " + x + "," + z);
                                put = true;
                                break search;
                            }
                        }
                    }
                    if (!put) { robotGrass(); System.out.println("CHECK beside container: none found BAD"); }
                }
                case 1 -> inv.open = true;
                case 2 -> { System.out.println("CHECK game inventory window: shown " + luaInvShown + ", failed " + luaInvBroken + (luaInvShown ? " ok" : " BAD")); if (Cairn.luaInventoryCheck != null) Cairn.luaInventoryCheck.accept("report"); }
                case 3 -> { if (Cairn.luaInventoryCheck != null) { Cairn.luaInventoryCheck.accept("clickFirstLoot"); Cairn.luaInventoryCheck.accept("takeFirstLoot"); } }
                case 4 -> { if (Cairn.luaInventoryCheck != null) { Cairn.luaInventoryCheck.accept("report"); Cairn.luaInventoryCheck.accept("dropFirst"); } }
                case 5 -> { if (Cairn.luaInventoryCheck != null) Cairn.luaInventoryCheck.accept("report"); }
                case 6 -> inv.open = false;
                default -> { }
            }
            return;
        }
        if (System.getProperty("cairn.designcheck") != null) { designStep(i); return; }
        if (System.getProperty("cairn.uicheck") != null) {      // the menus, one a step, for looking at
            zombiesOn = false; hour = 12f; director = false;
            switch (i) {
                case 0 -> { robotGrass(); menu.toast("Saved. This is how a message looks."); hp = 22f; }
                case 1 -> menu.screen = GameMenu.Screen.PAUSE;
                case 2 -> menu.openOptionsOf(1);
                case 3 -> menu.openOptionsOf(2);
                case 4 -> menu.screen = GameMenu.Screen.MODS;
                case 5 -> menu.screen = GameMenu.Screen.CONTROLS;
                default -> { menu.screen = null; hp = 100f; }
            }
            return;
        }
        if (System.getProperty("cairn.modprobe") != null) {     // mods just run; the clock keeps going. Only people a mod made (NPCs) stay out
            if (i == 0) { hour = 11f; robotGrass(); }
            java.util.List<float[]> keep = new java.util.ArrayList<>();
            for (float[] q : zs) if (Npcs.of(q) != null) keep.add(q);
            if (keep.size() != zs.length) zs = keep.toArray(new float[0][]);
            zombiesOn = zs.length > 0;
            if (Npcs.count() > 0) {
                System.out.println("CHECK step " + i + ": " + Npcs.count() + " people from mods, " + zs.length + " bodies");
                for (float[] q : zs) { Npcs.Npc n = Npcs.of(q); if (n != null) System.out.printf("CHECK   person at (%.1f, %.1f) %.1f m from you, %s, %s, going %s, pose %s, wears %s%n", q[0], q[1], Math.hypot(q[0] - px, q[1] - pz), n.female ? "female" : "male", n.passive ? "passive" : "hostile", q[11] >= 1f ? String.format("to (%.1f, %.1f)", q[12], q[13]) : "nowhere", n.bump.isEmpty() ? "-" : n.bump + (AnimVars.bumpAnim(n.bump) != null ? "=" + AnimVars.bumpAnim(n.bump)[0] : "(unknown)"), n.wear.size() + " items"); }
                fpWant = ViewMode.ISO; director = false;
                if (i == 8 || i == 20) {
                    String hello = i == 8 ? "Hello there. Who are you?" : "Do you have any food to trade?";
                    System.out.println("CHECK you say in chat: " + hello);
                    chat.submit(hello);
                }
            }
            return;
        }
        zombiesOn = false; hour = 11f; weather = 0;
        if (System.getProperty("cairn.ebikecheck") != null && i <= 2) { ebikeStep(i); return; }
        if (System.getProperty("cairn.modprobe") != null) { if (i == 0) { robotGrass(); zs = new float[0][18]; } return; }   // mods just run in the world
        switch (i) {
            case 0 -> {
                robotGrass(); zs = new float[0][18];
                carCheck();
                magCheck();
                give("Base.Matches", 1); give("Base.Molotov", 1);
                Inventory.Stack mol = null; for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.Molotov")) mol = st;
                System.out.println("CHECK molotov item " + (mol != null) + ", menu has throw " + (mol != null && mol.item.id.contains("Molotov")));
                fx = 1f; fz = 0f;
                throwMolotov(mol);
                System.out.printf("CHECK after the throw: %d tiles burning, fires drawn %d%n", Living.burning.size(), land.fires.size());
                fpWant = ViewMode.THIRD;
            }
            case 1 -> {
                int b0 = Living.burning.size();
                for (int k = 0; k < 20; k++) Living.stepFire(0.05f, false, 0.1f);
                System.out.printf("CHECK one game hour later: burning %d (was %d), burned out %d, floor art %s%n", Living.burning.size(), b0, Living.burned.size(), map.hasArt("floors_burnt_01_0"));
                Land.Fire f = Living.burning.values().iterator().hasNext() ? Living.burning.values().iterator().next() : null;
                if (f != null) { liveZombie = new float[18]; liveZombie[0] = f.x; liveZombie[1] = f.z; liveZombie[3] = 1f; liveZombie[2] = 0f; zs = new float[][]{liveZombie}; liveZombieKills = kills; px = f.x; pz = f.z; hp = 100f; }
            }
            case 2 -> {
                boolean alive = false; for (float[] q : zs) if (q == liveZombie) alive = true;
                System.out.printf("CHECK stood in fire: health %.0f, zombie in the fire alive %s, kills +%d%n", hp, alive, kills - liveZombieKills);
                System.out.printf("CHECK fire debug: burn calls %d, player tile burning %s at (%.2f, %.2f), zombie tile burning %s, god %s, burning %d%n", Living.burnCalls, Living.burningAt(px, pz, level), px, pz, liveZombie != null && Living.burningAt(liveZombie[0], liveZombie[1], 0), Chat.god, Living.burning.size());
                robotGrass(); hp = 100f;
                for (int k = 0; k < 10; k++) Living.stepFire(0.2f, true, 0.1f);
                System.out.printf("CHECK rain for two hours: burning %d%n", Living.burning.size());
            }
            case 3 -> {
                give("Base.BookCarpentry1", 1);
                Inventory.Stack bk = null; for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.BookCarpentry1")) bk = st;
                System.out.println("CHECK book " + (bk == null ? "MISSING" : bk.item.name + ": skill " + bk.item.skillTrained + " levels " + bk.item.lvlTrained + "+" + bk.item.levelsTrained + ", pages " + bk.item.pages + ", is a book " + Living.isBook(bk.item)));
                hour = 23f; period = periodFor(hour); flashlight = false;
                Living.read(inv, bk);
                System.out.println("CHECK reading at night without light: busy " + land.busyLabel);
                hour = 11f; period = periodFor(hour);
                float x0 = skills.xp.getOrDefault("Carpentry", 0f);
                skills.gain("Carpentry", 1f);
                float plain = skills.xp.getOrDefault("Carpentry", 0f) - x0;
                Living.read(inv, bk);
                System.out.println("CHECK reading by day: busy " + land.busyLabel);
                finishBusy();
                float x1 = skills.xp.getOrDefault("Carpentry", 0f);
                skills.gain("Carpentry", 1f);
                System.out.printf("CHECK one practice: %.2f XP before the book, %.2f after%n", plain, skills.xp.getOrDefault("Carpentry", 0f) - x1);
            }
            case 4 -> {
                map.powerOn = false; builtLit = -1f;
                give("Base.Generator", 1); give("Base.PetrolCan", 1);
                Inventory.Stack gen = null; for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.Generator")) gen = st;
                System.out.println("CHECK generator item " + (gen != null) + ", is a generator " + (gen != null && Living.isGenerator(gen.item)));
                fx = 1f; fz = 0f;
                Living.place(inv, gen);
                System.out.println("CHECK placed as the game's own piece: " + Living.gens.get(0).sprite);
                System.out.println("CHECK placed: " + Living.gens.size() + ", powered here " + Living.poweredAt(px, pz) + ", prompt [" + Living.prompt() + "]");
                Living.interact(); finishBusy();
                System.out.println("CHECK filled: prompt [" + Living.prompt() + "]");
                Living.interact();
                System.out.printf("CHECK running: powered here %s, 15 tiles away %s, 30 tiles away %s%n", Living.poweredAt(px, pz), Living.poweredAt(px + 15f, pz), Living.poweredAt(px + 30f, pz));
                fpWant = ViewMode.THIRD;
            }
            case 5 -> {
                Living.stepGenerators(5f, 0f);
                System.out.printf("CHECK five hours later: fuel %.2f, running %s%n", Living.gens.get(0).fuel, Living.gens.get(0).on);
                Living.stepGenerators(6f, 0f);
                System.out.printf("CHECK six more: fuel %.2f, running %s, powered here %s%n", Living.gens.get(0).fuel, Living.gens.get(0).on, Living.poweredAt(px, pz));
                int g0 = Living.gens.size(), c0 = inv.carried.size(); boolean picked = Living.pickUp();
                System.out.printf("CHECK picked up: %s, generators %d to %d, carrying %d to %d%n", picked, g0, Living.gens.size(), c0, inv.carried.size());
                for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.Generator")) { Living.place(inv, st); break; }
                hour = 23f;
            }
            case 6 -> {
                hour = 11f;
                // the save keeps it all
                java.util.Properties p = new java.util.Properties();
                Living.startFire(px + 3f, pz, level, 1);
                int b = Living.burning.size(), g = Living.gens.size(); float boost = Living.bookMultiplier("Carpentry", 0);
                Living.saveFire(p); Living.saveBooks(p); Living.saveGens(p);
                for (Land.Fire f : Living.burning.values()) land.fires.remove(f);
                Living.burning.clear(); Living.bookBoost.clear(); Living.gens.clear();
                Living.loadFire(p); Living.loadBooks(p); Living.loadGens(p);
                System.out.printf("CHECK saved and read back: burning %d to %d, generators %d to %d, book x%.0f to x%.0f%n", b, Living.burning.size(), g, Living.gens.size(), boost, Living.bookMultiplier("Carpentry", 0));
                map.powerOn = true;
            }
            case 7 -> {
                for (Land.Fire f : Living.burning.values()) land.fires.remove(f);
                Living.burning.clear();
                chat.begin("/weather blizzard"); chat.key(GLFW_KEY_ENTER); chat.runQueued();
                Living.stepSnow(4f);
                System.out.printf("CHECK snowing %s, cover %.2f, air %.1f C%n", Living.snowing(), Living.snowCover, world.airTemp(dayNumber, hour, weather));
                weather = 2;
                fpWant = ViewMode.THIRD;
            }
            case 8 -> { weather = 2; System.out.println("CHECK packs found " + SeasonPacks.found.keySet() + ", on now " + SeasonPacks.active.stream().map(SeasonPacks.Pack::id).toList() + ", snow on the map " + map.snowNow); System.out.println("CHECK next: snow from first person"); fpWant = ViewMode.FIRST; MouseLook.reset((float) Math.atan2(fx, fz), -0.25f); }
            case 9 -> {
                Living.forceSnow = false; weather = 0; Living.snowCover = 0f; Living.stepSnow(0f);
                world.startMonth = 9; dayNumber = 1;
                cairn.host.CairnSettings.set("maxFps", "60");
                System.out.printf("CHECK no limit: %.0f fps%n", fpsShown);
            }
            case 10 -> { System.out.printf("CHECK limit 60: %.0f fps, limit read %.0f%n", fpsShown, fpsLimit); cairn.host.CairnSettings.set("maxFps", "0"); System.out.println("CHECK October: packs on " + SeasonPacks.active.stream().map(SeasonPacks.Pack::id).toList() + ", season " + SeasonPacks.season); fpWant = ViewMode.THIRD; }
            case 11 -> {
                Runtime rt = Runtime.getRuntime();
                System.out.printf("CHECK limit off again: %.0f fps; memory %d of %d MB, %d map cells%n", fpsShown, (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20, map.cellCount());
                world.startMonth = 6;
                // a television: find one, stand by it, turn it on
                System.out.printf("CHECK broadcasts: %d TV channels, %d radio stations%n", Broadcasts.tv.size(), Broadcasts.radio.size());
                int[] tvAt = null;
                look:
                for (int r = 0; r < 120; r++) for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
                    if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
                    for (String n : map.namesAt((int) px + a, (int) pz + b, 0)) if ("IsoTelevision".equals(map.isoType.get(n))) { tvAt = new int[]{(int) px + a, (int) pz + b}; break look; }
                }
                System.out.println("CHECK television at " + java.util.Arrays.toString(tvAt));
                if (tvAt != null) {
                    for (int k = 0; k < 8; k++) { float x = tvAt[0] + 0.5f + (float) Math.cos(k * 0.785) * 1.3f, z = tvAt[1] + 0.5f + (float) Math.sin(k * 0.785) * 1.3f; if (!map.blockedAt(x, z, 0.25f, 0)) { px = x; pz = z; break; } }
                    level = 0; playerZ = 0f; hour = 9.5f; map.powerOn = true;
                    System.out.println("CHECK prompt by it: [" + Broadcasts.prompt() + "]");
                    Broadcasts.interact();
                    System.out.println("CHECK on: channel " + Broadcasts.channel + ", prompt [" + Broadcasts.prompt() + "]");
                    fx = tvAt[0] + 0.5f - px; fz = tvAt[1] + 0.5f - pz; float fl = (float) Math.hypot(fx, fz); fx /= fl; fz /= fl;
                    fpWant = ViewMode.FIRST; MouseLook.reset((float) Math.atan2(fx, fz), -0.15f);
                }
            }
            case 12 -> {
                System.out.println("CHECK heard on TV: " + Broadcasts.heard.stream().map(h -> h[0]).toList());
                Broadcasts.interact();
                System.out.println("CHECK next channel: " + Broadcasts.channel + " " + (Broadcasts.channel >= 0 ? Broadcasts.list().get(Broadcasts.channel).name() : "off"));
                Broadcasts.off();
                // turning furniture while carrying it
                works.cancel();
                give("Base.Hammer", 1); give("Base.Screwdriver", 1);
                int[] chair = null;
                find:
                for (int r = 0; r < 120; r++) for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
                    if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
                    int[] t = map.tilesAt((int) px + a, (int) pz + b, 0);
                    if (t != null) for (int id : t) { String n = map.names.get(id); if (n.startsWith("furniture_seating") && map.isMoveable(id) && !map.gridPos.containsKey(n) && map.facing.containsKey(n) && map.turned(n) != null && map.containerOf(id) == null && map.pickWeight.getOrDefault(n, 999f) < 100f) { chair = new int[]{(int) px + a, (int) pz + b, 0, id}; break find; } }
                }
                System.out.println("CHECK something to turn: " + (chair == null ? "none" : map.names.get(chair[3]) + " facing " + map.facing.get(map.names.get(chair[3])) + ", turns to " + map.turned(map.names.get(chair[3]))));
                if (chair != null) {
                    float sx = chair[0] + 0.5f, sz = chair[1] + 1.5f;
                    if (map.blockedAt(sx, sz, 0.2f, 0)) { sx = chair[0] + 1.5f; sz = chair[1] + 0.5f; }
                    px = sx; pz = sz; fx = chair[0] + 0.5f - px; fz = chair[1] + 0.5f - pz; float fl = (float) Math.hypot(fx, fz); fx /= fl; fz /= fl;
                    int c0 = inv.carried.size();
                    works.pickUp(chair, land); finishBusy();
                    Inventory.Stack got = inv.carried.size() > c0 ? inv.carried.get(inv.carried.size() - 1) : null;
                    System.out.println("CHECK picked up: " + (got == null ? "nothing" : got.item.id));
                    if (got != null) {
                        works.beginMove(got); works.turn();
                        System.out.println("CHECK turned while carrying: " + works.placingItem.item.id);
                        works.turn();
                        System.out.println("CHECK turned again: " + works.placingItem.item.id);
                        String want = works.placingItem.item.id.substring("Moveables.".length()).split(":")[0];
                        int[] at = works.tile();
                        works.confirm(land);
                        System.out.println("CHECK put down at " + java.util.Arrays.toString(at) + ": " + java.util.Arrays.asList(map.namesAt(at[0], at[1], at[2])).contains(want) + " (" + want + ")");
                    }
                }
            }
            case 13 -> {
                // a staircase: build it, a floor appears at the top, and you can walk up it
                skills.level.put("Woodwork", 10); skills.level.put("Carpentry", 10);
                give("Base.Hammer", 1); for (int k = 0; k < 20; k++) give("Base.Plank", 1); for (int k = 0; k < 12; k++) give("Base.Nails", 1);
                Works.Buildable st = null;
                for (Works.Buildable b : works.buildables) if (b.id.equals("Wood_Stairs")) { st = b; break; }
                System.out.println("CHECK stairs to build: " + works.stairIds + ", using " + (st == null ? "none" : st.id + " faces " + st.faces.keySet()));
                if (st != null) {
                    robotGrass();
                    works.begin(st);
                    for (int k = 0; k < works.faceNames.length; k++) if (works.faceNames[works.face].equals("W")) break; else works.turn();
                    fx = -1f; fz = 0f;
                    int[] at = works.tile();
                    works.confirm(land); finishBusy();
                    String[][] rows = st.faces.get(works.faceNames[works.face]);
                    StringBuilder parts = new StringBuilder();
                    for (int r = 0; r < rows.length; r++) for (int c = 0; c < rows[r].length; c++) parts.append(rows[r][c]).append('=').append(map.stairAt(at[0] + c, at[1] + r, 0)).append(' ');
                    System.out.println("CHECK built at " + java.util.Arrays.toString(at) + " face " + works.faceNames[works.face] + ": " + parts);
                    // walk it: from the bottom part upward
                    int fxT = -1, fzT = -1, dir = 0;
                    for (int r = 0; r < rows.length; r++) for (int c = 0; c < rows[r].length; c++) { int p = map.stairAt(at[0] + c, at[1] + r, 0); if (p == 1 || p == 4) { fxT = at[0] + c; fzT = at[1] + r; dir = p; } }
                    if (fxT >= 0) {
                        float[] sim = dir == 1 ? new float[]{fxT + 0.5f, fzT + 1.4f, 0} : new float[]{fxT + 1.4f, fzT + 0.5f, 0};
                        float ddx = dir == 1 ? 0f : -0.03f, ddz = dir == 1 ? -0.03f : 0f;
                        for (int k = 0; k < 220; k++) sim = map.step(sim[0], sim[1], (int) sim[2], ddx, ddz, 0.28f);
                        System.out.printf("CHECK walked up: level %d at (%.2f, %.2f), floor there %s%n", (int) sim[2], sim[0], sim[1], java.util.Arrays.toString(map.namesAt((int) Math.floor(sim[0]), (int) Math.floor(sim[1]), (int) sim[2])));
                        px = sim[0] + 3f; pz = sim[1] + 3f; level = 0; playerZ = 0f; fpWant = ViewMode.THIRD;
                    }
                }
            }
            case 14 -> {
                // a recipe whose result depends on what goes in
                Crafting.Recipe saw = null;
                for (Crafting.Recipe r : crafting.all) if (r.id.equals("SawOffShotgun")) saw = r;
                System.out.println("CHECK mapper recipe: " + (saw == null ? "MISSING" : saw.label + " " + saw.out.stream().map(o -> String.valueOf(o[1])).toList()));
                int mapped = 0; for (Crafting.Recipe r : crafting.all) for (Object[] o : r.out) if (String.valueOf(o[1]).startsWith("mapper:")) { mapped++; break; }
                System.out.println("CHECK recipes using a mapper now: " + mapped);
                if (saw != null) {
                    inv.carried.clear(); give("Base.DoubleBarrelShotgun", 1); give("Base.Saw", 1); give("Base.SmallSaw", 1);
                    for (Crafting.Input in0 : saw.in) for (String t0 : in0.tags) { for (Inventory.Item it : inv.items.values()) if (it.tags.contains(t0.replace("base:", ""))) { give(it.id, 1); break; } }
                    System.out.println("CHECK can make it: " + crafting.canMake(saw, inv.carried));
                    crafting.make(saw, inv);
                    System.out.println("CHECK made: " + inv.carried.stream().map(st -> st.item.id).toList());
                }
            }
            default -> { }
        }
    }
    /** The mods test: every kind of change a mod can make, then fullscreen with real keys. */
    static void modStep(int i, long win) throws Exception {
        zombiesOn = false; hour = i < 1 ? hour : 11f;
        switch (i) {
            case 0 -> {
                String mark = System.getProperty("cairn.testRestart");
                if (mark != null && Files.exists(Path.of(mark))) { System.out.println("CHECK came back after Restart, mods on: " + Mods.on().size()); Files.delete(Path.of(mark)); System.exit(0); }
                Inventory.Item hb = inv.items.get("Base.HeavyBat");
                System.out.println("CHECK example: heavy bat " + (hb == null ? "MISSING" : hb.name + " maxDmg " + hb.maxDmg) + ", recipe " + crafting.all.stream().anyMatch(r -> r.id.equals("MakeHeavyBat")) + ", normal bat weight " + inv.items.get("Base.BaseballBat").weight);
                if (System.getProperty("cairn.testRestart") != null) { chat.begin("/kit"); chat.key(GLFW_KEY_ENTER); chat.runQueued(); int z0 = zs.length; chat.begin("/horde 5"); chat.key(GLFW_KEY_ENTER); chat.runQueued(); System.out.println("CHECK example commands: zombies " + z0 + " to " + zs.length + ", has axe " + inv.carried.stream().anyMatch(st -> st.item.id.equals("Base.Axe"))); Files.writeString(Path.of(mark), "x"); System.out.println("CHECK pressing Restart: " + Mods.restart()); System.exit(0); }
                System.out.println("CHECK mods on: " + Mods.on().stream().map(m -> m.folder).toList());
                for (Mods.Mod m : Mods.all) System.out.println("CHECK mod " + m.folder + " on " + m.on + ": " + m.changes() + (m.problem == null ? "" : ", PROBLEM " + m.problem));
                System.out.printf("CHECK rules: zombie speed %.2f, zombies %d, damage x%.1f, toughness x%.1f, carrying %s, hour was set%n", zombieSpeed, zs.length, Mods.playerDamage, Mods.zombieToughness, inv.carried.stream().map(st -> st.item.id).toList());
                Inventory.Item bat = inv.items.get("Base.BaseballBat");
                System.out.printf("CHECK items.txt: bat maxDmg %.1f, weight %.2f%n", bat.maxDmg, bat.weight);
                Inventory.Item sw = inv.items.get("Base.ModSword");
                System.out.println("CHECK new item from a script: " + (sw == null ? "MISSING" : sw.name + ", maxDmg " + sw.maxDmg + ", weight " + sw.weight));
                System.out.println("CHECK file over the game's: sound " + Mods.over(people.media, "sound/bathit.ogg") + ", other " + Mods.over(people.media, "sound/batSwing.ogg"));
                System.out.println("CHECK mod recipe: " + crafting.all.stream().filter(r -> r.id.contains("ModSword")).map(r -> r.id).toList());
                chat.begin("/hellotest one two"); chat.key(GLFW_KEY_ENTER); chat.runQueued();
                chat.begin("/nosuchcommand"); chat.key(GLFW_KEY_ENTER); chat.runQueued();
                inv.equipped = new Inventory.Stack(bat); inv.carried.add(inv.equipped);
                fpWant = ViewMode.FIRST; MouseLook.reset((float) Math.atan2(fx, fz), -0.05f);
            }
            case 1 -> {
                float[][] one = {new float[18]}; one[0][0] = px + 2f; one[0][1] = pz; one[0][3] = 0.01f; one[0][2] = 1f; zs = one;
                int k0 = kills; killZombie(one[0]);
                System.out.println("CHECK kills " + k0 + " to " + kills);
            }
            case 2 -> {
                // real keys: F11 on, and the pointer scaled from real pixels to layout
                java.awt.Robot robot = new java.awt.Robot();
                glfwFocusWindow(win); glfwPollEvents(); Thread.sleep(150);
                robot.keyPress(java.awt.event.KeyEvent.VK_F11); Thread.sleep(80); glfwPollEvents(); Thread.sleep(60); robot.keyRelease(java.awt.event.KeyEvent.VK_F11);
                System.out.println("CHECK F11 pressed");
            }
            case 3 -> {
                int[] ww = new int[1], wh = new int[1]; glfwGetWindowSize(win, ww, wh);
                System.out.printf("CHECK fullscreen %s, window %d x %d, picture %d x %d%n", fullscreen, ww[0], wh[0], RW, RH);
                glfwSetCursorPos(win, ww[0] * 0.75, wh[0] * 0.25);
                double[] a = new double[1], b = new double[1]; cursorAt(win, a, b);
                System.out.printf("CHECK pointer at 3/4 across, 1/4 down reads (%.0f, %.0f), should be (1200, 225)%n", a[0], b[0]);
            }
            case 4 -> { menu.screen = GameMenu.Screen.MODS; System.out.println("CHECK next: Mods screen, fullscreen"); }
            case 5 -> { menu.screen = GameMenu.Screen.TITLE; System.out.println("CHECK next: title, fullscreen"); }
            case 6 -> {
                // a real click on the Mods button, through the scaling
                java.awt.Robot robot = new java.awt.Robot();
                robot.mouseMove((int) (GameMenu.modsHitX * RW / (float) W), (int) (GameMenu.modsHitY * RH / (float) H)); Thread.sleep(150); glfwPollEvents();
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); glfwPollEvents(); robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            }
            case 7 -> {
                System.out.println("CHECK clicked the Mods button in fullscreen, screen now " + menu.screen);
                menu.screen = null;
                java.awt.Robot robot = new java.awt.Robot();
                robot.keyPress(java.awt.event.KeyEvent.VK_ALT); Thread.sleep(40); robot.keyPress(java.awt.event.KeyEvent.VK_ENTER); Thread.sleep(80); glfwPollEvents(); Thread.sleep(60); robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER); robot.keyRelease(java.awt.event.KeyEvent.VK_ALT);
                System.out.println("CHECK Alt+Enter pressed");
            }
            case 8 -> { System.out.printf("CHECK fullscreen %s, picture %d x %d%n", fullscreen, RW, RH); glfwSetWindowSize(win, 1100, 700); }
            case 9 -> {
                double[] a = new double[1], b = new double[1]; glfwSetCursorPos(win, 550, 350); cursorAt(win, a, b);
                System.out.printf("CHECK window dragged to %d x %d, pointer mid-window reads (%.0f, %.0f), should be (800, 450)%n", RW, RH, a[0], b[0]);
            }
            case 10 -> { glfwSetWindowSize(win, W, H); String made = Mods.newMod(); System.out.println("CHECK new mod: " + made); Path zipTest = Path.of(System.getProperty("cairn.mods") + "_zip.zip"); System.out.println("CHECK install zip: " + Mods.install(zipTest)); Path bad = Path.of(System.getProperty("cairn.mods") + "_evil.zip"); System.out.println("CHECK install evil zip: " + Mods.install(bad)); Path folder = Path.of(System.getProperty("cairn.mods") + "_folder"); System.out.println("CHECK install folder: " + Mods.install(folder)); menu.screen = GameMenu.Screen.MODS; }
            case 11 -> { Mods.chooseWanted = true; }
            case 12 -> {
                int shown = 0; for (java.awt.Window w0 : java.awt.Window.getWindows()) if (w0.isVisible()) { shown++; System.out.println("CHECK window open: " + w0.getClass().getSimpleName()); }
                System.out.println("CHECK Add a Mod chooser windows open: " + shown);
                for (java.awt.Window w0 : java.awt.Window.getWindows()) if (w0 instanceof java.awt.Dialog) javax.swing.SwingUtilities.invokeLater(() -> { w0.setVisible(false); });
                menu.screen = null; for (Mods.Mod m : Mods.all) System.out.println("CHECK at end " + m.folder + " on " + m.on + (m.problem == null ? "" : ", PROBLEM " + m.problem)); }
            default -> { }
        }
    }
    static void fpHold(String id) {
        inv.equipped = null; testSwing = -1f; forceAim = -1f; aiming = false; testMoving = false; Trailer.walking = false; Trailer.sprinting = false;
        if (id.isEmpty()) return;
        Inventory.Item it = inv.items.get(id);
        if (it == null) { System.out.println("CHECK no item " + id); return; }
        if (it.ranged) giveGun(id);
        else { Inventory.Stack st = new Inventory.Stack(it); inv.carried.add(st); inv.equipped = st; }
    }
    static void fpView(float pitch) {
        if (director) { director = false; }
        fpWant = ViewMode.FIRST;
        MouseLook.reset((float) Math.atan2(fx, fz), pitch);
    }
    static void fpMove(boolean walk, boolean run) { testMoving = walk || run; Trailer.walking = walk || run; Trailer.sprinting = run; }
    static void fpPhoto(long win, float forward, float right, float up, float lookUp) {
        if (!director) enterDirector(win);
        director = true;
        float rx = fz, rz = -fx;
        flyTo(px + fx * forward + rx * right, playerZ * CameraRig.LEVEL_HEIGHT + up, pz + fz * forward + rz * right, px, playerZ * CameraRig.LEVEL_HEIGHT + lookUp, pz);
    }
    static int[] fpFind(String prefix) {
        for (int r = 0; r < 130; r++) for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
            if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
            for (int lv = 0; lv < 2; lv++) { int[] t = map.tilesAt((int) px + a, (int) pz + b, lv); if (t != null) for (int id : t) if (map.names.get(id).startsWith(prefix)) return new int[]{(int) px + a, (int) pz + b, lv}; }
        }
        return null;
    }
    static void fpThing(long win, String prefix) {
        int[] at = fpFind(prefix);
        if (at == null) { System.out.println("CHECK nothing called " + prefix + " near here"); return; }
        boolean in = map.inside(at[0] + 0.5f, at[1] + 0.5f, at[2]);
        float bx = at[0] + 3f, bz = at[1] + 3f;
        best:
        for (int k = 0; k < 8; k++) for (float d = 3.2f; d >= 1.4f; d -= 0.6f) {
            double ang = k * Math.PI / 4 + 0.4;
            float x = at[0] + 0.5f + (float) Math.cos(ang) * d, z = at[1] + 0.5f + (float) Math.sin(ang) * d;
            if (!map.blockedAt(x, z, 0.25f, at[2]) && map.inside(x, z, at[2]) == in && map.sees(x, z, at[0] + 0.5f, at[1] + 0.5f, at[2])) { bx = x; bz = z; break best; }
        }
        if (!director) enterDirector(win);
        director = true;
        float y = at[2] * CameraRig.LEVEL_HEIGHT;
        flyTo(bx, y + 1.65f, bz, at[0] + 0.5f, y + 0.9f, at[1] + 0.5f);
        System.out.printf("CHECK thing %s at %d,%d level %d, indoors %s%n", prefix, at[0], at[1], at[2], in);
    }
    static void fpStep(int i, long win) {
        if (i < 0 || i >= FP_SHOTS) return;
        zombiesOn = false; zs = new float[0][18]; hour = 11f; dirFov = 50f; weather = 0;
        String label;
        int n = FP_ITEMS.length;
        if (i == 0) { if (map.vanillaLook) menu.action = "look"; robotGrass(); }
        if (i < n * 3) {
            // first person, each item: standing, looking down, moving
            String id = FP_ITEMS[i / 3]; int v = i % 3;
            fpHold(id); fpView(v == 1 ? -1.35f : -0.05f);
            if (v == 2) fpMove(true, !inv.items.containsKey(id) || !inv.items.get(id).ranged);
            label = "FP " + (id.isEmpty() ? "empty hands" : id) + (v == 0 ? " standing" : v == 1 ? " looking down" : " moving");
        } else if (i < n * 3 + 7) {
            int v = i - n * 3;
            label = "FP special " + v;
            switch (v) {
                case 0 -> { fpHold("Base.BaseballBat"); fpView(-0.05f); testSwing = 0.28f; label = "FP bat mid swing"; }
                case 1 -> { fpHold("Base.KitchenKnife"); fpView(-0.05f); testSwing = 0.2f; label = "FP knife mid stab"; }
                case 2 -> { fpHold("Base.Pistol"); fpView(-0.05f); forceAim = 1f; label = "FP pistol at the sights"; }
                case 3 -> { fpHold("Base.AssaultRifle"); fpView(-0.05f); forceAim = 1f; label = "FP rifle at the sights"; }
                case 4 -> { fpHold("Base.Shotgun"); fpView(-0.05f); forceAim = 1f; label = "FP shotgun at the sights"; }
                case 5 -> { fpHold("Base.Pistol"); fpView(-0.05f); testReload = 0.5f; label = "FP pistol reloading"; }
                default -> { testReload = -1f; fpHold(""); fpView(1.0f); label = "FP looking straight up"; }
            }
        } else if (i < n * 3 + 7 + 7 * 4) {
            // photo mode, round the body: four sides, for the items that show the hands best
            int k = i - n * 3 - 7;
            String[] show = {"", "Base.BaseballBat", "Base.KitchenKnife", "Base.Axe", "Base.Pistol", "Base.Shotgun", "Base.AssaultRifle"};
            String id = show[k / 4]; int v = k % 4;
            if (v == 0) { director = false; fpHold(id); fpWant = ViewMode.THIRD; if (id.contains("Pistol") || id.contains("Shotgun") || id.contains("Rifle")) forceAim = 1f; }
            float[][] at = {{1.5f, 0.55f, 1.45f, 1.15f}, {0.15f, 1.35f, 1.3f, 1.15f}, {-1.1f, -0.7f, 1.75f, 1.15f}, {0.75f, -0.85f, 1.05f, 1.15f}};
            fpPhoto(win, at[v][0], at[v][1], at[v][2], at[v][3]);
            label = "PHOTO " + (id.isEmpty() ? "empty hands" : id) + " side " + v;
        } else if (i < n * 3 + 7 + 7 * 4 + 3) {
            int v = i - n * 3 - 7 - 7 * 4;
            director = false; fpHold(""); fpWant = ViewMode.FIRST;
            label = "FP place " + v;
            int[] door = fpFind("fixtures_stairs");
            if (v == 0 && door != null) { px = door[0] + 0.5f; pz = door[1] + 1.6f; level = door[2]; playerZ = level; fx = 0f; fz = -1f; fpView(0.2f); label = "FP at the stairs"; }
            if (v == 1) { hour = 22f; flashlight = true; fpView(-0.15f); label = "FP night, flashlight"; }
            if (v == 2) { hour = 11f; flashlight = false; robotGrass(); level = 0; playerZ = 0f; fpView(-0.02f); label = "FP on open ground, horizon"; }
        } else {
            int k = i - n * 3 - 7 - 7 * 4 - 3;
            fpHold("");
            if (k == FP_THINGS.length) for (WorldMap.Place p : worldMap.towns) if (p.name().toLowerCase(java.util.Locale.ROOT).startsWith("west point")) {
                director = false;
                try { travel(new float[]{p.x(), p.z()}); } catch (Exception e) { System.out.println("CHECK no travel: " + e); }
                break;
            }
            String what = FP_THINGS[k % FP_THINGS.length];
            fpThing(win, what);
            label = "PHOTO " + what + (k < FP_THINGS.length ? " Riverside" : " West Point");
        }
        System.out.printf("CHECK v%02d = %s%n", i + 2, label);
    }
    static float[] avoidGoal;
    static float[] avoidTrack;
    /** Zombies sent across a street full of things, and a parked car put in their way. */
    static void avoidStart() {
        director = false; zombiesOn = true; level = 0; playerZ = 0f;
        float[][] fresh = new float[50][18];
        avoidTrack = new float[50];
        vehicles.cars.clear();
        int made = 0;
        for (int r = 8; r < 40 && made < 50; r++) for (int k = 0; k < 8 * r && made < 50; k += 3) {
            double ang = k * Math.PI * 2 / (8 * r);
            float x = (float) Math.floor(px + Math.cos(ang) * r) + 0.5f, z = (float) Math.floor(pz + Math.sin(ang) * r) + 0.5f;
            if (map.blockedAt(x, z, 0.3f, 0) || map.inside(x, z, 0)) continue;
            float[] q = fresh[made++];
            q[0] = x; q[1] = z; q[2] = 1.4f; q[3] = 100f; q[5] = made; q[6] = made * 0.37f; q[10] = 99f; q[11] = 1f; q[12] = px; q[13] = pz; q[14] = 60f; q[15] = 30f;
        }
        zs = java.util.Arrays.copyOf(fresh, made);
        if (!vehicles.usable.isEmpty()) {
            Vehicles.Car c = new Vehicles.Car(); c.kind = vehicles.usable.get(0); c.id = "test"; c.fuel = 1f; c.x = px + 5f; c.z = pz; c.yaw = 0.6f;
            vehicles.cars.add(c);
        }
        hp = 100f;
        System.out.println("CHECK avoid start: " + made + " zombies");
    }
    static void avoidReport() {
        int inWall = 0, inCar = 0, overlap = 0, closer = 0;
        double mean = 0;
        for (int i = 0; i < zs.length; i++) {
            float[] q = zs[i];
            if (map.blockedAt(q[0], q[1], 0.05f, (int) q[8])) inWall++;
            if ((int) q[8] == 0 && vehicles.inside(q[0], q[1], 0.0f)) inCar++;
            for (int j = i + 1; j < zs.length; j++) if (Math.hypot(zs[j][0] - q[0], zs[j][1] - q[1]) < 0.3f) overlap++;
            mean += Math.hypot(q[0] - px, q[1] - pz);
            q[10] = 99f; q[12] = px; q[13] = pz; q[14] = 60f;
        }
        hp = 100f;
        System.out.printf("CHECK avoid: %d zombies, inside a wall %d, inside the car %d, overlapping pairs %d, mean distance %.1f%n", zs.length, inWall, inCar, overlap, mean / Math.max(1, zs.length));
    }
    static boolean liftLogged;
    static float dirFlownFrom;
    // ---- director mode: the world stops and the camera flies free
    static boolean director, ctrlF7Down, f8Down;
    static float dirX, dirY, dirZ, dirYaw, dirPitch, dirFov = 60f, dirSpeed = 8f;
    static double dirMx, dirMy;
    static long dirCells;
    static CameraState lastCam;
    static void enterDirector(long win) {
        CameraState c = lastCam;
        float tx = c == null ? px : c.targetX(), ty = c == null ? 1f : c.targetY(), tz = c == null ? pz : c.targetZ();
        float ex = c == null ? px + 10f : c.eyeX(), ey = c == null ? 10f : c.eyeY(), ez = c == null ? pz + 10f : c.eyeZ();
        float ddx = ex - tx, ddy = ey - ty, ddz = ez - tz, l = Math.max(0.01f, (float) Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz));
        // the iso camera sits very far off: start at a natural distance
        float back = c != null && c.ortho() ? 22f : l;
        dirX = tx + ddx / l * back; dirY = ty + ddy / l * back; dirZ = tz + ddz / l * back;
        dirYaw = (float) Math.atan2(-ddx, -ddz);
        dirPitch = (float) Math.asin(Math.max(-0.99f, Math.min(0.99f, -ddy / l)));
        director = true;
        inv.open = false; healthOpen = false; skillsOpen = false; craftOpen = false; worldMap.open = false; cairnMenu.open = false;
        glfwSetInputMode(win, GLFW_CURSOR, GLFW_CURSOR_DISABLED);
        double[] a = new double[1], b = new double[1];
        cursorAt(win, a, b);
        dirMx = a[0]; dirMy = b[0];
        menu.toast("Director mode: mouse looks, WASD flies, E up, Q down, Shift fast, wheel speed, Z/X lens, F8 shaders. Ctrl+F7 or Esc to leave");
    }
    static void directorFrame(long win, float dt) {
        double[] a = new double[1], b = new double[1];
        cursorAt(win, a, b);
        dirYaw -= (float) (a[0] - dirMx) * 0.0028f * (dirFov / 60f);
        dirPitch -= (float) (b[0] - dirMy) * 0.0028f * (dirFov / 60f);
        dirMx = a[0]; dirMy = b[0];
        dirPitch = Math.max(-1.55f, Math.min(1.55f, dirPitch));
        float cp = (float) Math.cos(dirPitch), fwx = (float) Math.sin(dirYaw) * cp, fwy = (float) Math.sin(dirPitch), fwz = (float) Math.cos(dirYaw) * cp;
        float rtx = -(float) Math.cos(dirYaw), rtz = (float) Math.sin(dirYaw);
        float v = dirSpeed * dt * (glfwGetKey(win, GLFW_KEY_LEFT_SHIFT) == GLFW_PRESS ? 3.5f : 1f);
        if (glfwGetKey(win, GLFW_KEY_W) == GLFW_PRESS) { dirX += fwx * v; dirY += fwy * v; dirZ += fwz * v; }
        if (glfwGetKey(win, GLFW_KEY_S) == GLFW_PRESS) { dirX -= fwx * v; dirY -= fwy * v; dirZ -= fwz * v; }
        if (glfwGetKey(win, GLFW_KEY_D) == GLFW_PRESS) { dirX += rtx * v; dirZ += rtz * v; }
        if (glfwGetKey(win, GLFW_KEY_A) == GLFW_PRESS) { dirX -= rtx * v; dirZ -= rtz * v; }
        if (glfwGetKey(win, GLFW_KEY_E) == GLFW_PRESS) dirY += v;
        if (glfwGetKey(win, GLFW_KEY_Q) == GLFW_PRESS) dirY -= v;
        if (glfwGetKey(win, GLFW_KEY_Z) == GLFW_PRESS) dirFov = Math.max(15f, dirFov - dt * 25f);
        if (glfwGetKey(win, GLFW_KEY_X) == GLFW_PRESS) dirFov = Math.min(100f, dirFov + dt * 25f);
        dirY = Math.max(0.15f, dirY);
        if (System.currentTimeMillis() > dirCells && !building) {
            dirCells = System.currentTimeMillis() + 800;
            try { if (map.loadAround(dirX, dirZ, Math.max(110, BUILD_R + 60))) { map.loadOpenDoorArt(); builtLit = -1f; } } catch (Exception e) { System.out.println("cells not read: " + e); }
        }
    }
    static CameraState directorCam() {
        float cp = (float) Math.cos(dirPitch);
        return new CameraState(false, dirX, dirY, dirZ, dirX + (float) Math.sin(dirYaw) * cp * 5f, dirY + (float) Math.sin(dirPitch) * 5f, dirZ + (float) Math.cos(dirYaw) * cp * 5f, dirFov, 0f, 0.1f, 400f);
    }
    static void nextShader() {
        String label = cairn.render.ext.ArfLink.cycle();
        menu.toast("Shader: " + label.replace("ARF-", ""));
        System.out.println("shader: " + label);
    }
    static final java.util.List<int[]> survey = new java.util.ArrayList<>();
    /** Finds buildings of different sizes round about, for looking at. */
    static void surveyBuildings() {
        int R = 220, W = 2 * R + 1, ox = (int) px - R, oy = (int) pz - R;
        boolean[] seen = new boolean[W * W];
        java.util.List<int[]> all = new java.util.ArrayList<>();
        int[] st = new int[W * W];
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            int c0 = j * W + i;
            if (seen[c0] || !map.room(ox + i, oy + j, 0)) continue;
            int sp = 0, n = 0, x0 = i, x1 = i, y0 = j, y1 = j; st[sp++] = c0; seen[c0] = true;
            int floors = 1;
            while (sp > 0) {
                int c = st[--sp]; n++;
                int a = c % W, b = c / W;
                x0 = Math.min(x0, a); x1 = Math.max(x1, a); y0 = Math.min(y0, b); y1 = Math.max(y1, b);
                if (map.room(ox + a, oy + b, 1)) floors = 2;
                int[] nb = {a > 0 ? c - 1 : -1, a < W - 1 ? c + 1 : -1, b > 0 ? c - W : -1, b < W - 1 ? c + W : -1};
                for (int q : nb) if (q >= 0 && !seen[q] && map.room(ox + q % W, oy + q / W, 0)) { seen[q] = true; st[sp++] = q; }
            }
            if (n >= 16) all.add(new int[]{ox + x0, oy + y0, ox + x1, oy + y1, n, floors});
        }
        all.sort(java.util.Comparator.comparingInt(q -> q[4]));
        // the first buildings wear the older roof sets, which have no far slopes
        int old = 0;
        for (int[] bb : all) {
            if (old >= 3 || bb[4] < 40) continue;
            int[] tt = map.tilesAt((bb[0] + bb[2]) / 2, (bb[1] + bb[3]) / 2, 1);
            boolean oldRoof = false;
            if (tt != null) for (int id : tt) { String nm = map.names.get(id); if (nm.startsWith("roofs_0")) oldRoof = true; }
            if (oldRoof) { survey.add(bb); old++; }
        }
        for (int k = 0; survey.size() < 8 && !all.isEmpty(); k++) survey.add(all.get((k * 2 + 1) * (all.size() - 1) / 12));
        System.out.println("CHECK buildings found " + all.size());
    }
    static boolean typedLast;
    static ViewMode testView;
    static void typeText(java.awt.Robot robot, String t) throws Exception {
        for (char c : t.toCharArray()) { int k = java.awt.event.KeyEvent.getExtendedKeyCodeForChar(c); robot.keyPress(k); Thread.sleep(25); robot.keyRelease(k); Thread.sleep(25); }
    }
    static void tapKey(java.awt.Robot robot, int k) throws Exception { robot.keyPress(k); Thread.sleep(40); glfwPollEvents(); Thread.sleep(60); robot.keyRelease(k); }
    /** Stands you on open grass, for the real-keys test. */
    static void robotGrass() {
        for (int r = 0; r < 200; r++) for (int k = 0; k < Math.max(1, 8 * r); k++) {
            double ang = k * Math.PI * 2 / Math.max(1, 8 * r);
            float tx = (float) Math.floor(px + Math.cos(ang) * r) + 0.5f, tz = (float) Math.floor(pz + Math.sin(ang) * r) + 0.5f;
            boolean ok = true;
            for (int a = -2; a <= 2 && ok; a++) for (int b = -2; b <= 2 && ok; b++) if (map.blockedAt(tx + a, tz + b, 0.3f, 0) || map.inside(tx + a, tz + b, 0) || map.surfaceAt((int) Math.floor(tx + a), (int) Math.floor(tz + b), 0) != 0) ok = false;
            if (ok) { px = tx; pz = tz; level = 0; playerZ = 0f; return; }
        }
    }
    static int rounds0;
    static float carX, carZ, carYaw;
    static Vehicles.Car testCar;
    static float testItemsX;
    static int saveCars;
    static float yawToDoor;
    static int[] pendingPlay;
    static boolean testMoving;
    static final float SLEEP_HOURS_PER_SECOND = 0.4f;
    static int lastHungerLevel, lastThirstLevel, lastTiredLevel;

    /** Lies down, or gets up again. */
    static void toggleSleep() {
        if (needs.asleep) { needs.asleep = false; menu.toast("You got up."); return; }
        if (needs.tired < 0.25f) { menu.toast("You aren't tired enough to sleep."); return; }
        for (float[] q : zs) if (Math.hypot(q[0] - px, q[1] - pz) < 12f) { menu.toast("You can't sleep with zombies this close."); return; }
        needs.asleep = true; needs.inBed = bedNear;
    }

    /** The gun and your hands on it, in front of your eyes. */
    static void drawGunFirst() {
        Inventory.Item held = inv.equipped.item;
        GunModels.Model gm = GunModels.of(people, held);
        Characters.Clip c = gm.twoHands ? cAimRifle : cAimHand;
        Characters.Mesh body = playerLook.meshes.get(0);
        org.joml.Vector3f head = people.boneAt(body, c, 0f, "Bip01_Head");
        org.joml.Vector3f eye = new org.joml.Vector3f(0f, head.y + 0.055f, head.z + 0.04f);
        float side = Math.signum(people.boneAt(body, c, 0f, "Bip01_R_UpperArm").x);
        Guns.Hold h = Guns.pose(gm, held, eye, side, true, aimZoom, moving || testMoving, people.unit, reloadProgress());
        people.handScale = 0.74f;
        java.util.Map<String, org.joml.Matrix4f> arms = people.armsTo(body, c, clipTime, h, side);
        people.handScale = 1f;
        org.joml.Matrix4f place = new org.joml.Matrix4f(ModelPass.view).invert().rotateY((float) Math.PI).scale(people.unit).translate(new org.joml.Vector3f(eye).negate());
        // with any correction made by hand in the hands studio (item_grips.txt)
        org.joml.Matrix4f world = ItemFit.apply(held.id, new org.joml.Matrix4f(place).mul(h.gun));
        lastItemWorld = new org.joml.Matrix4f(world);
        Guns.note(gm, world);
        // through a scope the view is the scope: the gun steps out of the way
        if (gm.scopeZoom < 1f && aimZoom > 0.85f) return;
        glDepthRange(0.0, 0.08);
        people.handsLens(CairnSettings.fov() * 0.86f);
        people.cutNear(0.33f);
        people.drawArmed(playerLook, c, clipTime, place, Characters.ARMS, arms);
        people.cutNear(gm.twoHands ? 0.24f + 0.24f * aimZoom : 0.1f);
        Guns.drawGun(people, gm, world, h);
        people.cutNear(-1f);
        people.worldLens();
        glDepthRange(0.0, 1.0);
    }
    /** How far through a reload, 0 to 1, or -1 when not. */
    static float reloadProgress() {
        if (testReload >= 0f) return testReload;
        if (reloadLeft <= 0f || reloading == null) return -1f;
        return Math.max(0f, Math.min(1f, 1f - reloadLeft / Math.max(0.01f, Guns.reloadTotal)));
    }
    static float testReload = -1f, forceAim = -1f;
    /** The held item's matrix as last drawn in first person (the hands studio's export). */
    static org.joml.Matrix4f lastItemWorld;
    static boolean galleryOn;
    /** Each kind of gun in a row, for looking at closely. */
    static void drawGallery() {
        String[] ids = {"Base.Pistol", "Base.Pistol2", "Base.Pistol3", "Base.Revolver", "Base.Revolver_Long", "Base.Revolver_Short", "Base.Shotgun", "Base.ShotgunSawnoff", "Base.DoubleBarrelShotgun", "Base.AssaultRifle", "Base.AssaultRifle2", "Base.HuntingRifle", "Base.VarmintRifle", "Base.L94_Rifle", "Base.JS3T_Shotgun"};
        org.joml.Matrix4f inv2 = new org.joml.Matrix4f(ModelPass.view).invert();
        for (int i = 0; i < ids.length; i++) {
            if (!inv.items.containsKey(ids[i])) continue;
            GunModels.Model gm = GunModels.of(people, inv.items.get(ids[i]));
            float cx = -1.2f + (i % 5) * 0.62f, cy = 0.5f - (i / 5) * 0.48f;
            org.joml.Matrix4f m = new org.joml.Matrix4f(inv2).translate(cx, cy, -2.6f).rotateY((float) (Math.PI / 2 + 0.3)).rotateZ(0.12f).scale(gm.longGun ? 0.72f : 1.35f).translate(0f, -0.05f, -gm.muzzleZ * 0.4f);
            glDepthRange(0.0, 0.08);
            Guns.drawGun(people, gm, m, null);
            glDepthRange(0.0, 1.0);
        }
    }
    static void giveGun(String id) {
        Inventory.Stack st = new Inventory.Stack(inv.items.get(id));
        st.ammo = st.item.clip;
        inv.carried.add(st); inv.equipped = st; Guns.raise = 1f; Guns.shown = st.item;
        GunModels.Model m = GunModels.of(people, st.item);
        System.out.printf("CHECK %s: %s, %d triangles (game's model has hundreds)%n", id, m.style, m.tris);
    }

    /** Seen from outside: the gun in your hands, your arms bent to hold it. */
    static void drawGunThird(Characters.Clip c, float t, float yawNow, float sitDown) {
        Inventory.Item held = inv.equipped.item;
        GunModels.Model gm = GunModels.of(people, held);
        Characters.Mesh body = playerLook.meshes.get(0);
        org.joml.Vector3f chest = people.boneAt(body, c, t, "Bip01_Spine1");
        org.joml.Vector3f neck = people.boneAt(body, c, t, "Bip01_Neck");
        org.joml.Vector3f base = new org.joml.Vector3f(chest.x, neck.y, chest.z);
        float side = Math.signum(people.boneAt(body, c, t, "Bip01_R_UpperArm").x);
        Guns.Hold h = Guns.pose(gm, held, base, side, false, 0f, moving, people.unit, reloadProgress());
        java.util.Map<String, org.joml.Matrix4f> arms = people.armsTo(body, c, t, h, side);
        org.joml.Matrix4f place = new org.joml.Matrix4f().translate(px, playerZ * CameraRig.LEVEL_HEIGHT + groundHere() + jumpH + people.footY + sitDown, pz).rotateY(yawNow).scale(people.unit);
        people.drawArmed(playerLook, c, t, place, 0, arms);
        org.joml.Matrix4f world = new org.joml.Matrix4f(place).mul(h.gun);
        Guns.drawGun(people, gm, world, h);
        Guns.note(gm, world);
    }

    /** Your own legs and body in the world, and your arms in front of your eyes. */
    static void drawOwnBody(Characters.Clip legs, float legsT) {
        float yaw = (float) Math.atan2(fx, fz) + YAW_FIX;
        float lean = 0.08f + 0.2f * Math.max(0f, Math.min(1f, (-MouseLook.pitch() - 0.25f) / 0.8f));
        org.joml.Matrix4f body = new org.joml.Matrix4f().translate(px - fx * lean, playerZ * CameraRig.LEVEL_HEIGHT + groundHere() + jumpH + people.footY, pz - fz * lean).rotateY(yaw).scale(people.unit);
        people.drawPart(playerLook, legs, legsT, body, Characters.BODY);

        if (inv.equipped != null && inv.equipped.item.ranged) { drawGunFirst(); return; }
        drawHandsFirst();
    }
    /** The look of an item's own model: mesh, texture, scale, bounds. */
    static Object[] lookOfItem(Inventory.Stack st) {
        return itemLook.computeIfAbsent(st.item.id + "|" + st.item.worldModel + "|" + st.item.weaponSprite, k -> {
            try {
                String[] m = st.item.worldModel.isEmpty() ? null : people.itemModel(st.item.worldModel);
                if (m == null && !st.item.weaponSprite.isEmpty()) m = people.itemModel(st.item.weaponSprite);
                if (m == null) m = people.itemModel(st.item.id.replace("Base.", ""));
                if (m == null) { System.out.println("item " + st.item.id + ": no model for [" + st.item.worldModel + "] [" + st.item.weaponSprite + "]"); return new Object[0]; }
                Characters.Mesh mesh = people.modelFile(m[0]);
                int tex = people.texture(m[1]);
                if (mesh == null || tex == 0) { System.out.println("item " + st.item.id + ": mesh " + m[0] + " " + (mesh != null) + ", texture " + m[1] + " " + tex); return new Object[0]; }
                float sc = 1f;
                try { sc = Float.parseFloat(m[2]); } catch (NumberFormatException noScale) { sc = 1f; }
                float[] b = people.bounds(mesh);
                float big = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2]));
                if (big > 2f) sc = 0.01f;
                sc *= people.unit;
                System.out.printf("item %s: mesh %s size %.3f, drawn %.3f%n", st.item.id, m[0], big, big * sc);
                return new Object[]{mesh, tex, sc, b};
            } catch (Exception e) { return new Object[0]; }
        });
    }
    /** Your hands in front of your eyes, placed where they should be and closed on what you're holding. */
    static float fistsUp;
    static void drawHandsFirst() {
        Inventory.Stack st = inv.equipped;
        Inventory.Item held = st == null ? null : st.item;
        boolean oneHand = held != null && !twoHanded(held);
        Characters.Clip c = oneHand ? cAimHand : cAimRifle;      // closed hands: the rifle clip has both round a grip
        Characters.Mesh skel = playerLook.meshes.get(0);
        org.joml.Vector3f head = people.boneAt(skel, c, 0f, "Bip01_Head");
        org.joml.Vector3f eye = new org.joml.Vector3f(0f, head.y + 0.055f, head.z + 0.04f);
        float sd = Math.signum(people.boneAt(skel, c, 0f, "Bip01_R_UpperArm").x);
        boolean attacking = attackTime >= 0f && attackTime < cAttack.seconds();
        float k = attacking ? attackTime / Math.min(0.75f, cAttack.seconds()) : 1f;
        float sweep = k >= 1f ? 0f : k < 0.2f ? -0.4f * k / 0.2f : k < 0.5f ? -0.4f + 1.9f * (k - 0.2f) / 0.3f : 1.5f * (1f - (k - 0.5f) / 0.5f);
        boolean going = moving || testMoving;
        float rate = running ? 13f : 9f, wave = going ? (float) Math.sin(clipTime * rate) : 0f;
        float bob = going ? Math.abs(wave) * 0.012f : (float) Math.sin(clipTime * 1.6f) * 0.003f;
        Guns.Hold h = new Guns.Hold();
        org.joml.Vector3f dir = null;
        boolean two = held != null && twoHanded(held);
        if (held == null) {
            // fists at the bottom of your view, one each side, swinging as you run
            float swingIt = running ? 0.035f : going ? 0.012f : 0f;
            float punch = Math.max(0f, sweep);
            h.rH.set(eye.x + sd * (0.15f - punch * 0.1f), eye.y - 0.105f + bob + wave * swingIt + punch * 0.05f, eye.z + 0.27f + wave * swingIt + punch * 0.07f);
            h.lH.set(eye.x - sd * 0.15f, eye.y - 0.105f + bob - wave * swingIt, eye.z + 0.27f - wave * swingIt);
            h.rF.set(-sd * 0.5f, 0.1f, 0.86f).normalize(); h.rT.set(-sd * 0.25f, 0.92f, 0.28f).normalize();
            h.lF.set(sd * 0.5f, 0.1f, 0.86f).normalize(); h.lT.set(sd * 0.25f, 0.92f, 0.28f).normalize();
            // empty-handed and not punching: the arms hang at your sides, out of the way; they come up for a punch
            fistsUp += ((attacking ? 1f : 0f) - fistsUp) * Math.min(1f, (attacking ? 18f : 6f) * lastDt);
            float down = 1f - fistsUp;
            if (down > 0.98f) return;
            h.rH.add(sd * 0.1f * down, -0.42f * down, -0.12f * down);
            h.lH.add(-sd * 0.1f * down, -0.42f * down, -0.12f * down);
        } else {
            Grip g = gripOf(held);
            heldGrip = g;
            float cross = Math.max(0f, sweep);
            switch (g) {
                case LIGHT -> {      // a torch or a lantern: held out in front, pointing where you look
                    dir = new org.joml.Vector3f(-sd * 0.04f, 0.08f, 1f).normalize();
                    h.rH.set(eye.x + sd * 0.14f, eye.y - 0.13f + bob + wave * 0.006f, eye.z + 0.42f);
                    h.lH.set(eye.x - sd * 0.2f, eye.y - 0.42f, eye.z + 0.12f);
                }
                case SMALL -> {      // food, a bottle, a tin, pills: upright in the palm, low and to the right
                    dir = new org.joml.Vector3f(0f, 1f, 0.12f).normalize();
                    h.rH.set(eye.x + sd * 0.12f, eye.y - 0.14f + bob + wave * 0.006f, eye.z + 0.38f);
                    h.lH.set(eye.x - sd * 0.2f, eye.y - 0.42f, eye.z + 0.12f);
                }
                case BOOK -> {       // a book, a map, a magazine: in both hands, tilted toward your eyes
                    dir = new org.joml.Vector3f(0f, 0.55f, 0.84f).normalize();
                    h.rH.set(eye.x + sd * 0.08f, eye.y - 0.14f + bob, eye.z + 0.34f);
                    h.lH.set(eye.x - sd * 0.08f, eye.y - 0.14f + bob, eye.z + 0.34f);
                }
                case LONG -> {       // a spear, a pole, a rake: both hands, the tip out front and low
                    dir = new org.joml.Vector3f(-sd * 0.18f, 0.3f, 0.94f).normalize();
                    if (running) dir.rotateX(0.25f);
                    dir.rotateX(sweep * 0.6f);
                    h.rH.set(eye.x + sd * 0.15f, eye.y - 0.2f + bob + wave * 0.006f, eye.z + 0.2f + cross * 0.12f);
                    h.lH.set(h.rH).add(dir.x * 0.32f, dir.y * 0.32f, dir.z * 0.32f).add(-sd * 0.03f, 0f, 0f);
                }
                case CARRY -> {      // a bag, a jerry can, a bucket: hangs from the right hand, out of the way
                    dir = new org.joml.Vector3f(0f, -1f, 0.05f).normalize();
                    h.rH.set(eye.x + sd * 0.2f, eye.y - 0.36f + bob + wave * 0.01f, eye.z + 0.2f);
                    h.lH.set(eye.x - sd * 0.2f, eye.y - 0.42f, eye.z + 0.12f);
                }
                default -> {         // a weapon or a tool: the grip low on the right, the thing rising from it into view
                    // two hands: angled up and across to the left, as in the Blender renders (2026-11-18)
                    dir = two ? new org.joml.Vector3f(-sd * 0.36f, 0.7f, 0.6f) : new org.joml.Vector3f(-sd * 0.1f, 0.5f, 0.86f);
                    dir.normalize();
                    if (running) dir.rotateX(0.35f);
                    dir.rotateX(sweep);
                    h.rH.set(eye.x + sd * ((two ? 0.11f : 0.13f) - cross * 0.05f), eye.y - (two ? 0.1f : 0.095f) + bob + cross * 0.02f + wave * 0.006f, eye.z + 0.28f + cross * 0.03f);
                    org.joml.Vector3f along = new org.joml.Vector3f(dir);
                    if (two) h.lH.set(h.rH).sub(along.x * 0.075f, along.y * 0.075f, along.z * 0.075f).add(-sd * 0.012f, 0f, 0f);
                    else h.lH.set(eye.x - sd * 0.2f, eye.y - 0.42f, eye.z + 0.12f);
                }
            }
            h.rF.set(-sd, 0f, 0.35f).normalize(); h.rT.set(dir);
            h.lF.set(sd, 0f, 0.4f).normalize(); h.lT.set(dir);
        }
        people.handScale = 0.74f;
        java.util.Map<String, org.joml.Matrix4f> arms = people.armsTo(skel, c, clipTime, h, sd);
        people.handScale = 1f;
        org.joml.Matrix4f place = new org.joml.Matrix4f(ModelPass.view).invert().rotateY((float) Math.PI).scale(people.unit).translate(new org.joml.Vector3f(eye).negate());
        glDepthRange(0.0, 0.08);
        people.handsLens(CairnSettings.fov() * 0.86f);
        people.cutNear(0.2f);
        people.drawArmed(playerLook, c, clipTime, place, Characters.ARMS, arms);
        people.cutNear(-1f);
        if (st != null && dir != null) {
            Object[] look = lookOfItem(st);
            if (look.length > 0) {
                float[] b = (float[]) look[3];
                // the long side of the model, and which way along it the far end lies
                int axis = 0; float len = 0f;
                for (int i = 0; i < 3; i++) if (b[i + 3] - b[i] > len) { len = b[i + 3] - b[i]; axis = i; }
                float up = Math.abs(b[axis + 3]), down = Math.abs(b[axis]);
                float sign = up >= down ? 1f : -1f;
                if (heldGrip == Grip.LIGHT) sign = -sign;        // a torch's heavy head is the end that points away
                org.joml.Vector3f longWay = new org.joml.Vector3f(axis == 0 ? sign : 0f, axis == 1 ? sign : 0f, axis == 2 ? sign : 0f);
                float low = sign > 0f ? b[axis] : b[axis + 3];        // the end in your hand
                // where along it the hand closes: the end of a handle, the middle of a bottle or a book, the top of a bag
                float gripAt = low + sign * len * switch (heldGrip) { case SMALL, BOOK -> 0.4f; case LIGHT -> 0.3f; case CARRY -> 0.92f; case LONG -> 0.25f; default -> 0.1f; };
                float sc = (Float) look[2];
                // a thing that isn't a weapon but whose only model is its full-size world one (a mod's portal, a fridge
                // as an item): shown hand-sized in the hand; it keeps its real size once placed
                if (!st.item.weapon() && !st.item.ranged && len * sc / people.unit > 0.3f) sc = 0.3f * people.unit / len;
                // the handle goes through the palm, not the wrist: the hand bone's origin is the wrist, so move the grip
                // along the fingers (h.rF) about half the hand's length, as the hand is drawn (handScale 0.74)
                org.joml.Vector3f wristToKnuckle = people.boneAt(skel, c, 0f, "Bip01_R_Finger1").sub(people.boneAt(skel, c, 0f, "Bip01_R_Hand"));
                float palm = wristToKnuckle.length() * 0.74f * 0.55f;
                org.joml.Vector3f gripPoint = new org.joml.Vector3f(h.rF).normalize().mul(palm).add(h.rH);
                org.joml.Matrix4f world = new org.joml.Matrix4f(place).translate(gripPoint).rotate(new org.joml.Quaternionf().rotationAxis(heldGrip == Grip.BOOK ? (float) Math.PI / 2f : 0f, dir.x, dir.y, dir.z).mul(new org.joml.Quaternionf().rotationTo(longWay, dir))).scale(sc / people.unit)
                        .translate(axis == 0 ? -gripAt : 0f, axis == 1 ? -gripAt : 0f, axis == 2 ? -gripAt : 0f);
                world = ItemFit.apply(st.item.id, world);      // with any correction made by hand in the hands studio
                lastItemWorld = new org.joml.Matrix4f(world);
                people.drawCar((Characters.Mesh) look[0], (Integer) look[1], world, false);
            }
        }
        people.worldLens();
        glDepthRange(0.0, 1.0);
    }
    /** How a held thing sits in the hands, by what it is. */
    enum Grip { TOOL, LIGHT, SMALL, BOOK, LONG, CARRY }
    static Grip heldGrip = Grip.TOOL;
    static Grip gripOf(Inventory.Item i) {
        String id = i.id.toLowerCase(java.util.Locale.ROOT), cat = (i.category + " " + i.type + " " + i.tags + " " + i.categories).toLowerCase(java.util.Locale.ROOT);
        String w = i.weaponSprite.toLowerCase(java.util.Locale.ROOT);
        if (w.contains("spear") || id.contains("spear") || w.contains("rake") || w.contains("pitchfork") || w.contains("hoe")) return Grip.LONG;
        if (i.weapon()) return Grip.TOOL;
        if (id.contains("torch") || id.contains("flashlight") || id.contains("lantern") || cat.contains("lightsource")) return Grip.LIGHT;
        if (i.pages > 0 || cat.contains("literature") || id.contains("book") || id.contains("magazine") || id.contains("newspaper") || id.endsWith("map")) return Grip.BOOK;
        if (i.capacity > 0f || id.contains("bag") || id.contains("bucket") || id.contains("petrolcan") || id.contains("jerrycan") || id.contains("suitcase") || id.contains("toolbox")) return Grip.CARRY;
        if (i.food() || i.hunger != 0f || i.thirst != 0f || cat.contains("food") || cat.contains("drink") || id.contains("bottle") || id.contains("pills") || id.contains("tinned") || cat.contains("medical")) return Grip.SMALL;
        return Grip.TOOL;
    }
    /** Is a ride-on item (a skateboard) under your feet rather than in your hands? */
    static boolean ridingShown;
    /** The ride-on item flat on the ground under you, its long side the way you face. */
    static void drawRideOn(float y, float yaw) {
        if (inv.equipped == null) return;
        Object[] look = lookOfItem(inv.equipped);
        if (look.length == 0) return;
        float[] b = (float[]) look[3];
        float sc = (Float) look[2];
        int axis = 0; float len = 0f, thin = 1e9f; int up = 1;
        for (int i = 0; i < 3; i++) { float d = b[i + 3] - b[i]; if (d > len) { len = d; axis = i; } }
        for (int i = 0; i < 3; i++) { float d = b[i + 3] - b[i]; if (i != axis && d < thin) { thin = d; up = i; } }
        org.joml.Vector3f longWay = new org.joml.Vector3f(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0);
        org.joml.Vector3f upWay = new org.joml.Vector3f(up == 0 ? 1 : 0, up == 1 ? 1 : 0, up == 2 ? 1 : 0);
        // turn the model so its long side runs along +z and its thin side points up
        // long side onto +z, then spin about z until the thin side points up
        org.joml.Quaternionf q = new org.joml.Quaternionf().rotationTo(longWay, new org.joml.Vector3f(0, 0, 1));
        org.joml.Vector3f u = q.transform(new org.joml.Vector3f(upWay));
        q.premul(new org.joml.Quaternionf().rotationTo(new org.joml.Vector3f(u.x, u.y, 0f).normalize(), new org.joml.Vector3f(0, 1, 0)));
        float cx = (b[0] + b[3]) / 2f, cy = (b[1] + b[4]) / 2f, cz = (b[2] + b[5]) / 2f;
        float lift = thin * sc / 2f + 0.02f;
        org.joml.Matrix4f m = new org.joml.Matrix4f().translate(px, y + groundHere() + lift, pz).rotateY(yaw).rotate(q).scale(sc).translate(-cx, -cy, -cz);
        if (!rideLogged) {
            rideLogged = true;
            org.joml.Vector3f c0 = m.transformPosition(new org.joml.Vector3f(cx, cy, cz)), lo = m.transformPosition(new org.joml.Vector3f(b[0], b[1], b[2])), hi = m.transformPosition(new org.joml.Vector3f(b[3], b[4], b[5]));
            System.out.printf("ride-on %s: centre (%.2f %.2f %.2f) you (%.2f %.2f) spans (%.2f %.2f %.2f)-(%.2f %.2f %.2f) scale %.4f axis %d up %d%n", inv.equipped.item.id, c0.x, c0.y, c0.z, px, pz, lo.x, lo.y, lo.z, hi.x, hi.y, hi.z, sc, axis, up);
        }
        people.drawCar((Characters.Mesh) look[0], (Integer) look[1], m, false);
    }
    static boolean rideLogged;
    /** Where an animation by this name is: the player's folder (anims_X/Bob), straight in anims_X (where mods put theirs),
     *  then the zombies' and others' folders. A mod's file wins over the game's of the same name. */
    static String animFile(String name) {
        for (String dir : new String[]{"anims_X/Bob/", "anims_X/", "anims_X/Zombie/", "anims_X/Female/", "anims_X/Male/"})
            for (String ext : new String[]{".x", ".X", ".glb", ".fbx", ".FBX"}) {
                String f = dir + name + ext;
                if (java.nio.file.Files.isRegularFile(Mods.over(people.media, f))) return f;
            }
        // anywhere else under anims_X, as the game finds them (dragging, crawling... sit in deeper folders)
        if (animIndex == null) {
            animIndex = new java.util.HashMap<>();
            java.nio.file.Path root = people.media.resolve("anims_X");
            try (var st = java.nio.file.Files.walk(root)) {
                st.filter(java.nio.file.Files::isRegularFile).forEach(q -> {
                    String fn = q.getFileName().toString(), base = fn.contains(".") ? fn.substring(0, fn.lastIndexOf('.')) : fn;
                    animIndex.putIfAbsent(base.toLowerCase(java.util.Locale.ROOT), "anims_X/" + root.relativize(q).toString().replace('\\', '/'));
                });
            } catch (Exception e) { System.out.println("animation index: " + e); }
            System.out.println("animations indexed: " + animIndex.size());
        }
        return animIndex.get(name.toLowerCase(java.util.Locale.ROOT));
    }
    static java.util.Map<String, String> animIndex;
    /** A mod's animation by name (anims_X/Bob/NAME .x, .glb or .fbx), loaded once; null if it can't be had. */
    static final java.util.Map<String, Characters.Clip> modClips = new java.util.HashMap<>();
    static Characters.Clip modClip(String name) { return modClip(name, true); }
    /** The pose while driving: the game's Bob_IdleDriving, or the standing idle if it isn't there. */
    static Characters.Clip driveClip() { Characters.Clip d = modClip("Bob_IdleDriving"); return d != null ? d : cIdle; }
    /** looped false: plays once and holds its last frame (sitting down, getting up). */
    static Characters.Clip modClip(String name, boolean looped) {
        if (name == null || name.isEmpty()) return null;
        if (!looped) {
            String key = name + "|once";
            if (modClips.containsKey(key)) return modClips.get(key);
            Characters.Clip base = modClip(name, true), once = null;
            if (base != null) {
                try {
                    String f = animFile(name);
                    if (f != null) once = people.clip(f, false);
                } catch (Exception e) { once = base; }
            }
            modClips.put(key, once);
            return once;
        }
        if (modClips.containsKey(name)) return modClips.get(name);
        Characters.Clip got = null;
        String f = animFile(name);
        if (f != null) {
            try { got = people.clip(f, true); System.out.println("mod animation " + name + ": " + f); }
            catch (Exception e) { System.out.println("mod animation " + name + " not read: " + e); }
        }
        if (got == null) System.out.println("mod animation " + name + ": not found");
        modClips.put(name, got);
        return got;
    }
    /** Seated, the camera goes where there's most room round you: in front first, then the other ways (8 tried). It
     *  looks back along the returned direction, so this is "facing" for the camera rig: the camera sits opposite it. */
    static float[] seatedDirCache; static float seatedDirAt = -1f;
    static float[] seatedCamDir() {
        if (seatedDirCache != null && Math.abs(clipTime - seatedDirAt) < 1f) return seatedDirCache;
        seatedDirAt = clipTime;
        float baseYaw = (float) Math.atan2(fx, fz);      // where the camera goes: in front of you first
        float bestRoom = -1f, bestYaw = baseYaw;
        for (int k = 0; k < 8; k++) {
            float yaw = baseYaw + (float) (Math.PI / 4) * ((k + 1) / 2) * (k % 2 == 0 ? 1 : -1);
            float sx = (float) Math.sin(yaw), sz = (float) Math.cos(yaw), room = 0f;
            for (float d = 0.5f; d <= 3.4f; d += 0.5f) { if (!map.sees(px, pz, px + sx * d, pz + sz * d, level)) break; room = d; }
            if (room > bestRoom + 0.4f) { bestRoom = room; bestYaw = yaw; }
        }
        // the rig puts the camera behind "facing": face away from where the camera should go
        seatedDirCache = new float[]{-(float) Math.sin(bestYaw), -(float) Math.cos(bestYaw)};
        return seatedDirCache;
    }

    /** -Dcairn.steps=N: a longer live check (more shots, more game time) for watching things unfold. */
    static final int LIVE_STEPS = Math.max(18, Integer.getInteger("cairn.steps", 18));
    static int liveOff() { return System.getProperty("cairn.livecheck") != null ? LIVE_STEPS - 18 : 0; }
    static boolean twoHanded(Inventory.Item i) { String w = i.weaponSprite.toLowerCase(java.util.Locale.ROOT); if (i.categories.toLowerCase(java.util.Locale.ROOT).contains("longblade")) return true; return w.contains("bat") || w.contains("axe") && !w.contains("hand") || w.contains("spear") || w.contains("sledge") || w.contains("crowbar") || w.contains("shovel"); }

    static final String[][] MOODLES = {{"Hungry", "Status_Hunger"}, {"Thirsty", "Status_Thirst"}, {"Tired", "Mood_Sleepy"}, {"Out of breath", "Mood_Exhausted"}, {"Panicking", "Mood_Panicked"}, {"Hurt", "Status_InjuredMinor"}, {"Badly hurt", "Status_InjuredMajor"}, {"Bleeding", "Status_Bleeding"}, {"In pain", "Mood_Pained"}, {"Ill", "Mood_Ill"}, {"Cold", "Status_TemperatureLow"}, {"Hot", "Status_TemperatureHot"}, {"Wet", "Status_Wet"}, {"Sick", "Mood_Nauseous"}};
    static final String[][] WORDS = {
        {"Peckish", "Hungry", "Very hungry", "Starving"},
        {"Slightly thirsty", "Thirsty", "Parched", "Dying of thirst"},
        {"Drowsy", "Tired", "Very tired", "Exhausted"},
        {"Puffing", "Out of breath", "Gasping", "Spent"},
        {"Nervous", "Scared", "Panicking", "Terrified"},
        {"Hurt", "Hurt", "Hurt", "Hurt"},
        {"Badly hurt", "Badly hurt", "Badly hurt", "Badly hurt"},
        {"Bleeding", "Bleeding badly", "Bleeding heavily", "Bleeding out"},
        {"Sore", "In pain", "In bad pain", "Agony"},
        {"Queasy", "Feverish", "Very sick", "Dying"},
        {"Chilly", "Cold", "Freezing", "Hypothermia"},
        {"Warm", "Hot", "Overheating", "Heatstroke"},
        {"Damp", "Wet", "Soaked", "Drenched"},
        {"Off colour", "Sick to your stomach", "Vomiting", "Food poisoning"}};

    /** A picture from the game's folders, in the 2D pass. */
    static void image(int tex, float x0, float y0, float x1, float y1, float r, float g, float b, float a) {
        if (tex == 0) return;
        glEnable(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, tex);
        glColor4f(r, g, b, a);
        glBegin(GL_QUADS);
        glTexCoord2f(0, 0); glVertex2f(x0, y0); glTexCoord2f(1, 0); glVertex2f(x1, y0); glTexCoord2f(1, 1); glVertex2f(x1, y1); glTexCoord2f(0, 1); glVertex2f(x0, y1);
        glEnd();
        glBindTexture(GL_TEXTURE_2D, 0);
        glDisable(GL_TEXTURE_2D);
    }

    /** The moodle column down the right of the screen, in the game's own icons. */
    static void moodles() {
        int[] lv = {needs.hungerLevel(), needs.thirstLevel(), needs.tiredLevel(), needs.enduranceLevel(), needs.panicLevel(), hp < 70f && hp >= 35f ? 2 : 0, hp < 35f ? 4 : 0, health.bleedingLevel(), health.painLevel(), health.illLevel(), world.coldLevel(), world.hotLevel(), world.wetLevel(), health.sickLevel()};
        float y = 176f, sz = 52f, x = W - 78f;
        for (int i = 0; i < lv.length; i++) {
            if (lv[i] == 0) continue;
            float[][] colour = {{0.9f, 0.8f, 0.35f}, {0.92f, 0.6f, 0.2f}, {0.85f, 0.32f, 0.16f}, {0.65f, 0.1f, 0.08f}};
            float[] c = colour[lv[i] - 1];
            try {
                image(people.texture("../ui/Moodles/64/_Moodles_BGsolid"), x, y, x + sz, y + sz, c[0], c[1], c[2], 1f);
                image(people.texture("../ui/Moodles/64/" + MOODLES[i][1]), x, y, x + sz, y + sz, 1f, 1f, 1f, 1f);
            } catch (Exception e) { quad(x, y, x + sz, y + sz, c[0], c[1], c[2], 1f); }
            String word = i < WORDS.length ? WORDS[i][lv[i] - 1] : MOODLES[i][0];
            int tw = menu.textWidth(word, 17, false);
            quad(x - tw - 18, y + 14, x - 6, y + 40, 0f, 0f, 0f, 0.55f);
            menu.text(word, x - tw - 12, y + 15, 17, false, 0.95f, 0.93f, 0.9f);
            y += sz + 8f;
        }
    }
    static final float CLIMB_SECONDS = 1.1f;

    static void updateClimb(float dt) {
        if (climbT < 0f) return;
        climbT += dt / CLIMB_SECONDS;
        float t = Math.min(1f, climbT);
        px = climbFromX + (climbToX - climbFromX) * t;
        pz = climbFromZ + (climbToZ - climbFromZ) * t;
        playerZ = climbFromH + (climbToLevel - climbFromH) * t * t;
        if (climbT >= 1f) {
            climbT = -1f;
            level = climbToLevel;
            playerZ = map.heightAt(px, pz, level);
            if (wasSmashed && inv.rnd.nextFloat() < 0.5f) { hp -= 4f * (1f - inv.protection()); hurt = 1f; health.add(inv.rnd.nextBoolean() ? Health.L_HAND : Health.R_HAND, Health.GLASS); Sound.play("WalkOnBrokenGlass01", 0.6f); menu.toast("The broken glass cut your hand."); }
            if (climbFall > 0) { hp -= 28f * climbFall; hurt = 1f; health.add(inv.rnd.nextBoolean() ? Health.L_LEG : Health.R_LEG, Health.SPRAIN); Sound.any("PZ_WoodFoot_0", 7, 1, 0.8f); makeNoise(px, pz, 12f); menu.toast(climbFall > 1 ? "That was a long way down!" : "You dropped to the ground and hurt your leg."); }
            flow();
        }
    }

    static String windowPrompt() {
        boolean n = windowNear[2] == 1;
        String sp = map.windowSprite(windowNear[0], windowNear[1], level, n);
        int st = map.windowState(windowNear[0], windowNear[1], level, n);
        int bars = map.barricades.getOrDefault(RiverMap.windowKey(windowNear[0], windowNear[1], level, n), 0);
        if (bars > 0) return "Barricaded (" + bars + " of 4)   |   " + Controls.of("barricade") + ": add   |   " + Controls.of("run") + "+" + Controls.of("barricade") + ": take off";
        if (sp == null) return Controls.of("interact") + ": climb through";
        if (st == 1) return Controls.of("interact") + ": climb through   |   " + Controls.of("smash") + ": close";
        if (st == 2) return Controls.of("interact") + ": climb through (broken glass)";
        return (map.windowCanOpen(sp) ? Controls.of("interact") + ": open window   |   " : "") + Controls.of("smash") + ": smash   |   " + Controls.of("barricade") + ": barricade";
    }

    /** Doors on the move: {x, y, level, north, opening, seconds so far, held at (or -1)}. */
    static final java.util.List<float[]> swings = new java.util.ArrayList<>();
    static final float SWING_SECONDS = 0.32f;
    private static final java.util.IdentityHashMap<float[], Object> settledFrom = new java.util.IdentityHashMap<>();
    static void swingDoor(int x, int y, int z, boolean north, boolean opening, float holdAt) {
        String sp = map.doorSprite(x, y, z, north);
        if (og || sp == null || map.wholeDoors.contains(sp)) return;
        String k = RiverMap.doorKey(x, y, z, north);
        swings.removeIf(w -> (int) w[0] == x && (int) w[1] == y && (int) w[2] == z && (w[3] == 1f) == north);
        float[] c = map.artColor.getOrDefault(sp, new float[]{0.8f, 0.78f, 0.74f});
        swings.add(new float[]{x, y, z, north ? 1 : 0, opening ? 1 : 0, 0f, holdAt, c[0], c[1], c[2], 0f, 0f});
        map.swingingDoors.add(k);
    }
    private static int tri(float[] v, int n, float[] a, float[] b, float[] c, float r, float g, float bl) {
        for (float[] p : new float[][]{a, b, c}) { v[n++] = p[0]; v[n++] = p[1]; v[n++] = p[2]; v[n++] = r; v[n++] = g; v[n++] = bl; v[n++] = 1f; }
        return n;
    }
    private static int face(float[] v, int n, float[] a, float[] b, float[] c, float[] d, float r, float g, float bl, float shade) {
        n = tri(v, n, a, b, c, r * shade, g * shade, bl * shade);
        return tri(v, n, a, c, d, r * shade, g * shade, bl * shade);
    }
    /** Draws every door that's swinging, turned about its hinge at the tile's north-west corner, and settles the ones that have arrived. */
    static void drawSwings(float dt, float light) {
        if (swings.isEmpty()) return;
        float[] v = new float[swings.size() * 30 * 7];
        int n = 0;
        for (java.util.Iterator<float[]> it = swings.iterator(); it.hasNext(); ) {
            float[] w = it.next();
            w[5] += dt;
            float t = w[6] >= 0f ? w[6] : Math.min(1f, w[5] / SWING_SECONDS);
            if (w[6] < 0f && w[5] >= SWING_SECONDS + 0.05f) {
                if (w[10] == 0f) {
                    // arrived: ask for the world with the door built in, and hold the door here until that world is on screen
                    map.swingingDoors.remove(RiverMap.doorKey((int) w[0], (int) w[1], (int) w[2], w[3] == 1f));
                    builtLit = -1f; w[10] = 1f; w[11] = 0f; settledFrom.put(w, latest[0]);
                } else {
                    w[11] += dt;
                    if (latest[0] != settledFrom.get(w) && !building || w[11] > 4f) { settledFrom.remove(w); it.remove(); continue; }
                }
            }
            // eased: quick off the latch, slowing into the stop, with a little give at the end
            float e = 1f - (1f - t) * (1f - t);
            e += (float) Math.sin(t * Math.PI) * 0.04f * (w[4] == 1f ? 1f : -1f) * (t > 0.6f ? 1f : 0f);
            float ang = (float) (Math.PI / 2) * (w[4] == 1f ? e : 1f - e);
            boolean north = w[3] == 1f;
            float hx = w[0] + (north ? 0.06f : 0.02f + 0.04f * (float) Math.sin(ang)), hz = w[1] + (north ? 0.02f + 0.04f * (float) Math.sin(ang) : 0.06f);
            float dx = north ? (float) Math.cos(ang) : (float) Math.sin(ang), dz = north ? (float) Math.sin(ang) : (float) Math.cos(ang);
            float nx = -dz * 0.04f, nz = dx * 0.04f, len = 0.88f;
            float y0 = w[2] * CameraRig.LEVEL_HEIGHT + 0.01f, y1 = y0 + CameraRig.LEVEL_HEIGHT * 0.8f;
            float[] a0 = {hx + nx, y0, hz + nz}, b0 = {hx + dx * len + nx, y0, hz + dz * len + nz}, a1 = {hx - nx, y0, hz - nz}, b1 = {hx + dx * len - nx, y0, hz + dz * len - nz};
            float[] a0t = {a0[0], y1, a0[2]}, b0t = {b0[0], y1, b0[2]}, a1t = {a1[0], y1, a1[2]}, b1t = {b1[0], y1, b1[2]};
            float r = w[7] * light, g = w[8] * light, b = w[9] * light;
            n = face(v, n, a0, b0, b0t, a0t, r, g, b, 1f);
            n = face(v, n, a1, b1, b1t, a1t, r, g, b, 0.88f);
            n = face(v, n, b0, b1, b1t, b0t, r, g, b, 0.72f);
            n = face(v, n, a0, a1, a1t, a0t, r, g, b, 0.72f);
            n = face(v, n, a0t, b0t, b1t, a1t, r, g, b, 0.8f);
        }
        if (n > 0) people.drawLines(java.util.Arrays.copyOf(v, n));
    }
    static void toggleSwitch(int[] sw) {
        boolean on = map.toggleRoomLight(sw[0], sw[1], level);
        Sound.play("lightswitch", 0.6f);
        if (on && !Living.poweredAt(sw[0] + 0.5f, sw[1] + 0.5f)) menu.toast("Click. Nothing: the power's off.");
        builtLit = -1f;
    }
    /** Someone walking a route opens a closed door between a tile and its neighbour (unless it's locked or barricaded). */
    static void openDoorFor(String k, int x, int y, int z, int dx, int dy) {
        if (map.lockedDoors.contains(k) || map.barricades.containsKey(k) || map.brokenDoors.contains(k) || map.openDoors.contains(k)) return;
        int tx = dx == 1 || dy == 1 ? x + dx : x, ty = dx == 1 || dy == 1 ? y + dy : y;
        boolean north = dy != 0;
        map.openDoors.add(k);
        map.spreadDoor(tx, ty, z, north, true);
        swingDoor(tx, ty, z, north, true, -1f);
        Sound.at("dooropen", tx + 0.5f, ty + 0.5f, 0.6f, 20f);
        builtLit = -1f;
    }
    static void toggleDoor(int[] d) {
        String k = RiverMap.doorKey(d[0], d[1], level, d[2] == 1);
        if (map.barricades.containsKey(k)) { menu.toast("It's barricaded. Shift+X takes a plank off."); return; }
        if (map.brokenDoors.contains(k)) { menu.toast("This door is broken."); return; }
        if (map.lockedDoors.contains(k) && !map.openDoors.contains(k)) { menu.toast("It's locked."); Sound.play("doorlocked", 0.6f); return; }
        boolean nowOpen = !map.openDoors.remove(k);
        if (nowOpen) map.openDoors.add(k);
        map.spreadDoor(d[0], d[1], level, d[2] == 1, nowOpen);
        swingDoor(d[0], d[1], level, d[2] == 1, nowOpen, -1f);
        Sound.play(nowOpen ? "dooropen" : "doorclose", 0.7f);
        makeNoise(px, pz, 7f);
        builtLit = -1f;
    }

    /** Shows one line of progress while something slow happens. */
    static void splash(String msg) {
        if (menu != null) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glViewport(0, 0, RW, RH);
            begin2D();
            quad(0, 0, W, H, 0.05f, 0.05f, 0.06f, 1f);
            GameMenu.Screen was = menu.screen;
            menu.screen = GameMenu.Screen.LOADING;
            menu.message = msg;
            menu.frame(-1, -1, false, 0f);
            menu.screen = was;
            end2D();
        } else {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glClearColor(0.05f, 0.05f, 0.06f, 1f);
            glClear(GL_COLOR_BUFFER_BIT);
        }
        glfwSwapBuffers(window);
        glfwPollEvents();
    }

    static void realClick(java.awt.Robot robot, long win, int[] wx, int[] wy, int x, int y, boolean right) throws Exception {
        glfwGetWindowPos(win, wx, wy);
        robot.mouseMove(wx[0] + x, wy[0] + y);
        Thread.sleep(120);
        glfwPollEvents();
        int mask = right ? java.awt.event.InputEvent.BUTTON3_DOWN_MASK : java.awt.event.InputEvent.BUTTON1_DOWN_MASK;
        robot.mousePress(mask);
        Thread.sleep(60);
        robot.mouseRelease(mask);
    }

    static void begin2D() {
        glUseProgram0();
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_TEXTURE_2D);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glMatrixMode(GL_PROJECTION); glPushMatrix(); glLoadIdentity(); glOrtho(0, W, H, 0, -1, 1);
        glMatrixMode(GL_MODELVIEW); glPushMatrix(); glLoadIdentity();
    }
    static void end2D() {
        glMatrixMode(GL_PROJECTION); glPopMatrix();
        glMatrixMode(GL_MODELVIEW); glPopMatrix();
        glColor4f(1, 1, 1, 1);
        glDisable(GL_BLEND);
    }

    /** Puts the player into the world at a point, reading whatever map it needs. */
    static void enterWorld(float x, float z) throws Exception {
        while (building) Thread.sleep(10);
        splash("Reading " + locationName + "...");
        map.loadAround(x, z, 280);
        map.loadOpenDoorArt();
        // a spawn point is inside a house: start on the street nearby when there is one
        PX0 = x; PZ0 = z;
        restart();
        splash("Building the world around you...");
        latest[0] = map.build((int) px, (int) pz, BUILD_R, period == 2 ? 0.1f : 1f, RiverMap.LEVELS - 1);
        builtX = (int) px; builtZ = (int) pz; builtLit = period == 2 ? 0.1f : 1f; topShown = RiverMap.LEVELS - 1;
        inWorld = true;
        turn = 0f; zoom = System.getProperty("cairn.auto") != null ? 0.5f : 1.5f; hurt = 0f; attackTime = -1f;
        menu.screen = null;
    }

    /** How many zombies this world starts with: the menu preset, which the game's sandbox screen (Crossed's
     *  difficulty) sets too. */
    static int spawnCount() {
        int n = GameMenu.zombieCount(menu.sbZombies);
        if (System.getProperty("cairn.spawncheck") != null) System.out.println("CHECK spawn: preset " + menu.sbZombies + " -> " + n + " (sandbox Zombies " + SandboxOpts.get("Zombies") + ")");
        return Math.max(0, Math.min(200, n));
    }

    /** zombieLooks[look] with a mod's weapon on its hand bone, cached per look and item. */
    static final java.util.Map<String, Characters.Look> zArmedLooks = new java.util.HashMap<>();
    static Characters.Look armedZombieLook(int look, String weaponId) {
        String key = look + "|" + weaponId;
        Characters.Look got = zArmedLooks.get(key);
        if (got != null) return got;
        Characters.Look base = zombieLooks[look % zombieLooks.length];
        Inventory.Item it = inv.items.get(weaponId);
        if (it == null || it.weaponSprite.isEmpty()) { zArmedLooks.put(key, base); return base; }
        String[] wm;
        Characters.Mesh mesh;
        int wt;
        try {
            wm = people.weaponModel(it.weaponSprite);
            if (wm == null) { zArmedLooks.put(key, base); return base; }
            mesh = people.modelFile(wm[0]);
            wt = people.texture(wm[1]);
        } catch (Exception e) { zArmedLooks.put(key, base); return base; }
        Characters.Look l = new Characters.Look();
        for (int i = 0; i < base.meshes.size(); i++) {
            l.add(base.meshes.get(i), base.tex.get(i), base.overlay.get(i), base.tints.get(i), base.inflate.get(i), base.attach.get(i));
            Float s = base.attachScale.get(i);
            if (s != null) l.attachScale.put(i, s);
        }
        if (mesh != null && wt != 0) {
            l.add(mesh, wt, false, null, 0f, wm[2]);
            l.attachScale.put(l.meshes.size() - 1, it.ranged ? 2f : 1f);
            if (zArmedLooks.size() < 40) System.out.println("zombie weapon " + weaponId + ": " + wm[0] + " on " + wm[2]);
        } else {
            System.out.println("zombie weapon " + weaponId + " not drawn (mesh " + (mesh != null) + ", texture " + wt + ")");
        }
        zArmedLooks.put(key, l);
        return l;
    }

    /** The swing an armed zombie plays (the game's own clip for what it holds, looped so it keeps attacking). */
    static final java.util.Map<String, Characters.Clip> zAttackClips = new java.util.HashMap<>();
    static Characters.Clip zombieAttackClip(String weaponId) {
        if (weaponId == null) return null;
        if (zAttackClips.containsKey(weaponId)) return zAttackClips.get(weaponId);
        Characters.Clip got = null;
        Inventory.Item it = inv.items.get(weaponId);
        if (it != null && !it.weaponSprite.isEmpty()) {
            Characters.Clip one = swingClip(it, false);
            if (one != null && one.name != null) {
                try { got = people.clip(one.name, true); } catch (Exception e) { got = one; }
                if (got != null) System.out.println("zombie swing " + weaponId + ": " + one.name);
            }
        }
        zAttackClips.put(weaponId, got);
        return got;
    }

    static void startNewGame() throws Exception {
        for (Land.Fire f : Living.burning.values()) land.fires.remove(f);
        Living.burning.clear(); Living.burned.clear(); Living.bookBoost.clear(); Living.booksRead.clear(); Living.gens.clear(); Living.snowCover = 0f; Living.snowDepth = 0f; Living.forceSnow = false;
        GameMenu.Location l = menu.locations.get(menu.location);
        GameMenu.Preset p = menu.presets.get(menu.preset);
        character = menu.name.trim(); professionName = menu.professions.get(menu.profession).name();
        locationName = l.name(); presetIndex = menu.preset;
        int n = spawnCount();
        zs = new float[n][18];
        zombiesOn = n > 0;
        lootFactor = new float[]{0.5f, 1f, 1.8f}[menu.sbLoot]; needsFactor = new float[]{0.6f, 1f, 1.6f}[menu.sbNeeds]; zombieSpeed = new float[]{0.7f, 1f, 1.35f}[menu.sbSpeed];
        health.infectionOn = menu.sbInfection;
        world.reset(menu.sbMonth, 9, menu.sbPower, menu.sbWater);
        powerWas = true; waterWas = true; map.powerOn = true;
        craftNow = null; craftOpen = false; skillsOpen = false; healthOpen = false;
        map.barricades.clear(); map.barricadeDamage.clear();
        skills.reset();
        GameMenu.Profession chosen = menu.professions.get(menu.profession);
        skills.boost(chosen.boosts());
        for (String g : chosen.traits().split(";")) if (!g.isBlank()) skills.traits.add(g.trim());
        for (String g : chosen.recipes().split(";")) if (!g.isBlank()) skills.recipes.add(g.trim());
        for (GameMenu.Trait t : menu.traits) if (menu.picked.contains(t.id())) { skills.traits.add(t.id()); skills.boost(t.boosts()); }
        dayMinutes = menu.sbDay; hour = 9f; dayNumber = 1; hp = 100f; kills = 0; deaths = 0; period = 0; weather = 0;
        inv.reset();
        inv.startOutfit(menu.female, menu.outfit);
        inv.skin = menu.skin; inv.beard = menu.female ? "" : menu.beard; inv.voice = menu.voice;
        level = 0; playerZ = 0f; climbT = -1f; needs.reset(); health.reset(); lastIll = 0; land.reset(); vehicles.reset(); inv.hairStyle = menu.hairStyle; inv.hairColour = menu.hairColour; map.setEdits(""); works.cancel(); looseRounds.clear(); reloadLeft = 0f;
        map.openDoors.clear(); map.brokenDoors.clear(); map.doorDamage.clear();
        map.windowStates.clear(); map.windowDamage.clear();
        int[] sp = l.spawns().get(rnd.nextInt(l.spawns().size()));
        saveFile = menu.saves.resolve(character.replaceAll("[^\\w-]", "_") + "_" + System.currentTimeMillis() + ".properties");
        enterWorld(sp[0] + 0.5f, sp[1] + 0.5f);
        saveGame();
        menu.toast("F1: controls   |   " + Controls.of("map") + ": world map   |   Right mouse: aim");
    }

    static void saveGame() {
        Mods.saving();
        if (!inWorld || saveFile == null) return;
        try {
            java.util.Properties p = new java.util.Properties();
            p.setProperty("character", character); p.setProperty("profession", professionName); p.setProperty("location", locationName);
            p.setProperty("preset", String.valueOf(presetIndex));
            p.setProperty("x", String.valueOf(px)); p.setProperty("z", String.valueOf(pz)); p.setProperty("hp", String.valueOf(hp));
            p.setProperty("kills", String.valueOf(kills)); p.setProperty("deaths", String.valueOf(deaths)); p.setProperty("hour", String.valueOf(hour)); p.setProperty("day", String.valueOf(dayNumber));
            p.setProperty("zombies", String.valueOf(zs.length)); p.setProperty("dayMinutes", String.valueOf(dayMinutes));
            inv.save(p);
            p.setProperty("level", String.valueOf(level));
            p.setProperty("doors.open", String.join(";", map.openDoors));
            p.setProperty("doors.locked", String.join(";", map.lockedDoors));
            { StringBuilder lo = new StringBuilder(); for (long dk : map.darkRooms) lo.append(dk).append(';'); p.setProperty("lights.off", lo.toString()); }
            needs.save(p);
            land.save(p);
            Living.saveFire(p); Living.saveBooks(p); Living.saveGens(p); p.setProperty("snowCover", String.valueOf(Living.snowCover)); p.setProperty("snowDepth", String.valueOf(Living.snowDepth));
            p.setProperty("edits", map.editsText());
            p.setProperty("hair", inv.hairStyle); p.setProperty("hairColour", String.valueOf(inv.hairColour));
            p.setProperty("skin", String.valueOf(inv.skin)); p.setProperty("beard", inv.beard); p.setProperty("voice", inv.voice);
            vehicles.save(p);
            Horses.save(p);
            StringBuilder lsave = new StringBuilder();
            looseRounds.forEach((k, v) -> lsave.append(lsave.length() == 0 ? "" : ";").append(k).append('=').append(v));
            p.setProperty("rounds", lsave.toString());
            world.save(p);
            skills.save(p);
            p.setProperty("sandbox", lootFactor + "," + needsFactor + "," + zombieSpeed + "," + health.infectionOn);
            StringBuilder bsave = new StringBuilder();
            map.barricades.forEach((k, v) -> bsave.append(bsave.length() == 0 ? "" : ";").append(k).append('=').append(v));
            p.setProperty("barricades", bsave.toString());
            health.save(p);
            StringBuilder wsave = new StringBuilder();
            map.windowStates.forEach((k, v) -> wsave.append(wsave.length() == 0 ? "" : ";").append(k).append('=').append(v));
            p.setProperty("windows", wsave.toString());
            p.setProperty("doors.broken", String.join(";", map.brokenDoors));
            Path tmp = saveFile.resolveSibling(saveFile.getFileName() + ".tmp");
            try (var out = Files.newOutputStream(tmp)) { p.store(out, "Cairn360 save"); }
            Files.move(tmp, saveFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            menu.refreshSaves();
        } catch (Exception e) {
            menu.toast("The game couldn't be saved: " + e.getMessage());
        }
    }

    static void loadGame(Path f) throws Exception {
        java.util.Properties p = new java.util.Properties();
        try (var in = Files.newInputStream(f)) { p.load(in); }
        saveFile = f;
        character = p.getProperty("character", "Survivor"); professionName = p.getProperty("profession", ""); locationName = p.getProperty("location", "");
        presetIndex = Integer.parseInt(p.getProperty("preset", "0"));
        hp = Float.parseFloat(p.getProperty("hp", "100")); if (hp <= 0f) hp = 100f;
        kills = Integer.parseInt(p.getProperty("kills", "0")); deaths = Integer.parseInt(p.getProperty("deaths", "0"));
        hour = Float.parseFloat(p.getProperty("hour", "9")); dayNumber = Integer.parseInt(p.getProperty("day", "1")); dayMinutes = Float.parseFloat(p.getProperty("dayMinutes", "120"));
        int n = Integer.parseInt(p.getProperty("zombies", "24"));
        zs = new float[n][18];
        zombiesOn = n > 0;
        period = periodFor(hour); weather = 0;
        inv.load(p);
        powerWas = true; waterWas = true; map.powerOn = true;
        map.openDoors.clear(); map.brokenDoors.clear(); map.doorDamage.clear();
        for (String dk : p.getProperty("doors.open", "").split(";")) if (!dk.isEmpty()) map.openDoors.add(dk);
        map.lockedDoors.clear();
        for (String dk : p.getProperty("doors.locked", "").split(";")) if (!dk.isEmpty()) map.lockedDoors.add(dk);
        map.darkRooms.clear();
        for (String dk : p.getProperty("lights.off", "").split(";")) if (!dk.isEmpty()) try { map.darkRooms.add(Long.parseLong(dk)); } catch (NumberFormatException e) { }
        for (String dk : p.getProperty("doors.broken", "").split(";")) if (!dk.isEmpty()) map.brokenDoors.add(dk);
        level = Integer.parseInt(p.getProperty("level", "0"));
        needs.load(p);
        land.load(p);
        map.setEdits(p.getProperty("edits", ""));
        inv.hairStyle = p.getProperty("hair", ""); inv.hairColour = Integer.parseInt(p.getProperty("hairColour", "1")); inv.lookChanged = true;
        try { inv.skin = Integer.parseInt(p.getProperty("skin", "0")); } catch (NumberFormatException e) { inv.skin = 0; }
        inv.beard = p.getProperty("beard", ""); inv.voice = p.getProperty("voice", "");
        vehicles.load(p);
        Horses.load(p);
        looseRounds.clear();
        for (String rs : p.getProperty("rounds", "").split(";")) { int eq = rs.indexOf('='); if (eq > 0) looseRounds.put(rs.substring(0, eq), Integer.parseInt(rs.substring(eq + 1))); }
        world.load(p);
        skills.load(p);
        Living.loadFire(p); Living.loadBooks(p); Living.loadGens(p); Living.snowCover = Float.parseFloat(p.getProperty("snowCover", "0")); Living.snowDepth = Float.parseFloat(p.getProperty("snowDepth", "0")); Living.seedWinter();
        String[] sbx = p.getProperty("sandbox", "1,1,1,true").split(",");
        lootFactor = Float.parseFloat(sbx[0]); needsFactor = Float.parseFloat(sbx[1]); zombieSpeed = Float.parseFloat(sbx[2]); health.infectionOn = Boolean.parseBoolean(sbx[3]);
        map.barricades.clear(); map.barricadeDamage.clear();
        for (String bs : p.getProperty("barricades", "").split(";")) { int eq = bs.indexOf('='); if (eq > 0) map.barricades.put(bs.substring(0, eq), Integer.parseInt(bs.substring(eq + 1))); }
        health.load(p); lastIll = health.illLevel();
        map.windowStates.clear(); map.windowDamage.clear();
        for (String ws : p.getProperty("windows", "").split(";")) { int eq = ws.indexOf('='); if (eq > 0) map.windowStates.put(ws.substring(0, eq), Integer.parseInt(ws.substring(eq + 1))); }
        float keepHp = hp;
        enterWorld(Float.parseFloat(p.getProperty("x")), Float.parseFloat(p.getProperty("z")));
        hp = keepHp;
    }

    static int periodFor(float h) { return h >= 6f && h < 18f ? 0 : h >= 18f && h < 20.5f ? 1 : 2; }

    static boolean insideBuilding(float x, float z) { return map.inside(x, z); }

    // ---- zombies follow this map to you, through doorways
    static final int FG = 141, FL = 4;
    static final int[][][] dist = new int[FL][FG][FG];
    static int fx0, fz0;
    static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    static float flowAt;
    static int level;           // the floor you're on
    /** The camera mode this frame (for mods: where the player aims). */
    static ViewMode viewNow = ViewMode.THIRD;
    static float playerZ;       // how high you stand, in levels (between floors on stairs)

    /** A map of the way to the player, across floors: zombies follow it through doorways and up stairs. */
    static void flow() {
        for (int[][] l : dist) for (int[] r : l) java.util.Arrays.fill(r, Integer.MAX_VALUE);
        fx0 = (int) Math.floor(px) - FG / 2; fz0 = (int) Math.floor(pz) - FG / 2;
        int[] q = new int[FG * FG * FL];
        int head = 0, tail = 0;
        int startL = Math.min(FL - 1, level);
        q[tail++] = startL * FG * FG + (FG / 2) * FG + FG / 2;
        dist[startL][FG / 2][FG / 2] = 0;
        while (head < tail) {
            int c = q[head++], l = c / (FG * FG), r = c % (FG * FG), z = r / FG, x = r % FG;
            for (int[] d : DIRS) {
                int nx = x + d[0], nz = z + d[1];
                if (nx < 0 || nz < 0 || nx >= FG || nz >= FG) continue;
                for (int nl = Math.max(0, l - 1); nl <= Math.min(FL - 1, l + 1); nl++) {
                    if (dist[nl][nz][nx] != Integer.MAX_VALUE) continue;
                    if (map.canWalk(fx0 + nx, fz0 + nz, nl, -d[0], -d[1]) != l) continue;
                    dist[nl][nz][nx] = dist[l][z][x] + 1;
                    q[tail++] = nl * FG * FG + nz * FG + nx;
                }
            }
        }
    }
    static int distAt(int wx, int wz, int l) {
        int x = wx - fx0, z = wz - fz0;
        return x < 0 || z < 0 || x >= FG || z >= FG || l < 0 || l >= FL ? Integer.MAX_VALUE : dist[l][z][x];
    }

    // ---------------------------------------------------------------- what's happening
    static float px, pz, fx = -0.7f, fz = -0.7f;
    static float hp = 100f, swingCd, hurt;
    static int kills, deaths;
    static boolean zombiesOn = true, flashlight;
    static int period, weather;
    static float turn, zoom = 1.5f;
    static float time;
    static float[][] zs = new float[24][18]; // x, z, speed, hp, flash, look, clip offset, yaw, level, height, attack wait, state (0 wandering, 1 investigating, 2 chasing), target x, target z, time left, groan wait, horde
    static final Random rnd = new Random(36);
    static int target = -1;
    static float fpsShown = 60f;
    static long buildsNext;
    static volatile boolean building;
    static int builtX, builtZ;
    static float builtLit = 1f;
    static Path pendingSave;
    static float autoYaw = 9f;
    static int autoApply;

    static boolean blocked(float x, float z, float r) { return map.blockedAt(x, z, r, level); }

    static boolean crossedDiffApplied;
    /** Crossed's own difficulty, applied the first time the world spawns its zombies: the mod's "canon" preset.
     *  That is what makes them scary: half sprint, half are armed, and they run rather than shamble. */
    static void applyCrossedDifficulty() {
        if (crossedDiffApplied || !Mods.isOn("Crossed")) return;
        crossedDiffApplied = true;
        SandboxOpts.set("ZombieLore.SprinterPercentage", 50.0);
        SandboxOpts.set("ZombieLore.Speed", 4.0);
        SandboxOpts.set("Crossed.ArmedPercent", 50.0);
        SandboxOpts.set("Crossed.scratchPercent", 25.0);
        SandboxOpts.set("Crossed.ArmedLevel", 3.0);
        SandboxOpts.set("Crossed.HuntMultiplier", 1.0);
        System.out.println("Crossed difficulty applied (canon): sprinters 50%, armed 50%, speed 4");
        // its world props: fire LoadChunk for the chunks around the start so CrossedDecor_Spawn places its decor
        int ccx = (int) Math.floor(px / 8), ccz = (int) Math.floor(pz / 8);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) Cairn.fireLoadChunk(ccx + dx, ccz + dz);
        System.out.println("Crossed decor: bodies " + (inv == null ? "?" : inv.corpses.size()) + ", blood splats " + Cairn.bloodSplats());
    }

    static void spawn(float[] q) {
        applyCrossedDifficulty();
        q[16] = rnd.nextInt(4);
        for (int t = 0; t < 200; t++) {
            // they come in groups: each horde keeps to its own side of you
            double a = hordeAngle[(int) q[16]] + (rnd.nextDouble() - 0.5) * (t < 60 ? 0.9 : 6.3);
            float d = 16f + rnd.nextFloat() * 28f;
            q[0] = (float) Math.floor(px + Math.cos(a) * d) + 0.5f;
            q[1] = (float) Math.floor(pz + Math.sin(a) * d) + 0.5f;
            if (!map.blockedAt(q[0], q[1], 0.3f, 0) && distAt((int) Math.floor(q[0]), (int) Math.floor(q[1]), 0) != Integer.MAX_VALUE) break;
        }
        q[2] = (0.75f + rnd.nextFloat() * 0.6f) * zombieSpeed;
        // Crossed's sprinters (ZombieLore.SprinterPercentage): some spawn fast and sprint (getSpeedType()==1)
        if (q[2] > 0f) {
            Object sp = SandboxOpts.get("ZombieLore.SprinterPercentage");
            double pc = sp instanceof Number n ? n.doubleValue() : 0.0;
            String forced = System.getProperty("cairn.sprinterpercent");   // a test override
            if (forced != null) { try { pc = Double.parseDouble(forced); } catch (NumberFormatException ignored) { } }
            if (pc > 0 && rnd.nextInt(100) < pc) { q[2] = Math.max(1.6f, zombieSpeed * 2.1f); Cairn.setZombieSprinter(q, true); }
        }
        q[3] = 1.6f + rnd.nextFloat() * 0.8f;
        q[4] = 0f;
        q[5] = rnd.nextInt(24);
        q[6] = rnd.nextFloat() * 5f;
        q[8] = 0f; q[9] = 0f;
        q[10] = 0f; q[11] = 0f; q[12] = q[0]; q[13] = q[1]; q[14] = 0f; q[15] = rnd.nextFloat() * 8f;
    }

    static void restart() {
        px = PX0; pz = PZ0;
        if (hp <= 0f) hp = 100f;
        // never start inside something solid
        for (int r = 0; r < 12 && map.blockedAt(px, pz, 0.3f, level); r++) for (int k = 0; k < 16; k++) {
            double a = k * Math.PI / 8;
            float x = PX0 + (float) Math.cos(a) * r, z = PZ0 + (float) Math.sin(a) * r;
            if (!map.blockedAt(x, z, 0.3f, level)) { px = x; pz = z; break; }
        }
        playerZ = map.heightAt(px, pz, level);
        flow();
        for (float[] q : zs) if (Npcs.of(q) == null) spawn(q);   // a mod's people stay where they are: the mod moves or removes them
    }

    /** How high a foot is lifted over a kerb or a low box without jumping. */
    static final float STEP_UP = 0.3f;
    static void move(float dx, float dz) {
        // in first person on foot, whatever is lower than your feet doesn't stop you: you hop a fence, climb on a crate
        map.vaultFeet = viewNow == ViewMode.FIRST && vehicles.driving == null && level == 0 ? jumpH + STEP_UP : 0f;
        map.swimOK = vehicles.driving == null && level == 0;
        if (swimming) { dx *= 0.5f; dz *= 0.5f; }          // swimming is slow going
        try { moveInner(dx, dz); } finally { map.vaultFeet = 0f; map.swimOK = false; }
    }

    // ---------------------------------------------------------------- swimming and the rings on the water
    static boolean swimming;
    static float swimDepth, swimTime, rippleWait, swimLastX = Float.NaN, swimLastZ;
    static final java.util.List<float[]> ripples = new java.util.ArrayList<>();      // x, z, age, strength
    static void ripple(float x, float z, float strength) {
        if (ripples.size() >= 12) ripples.remove(0);
        ripples.add(new float[]{x, z, 0f, strength});
    }
    static void updateSwim(float dt) {
        boolean was = swimming;
        swimming = inWorld && vehicles.driving == null && level == 0 && map.waterAt((int) Math.floor(px), (int) Math.floor(pz), 0);
        if (swimming && !was) { ripple(px, pz, 1.0f); Sound.play("waterSplash", 0.7f); }       // in with a splash
        if (!swimming && was) ripple(px, pz, 0.5f);
        swimTime += dt;
        if (swimming) {
            boolean moved = !Float.isNaN(swimLastX) && Math.hypot(px - swimLastX, pz - swimLastZ) > 0.004f;
            rippleWait -= dt;
            if (rippleWait <= 0f) { ripple(px, pz, moved ? 0.4f : 0.15f); rippleWait = moved ? 0.35f : 1.6f; }
        }
        swimLastX = px; swimLastZ = pz;
        // low in the water: head and shoulders out
        swimDepth += ((swimming ? 1.15f : 0f) - swimDepth) * Math.min(1f, dt * 4f);
        for (java.util.Iterator<float[]> it = ripples.iterator(); it.hasNext(); ) { float[] r = it.next(); r[2] += dt; if (r[2] > 4f) it.remove(); }
        float[] out = new float[ripples.size() * 4];
        for (int i = 0; i < ripples.size(); i++) System.arraycopy(ripples.get(i), 0, out, i * 4, 4);
        try { cairn.render.CairnRenderer.ripples = out; } catch (Throwable ignored) { }
    }
    /** How far the swimmer is sunk below the ground line, with a gentle bob. */
    static float swimOffset() { return swimDepth > 0.001f ? -swimDepth + (float) Math.sin(swimTime * 2.1f) * 0.05f * Math.min(1f, swimDepth) : 0f; }
    static void moveInner(float dx, float dz) {
        float[] onto = map.stairAssist(px, pz, level, dx, dz, 0.28f);
        if (onto != null) { px = onto[0]; pz = onto[1]; level = (int) onto[2]; playerZ = map.heightAt(px, pz, level); return; }
        float[] a = map.step(px, pz, level, dx, 0f, 0.28f);
        if (level != 0 || !vehicles.inside(a[0], a[1], 0.25f)) { px = a[0]; pz = a[1]; level = (int) a[2]; }
        a = map.step(px, pz, level, 0f, dz, 0.28f);
        if (level != 0 || !vehicles.inside(a[0], a[1], 0.25f)) { px = a[0]; pz = a[1]; level = (int) a[2]; }
        playerZ = map.heightAt(px, pz, level);
    }

    private static final float[] FEELERS = {0f, 0.55f, -0.55f, 1.1f, -1.1f, 1.7f, -1.7f, 2.4f, -2.4f};
    /** The way to head for a point without walking into what's between: tries the straight line, then wider and wider either side. */
    static float[] steer(float[] q, float gx, float gz, int ql, boolean mapToo) {
        float base = (float) Math.atan2(gx, gz);
        float sign = q[6] % 2f < 1f ? 1f : -1f;      // each keeps to its own side, so a crowd splits round a thing
        for (float a : FEELERS) {
            float ang = base + a * sign, sx = (float) Math.sin(ang), cz = (float) Math.cos(ang);
            boolean ok = true;
            for (float reach : new float[]{0.35f, 0.8f}) {
                float nx = q[0] + sx * reach, nz = q[1] + cz * reach;
                if ((mapToo && map.blockedAt(nx, nz, 0.2f, ql)) || (ql == 0 && vehicles.inside(nx, nz, 0.22f))) { ok = false; break; }
            }
            if (ok) return new float[]{sx, cz};
        }
        float l = Math.max(0.001f, (float) Math.hypot(gx, gz));
        return new float[]{gx / l, gz / l};
    }
    /** Nobody stands inside anybody else, you included. */
    static void separate(float dt) {
        float[][] all = zs;
        if (vehicles.driving == null && !Trailer.on) for (float[] a : all) {
            if ((int) a[8] != level) continue;
            float dx = a[0] - px, dz = a[1] - pz, d = (float) Math.hypot(dx, dz);
            if (d >= 0.46f) continue;
            if (d < 1e-3f) { dx = 0.01f; d = 0.01f; }
            float m = (0.46f - d) / d, ax = a[0] + dx * m, az = a[1] + dz * m;
            if (!map.blockedAt(ax, az, 0.2f, level) && !vehicles.inside(ax, az, 0.2f)) { a[0] = ax; a[1] = az; }
        }
        float room = 0.52f, push = Math.min(1f, dt * 14f);
        for (int i = 0; i < all.length; i++) {
            float[] a = all[i];
            for (int j = i + 1; j < all.length; j++) {
                float[] b = all[j];
                float dx = b[0] - a[0];
                if (dx > room || dx < -room) continue;
                float dz = b[1] - a[1];
                if (dz > room || dz < -room || (int) a[8] != (int) b[8]) continue;
                float d = (float) Math.sqrt(dx * dx + dz * dz);
                if (d >= room) continue;
                if (d < 1e-3f) { dx = (i % 2 == 0 ? 0.01f : -0.01f); dz = 0.01f; d = 0.014f; }
                float m = (room - d) * 0.5f * push / d;
                float ax = a[0] - dx * m, az = a[1] - dz * m, bx = b[0] + dx * m, bz = b[1] + dz * m;
                int la = (int) a[8], lb = (int) b[8];
                if (!map.blockedAt(ax, az, 0.2f, la) && !(la == 0 && vehicles.inside(ax, az, 0.2f))) { a[0] = ax; a[1] = az; }
                if (!map.blockedAt(bx, bz, 0.2f, lb) && !(lb == 0 && vehicles.inside(bx, bz, 0.2f))) { b[0] = bx; b[1] = bz; }
            }
        }
    }
    static void updateZombies(float dt) {
        if (!zombiesOn) return;
        separate(dt);
        flowAt -= dt;
        if (flowAt <= 0f) {
            flowAt = 0.35f; flow();
            float[][] sum = new float[4][3];
            for (float[] q : zs) { int g = (int) q[16] & 3; sum[g][0] += q[0]; sum[g][1] += q[1]; sum[g][2]++; }
            for (int g = 0; g < 4; g++) if (sum[g][2] > 0f) { hordeCentre[g][0] = sum[g][0] / sum[g][2]; hordeCentre[g][1] = sum[g][1] / sum[g][2]; }
        }
        boolean friendsNow = Npcs.anyFriend();
        for (float[] q : zs) {
            q[4] = Math.max(0f, q[4] - dt);
            Cairn.setZombieStateName(q, null);   // set again below when it is clawing at a car
            Cairn.setZombieCollision(q, null);   // set again below when it is stopped against an edge
            float dx = px - q[0], dz = pz - q[1];
            float d = (float) Math.hypot(dx, dz);
            int ql = (int) q[8];
            boolean sameFloor = Math.abs(q[9] - playerZ) < 0.7f;
            boolean clear = sameFloor && ql == level && d < 45f && map.sees(q[0], q[1], px, pz, ql);
            q[10] = Math.max(0f, q[10] - dt);
            // a person a mod made from a zombie body (A-Life, Bandits): no zombie brain, it goes where the mod sends it
            Npcs.Npc npcRow = Npcs.of(q);
            if (npcRow != null && npcRow.passive && q[17] <= 0f) { Npcs.step(q, npcRow, dt); continue; }
            if (ZombieDown.step(q, dt)) continue;     // on the ground: falling, lying or getting up
            if (q[17] > 0f) {      // knocked back on its heels by a hit: shoved away from you, slowing as it catches itself
                float kx = q[0] - px, kz = q[1] - pz, kd = (float) Math.hypot(kx, kz);
                if (kd > 0.05f && kd < 6f) {
                    float ps = 2.6f * Math.min(1f, q[17] / 0.22f) * dt;
                    float tx2 = q[0] + kx / kd * ps, tz2 = q[1] + kz / kd * ps;
                    if (!map.blockedAt(tx2, tz2, 0.28f, (int) q[8])) { q[0] = tx2; q[1] = tz2; }
                }
                q[17] -= dt; continue;
            }
            // your squad: a zombie closer to one of them than to you goes for them
            boolean onFriend = false;
            if ((npcRow == null || !npcRow.passive) && friendsNow) {     // the dead, and hostile people (a mod's robots and raiders)
                float[] f = Npcs.nearestFriend(q, Math.min(d, 16f));
                if (f != null) {
                    float fdx = f[0] - q[0], fdz = f[1] - q[1], fd = (float) Math.hypot(fdx, fdz);
                    if (fd < 0.8f) {
                        q[11] = 2f; q[14] = 6f; q[7] = (float) Math.atan2(fdx, fdz);
                        if (q[10] <= 0f) {
                            q[10] = 1.2f + rnd.nextFloat() * 0.6f;
                            Npcs.Npc fn = Npcs.of(f);
                            if (fn != null) fn.hurt += 5f + rnd.nextFloat() * 9f;
                            if (npcRow != null) { npcRow.clip = rnd.nextBoolean() ? "Bob_AttackBat01_Hit" : "Bob_AttackPunch01_Hit"; npcRow.clipHold = false; npcRow.clipT = 0f; }
                            f[4] = 0.2f;
                            Sound.at(Sound.pick("Thumpdistant0", 4, 1), f[0], f[1], 0.6f, 20f);
                        }
                        continue;
                    }
                    if (map.sees(q[0], q[1], f[0], f[1], ql)) { q[11] = 2f; q[14] = 6f; q[12] = f[0]; q[13] = f[1]; onFriend = true; }
                }
            }
            if (vehicles.driving != null && d < vehicles.driving.kind.halfW + 1.1f && ql == 0) {
                q[11] = 2f; q[14] = 6f;
                Cairn.setZombieStateName(q, "AttackVehicleState");   // Crossed's car assault reads this state
                if (q[10] <= 0f && Math.abs(vehicles.driving.speed) < 2f) {
                    q[10] = 1.2f + rnd.nextFloat() * 0.6f;
                    vehicles.driving.body = Math.max(0f, vehicles.driving.body - 0.8f);
                    Sound.at(Sound.pick("Thumpdistant0", 4, 1), q[0], q[1], 0.8f, 30f);
                }
                if (Math.abs(vehicles.driving.speed) < 2f) continue;
            }
            if (d < 0.75f && clear) {
                q[11] = 2f; q[14] = 6f;
                Cairn.setZombieStateName(q, "AttackState");   // Crossed's execution and hit rules read this
                if (q[10] <= 0f) {
                    q[10] = 1.2f + rnd.nextFloat() * 0.6f;
                    // a hostile person (a mod's robot or raider) hits you: a blow and a swing, never a bite or infection
                    float harm;
                    if (npcRow != null && !npcRow.passive) {
                        harm = (6f + rnd.nextFloat() * 9f) * (1f - inv.protection() * 0.8f);
                        npcRow.clip = rnd.nextBoolean() ? "Bob_AttackBat01_Hit" : "Bob_AttackPunch01_Hit"; npcRow.clipHold = false; npcRow.clipT = 0f;
                    } else harm = health.attacked(rnd, inv.protection());
                    if (harm > 0f) { hp -= harm; hurt = 1f; Sound.any("splat", 2, 1, 0.7f); Mods.playerDamaged(q, harm); Cairn.setPlayerAttacker(q); Cairn.setAttackMiss(q, false); }
                    else { Sound.any("bushes", 3, 1, 0.4f); Cairn.setAttackMiss(q, true); }
                    if (health.said != null) menu.toast(health.said);
                    needs.asleep = false;
                }
                continue;
            }
            if (d > 75f && !Trailer.on && npcRow == null) { spawn(q); continue; }
            // ---- what it knows
            q[14] -= dt;
            q[15] -= dt;
            if (clear && d < sightRange() && (d < 2.5f || (dx * Math.sin(q[7]) + dz * Math.cos(q[7])) / Math.max(0.01f, d) > -0.1f)) { q[11] = 2f; q[14] = 6f; }
            if (q[11] >= 2f && clear && !onFriend) { q[12] = px; q[13] = pz; }
            if (q[11] >= 2f && q[14] <= 0f) { q[11] = 1f; q[14] = 10f; }
            if (q[11] == 1f && q[14] <= 0f) { q[11] = 0f; q[14] = 0f; }
            if (q[15] <= 0f) {
                q[15] = 3f + rnd.nextFloat() * 7f;
                boolean fem = (int) q[5] % zombieLooks.length >= 2;
                Sound.at(fem ? Sound.pick("PZ_Female_zombie_0", 9, 1) : Sound.pick("PZ_MaleZombie_0", 8, 1), q[0], q[1], q[11] >= 2f ? 0.75f : 0.45f, 26f);
                // its moans bring the others
                if (q[11] >= 2f) for (float[] o : zs) if (o != q && o[11] < 1f && Math.hypot(o[0] - q[0], o[1] - q[1]) < 11f) { o[11] = 1f; o[12] = q[12]; o[13] = q[13]; o[14] = 10f; }
            }
            int state = (int) q[11];
            float tx = px, tz = pz;
            int cx = (int) Math.floor(q[0]), cz = (int) Math.floor(q[1]);
            int doorX = 0, doorZ = 0;
            if (state < 2) {
                if (state == 0 && (q[14] <= 0f || Math.hypot(q[12] - q[0], q[13] - q[1]) < 0.8f)) {
                    float[] hc = hordeCentre[(int) q[16] & 3];
                    q[12] = hc[0] + (rnd.nextFloat() - 0.5f) * 16f; q[13] = hc[1] + (rnd.nextFloat() - 0.5f) * 16f;
                    q[14] = 5f + rnd.nextFloat() * 9f;
                }
                if (state == 1 && Math.hypot(q[12] - q[0], q[13] - q[1]) < 0.8f) { q[11] = 0f; q[14] = 2f + rnd.nextFloat() * 4f; continue; }
                tx = q[12]; tz = q[13];
            } else if (d > 1.5f || ql != level || !clear) {
                int best = distAt(cx, cz, ql), bd = -1;
                for (int k = 0; k < 4; k++) {
                    int nl = map.canWalk(cx, cz, ql, DIRS[k][0], DIRS[k][1]);
                    if (nl < 0) continue;
                    int v = distAt(cx + DIRS[k][0], cz + DIRS[k][1], nl);
                    if (v < best) { best = v; bd = k; }
                }
                if (bd >= 0) { tx = cx + DIRS[bd][0] + 0.5f; tz = cz + DIRS[bd][1] + 0.5f; doorX = DIRS[bd][0]; doorZ = DIRS[bd][1]; }
                else if (best == Integer.MAX_VALUE) continue;
            }
            float gx = tx - q[0], gz = tz - q[1], gl = Math.max(0.001f, (float) Math.hypot(gx, gz));
            // the route says where; this goes round what's in the way. Right up against a door or window it keeps coming: it has to break in
            if (q[2] > 0f) {
                boolean roam = state < 2 && gl > (state == 1 ? 3f : 0.5f);
                float[] way = steer(q, gx, gz, ql, roam);
                gx = way[0] * gl; gz = way[1] * gl;
            }
            float wantYaw = (float) Math.atan2(gx, gz), turnBy = wantYaw - q[7];
            while (turnBy > Math.PI) turnBy -= (float) (Math.PI * 2);
            while (turnBy < -Math.PI) turnBy += (float) (Math.PI * 2);
            q[7] += turnBy * Math.min(1f, dt * 9f);
            float st = q[2] * (state == 0 ? 0.35f : state == 1 ? 0.8f : 1f) * dt / gl;
            float ox = q[0], oz = q[1];
            float[] m = map.step(q[0], q[1], ql, gx * st, 0f, 0.22f);
            m = map.step(m[0], m[1], (int) m[2], 0f, gz * st, 0.22f);
            q[0] = m[0]; q[1] = m[1]; q[8] = m[2];
            q[9] = map.heightAt(q[0], q[1], (int) q[8]);
            // stopped at a closed door: it takes a beating until it gives
            if (Math.abs(q[0] - ox) + Math.abs(q[1] - oz) < 1e-3f) {
                if (state == 0) { q[14] = 0f; continue; }     // nothing to get to: it just turns away
                // a window in the way: smash it, then climb in
                int wdx = doorX, wdz = doorZ;
                if (wdx == 0 && wdz == 0) { if (Math.abs(gx) > Math.abs(gz)) wdx = gx > 0f ? 1 : -1; else wdz = gz > 0f ? 1 : -1; }
                Cairn.setZombieCollision(q, wdx == 1 ? "E" : wdx == -1 ? "W" : wdz == 1 ? "S" : wdz == -1 ? "N" : null);   // Crossed's fence climb reads this
                // a low fence in the way: a hunting zombie vaults it (Crossed's traversal) rather than walking round
                if (state >= 2 && map.hoppableFenceBetween(cx, cz, ql, wdx, wdz) && map.hasFloor(cx + wdx, cz + wdz, ql)) {
                    q[0] = cx + wdx + 0.5f; q[1] = cz + wdz + 0.5f;
                    q[8] = ql; q[9] = map.heightAt(q[0], q[1], ql);
                    continue;
                }
                String bars = map.barricadeBetween(cx, cz, ql, wdx, wdz);
                if (bars != null) {
                    float bd = map.barricadeDamage.merge(bars, dt * 7f, Float::sum);
                    thumpWait -= dt;
                    if (thumpWait <= 0f) { thumpWait = 0.7f; Sound.at(Sound.pick("Thumpdistant0", 4, 1), q[0], q[1], 0.8f, 40f); }
                    if (bd >= 100f) {
                        map.barricadeDamage.remove(bars);
                        int left = map.barricades.getOrDefault(bars, 1) - 1;
                        if (left <= 0) map.barricades.remove(bars); else map.barricades.put(bars, left);
                        builtLit = -1f;
                        Sound.at("crackwood", q[0], q[1], 0.9f, 45f);
                        if (d < 25f) menu.toast("A plank gave way!");
                    }
                    continue;
                }
                int[] wn = map.windowBetween(cx, cz, ql, wdx, wdz);
                if (wn != null) {
                    String wk = RiverMap.windowKey(wn[0], wn[1], ql, wn[2] == 1);
                    String glass = map.windowSprite(wn[0], wn[1], ql, wn[2] == 1);
                    int wst = map.windowStates.getOrDefault(wk, 0);
                    float wd = map.windowDamage.merge(wk, dt * 25f, Float::sum);
                    if (glass != null && wst == 0 && map.windowVariant(glass, 2) != null) {
                        if (wd >= 100f) { map.windowStates.put(wk, 2); map.windowDamage.remove(wk); builtLit = -1f; Sound.at("smashwindow", q[0], q[1], 0.9f, 45f); makeNoise(q[0], q[1], 18f); if (d < 25f) menu.toast("A zombie smashed through a window!"); }
                    } else if (wd >= 30f && map.hasFloor(cx + wdx, cz + wdz, ql)) {
                        map.windowDamage.remove(wk);
                        q[0] = cx + wdx + 0.5f; q[1] = cz + wdz + 0.5f;
                    }
                    continue;
                }
                String door = doorX != 0 || doorZ != 0 ? map.doorBetween(cx, cz, ql, doorX, doorZ) : null;
                // right beside you with a door in the way: it tries the way it's facing
                if (door == null && gx != 0f) door = map.doorBetween(cx, cz, ql, gx > 0f ? 1 : -1, 0);
                if (door == null && gz != 0f) door = map.doorBetween(cx, cz, ql, 0, gz > 0f ? 1 : -1);
                if (door != null) {
                    float dmg = map.doorDamage.merge(door, dt * 9f, Float::sum);
                    thumpWait -= dt;
                    if (thumpWait <= 0f) { thumpWait = 0.7f; Sound.at(Sound.pick("Thumpdistant0", 4, 1), q[0], q[1], 0.8f, 40f); }
                    if (dmg >= 100f) {
                        map.openDoors.add(door); map.brokenDoors.add(door); map.doorDamage.remove(door);
                        builtLit = -1f;
                        Sound.at("breakdoor", q[0], q[1], 0.9f, 50f); makeNoise(q[0], q[1], 22f);
                        if (d < 25f) menu.toast("A zombie broke through a door!");
                    }
                }
            }
        }
    }

    /** The zombie you'd hit now: in reach and, in first person, in front of you. */
    static int findTarget(boolean first) {
        int best = -1; float bd = inv.reach();
        if (!zombiesOn) return -1;
        for (int i = 0; i < zs.length; i++) {
            float dx = zs[i][0] - px, dz = zs[i][1] - pz;
            float d = (float) Math.hypot(dx, dz);
            if (d >= bd || d < 1e-3f || Math.abs(zs[i][9] - playerZ) > 0.8f) continue;
            Npcs.Npc fr = Npcs.of(zs[i]);
            if (fr != null && (fr.friend || fr.noHit)) continue;     // your own people, and those a mod keeps out of fights (traders)
            if ((dx * fx + dz * fz) / d < (first ? 0.55f : 0.0f)) continue;
            best = i; bd = d;
        }
        return best;
    }

    /** The ground point under a screen position (x, z), or null before the first frame. */
    static float[] groundUnder(double sx, double sy) {
        if (ModelPass.view == null || ModelPass.proj == null) return null;
        org.joml.Matrix4f un = new org.joml.Matrix4f(ModelPass.proj).mul(ModelPass.view).invert();
        org.joml.Vector3f a0 = un.transformProject(new org.joml.Vector3f((float) (sx / W * 2 - 1), (float) (1 - sy / H * 2), -1f));
        org.joml.Vector3f a1 = un.transformProject(new org.joml.Vector3f((float) (sx / W * 2 - 1), (float) (1 - sy / H * 2), 1f));
        float planeY = playerZ * CameraRig.LEVEL_HEIGHT + groundHere();
        if (Math.abs(a1.y - a0.y) < 1e-4f) return null;
        float tt = (planeY - a0.y) / (a1.y - a0.y);
        if (tt < 0f) return null;   // looking up: the ray never meets the ground
        return new float[]{a0.x + (a1.x - a0.x) * tt, a0.z + (a1.z - a0.z) * tt};
    }

    static final java.util.Map<String, Characters.Clip> swingClips = new java.util.HashMap<>();
    static Characters.Clip bobClip(String name) {
        return swingClips.computeIfAbsent(name, k -> { try { return people.clip("anims_X/Bob/" + k + ".x", false); } catch (Exception e) { System.out.println("attack clip " + k + ": " + e); return null; } });
    }
    /** The game's attack animation for this weapon, by its SwingAnim and hands (or its floor attack / stomp on one that's down). */
    static Characters.Clip swingClip(Inventory.Item w, boolean onFloor) {
        String s = w == null ? "" : w.swingAnim.toLowerCase(java.util.Locale.ROOT);
        boolean two = w != null && twoHanded(w);
        int n2 = 1 + rnd.nextInt(2), n3 = 1 + rnd.nextInt(3);
        String name;
        if (onFloor) name = switch (s) {
            case "heavy" -> "Bob_AttackFloor2H_Heavy";
            case "bat" -> two ? "Bob_AttackFloorBat" : "Bob_AttackFloor1Hand";
            case "stab" -> "Bob_AttackFloorStab";
            case "spear" -> "Bob_AttackFloorSpear";
            case "handgun" -> "Bob_AttackFloorHandgun";
            case "rifle" -> "Bob_AttackFloorRifle";
            default -> "Bob_AttackFloorStamp";
        };
        else name = switch (s) {
            case "heavy" -> "Bob_Attack2H_Heavy0" + n2 + "_Hit";
            case "bat" -> two ? "Bob_AttackBat0" + n3 + "_Hit" : "Bob_Attack1Hand0" + n3 + "_Hit";
            case "stab" -> "Bob_AttackKnife01_Hit";
            case "spear" -> "Bob_AttackSpear0" + n2 + "_Hit";
            case "handgun" -> "Bob_AttackPistolWhip0" + n2;
            case "rifle" -> "Bob_AttackRifleButt0" + n2 + "_Hit";
            default -> w == null ? "Bob_AttackPunch0" + n3 + "_Hit" : "Bob_AttackBat";
        };
        Characters.Clip c = bobClip(name);
        return c != null ? c : bobClip("Bob_AttackBat");
    }

    static void swing() {
        if (needs.asleep || vehicles.driving != null) return;
        if (inv.equipped != null && inv.equipped.item.ranged) { shoot(aimFirst); return; }
        if (swingCd > 0f) return;
        String wsk = inv.equipped == null ? "" : Skills.weaponSkill(inv.equipped.item.categories);
        swingCd = inv.swingSeconds() * needs.swingFactor() * skills.swing(wsk);
        attackTime = 0f;
        boolean onFloor = target >= 0 && target < zs.length && ZombieDown.lying(zs[target]);
        Characters.Clip sc = swingClip(inv.equipped == null ? null : inv.equipped.item, onFloor);
        if (sc != null) cAttack = sc;
        Mods.weaponSwing(inv.equipped == null ? null : inv.equipped.item.id);   // mods hear the swing (Zomboid's OnWeaponSwing)
        float heft = inv.equipped == null ? 0f : inv.equipped.item.weight;
        SwingFeel.swung(wsk, heft, false);
        Sound.play("batSwing", inv.equipped == null ? 0.25f : 0.5f, 0f, 0.95f + rnd.nextFloat() * 0.1f);
        makeNoise(px, pz, 8f);
        if (target < 0) {
            Animals.Animal an = Animals.inFront(1.6f);
            if (an != null) { SwingFeel.landed(wsk, heft, false, false); Animals.hit(an, inv.damage() * skills.hit(wsk) * Mods.playerDamage); if (!wsk.isEmpty()) gain(wsk, 2f); inv.wearWeapon(); }
            return;
        }
        float[] q = zs[target];
        // a blow to one on the ground lands on its head: harder, as the game's floor attacks and stomps are
        float dmg = inv.damage() * needs.hitFactor() * health.hitFactor() * skills.hit(wsk) * Mods.playerDamage / Mods.zombieToughness * (onFloor ? 1.6f : 1f);
        q[3] -= dmg;
        Mods.weaponHitCharacter(q, inv.equipped == null ? null : inv.equipped.item.id, dmg);   // Zomboid's OnWeaponHitCharacter / OnHitZombie
        gain("Strength", 0.5f);
        if (!wsk.isEmpty()) gain(wsk, 3f);
        Sound.play("bathit", 0.75f, 0f, 0.92f + rnd.nextFloat() * 0.16f);
        q[11] = 2f; q[14] = 6f;
        makeNoise(q[0], q[1], 12f);
        inv.wearWeapon();
        q[4] = 0.16f;
        float dx = q[0] - px, dz = q[1] - pz, d = Math.max(0.01f, (float) Math.hypot(dx, dz));
        if (onFloor) ZombieDown.hitWhileDown(q);
        else {
            if (!map.blockedAt(q[0] + dx / d * 0.5f, q[1] + dz / d * 0.5f, 0.28f, (int) q[8])) { q[0] += dx / d * 0.5f; q[1] += dz / d * 0.5f; }
            // knocked off its feet: from behind it pitches forward onto its front, else it staggers back onto its back
            boolean behind = (Math.sin(q[7]) * -dx + Math.cos(q[7]) * -dz) < 0;
            if (q[3] > 0f && !ZombieDown.down(q) && rnd.nextFloat() < ZombieDown.knockChance(inv.equipped == null ? null : inv.equipped.item, behind)) ZombieDown.knock(q, behind);
        }
        SwingFeel.landed(wsk, heft, false, q[3] <= 0f);
        if (q[3] <= 0f) killZombie(q);
    }

    // ---------------------------------------------------------------- settings, read live
    static Path realHome;
    static long seenSettings, seenIni;
    static long nextPoll;
    static final java.util.Set<String> applied = new java.util.HashSet<>();

    /** The view a world starts in: first person in Viewpoint style, else the overview (or iso in the vanilla look). */
    static ViewMode startView() { return VpStyle.ON ? ViewMode.FIRST : map.vanillaLook ? ViewMode.ISO : ViewMode.OVERVIEW; }
    static void put(String k, String v) {
        if (VpStyle.owns(k)) return;    // Viewpoint style keeps its own look, mouse and field of view
        if (!v.equals(CairnSettings.get(k, null))) CairnSettings.set(k, v);
    }

    static boolean pollSettings() {
        long now = System.currentTimeMillis();
        if (now < nextPoll) return false;
        nextPoll = now + 400;
        try {
            Path a = realHome.resolve("cairn/settings.properties"), b = realHome.resolve("Lua/ModOptions.ini");
            long ta = Files.isRegularFile(a) ? Files.getLastModifiedTime(a).toMillis() : 0;
            long tb = Files.isRegularFile(b) ? Files.getLastModifiedTime(b).toMillis() : 0;
            if (ta == seenSettings && tb == seenIni) return false;
            seenSettings = ta; seenIni = tb;
            java.util.Set<String> now2 = new java.util.HashSet<>();
            if (ta != 0) {
                Properties p = new Properties();
                try (var in = Files.newInputStream(a)) { p.load(in); }
                for (String k : p.stringPropertyNames()) { put(k, p.getProperty(k).trim()); now2.add(k); }
            }
            if (tb != 0) {
                for (String line : Files.readAllLines(b, java.nio.charset.StandardCharsets.UTF_8)) {
                    String[] c = line.split("\\|", 4);
                    if (c.length < 4 || !c[1].equals("Cairn3D")) continue;
                    if (c[0].equals("combobox")) {
                        if (c[2].equals("gfxQuality")) {
                            String[] q = {"low", "medium", "high", "ultra"};
                            int i = (int) Float.parseFloat(c[3]);
                            if (i >= 1 && i <= 4) put("gfxQuality", q[i - 1]);
                        }
                        continue;
                    }
                    put(c[2], c[3].trim());
                    now2.add(c[2]);
                }
            }
            // a setting taken out of the file goes back to its default here too
            for (String k : applied) if (!now2.contains(k)) CairnSettings.set(k, "");
            applied.clear();
            applied.addAll(now2);
            return true;
        } catch (Exception e) {
            System.out.println("settings not read: " + e);
            return false;
        }
    }

    // Same rules as the game's CairnHost.quality(), minus Auto tune (no game to measure here)
    static void quality(FrameSnapshot s) {
        int q = switch (CairnSettings.get("gfxQuality", "high")) { case "low" -> 0; case "medium" -> 1; case "ultra" -> 3; default -> 2; };
        s.temporalUpscale = CairnSettings.flag("temporalUpscale", false);
        s.dlssMode = 1;
        s.renderScale = CairnSettings.number("renderScalePct", 100f, 50f, 100f) / 100f;
        boolean shadows = CairnSettings.flag("shadows", true);
        s.shadowSize = shadows ? new int[]{0, 1024, 2048, 4096}[q] : 0;
        s.shadowTaps = new int[]{4, 8, 12, 16}[q];
        s.shadowRange = new float[]{20f, 26f, 34f, 44f}[q];
        s.shadowSoftness = new float[]{1.2f, 1.4f, 1.6f, 2.0f}[q];
        s.contactShadows = shadows;
        s.aoLevel = CairnSettings.flag("ambientOcclusion", true) ? new int[]{0, 1, 1, 2}[q] : 0;
        // that pass relights the world after people are drawn, which paints the ground over them at night
        if (CairnSettings.flag("deferredLamps", true)) CairnSettings.set("deferredLamps", "false");
        s.msaa = CairnSettings.flag("antiAliasing", true) ? new int[]{2, 4, 4, 8}[q] : 0;
        s.alphaToCoverage = s.msaa > 0;
        s.anisotropy = new float[]{2f, 4f, 8f, 16f}[q];
        s.grading = CairnSettings.flag("cinematicColor", true);
        s.lampLimit = CairnSettings.flag("nightLights", true) ? new int[]{8, 16, 24, 32}[q] : 0;
        s.surfaceDetail = CairnSettings.flag("surfaceDetail", true) && q >= 1;
        s.footprintFilter = CairnSettings.flag("textureFilter", true);
        s.smoothTextures = CairnSettings.flag("smoothMips", false);
        s.frustumCulling = CairnSettings.flag("chunkCulling", true);
        s.fastDraw = CairnSettings.flag("fastDraw", true);
        s.weatherFx = CairnSettings.flag("weather3d", true);
        s.particleBudget = (int) CairnSettings.number("rainParticles", new float[]{1500f, 3000f, 5000f, 8000f}[q], 0f, 8000f);
        s.lightCones = CairnSettings.flag("lightCones", true);
        s.compass = CairnSettings.flag("compass", true);
        s.compassCorner = "left".equals(CairnSettings.get("compassCorner", "right")) ? 1 : 0;
        s.compassScale = CairnSettings.number("compassSize", 1f, 0.5f, 2f);
        int mask = 0;
        for (int i = 0; i < ExtraFx.NAMES.length; i++) if (CairnSettings.flag(ExtraFx.NAMES[i], false)) mask |= 1 << i;
        s.fxMask = mask;
        s.fxHealth = Math.max(0f, hp / 100f);
        float near = 0f;
        for (float[] q2 : zs) near = Math.max(near, 1f - (float) Math.hypot(q2[0] - px, q2[1] - pz) / 8f);
        s.fxDanger = zombiesOn ? Math.max(0f, near) : 0f;
    }

    static int roomReport;
    static void draw(StaticBatch world, CameraState from, CameraState to, float blend, boolean first) {
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glViewport(0, 0, RW, RH);
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glUseProgram0();
        glBindVertexArray(0);

        FrameSnapshot s = new FrameSnapshot();
        s.camFrom = from; s.camTo = to; s.camBlend = blend;
        s.statics = world;
        s.hiddenGroups = RoomSight.hidden(world, to, blend, px, pz);
        if (System.getProperty("cairn.far") != null && (++roomReport % 300) == 0) System.out.printf("CHECK rooms left out %d of %d%n", RoomSight.lastHidden, RoomSight.lastGroups);
        s.time = time;
        s.viewRadius = 60;
        s.fogStart = 48; s.fogEnd = 74;
        s.cloudCover = 0.35f; s.windSpeed = 0.25f;
        s.mouseLook = first && blend >= 1f && !Trailer.on;
        if (director) { s.mouseLook = false; s.compass = false; s.photo = true; }
        s.crosshair = !director && s.mouseLook && CairnSettings.flag("crosshair", true) && !(inv != null && inv.equipped != null && inv.equipped.item.ranged);
        quality(s);
        switch (period) {
            case 0 -> { sun(s, -0.7f, 0.5f, 0.45f); s.daylight = 1f; s.sky[0] = 0.32f; s.sky[1] = 0.46f; s.sky[2] = 0.72f; s.hour = 13f;
                { String sk = weather > 1 ? "skybox_storm.png" : weather > 0 ? "skybox_overcast.png" : "skybox_clear.png";
                  s.skybox = SeasonPacks.sky(sk, mod.resolve("media/cairn/sky/" + sk).toString()); } }
            case 1 -> { sun(s, -0.8f, 0.17f, 0.55f); s.daylight = 0.55f; s.sky[0] = 0.62f; s.sky[1] = 0.42f; s.sky[2] = 0.36f; s.hour = 19f;
                s.skybox = SeasonPacks.sky("skybox_golden_hour.png", mod.resolve("media/cairn/sky/skybox_golden_hour.png").toString()); s.skyBrightness = 0.9f; }
            default -> { sun(s, 0.3f, 0.08f, 0.35f); s.daylight = 0.03f; s.sky[0] = 0.006f; s.sky[1] = 0.008f; s.sky[2] = 0.016f; s.hour = 23f; s.skyBrightness = 0.1f; }
        }
        s.skybox = Skies.smooth(s.skybox);
        s.snowCover = Living.snowCover;
        if (weather > 0) {
            s.rain = weather == 1 ? 0.6f : 1f; s.wetness = 0.9f;
            if (Living.snowing()) { s.snow = s.rain; s.rain = 0f; s.wetness = 0.3f; }
            s.weatherX = px; s.weatherY = 0f; s.weatherZ = pz;
            s.cloudCover = 0.85f; s.windSpeed = weather == 1 ? 0.4f : 0.9f;
            s.fogStart = 24; s.fogEnd = 66;
            if (period != 2) { s.sky[0] = 0.3f; s.sky[1] = 0.33f; s.sky[2] = 0.38f; s.daylight *= 0.65f; }
        }
        if (flashlight) {
            float ey = first ? 1.5f : 1.3f;
            s.addSpot(px, ey + playerZ * CameraRig.LEVEL_HEIGHT, pz, 15f, fx, first ? (float) Math.tan(MouseLook.pitch()) : -0.12f, fz, 0.9f, 1f, 0.95f, 0.82f, 0.965f);
        }

        if (inWorld) WorldFx.addLights(s, px, pz);   // mods' lamps (the game's IsoLightSource)
        float light = period == 2 ? 0.35f : 1f;
        ActorList a = s.actors;
        if (!hasPeople && inWorld) {
            int self = a.add(ActorList.CHARACTER, px, 0, pz, (float) Math.atan2(fx, fz), 0.26f, 1.76f, 0.16f, 0.2f, 0.38f, 0.75f, light, light, light);
            a.self = first ? self : -1;
            if (zombiesOn) for (float[] q : zs) {
                boolean red = q[4] > 0f;
                a.add(ActorList.CHARACTER, q[0], 0, q[1], q[7], 0.26f, 1.72f, 0.16f, red ? 0.85f : 0.33f, red ? 0.12f : 0.44f, red ? 0.1f : 0.26f, light, light, light);
            }
        }
        // (no outline on the zombie you'd hit: the player asked for it gone on 2026-11-10)
        if (inWorld && inv.nearestTile != null && !inv.open && CairnSettings.flag("outlines3d", true)) {
            float tx = inv.nearestTile[0], tz = inv.nearestTile[1];
            float by = level * CameraRig.LEVEL_HEIGHT;
            float[] b = {tx + 0.15f, by + 0.06f, tz + 0.15f, tx + 0.85f, by + 1.9f, tz + 0.85f, 0.95f, 0.6f, 0.37f};
            System.arraycopy(b, 0, s.outlineBoxes, 0, 9);
            s.outlineCount = 1;
        }
        if (works.active() && inWorld) {
            int[] at = works.tile();
            float by = at[2] * CameraRig.LEVEL_HEIGHT;
            float gy = by + 0.05f, x0 = at[0] + 0.03f, x1 = at[0] + 0.97f, z0 = at[1] + 0.03f, z1 = at[1] + 0.97f;
            float[][] sq = {{x0, z0, x1, z0}, {x1, z0, x1, z1}, {x1, z1, x0, z1}, {x0, z1, x0, z0}};
            for (float[] e : sq) fxLines.add(new float[]{e[0], gy, e[1], e[2], gy, e[3], 0.35f, 1f, 0.45f, 0.03f, 0.03f});
        }
        if (og) { s.shadowSize = 0; s.contactShadows = false; s.aoLevel = 0; s.grading = false; s.extras = false; }
        if (land != null) for (Land.Fire f : land.fires) if (Math.hypot(f.x - px, f.z - pz) < 40f) {
            float flick = 2.6f + (float) Math.sin(time * 19f) * 0.2f + (float) Math.sin(time * 7f) * 0.25f;
            s.addSpot(f.x, f.level * CameraRig.LEVEL_HEIGHT + 1.1f, f.z, 10f, 0f, -1f, 0f, -1f, flick, flick * 0.56f, flick * 0.2f, -0.9f);
        }
        if (gunFlash > 0f) s.addSpot(px + fx * 0.6f, playerZ * CameraRig.LEVEL_HEIGHT + 1.3f, pz + fz * 0.6f, 12f, fx, 0f, fz, -1f, 1.6f, 1.31f, 0.8f, -0.9f);
        s.outdoors = !map.inside(px, pz, level);
        s.vanilla = inWorld && map.vanillaLook || !inWorld && map.vanillaLook;
        s.gameModels = hasPeople;
        if (Trailer.on) { s.compass = false; s.crosshair = false; s.viewRadius = 110; s.fogStart = 80; s.fogEnd = 150; }
        else {
            s.viewRadius = Math.max(60, BUILD_R + 4);
            if (Ground.on() && farOn() && s.camTo != null && !s.camTo.ortho()) { s.viewRadius = BUILD_R + 4000; s.fogStart = BUILD_R + (weather > 0 ? 60 : 900); s.fogEnd = BUILD_R + (weather > 0 ? 500 : 4000); }   // the hills with the far world: towns and forests out over them
            else if (farOn() && far.ready() && s.camTo != null && !s.camTo.ortho()) { s.fogStart = 1e6f; s.fogEnd = 2e6f; }
            else if (Ground.on() && s.camTo != null && !s.camTo.ortho()) { s.viewRadius = BUILD_R + 2400; s.fogStart = BUILD_R + (weather > 0 ? 40 : 300); s.fogEnd = BUILD_R + (weather > 0 ? 400 : 2300); }     // the Hills mod's far ground
            else if (weather == 0) { s.fogStart = BUILD_R * 0.86f; s.fogEnd = BUILD_R * 1.32f; }
        }
        if (renderer.begin(s)) {
            if (farOn() && s.camTo != null && !s.camTo.ortho() && s.camBlend >= 1f) far.draw(s, 0.6f + BUILD_R / 140f, weather > 0 ? 7f : 1f);
            if (hasPeople) drawPeople(s, first);
            renderer.end(s);
        }

        glBindFramebuffer(GL_READ_FRAMEBUFFER, gameFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        glBlitFramebuffer(0, 0, RW, RH, 0, 0, RW, RH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
    }

    static boolean moving, running;
    static int topShown = RiverMap.LEVELS - 1;

    static void drawPeople(FrameSnapshot s, boolean first) {
        boolean showPlayer = inWorld;
        float amb = period == 2 ? 0.30f : period == 1 ? 0.62f : 0.82f;
        float ar = amb, ag = amb * (period == 2 ? 1.0f : 0.97f), ab = amb * (period == 1 ? 0.8f : 0.95f);
        if (weather > 0 && period != 2) { ar *= 0.72f; ag *= 0.74f; ab *= 0.78f; }
        if (inv.lookChanged) { try { refreshLook(); } catch (Exception e) { System.out.println("look not built: " + e); } }
        people.beginDraw(s.sunDir[0], s.sunDir[1], s.sunDir[2], ar, ag, ab);
        if (inv.equipped != shownWeapon) { shownWeapon = inv.equipped; try { refreshLook(); } catch (Exception e) { System.out.println("look not built: " + e); } }
        if (testSwing >= 0f) attackTime = testSwing;
        if (showPlayer) {
            try { vehicles.draw(people, director ? builtX : px, director ? builtZ : pz, topShown); } catch (Exception carFail) { System.out.println("car not drawn: " + carFail); }
            drawItems();
        }
        if (first && showPlayer && vehicles.driving == null && Horses.riding == null) {
            drawOwnBody(moving || testMoving ? (running ? cRun : cWalk) : cIdle, clipTime);
        }
        if (!first && showPlayer) {
            boolean attacking = attackTime >= 0f && attackTime < cAttack.seconds();
            boolean gunHeld = inv.equipped != null && inv.equipped.item.ranged;
            boolean rifleHeld = gunHeld && !inv.equipped.item.reloadKind.equals("handgun");
            boolean armed = inv.equipped != null && !inv.equipped.item.weaponSprite.isEmpty();
            Characters.Clip c = attacking ? cAttack : moving ? (running ? (armed ? cRunArmed : cRun) : (armed ? cWalkArmed : cWalk)) : (armed ? cArmsBat : cIdle);
            boolean gunTwo = gunHeld && GunModels.of(people, inv.equipped.item).twoHands;
            if (gunHeld) { c = moving && !running ? (gunTwo ? cWalkRifle : cWalkHand) : moving ? cRunArmed : (gunTwo ? cAimRifle : cAimHand); attacking = false; }
            // in a vehicle: the game's own driving pose (hands on the wheel)
            if (vehicles.driving != null) { c = driveClip(); attacking = false; }
            // a mod's own animation state (riding a skateboard): its clip in place of Cairn's walk, run or idle
            String modAnim = vehicles.driving == null && !attacking ? AnimVars.animFor(moving, running) : null;
            Characters.Clip mc = modClip(modAnim);
            if (mc != null) c = mc;
            // a ride-on thing (the animation is named after what you hold: Bob_Skateboard_Kick, a Skateboard): under your feet
            boolean riding = modAnim != null && inv.equipped != null && modAnim.toLowerCase(java.util.Locale.ROOT).contains(inv.equipped.item.id.substring(inv.equipped.item.id.indexOf('.') + 1).toLowerCase(java.util.Locale.ROOT));
            if (riding != ridingShown) { ridingShown = riding; try { refreshLook(); } catch (Exception e) { System.out.println("look not built: " + e); } }
            float animDt = menu.isOpen() || director ? 0f : lastDt;
            float t = attacking ? attackTime : clipTime;
            boolean scriptedT = attacking;
            // on horseback: the mod's rider clips (getting on, the gait, the turn, a jump, getting off)
            if (Horses.riding != null) {
                String rn = Horses.riderClip(Horses.turnNow);
                Characters.Clip rc = rn == null ? null : modClip(rn, !Horses.riderOnce());
                if (rc != null) { c = rc; attacking = false; if (Horses.riderOnce()) { t = Math.min(Horses.riderTime() * (rc.seconds() / Math.max(0.3f, Horses.riderSecs())), rc.seconds() - 0.01f); scriptedT = true; } else scriptedT = false; }
            }
            if (climbT >= 0f && cClimb != null) { c = cClimb; t = climbT * cClimb.seconds(); scriptedT = true; }
            // sat on a chair, against a wall, on the ground, or an emote: the game's own animation for it
            if (vehicles.driving == null && Poses.clip() != null) { c = Poses.clip(); if (Poses.once()) { t = Poses.moveT; scriptedT = true; } attacking = false; }
            // ground and wall sits, and lying down, put you lower than the clip's own root does: bring the body down to match
            float poseSink = vehicles.driving == null ? Poses.bodySink(animDt) : 0f;
            if (Trailer.on && Trailer.heroClip != null) { c = Trailer.heroClip; if (Trailer.heroT >= 0f) { t = Trailer.heroT; scriptedT = true; } else scriptedT = false; }
            // in a car you sink into the seat; on a mod's vehicle you sit at its seat's height (an e-bike's saddle)
            float sitDown = vehicles.driving == null ? 0f : Vehicles.sitY(vehicles.driving.kind, people, playerLook.meshes.get(0), c, t);
            Characters.Mesh heroBody = playerLook.meshes.get(0);
            Characters.Anim ha = heroAnim;
            Characters.step(ha, c, animDt, footRate(ha, px, pz, animDt, heroBody, c), scriptedT ? 0.12f : 0.2f);
            if (scriptedT) ha.t = t;
            t = ha.t;
            people.use(ha);
            if (vehicles.driving == null && Horses.riding == null && !director && !Trailer.on && !swimming) people.drawGhost(playerLook, c, t, px, playerZ * CameraRig.LEVEL_HEIGHT + jumpH - poseSink + swimOffset(), pz, (float) Math.atan2(fx, fz) + YAW_FIX);
            if (gunHeld && vehicles.driving == null && Horses.riding == null) drawGunThird(c, t, (float) Math.atan2(fx, fz) + YAW_FIX, sitDown);
else if (Horses.riding != null) Horses.drawRider(people, playerLook, heroBody, c, t, (float) Math.atan2(fx, fz) + YAW_FIX);
            else if (vehicles.driving != null && vehicles.driving.kind.seatAdjPitch != 0f) {
                // a seat set to lean you back (the seat studio): turned about your hips, not your feet
                float[] dp = Vehicles.driverPlace(vehicles.driving.kind, people, heroBody, c, t, px, pz, (float) Math.atan2(fx, fz) + YAW_FIX);
                float keepTilt = people.tiltX; people.tiltX = dp[3];
                try { people.draw(playerLook, c, t, dp[0], playerZ * CameraRig.LEVEL_HEIGHT + dp[1], dp[2], (float) Math.atan2(fx, fz) + YAW_FIX, 1f, 1f, 1f); }
                finally { people.tiltX = keepTilt; }
            }
            else people.draw(playerLook, c, t, px, playerZ * CameraRig.LEVEL_HEIGHT + jumpH + sitDown - poseSink + swimOffset(), pz, (float) Math.atan2(fx, fz) + YAW_FIX, 1f, 1f, 1f);
            if (ridingShown) drawRideOn(playerZ * CameraRig.LEVEL_HEIGHT + jumpH, (float) Math.atan2(fx, fz));
            people.use(null);
            ModelPass.recordDrawn(px, pz);
        }
        if (Net.active()) for (Net.Remote r : Net.others.values()) {
            // another player: walking or running by how far they're moving, standing otherwise
            float moved = (float) Math.hypot(r.x - r.shownX, r.z - r.shownZ);
            Characters.Clip rc = moved > 0.9f ? cRun : moved > 0.05f ? cWalk : cIdle;
            if (rc == null) continue;
            Characters.Anim ra = netAnims.computeIfAbsent(r.id, k -> new Characters.Anim());
            Characters.step(ra, rc, lastDt, 1f, 0.2f);
            people.use(ra);
            people.draw(playerLook, rc, ra.t, r.shownX, r.level * CameraRig.LEVEL_HEIGHT, r.shownZ, r.shownYaw + YAW_FIX, 1f, 1f, 1f);
            people.use(null);
        }
        if (zombiesOn) for (float[] q : zs) {
            float d = (float) Math.hypot(q[0] - px, q[1] - pz);
            if (d > 62f || (q[9] > topShown + 0.99f)) continue;
            Cairn.setZombieVarRow(q, "AttackOutcome", null);   // set to success/start/fail below while it swings
            boolean attacking = d < 0.95f && q[11] >= 2f;
            if (!attacking) { Cairn.leaveAttackRange(q); Cairn.setAttackWindup(q, 0f); Cairn.setAttackMiss(q, false); }
            float flash = q[4] > 0f ? 1f : 0f;
            float zDt = menu.isOpen() || director ? 0f : lastDt;
            Npcs.Npc npcDraw = Npcs.of(q);
            if (npcDraw != null && npcDraw.human && Npcs.draw(q, npcDraw, zDt, flash)) { ModelPass.recordDrawn(q[0], q[1]); continue; }
            Characters.Anim za = zAnims.get(q);
            if (za == null) { za = new Characters.Anim(); za.t = q[6]; za.lastX = q[0]; za.lastZ = q[1]; zAnims.put(q, za); }
            int look = (int) q[5];
            boolean female = look % 4 >= 2;
            Characters.Mesh zBody = zombieLooks[look % zombieLooks.length].meshes.get(0);
            // a mod's weapon (Crossed arms its zombies): the base look plus the item on the hand bone
            Characters.Look zLook = zombieLooks[look % zombieLooks.length];
            String zHeld = Cairn.zombieHeldItem(q);
            if (zHeld != null) { zLook = armedZombieLook(look, zHeld); Cairn.setZombieVarRow(q, "Weapon", Cairn.weaponVar(zHeld)); }
            float v = za.speed;
            Characters.Clip c;
            Characters.Clip scripted = Trailer.on ? Trailer.zClip.get(q) : null;
            Object[] downPose = scripted == null ? ZombieDown.pose(q) : null;
            if (downPose != null) {
                Characters.Clip dc = (Characters.Clip) downPose[0];
                float dtm = (Float) downPose[1];
                Characters.step(za, dc, zDt, 1f, 0.12f);
                za.t = dtm;
                people.use(za);
                float lift = people.poseLift(zBody, dc, dtm);
                people.draw(zLook, dc, za.t, q[0], q[9] * CameraRig.LEVEL_HEIGHT - Math.max(0f, lift), q[1], q[7] + YAW_FIX, 1f, 1f - flash * 0.75f, 1f - flash * 0.8f);
                people.use(null);
                ModelPass.recordDrawn(q[0], q[1]);
                continue;
            }
            if (flash > 0f && za.hold <= 0f && scripted == null) { za.hold = 0.55f; za.held = zHits != null && q[17] < 0.3f ? zHits[look % zHits.length] : zStagger; }
            if (za.hold > 0f) za.hold -= zDt;
            if (scripted != null) c = scripted;
            else if (za.hold > 0f && za.held != null) c = za.held;
            else if (attacking) {
                // Crossed's own multi-stage attack: a wind-up pose, then the weapon's swing (AttackOutcome start/success/fail)
                if (Cairn.enterAttackRange(q)) Cairn.setAttackWindup(q, 0.25f);   // first frame in reach: wind up
                float w = Cairn.attackWindup(q);
                if (w > 0f) Cairn.setAttackWindup(q, Math.max(0f, w - zDt));
                Cairn.setZombieVarRow(q, "AttackOutcome", w > 0.02f ? "start" : (Cairn.attackMiss(q) ? "fail" : "success"));
                Cairn.setZombieVarRow(q, "AttackType", "bite");   // the start states key on this
                ZedAnims.State as = ZedAnims.pick("attack", Cairn.zombieVars(q));
                Characters.Clip modSwing = as == null ? null : modClip(as.anim, true);
                Characters.Clip swing = modSwing != null ? modSwing : (zHeld == null ? null : zombieAttackClip(zHeld));
                c = swing != null ? swing : zAttack;
            }
            // a mod's own zombie animation set (Crossed's walk and idle styles) wins when one of its states holds
            else if (v > 2.4f) c = ZedAnims.clip(q, "sprint", zSprints != null ? zSprints[look % zSprints.length] : zWalk);
            else if (v > 0.15f) c = ZedAnims.clip(q, "walktoward", zWalks != null ? zWalks[look % zWalks.length] : zWalk);
            else c = ZedAnims.clip(q, "idle", zIdle != null ? zIdle : zWalk);
            Characters.step(za, c, zDt, footRate(za, q[0], q[1], zDt, zBody, c), 0.24f);
            people.use(za);
            people.draw(zLook, c, za.t, q[0], q[9] * CameraRig.LEVEL_HEIGHT, q[1], q[7] + YAW_FIX, 1f, 1f - flash * 0.75f, 1f - flash * 0.8f);
            people.use(null);
            ModelPass.recordDrawn(q[0], q[1]);
        }
        Animals.draw(amb);
        Horses.draw(amb);
        Places.draw();
        Duel.draw();
        if (zAnims.size() > zs.length * 2 + 40) { java.util.Set<float[]> live = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()); live.addAll(java.util.Arrays.asList(zs)); zAnims.keySet().retainAll(live); }
        if (zFall != null) for (float[] c : inv.corpses) {
            if (Math.hypot(c[0] - px, c[1] - pz) > 62f) continue;
            if (c.length > 4 && c[4] > topShown) continue;
            float[] fall = inv.falling.get(c);
            Characters.Clip dead = fall != null && zDeath != null ? zDeath : zFall;
            float deadT = fall != null ? fall[0] : 1e6f;
            if (fall != null && !menu.isOpen() && !director) { fall[0] += lastDt; if (fall[0] > 6f) { /* stays on its last pose */ } }
            Characters.Look deadLook = zombieLooks[(int) c[3] % zombieLooks.length];
            float deadLift = people.poseLift(deadLook.meshes.get(0), dead, deadT);
            if (System.getProperty("cairn.liftLog") != null && !liftLogged) { liftLogged = true; System.out.printf("CHECK body lift %.2f in %s at %.1f%n", deadLift, dead.name, deadT); }
            people.draw(deadLook, dead, deadT, c[0], (c.length > 4 ? c[4] : 0f) * CameraRig.LEVEL_HEIGHT - Math.max(0f, deadLift), c[1], c[2] + YAW_FIX, 0.8f, 0.78f, 0.78f);
        }
        drawGunFx(lastDt);
        people.drawLines(map.wireVerts);
        if (!og && !map.vanillaLook) people.drawLines(Birds.frame(lastDt, px, pz, period, weather));
        if (galleryOn) drawGallery();
        // ---- glass last, over everything behind it
        java.util.List<int[]> panes = map.glass;
        int nPane = 0;
        if (paneData.length < panes.size() * 18) paneData = new float[panes.size() * 18 + 180];
        float glassLight = period == 2 ? 0.22f : period == 1 ? 0.7f : 1f;
        for (int[] g : panes) {
            if (g[2] > topShown || Math.abs(g[0] - px) > 60f || Math.abs(g[1] - pz) > 60f) continue;
            float base = g[2] * CameraRig.LEVEL_HEIGHT, lo = base + CameraRig.LEVEL_HEIGHT * 0.34f, hi = base + CameraRig.LEVEL_HEIGHT * 0.82f;
            float x0, z0, x1, z1;
            if (g[3] == 1) { x0 = g[0] + 0.14f; x1 = g[0] + 0.86f; z0 = z1 = g[1]; }
            else { z0 = g[1] + 0.14f; z1 = g[1] + 0.86f; x0 = x1 = g[0]; }
            float[] v = {x0, lo, z0, x1, lo, z1, x1, hi, z1, x0, lo, z0, x1, hi, z1, x0, hi, z0};
            System.arraycopy(v, 0, paneData, nPane * 18, 18);
            nPane++;
        }
        drawSwings(lastDt, Math.max(0.3f, glassLight));
        people.drawGlass(paneData, nPane, glassLight);
        people.endDraw();
    }
    static final float YAW_FIX = 0f;

    /** The nearest room to the player, for the scripted check. */
    static void teleportIndoors() {
        for (int r = 1; r < 120; r++) for (int k = 0; k < 8 * r; k++) {
            double a = k * Math.PI * 2 / (8 * r);
            float x = (float) Math.floor(px + Math.cos(a) * r) + 0.5f, z = (float) Math.floor(pz + Math.sin(a) * r) + 0.5f;
            if (map.inside(x, z) && !map.blocked(x, z, 0.3f)) { px = x; pz = z; System.out.printf("indoors at %.0f,%.0f%n", x, z); return; }
        }
    }

    static void quad(float x0, float y0, float x1, float y1, float r, float g, float b, float a) {
        glColor4f(r, g, b, a);
        glBegin(GL_QUADS);
        glVertex2f(x0, y0); glVertex2f(x1, y0); glVertex2f(x1, y1); glVertex2f(x0, y1);
        glEnd();
    }

    // segments of each digit: top, top-left, top-right, middle, low-left, low-right, bottom
    static final int[] SEG = {0b1110111, 0b0010010, 0b1011101, 0b1011011, 0b0111010, 0b1101011, 0b1101111, 0b1010010, 0b1111111, 0b1111011};
    static void number(int n, float x, float y, float s, float r, float g, float b) {
        String t = Integer.toString(Math.max(0, n));
        float w = s * 0.55f, k = s * 0.13f;
        for (int i = 0; i < t.length(); i++) {
            int m = SEG[t.charAt(i) - '0'];
            float X = x + i * (w + k * 2f), mid = y + s / 2f, Y = y + s;
            if ((m & 64) != 0) quad(X, y, X + w, y + k, r, g, b, 1);
            if ((m & 32) != 0) quad(X, y, X + k, mid, r, g, b, 1);
            if ((m & 16) != 0) quad(X + w - k, y, X + w, mid, r, g, b, 1);
            if ((m & 8) != 0) quad(X, mid - k / 2, X + w, mid + k / 2, r, g, b, 1);
            if ((m & 4) != 0) quad(X, mid, X + k, Y, r, g, b, 1);
            if ((m & 2) != 0) quad(X + w - k, mid, X + w, Y, r, g, b, 1);
            if ((m & 1) != 0) quad(X, Y - k, X + w, Y, r, g, b, 1);
        }
    }

    /** The health bar, kills, frame rate, being hurt, and the bat in first person. */
    /** OG mode: the game's own icon bar down the left side, read from its ui/Sidebar pictures. Click an icon to open its panel. */
    static boolean sideHover, sideWas;
    static String sideAction;
    static boolean realGameOn;
    static final java.util.Map<Integer, Characters.Anim> netAnims = new java.util.HashMap<>();
    static boolean takeSide(String what) { if (!what.equals(sideAction)) return false; sideAction = null; return true; }
    static void sidebar() {
        String[][] icons = {{"Inventory", "inv"}, {"Heart", "health"}, {"Carpentry", "craft"}, {"Build", "build"}, {"Furniture", "move"}, {"Search", "land"}, {"Map", "map"}};
        double[] cx = new double[1], cy = new double[1];
        long w = glfwGetCurrentContext();
        cursorAt(w, cx, cy);
        boolean down = glfwGetMouseButton(w, 0) == GLFW_PRESS, click = down && !sideWas;
        sideWas = down;
        sideHover = false;
        float x = 10, y = 96, sz = 52;
        for (String[] ic : icons) {
            boolean lit = switch (ic[1]) { case "inv" -> inv.open; case "health" -> healthOpen; case "craft" -> craftOpen; case "build" -> buildOpen; case "map" -> worldMap.open; default -> false; };
            boolean over = cx[0] >= x && cx[0] < x + sz && cy[0] >= y && cy[0] < y + sz;
            if (over) sideHover = true;
            int tex = 0;
            try { if (people != null) tex = people.texture("../ui/Sidebar/64/" + ic[0] + (lit || over ? "_On_64" : "_Off_64")); } catch (Exception e) { tex = 0; }
            if (tex != 0) image(tex, x, y, x + sz, y + sz, 1f, 1f, 1f, 1f);
            else { quad(x, y, x + sz, y + sz, 0f, 0f, 0f, 0.55f); menu.text(ic[0].substring(0, 3), x + 6, y + 14, 18, false, 0.9f, 0.88f, 0.84f); }
            if (over && click) {
                boolean was = lit;
                if (!ic[1].equals("move") && !ic[1].equals("land")) { inv.open = false; healthOpen = false; craftOpen = false; buildOpen = false; worldMap.open = false; }
                switch (ic[1]) {
                    case "inv" -> inv.open = !was;
                    case "health" -> healthOpen = !was;
                    case "craft" -> craftOpen = !was;
                    case "build" -> buildOpen = !was;
                    case "map" -> worldMap.open = !was;
                    default -> sideAction = ic[1];
                }
            }
            y += sz + 6;
        }
    }

    /** The game's aim circle (tighter as the aim steadies), crosshair, and the target reticle over a zombie you're aimed at. */
    static void reticle(boolean first) {
        float cx = W / 2f, cy = H / 2f;
        if (!first) { double[] mxx = new double[1], myy = new double[1]; cursorAt(glfwGetCurrentContext(), mxx, myy); cx = (float) mxx[0]; cy = (float) myy[0]; }
        boolean ranged = inv.equipped != null && inv.equipped.item.ranged;
        // the iso views: just a small dot where you aim (red over a zombie)
        if (!first && (viewNow == ViewMode.ISO || viewNow == ViewMode.OVERVIEW)) { aimDot(cx, cy, ranged); return; }
        // third person: a thin ring, wider while a shot could stray further, round the same dot
        // (the game's own reticle pictures are soft glows meant to be tinted small; drawn as they are, they blur)
        if (!first) {
            float rr = ranged ? 9f + spreadDegrees() * 4f : 11f;
            ring(cx, cy, rr, 2.6f, 0f, 0f, 0f, 0.45f);
            ring(cx, cy, rr, 1.3f, 1f, 1f, 1f, 0.85f);
            aimDot(cx, cy, ranged);
            return;
        }
        // the circle: 18 pictures from tight (00) to wide (17), by how far a shot could stray now
        int frame = ranged ? Math.max(0, Math.min(17, Math.round(spreadDegrees() / 9f * 17f))) : 8;
        String circle = "media/ui/Reticle/aimCircle" + (frame < 10 ? "0" : "") + frame + ".png";
        int[] cs = Cairn.imageSize(circle);
        if (cs != null) { float w = cs[0], h = cs[1]; Cairn.drawImage(circle, cx - w / 2f, cy - h / 2f, w, h, 1f, 1f, 1f, 0.85f); }
        int[] xs = Cairn.imageSize("media/ui/Reticle/crosshair00.png");
        if (xs != null) Cairn.drawImage("media/ui/Reticle/crosshair00.png", cx - xs[0] / 2f, cy - xs[1] / 2f, xs[0], xs[1], 1f, 1f, 1f, 0.9f);
        // a zombie where you're aiming: the target reticle on it, turning slowly as in the game
        float[] ap = Cairn.aimPoint();
        if (ap == null || zs == null) return;
        float reach = ranged ? 1.0f : 1.6f;
        for (float[] q : zs) {
            if (q == null || q[3] <= 0f || (int) q[8] != level) continue;
            if (Math.hypot(q[0] - ap[0], q[1] - ap[1]) > 0.7f) continue;
            if (!ranged && Math.hypot(q[0] - px, q[1] - pz) > reach) continue;
            float[] sp = Cairn.worldToScreen(q[0], q[1], q[9] + 0.9f / cairn.view.CameraRig.LEVEL_HEIGHT);
            if (sp == null || sp[0] < -1000f) continue;
            int t = (int) ((System.nanoTime() / 120_000_000L) % 7);
            String tr = "media/ui/Reticle/targetReticle0" + t + ".png";
            int[] ts = Cairn.imageSize(tr);
            if (ts != null) Cairn.drawImage(tr, sp[0] - ts[0] / 2f, sp[1] - ts[1] / 2f, ts[0], ts[1], 1f, 0.35f, 0.25f, 0.95f);
            break;
        }
    }
    /** A small round aim dot with a dark rim, so it shows on light and dark ground alike; red when a zombie is there. */
    static void aimDot(float cx, float cy, boolean ranged) {
        boolean onZombie = false;
        float[] ap = Cairn.aimPoint();
        if (ap != null && zs != null) for (float[] q : zs) {
            if (q == null || q[3] <= 0f || (int) q[8] != level) continue;
            if (Math.hypot(q[0] - ap[0], q[1] - ap[1]) > 0.7f) continue;
            if (!ranged && Math.hypot(q[0] - px, q[1] - pz) > 1.6f) continue;
            onZombie = true; break;
        }
        disc(cx, cy, 4.6f, 0f, 0f, 0f, 0.55f);
        if (onZombie) disc(cx, cy, 3.2f, 1f, 0.22f, 0.15f, 1f);
        else disc(cx, cy, 3.2f, 1f, 1f, 1f, 0.95f);
    }
    static void ring(float cx, float cy, float r, float w, float red, float green, float blue, float a) {
        glColor4f(red, green, blue, a);
        glBegin(GL_TRIANGLE_STRIP);
        for (int i = 0; i <= 40; i++) { double an = i * Math.PI * 2 / 40; float c = (float) Math.cos(an), sn = (float) Math.sin(an); glVertex2f(cx + c * (r - w / 2f), cy + sn * (r - w / 2f)); glVertex2f(cx + c * (r + w / 2f), cy + sn * (r + w / 2f)); }
        glEnd();
    }
    static void disc(float cx, float cy, float r, float red, float green, float blue, float a) {
        glColor4f(red, green, blue, a);
        glBegin(GL_TRIANGLE_FAN);
        glVertex2f(cx, cy);
        for (int i = 0; i <= 20; i++) { double an = i * Math.PI * 2 / 20; glVertex2f(cx + (float) Math.cos(an) * r, cy + (float) Math.sin(an) * r); }
        glEnd();
    }
    static void hud(boolean first, float fps) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, RW, RH);
        begin2D();
        if (!Trailer.on) Broadcasts.draw(menu);
        if (!Trailer.on) Duel.hud(menu);
        if (hurt > 0.01f) {
            float e = 90f, a = hurt * 0.55f;
            quad(0, 0, W, e, 0.7f, 0.05f, 0.03f, a); quad(0, H - e, W, H, 0.7f, 0.05f, 0.03f, a);
            quad(0, e, e, H - e, 0.7f, 0.05f, 0.03f, a); quad(W - e, e, W, H - e, 0.7f, 0.05f, 0.03f, a);
        }
        if (Trailer.on) {
            if (Trailer.showMoodles) moodles();
            if (needs.asleep) {
                quad(0, 0, W, H, 0.01f, 0.01f, 0.03f, 0.92f);
                String sl = String.format("Sleeping...  %02d:%02d", (int) hour, (int) ((hour - (int) hour) * 60f));
                menu.text(sl, (W - menu.textWidth(sl, 34, false)) / 2f, H / 2f - 30, 34, false, 0.9f, 0.88f, 0.84f);
            }
            end2D();
            return;
        }
        float bx = 28, by = H - 46, bw = 320, bh = 18, f = Math.max(0f, hp / 100f);
        // a framed bar: dark trough, the fill with a lighter top, quarter marks, and a red pulse when you're badly hurt
        quad(bx - 2, by - 2, bx + bw + 2, by + bh + 2, 0f, 0f, 0f, 0.7f);
        quad(bx, by, bx + bw, by + bh, 0.13f, 0.13f, 0.14f, 0.9f);
        float pulse = f < 0.3f ? 0.75f + 0.25f * (float) Math.sin(clipTime * 6f) : 1f;
        quad(bx, by, bx + bw * f, by + bh, (1f - f * 0.75f) * pulse, (0.25f + f * 0.55f) * pulse, 0.18f, 1f);
        quad(bx, by, bx + bw * f, by + 5, 1f, 1f, 1f, 0.18f);
        for (int qk = 1; qk < 4; qk++) quad(bx + bw * qk / 4f, by, bx + bw * qk / 4f + 1, by + bh, 0f, 0f, 0f, 0.45f);
        quad(bx - 2, by + bh + 1, bx + bw + 2, by + bh + 2, 1f, 1f, 1f, 0.12f);
        int hh = (int) hour, mm = (int) ((hour - hh) * 60f);
        menu.text(String.format("%s  |  %s  %02d:%02d  |  %.0f\u00b0C  |  %d kills", character, world.dateText(dayNumber), hh, mm, world.airTemp(dayNumber, hour, weather), kills), 28, 20, 22, false, 0.95f, 0.93f, 0.9f);
        menu.text(locationName + (professionName.isEmpty() ? "" : "  |  " + professionName), 28, 50, 18, false, 0.8f, 0.78f, 0.74f);
        // ---- how many zombies and enemies are about (a mod can hide it with hudCount=false)
        if (CairnSettings.flag("hudCount", true) && !Trailer.on) {
            int zn = 0;
            for (float[] qq : zs) if (Math.hypot(qq[0] - px, qq[1] - pz) < 45f) zn++;
            String count = "Zombies " + zn + " near  |  " + zs.length + " in all";
            int en = Npcs.enemies();
            if (en > 0) count += "  |  Enemies " + en;
            menu.text(count, 28, H - 100, 16, false, 0.78f, 0.76f, 0.72f);
        }
        menu.text("Health", 28, H - 72, 18, false, 0.9f, 0.88f, 0.84f);
        number(Math.round(fps), W - 96, H - 44, 22, 0.85f, 0.85f, 0.82f);
        if (og && !first) sidebar();
        WorldFx.drawMarkers(px, pz);   // mods' ground markers (the game's WorldMarkers)
        WorldFx.drawBlood(px, pz);     // blood splats a mod has added (the game's addBloodSplat)
        Npcs.drawSpeech(menu.isOpen() ? 0f : lastDt);   // what people said, over their heads
        moodles();
        Mods.drawUi();
        // ---- the game's aiming reticle while right-click is held (its own pictures from media/ui/Reticle)
        // (third person and the iso view; first person keeps Cairn's own crosshair)
        if (aiming && !first && !panel() && !inv.open && vehicles.driving == null) reticle(false);
        // ---- a gun's aim: wider means it can stray further
        if (inv.equipped != null && inv.equipped.item.ranged && !panel() && !inv.open && vehicles.driving == null) {
            float cxs = W / 2f, cys = H / 2f;
            boolean atSights = first && aimZoom > 0.6f;
            if (first && aimZoom > 0.85f && GunModels.of(people, inv.equipped.item).scopeZoom < 1f) {
                // looking through glass: black all round, a thin cross, a little dark at the rim
                float rad = H * 0.46f;
                int seg = 72;
                glColor4f(0f, 0f, 0f, 1f);
                glBegin(GL_TRIANGLE_STRIP);
                for (int i = 0; i <= seg; i++) { double an = i * Math.PI * 2 / seg; float ca = (float) Math.cos(an), sa = (float) Math.sin(an); glVertex2f(cxs + ca * rad, cys + sa * rad); glVertex2f(cxs + ca * W, cys + sa * W); }
                glEnd();
                glBegin(GL_TRIANGLE_STRIP);
                for (int i = 0; i <= seg; i++) { double an = i * Math.PI * 2 / seg; float ca = (float) Math.cos(an), sa = (float) Math.sin(an); glColor4f(0f, 0f, 0f, 0f); glVertex2f(cxs + ca * rad * 0.88f, cys + sa * rad * 0.88f); glColor4f(0f, 0f, 0f, 0.9f); glVertex2f(cxs + ca * rad, cys + sa * rad); }
                glEnd();
                quad(cxs - rad, cys - 0.5f, cxs - 12, cys + 0.5f, 0f, 0f, 0f, 1f); quad(cxs + 12, cys - 0.5f, cxs + rad, cys + 0.5f, 0f, 0f, 0f, 1f);
                quad(cxs - 0.5f, cys - rad, cxs + 0.5f, cys - 12, 0f, 0f, 0f, 1f); quad(cxs - 0.5f, cys + 12, cxs + 0.5f, cys + rad, 0f, 0f, 0f, 1f);
                quad(cxs - rad, cys - 2, cxs - rad * 0.55f, cys + 2, 0f, 0f, 0f, 1f); quad(cxs + rad * 0.55f, cys - 2, cxs + rad, cys + 2, 0f, 0f, 0f, 1f); quad(cxs - 2, cys + rad * 0.55f, cxs + 2, cys + rad, 0f, 0f, 0f, 1f);
                quad(cxs - 1, cys - 1, cxs + 1, cys + 1, 0.9f, 0.1f, 0.05f, 1f);
            }
            if (!first) { double[] mxx = new double[1], myy = new double[1]; cursorAt(glfwGetCurrentContext(), mxx, myy); cxs = (float) mxx[0]; cys = (float) myy[0]; }
            float gap = 5f + spreadDegrees() * (first ? 7f : 5f), len = 11f;
            float r = aiming ? 1f : 0.95f, gg = aiming ? 0.35f : 0.92f, bb = aiming ? 0.2f : 0.85f;
            if (!atSights && (first || !aiming)) {
                quad(cxs - gap - len, cys - 1, cxs - gap, cys + 1, r, gg, bb, 0.95f); quad(cxs + gap, cys - 1, cxs + gap + len, cys + 1, r, gg, bb, 0.95f);
                quad(cxs - 1, cys - gap - len, cxs + 1, cys - gap, r, gg, bb, 0.95f); quad(cxs - 1, cys + gap, cxs + 1, cys + gap + len, r, gg, bb, 0.95f);
            }
            int clip = inv.equipped.item.clip, ax0 = 28;
            for (int i = 0; i < Math.min(clip, 40); i++) quad(ax0 + i * 7, H - 120, ax0 + i * 7 + 5, H - 108, i < inv.equipped.ammo ? 0.94f : 0.2f, i < inv.equipped.ammo ? 0.7f : 0.2f, i < inv.equipped.ammo ? 0.3f : 0.2f, 1f);
        }
        if (land.busyLabel != null) {
            float lw = 360f, lx = (W - lw) / 2f, ly = H - 170f;
            quad(lx - 4, ly - 28, lx + lw + 4, ly + 18, 0f, 0f, 0f, 0.6f);
            menu.text(land.busyLabel, lx + 4, ly - 26, 18, false, 0.92f, 0.9f, 0.86f);
            quad(lx, ly, lx + lw, ly + 12, 0.2f, 0.2f, 0.22f, 1f);
            quad(lx, ly, lx + lw * (1f - land.busyLeft / Math.max(0.01f, land.busyTotal)), ly + 12, 0.94f, 0.6f, 0.37f, 1f);
        }
        // ---- which way your mark on the map lies
        if (worldMap.marker != null && !panel()) {
            float mdx = worldMap.marker[0] - px, mdz = worldMap.marker[1] - pz, md = (float) Math.hypot(mdx, mdz);
            if (md < 6f) worldMap.marker = null;
            else {
                String[] compass = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
                int ci = Math.floorMod(Math.round((float) Math.atan2(mdx, -mdz) / 0.7854f), 8);
                menu.text(String.format("Your mark: %.1f km %s", md / 1000f, compass[ci]), 28, 76, 18, false, 0.95f, 0.45f, 0.35f);
            }
        }
        if (needs.asleep) {
            quad(0, 0, W, H, 0.01f, 0.01f, 0.03f, 0.9f);
            String sl = String.format("Sleeping...  %02d:%02d", (int) hour, (int) ((hour - (int) hour) * 60f));
            menu.text(sl, (W - menu.textWidth(sl, 34, false)) / 2f, H / 2f - 30, 34, false, 0.9f, 0.88f, 0.84f);
            String wk = "Press " + Controls.of("sleep") + " to get up";
            menu.text(wk, (W - menu.textWidth(wk, 20, false)) / 2f, H / 2f + 20, 20, false, 0.7f, 0.68f, 0.64f);
        }
        end2D();
    }

    static void save(Path file) throws Exception {
        ByteBuffer b = ByteBuffer.allocateDirect(RW * RH * 4);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glReadBuffer(GL_BACK);
        glPixelStorei(GL_PACK_ALIGNMENT, 1);
        glReadPixels(0, 0, RW, RH, GL_RGBA, GL_UNSIGNED_BYTE, b);
        BufferedImage im = new BufferedImage(RW, RH, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < RH; y++) for (int x = 0; x < RW; x++) {
            int i = (x + (RH - 1 - y) * RW) * 4;
            im.setRGB(x, y, (b.get(i) & 255) << 16 | (b.get(i + 1) & 255) << 8 | (b.get(i + 2) & 255));
        }
        ImageIO.write(im, "jpg", file.toFile());
    }

    static final boolean[] was = new boolean[GLFW_KEY_LAST + 1];
    /** A key press a test hands in: read once by pressed(), exactly as if it had been pressed on the keyboard. */
    static int fakeKey = -1;
    static boolean ctxRightWas; static long ctxRightAt;
    /** How far the camera sees (the rig makes its far edge 1.6 times this): the whole detailed world, and with the
     *  Hills mod the far hills and the far world's towns and forests beyond it. It was a fixed 56 (90 tiles), which cut
     *  off everything past 90 tiles however far the world was built. */
    static float camRadius() {
        float r = BUILD_R + 12f;
        if (Ground.on()) r = BUILD_R + (farOn() ? 4000f : 2400f);
        return Math.max(56f, r / 1.6f);
    }
    /** Where a frame's time goes: the CPU's work, the GPU's (a timer query, read a few frames late) and the wait at the swap. */
    static final class Perf {
        static final int[] q = new int[4]; static int qi; static boolean qOn, active;
        static long t0; static double cpu, gpu, swap; static long sw0;
        static void frameStart() {
            t0 = System.nanoTime();
            try {
                if (active) { org.lwjgl.opengl.GL33.glEndQuery(org.lwjgl.opengl.GL33.GL_TIME_ELAPSED); active = false; qi = (qi + 1) % 4; }   // a frame that skipped the swap
                if (q[0] == 0) { org.lwjgl.opengl.GL33.glGenQueries(q); }
                int prev = q[(qi + 1) % 4];      // the oldest one: done by now
                if (qOn && org.lwjgl.opengl.GL33.glGetQueryObjecti(prev, org.lwjgl.opengl.GL33.GL_QUERY_RESULT_AVAILABLE) != 0) {
                    long ns = org.lwjgl.opengl.GL33.glGetQueryObjecti64(prev, org.lwjgl.opengl.GL33.GL_QUERY_RESULT);
                    gpu += (ns / 1e6 - gpu) * 0.1;
                }
                org.lwjgl.opengl.GL33.glBeginQuery(org.lwjgl.opengl.GL33.GL_TIME_ELAPSED, q[qi]);
                qOn = true; active = true;
            } catch (Throwable e) { qOn = false; }
        }
        static void beforeSwap() {
            double ms = (System.nanoTime() - t0) / 1e6;
            if (ms < 60) cpu += (ms - cpu) * 0.1;      // not the odd long frame (a screenshot, a save): what play feels like
            try { if (active) { org.lwjgl.opengl.GL33.glEndQuery(org.lwjgl.opengl.GL33.GL_TIME_ELAPSED); active = false; qi = (qi + 1) % 4; } } catch (Throwable e) { qOn = false; }
            sw0 = System.nanoTime();
        }
        static void afterSwap() { swap += ((System.nanoTime() - sw0) / 1e6 - swap) * 0.1; }
        static String text() {
            String inst = "";
            try { inst = String.format(", pieces %d of %d on screen, %d instanced in %d draws", cairn.render.CairnRenderer.lastTrackedSeen, cairn.render.CairnRenderer.lastTrackedAll, cairn.render.CairnRenderer.lastInstPieces, cairn.render.CairnRenderer.lastInstDraws); } catch (Throwable ignored) { }
            return String.format("cpu %.1f ms, gpu %.1f ms, swap wait %.1f ms", cpu, gpu, swap) + inst;
        }
    }
    /** The character creator's preview: the look being made, rebuilt when a choice changes, drawn in its box. */
    static Characters.Look previewLook; static String previewKey = "";
    static final java.util.Map<String, Inventory.Stack> previewStacks = new java.util.HashMap<>();
    static void drawCreatorPreview(GameMenu m, float x, float y, float w, float h, float yaw) {
        if (people == null || bodyMale == null || cIdle == null) return;
        try {
            String key = m.female + "|" + m.skin + "|" + m.hairStyle + "|" + m.hairColour + "|" + m.beard + "|" + m.outfit;
            if (!key.equals(previewKey) || previewLook == null) {
                previewKey = key;
                List<Inventory.Stack> worn = new ArrayList<>();
                List<String> ids = new ArrayList<>(m.outfit.values());
                if (!m.outfit.containsKey("Top")) ids.add("Base.Tshirt_WhiteTINT");
                if (!m.outfit.containsKey("Pants")) ids.add("Base.Trousers_Denim");
                if (!m.outfit.containsKey("Shoes")) ids.add("Base.Shoes_Black");
                for (String id : ids) {
                    Inventory.Item it = inv.items.get(id);
                    if (it == null || !it.wearable()) continue;
                    Inventory.Stack s = previewStacks.computeIfAbsent(id, k -> { Inventory.Stack ns = new Inventory.Stack(it); inv.prepare(ns); return ns; });
                    worn.add(s);
                }
                previewLook = buildLook(m.female, m.skin, worn, m.hairStyle, m.hairColour, m.beard);
            }
            // its own little camera, in the box: the whole body, a little from above
            int fbWas = glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            float sx = RW / (float) W, sy = RH / (float) H;
            int vx = Math.round(x * sx), vy = Math.round(RH - (y + h) * sy), vw = Math.round(w * sx), vh = Math.round(h * sy);
            glEnable(GL_SCISSOR_TEST); glScissor(vx, vy, vw, vh); glClear(GL_DEPTH_BUFFER_BIT); glDisable(GL_SCISSOR_TEST);
            glViewport(vx, vy, vw, vh);
            float gy = Ground.at(0f, 0f);
            org.joml.Matrix4f proj = new org.joml.Matrix4f().perspective((float) Math.toRadians(30), w / h, 0.05f, 50f);
            org.joml.Matrix4f view = new org.joml.Matrix4f().lookAt(0f, gy + 1.15f, 4.6f, 0f, gy + 0.85f, 0f, 0f, 1f, 0f);
            people.beginPreview(new org.joml.Matrix4f(proj).mul(view), new org.joml.Vector3f(0f, gy + 1.15f, 4.6f));
            people.draw(previewLook, cIdle, (System.nanoTime() / 1e9f) % 1000f, 0f, 0f, 0f, yaw, 1f, 1f, 1f);
            people.endDraw();
            glBindFramebuffer(GL_FRAMEBUFFER, fbWas);    // endDraw hands back to the world picture: the menu goes on where it was
            glViewport(0, 0, RW, RH);
            glUseProgram0();
            glDisable(GL_DEPTH_TEST); glDisable(GL_CULL_FACE); glDisable(GL_TEXTURE_2D);
            glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        } catch (Exception e) { System.out.println("creator preview: " + e); glViewport(0, 0, RW, RH); }
    }
    /** The height of what you're standing on: the ground, or the vehicle you're in (up in the air off a jump). */
    static float groundHere() { return vehicles != null && vehicles.driving != null ? vehicles.driving.baseY() : Ground.at(px, pz) + swimOffset(); }
    static boolean pressed(long win, int key) {
        if (key == fakeKey) { fakeKey = -1; return true; }
        boolean now = glfwGetKey(win, key) == GLFW_PRESS;
        boolean edge = now && !was[key];
        was[key] = now;
        return edge;
    }

    /** How far full detail reaches: the LOD slider. Past it the far world carries on to the horizon. */
    static volatile int BUILD_R = Trailer.on ? 80 : (int) cairn.host.CairnSettings.number("lodDistance", 56f, 40f, 200f);
    static final FarWorld far = new FarWorld();
    static boolean farOn() { return !og && !Trailer.on && cairn.host.CairnSettings.flag("farWorld", true); }
    static float lodChecked;

    static String firstMatch(Path dir, String... patterns) throws Exception {
        List<String> files = new ArrayList<>();
        try (var st = Files.list(dir)) { st.forEach(f -> files.add(f.getFileName().toString())); }
        java.util.Collections.sort(files);
        for (String p : patterns) for (String f : files) if (f.matches("(?i)" + p)) return f;
        throw new IllegalStateException("no animation like " + patterns[0]);
    }

    public static void main(String[] args) throws Exception {
        mod = Path.of(args[0]);
        Path packs = Path.of(args[1]);
        Mods.rememberArgs(args);
        Mods.find();
        realHome = Path.of(System.getProperty("cairn.realHome"));
        Skies.cache = realHome.resolve("cairn/skycache");
        cairnMenu.read(mod, realHome);
        // a clean private copy every time, so nothing is left over from the last run
        Path priv = Path.of(System.getProperty("user.home"), "Zomboid", "cairn");
        if (priv.normalize().startsWith(realHome.normalize())) throw new IllegalStateException("user.home must be private");
        Files.deleteIfExists(priv.resolve("settings.properties"));
        Files.deleteIfExists(priv.resolve("settings.properties.bak"));
        String auto = System.getProperty("cairn.auto");   // a scripted run that saves pictures, for checking

        if (!glfwInit()) throw new IllegalStateException("glfwInit failed");
        boolean fixedSize = (auto != null && System.getProperty("cairn.modcheck") == null) || System.getProperty("cairn.robot") != null || Trailer.on;
        glfwWindowHint(GLFW_RESIZABLE, fixedSize ? GLFW_FALSE : GLFW_TRUE);
        long win = glfwCreateWindow(W, H, "Cairn360", 0, 0);
        if (win == 0) throw new IllegalStateException("window failed");
        glfwSetDropCallback(win, (w0, count, names) -> {
            for (int i = 0; i < count; i++) {
                String got = Mods.install(Path.of(org.lwjgl.glfw.GLFWDropCallback.getName(names, i)));
                Mods.status = got;
            }
            if (menu != null && menu.screen == GameMenu.Screen.TITLE) menu.screen = GameMenu.Screen.MODS;
        });
        window = win;
        glfwMakeContextCurrent(win);
        GL.createCapabilities();
        Path gameMedia = Path.of(System.getProperty("cairn.gameMedia"));
        menu = new GameMenu(gameMedia, Path.of(System.getProperty("cairn.saves", "F:/cairn-build/editor/saves")));
        menu.screen = null;
        splash("Reading your active models. After a PC restart this can take about 3 minutes.");
        boolean vsyncOn = auto == null && CairnSettings.flag("vsync", false);
        glfwSwapInterval(vsyncOn ? 1 : 0);
        System.out.println("GL: " + glGetString(GL_RENDERER));

        gameFbo = glGenFramebuffers();
        int tex = glGenTextures();
        gameTex = tex;
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);

        Path shaders = Path.of(System.getProperty("user.home"), "shaders");
        Files.createDirectories(shaders);
        atomics.shaders.AtomicShaders.setRoot(shaders);
        cairn.render.ext.ArfLink.init();
        atomics.shaders.AtomicShaders.setEnabled(false);   // no shader pack: Cairn's own picture
        assets = new AssetRegistry(cairn.render.gl.GlBackend.INSTANCE, AssetConfig.defaults());
        SwapService swaps = new SwapService(assets);
        List<Path> packRoots = new ArrayList<>(List.of(packs, mod));
        packRoots.addAll(Mods.packRoots());
        var found0 = PackDiscovery.discover(packRoots);
        System.out.println("model packs found: " + found0.packs().size());
        var rep = assets.install(found0.packs());
        swaps.installPackLayers(rep.swapLayers());
        renderer = new CairnRenderer(assets, swaps);
        rig = new CameraRig();
        // third person: the camera comes in close rather than pass through a wall or a wardrobe
        rig.setOccluder((ax, az, bx, bz, lv) -> {
            if (map == null) return 1f;
            float len = (float) Math.hypot(bx - ax, bz - az);
            int n = Math.max(1, (int) Math.ceil(len / 0.12f));
            for (int k = 1; k <= n; k++) {
                float t = k / (float) n;
                // use the level CameraRig actually asked about, and ignore vaultFeet:
                // while vaulting the walker is high up, but the camera must still stop at walls
                if (map.blockedAt(ax + (bx - ax) * t, az + (bz - az) * t, 0.14f, lv, 0f)) return Math.max(0f, (k - 1) / (float) n);
            }
            return 1f;
        });

        // ---- the active models: everything the game has switched on, nothing else
        pollSettings();
        long t0 = System.nanoTime();
        org.lwjgl.opengl.GL11.glGetString(GL_VERSION);
        if (assets.spriteModel("fixtures_bathroom_01_2") == null) {
            var r1 = assets.install(List.of(cairn.asset.pack.SimplePack.parse(mod.resolve("media/cairn/voxel"))));
            System.out.println("built-in models: " + r1.errors().size() + " problems");
        }
        for (String pack : CairnSettings.get("modelPacks", "").split(",")) {
            if (pack.isBlank()) continue;
            Path d = realHome.resolve("cairn/modelpacks").resolve(pack.trim());
            if (Files.isDirectory(d)) { assets.install(List.of(cairn.asset.pack.SimplePack.parse(d))); System.out.println("model pack on: " + pack); }
        }
        System.out.printf("models ready in %.1f s%n", (System.nanoTime() - t0) / 1e9);

        var ft = cairn.render.gl.FileTextures.INSTANCE;
        ft.request("gen:shingles", cairn.frame.ProceduralTextures::shingles, true, true);
        StaticBatch empty = new GeometryBuilder(CameraRig.LEVEL_HEIGHT).build(60, List.of(), 3f, 5f, 22);
        CameraState cam0 = new CameraState(false, 32f, 70f, 70f, 32f, 0f, 24f, 60f, 0, 0.1f, 200f);
        for (int i = 0; i < 200 && ft.id("gen:shingles") == 0; i++) {
            renderFrame(renderer, empty, cam0, cam0, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, null);
            Thread.sleep(10);
        }
        // ---- Riverside, from the game's own files
        splash("Reading Riverside from your game files...");
        map = new RiverMap(gameMedia, assets);
        t0 = System.nanoTime();
        map.loadTileProperties();
        map.loadCells(gameMedia.resolve("maps/Muldraugh, KY"), 23, 20, 26, 23);
        System.out.printf("map: %d cells, %d different tiles in %.1f s%n", map.cells.size(), map.names.size(), (System.nanoTime() - t0) / 1e9);
        t0 = System.nanoTime();
        splash("Loading your game's tile art...");
        for (String p : List.of("Tiles2x.floor.pack", "Tiles2x.pack", "Overlays2x.floor.pack", "Overlays2x.pack", "JumboTrees2x.pack", "JumboTreesBigs2x.pack", "B42ChunkCaching2x.floor.pack", "B42ChunkCaching2x.pack"))
            map.indexPack(gameMedia.resolve("texturepacks").resolve(p));
        for (String p : List.of("UI2.pack", "UI.pack", "IconsMoveables.pack", "ApComUI.pack"))
            map.indexPack(gameMedia.resolve("texturepacks").resolve(p));
        for (Path p : Mods.packFiles()) { try { map.indexPack(p); System.out.println("mod pictures: " + p.getFileName()); } catch (Exception e) { System.out.println("mod pack " + p.getFileName() + " not read: " + e); } }
        map.loadArt();
        System.out.printf("art ready in %.1f s%n", (System.nanoTime() - t0) / 1e9);
        map.shingles = open(ft.id("gen:shingles"));
        splash("Reading items and loot tables...");
        map.loadFoliage();
        map.loadOpenDoorArt();
        inv = new Inventory(gameMedia, menu, map);
        inv.clothingDir = gameMedia.resolve("clothing/clothingItems");
        // ---- the game's real people
        splash("Loading the game's people...");
        try {
            t0 = System.nanoTime();
            people = new Characters(gameMedia);
            people.shader();
            var body = people.mesh("models_X/Skinned/MaleBody.x");
            var female = people.mesh("models_X/Skinned/FemaleBody.x");
            var trousers = people.mesh("models_X/Skinned/Clothes/Bob_Trousers.x");
            var hair = people.mesh("models_X/Skinned/Hair/Bob_Hair_CrewCut.x");
            bodyMale = body; bodyFemale = female; hairMale = hair;
            var femaleTrousers = people.mesh("models_X/Skinned/Clothes/Kate_Trousers.x");
            var femaleHair = people.mesh("models_X/Skinned/Hair/F_Hair_Bob.x");
            hairFemale = femaleHair;
            refreshLook();
            zombieLooks = new Characters.Look[24];
            String[] skins = {"Body/M_ZedBody01", "Body/M_ZedBody02", "Body/F_ZedBody01", "Body/F_ZedBody02"};
            String[] worn = {"Hat_BaseballCap", "Glasses_Normal", "Hat_Beany", "Glasses_Aviators", "Hat_Cowboy", "Glasses_Shooting"};
            java.util.Random looks = new java.util.Random(4242);
            for (int i = 0; i < zombieLooks.length; i++) {
                zombieLooks[i] = new Characters.Look();
                int sk = i % 4;
                boolean zf = sk >= 2;
                var who = zf ? female : body;
                zombieLooks[i].add(who, people.texture(skins[sk]), false, new float[]{0.62f, 0.7f, 0.6f}, 0f, null);
                zombieLooks[i].add(who, people.texture(skins[sk] + "_level2"), true);
                try { dressAny(zombieLooks[i], zf, looks, who); }
                catch (Exception badClothes) { System.out.println("zombie clothes not read: " + badClothes); }
                String extra = looks.nextFloat() < 0.4f ? worn[looks.nextInt(worn.length)] : null;
                boolean zHat = extra != null && extra.startsWith("Hat");
                people.putHair(zombieLooks[i], zf, people.anyHair(zf, looks), zHat, Inventory.HAIR[looks.nextInt(Inventory.HAIR.length)]);
                if (extra != null) dress(zombieLooks[i], extra, zf);
            }
            Path bob = gameMedia.resolve("anims_X/Bob"), zed = gameMedia.resolve("anims_X/Zombie");
            cIdle = people.clip("anims_X/Bob/Bob_Idle.x", true);
            cWalk = people.clip("anims_X/Bob/" + firstMatch(bob, "Bob_Walk.x", "Bob_WalkFwd.x", "Bob_Walk_Fwd.x", "Bob_Walk.*\\.x"), true);
            cRun = people.clip("anims_X/Bob/Bob_Run.x", true);
            cAttack = people.clip("anims_X/Bob/Bob_AttackBat.x", false);
            zIdle = people.clip("anims_X/Zombie/Zombie_Idle.x", true);
            zWalk = people.clip("anims_X/Zombie/" + firstMatch(zed, "Zombie_Walk.x", "Zombie_WalkFwd.x", "Zombie_Walk.*\\.x"), true);
            zAttack = people.clip("anims_X/Zombie/" + firstMatch(zed, "Zombie_Attack.x", "Zombie_Bite.*\\.x", "Zombie_Attack.*\\.x", "Zombie_.*Attack.*\\.x"), true);
            try { cClimb = people.clip("anims_X/Bob/" + firstMatch(bob, "Bob_ClimbWindow.x", "Bob_ClimbThroughWindow.*\\.x", "Bob_.*Window.*\\.x"), false); System.out.println("climb animation: " + cClimb.name); } catch (Exception noClip) { System.out.println("no climb animation"); }
            crafting.read(people.media, inv);
            works.read(people.media, inv);
            works.markSolid();
            map.loadOpenDoorArt();
            if (System.getenv("CAIRN_OG") != null || System.getProperty("cairn.og") != null) setOg(true);
            skills.reset();
            soundFile = (System.getProperty("cairn.saves") != null ? Path.of(System.getProperty("cairn.saves")) : Path.of(System.getProperty("user.home"))).resolve("sound.txt");
            try { if (Files.isRegularFile(soundFile)) Sound.master = Float.parseFloat(Files.readString(soundFile).trim()); } catch (Exception noVolume) { System.out.println("volume not read: " + noVolume); }
            Sound.start(people.media);
            Sound.prepare("batSwing", "bathit", "dooropen", "doorclose", "smashwindow", "breakdoor", "splat1", "splat2", "PZ_grassFoot_01", "PZ_WoodFoot_01", "PZ_FootSteps_Concrete_01", "PZ_OpenBag", "PZ_CloseBag", "PZ_PutInBag", "PZ_Eating", "PZ_MaleZombie_01");
            cWalkHand = people.clip("anims_X/Bob/Bob_WalkAimHandgun.x", true);
            cWalkRifle = people.clip("anims_X/Bob/Bob_WalkAimRifle.x", true);
            worldMap.start(people.media);
        far.start(gameMedia);
            Controls.load(soundFile.resolveSibling("controls.txt"));
            cAimHand = people.clip("anims_X/Bob/Bob_IdleAimHandgun.x", true);
            cAimRifle = people.clip("anims_X/Bob/Bob_IdleAimRifle.x", true);
            cShootHand = people.clip("anims_X/Bob/Bob_AttackHandgun.x", false);
            cShootRifle = people.clip("anims_X/Bob/Bob_AttackRifle.x", false);
            vehicles.read(people);
            land.read(people.media);
            Cooking.read(people.media);
            cArmsBat = people.clip("anims_X/Bob/Bob_IdleBat.x", true);
            cArmsOne = people.clip("anims_X/Bob/Bob_IdleAim1Hand.x", true);
            cArmsNone = people.clip("anims_X/Bob/Bob_IdleAimRifle.x", true);
            cWalkArmed = people.clip("anims_X/Bob/" + firstMatch(bob, "Bob_WalkBat.x", "Bob_Walk_Bat.x", "Bob_WalkAimBat.x"), true);
            cRunArmed = people.clip("anims_X/Bob/Bob_RunBat.x", true);
            zFall = people.clip("anims_X/Zombie/" + firstMatch(zed, "Zombie_Idle_FloorOnBack.x", "Zombie_FallIdle.x"), false);
            zDeath = people.clip("anims_X/Zombie/Zombie_Death.x", false);
            zStagger = people.clip("anims_X/Zombie/Zombie_StaggerBack.x", false);
            zLunge = people.clip("anims_X/Zombie/Zombie_Lunge.x", true);
            zWalks = new Characters.Clip[]{zWalk, people.clip("anims_X/Zombie/Zombie_Walk2.x", true), people.clip("anims_X/Zombie/Zombie_Walk3.x", true), people.clip("anims_X/Zombie/Zombie_Walk4.x", true), people.clip("anims_X/Zombie/Zombie_Walk5.x", true), people.clip("anims_X/Zombie/Zombie_WalkStumble.x", true)};
            zSprints = new Characters.Clip[]{people.clip("anims_X/Zombie/Zombie_Sprint.x", true), people.clip("anims_X/Zombie/Zombie_Sprint02.x", true), people.clip("anims_X/Zombie/Zombie_Sprint03.x", true)};
            zHits = new Characters.Clip[]{people.clip("anims_X/Zombie/Zombie_HitReact_HeadLeft.x", false), people.clip("anims_X/Zombie/Zombie_HitReact_HeadRight.x", false), people.clip("anims_X/Zombie/Zombie_HitReact_HeadTop.x", false)};
            people.measure(body, cIdle);
            hasPeople = true;
            System.out.printf("people ready in %.1f s: walk %s, zombie walk %s, zombie attack %s%n", (System.nanoTime() - t0) / 1e9, cWalk.name, zWalk.name, zAttack.name);
        } catch (Throwable e) {
            System.out.println("the game's people could not be loaded, using stand-in shapes: " + e);
            e.printStackTrace(System.out);
        }
        // your choice of look, remembered between runs
        lookFile = menu.saves.resolve("look.txt");
        if (Files.isRegularFile(lookFile) && Files.readString(lookFile).trim().equals("vanilla")) { map.vanillaLook = true; menu.vanilla = true; }
        builtVanilla = map.vanillaLook;
        // the title screen looks out over Riverside
        Path buildsFile = Path.of(System.getProperty("cairn.builds", "F:/cairn-build/editor/builds/_export.txt"));
        long buildsSeen = Files.isRegularFile(buildsFile) ? Files.getLastModifiedTime(buildsFile).toMillis() : 0;
        if (System.getProperty("cairn.spritedump") != null) {     // for study: pictures of whole sheets, then stop
            String[] sheets = System.getProperty("cairn.spritedump").split(",");
            for (String sh : sheets) map.dumpSprites(new String[]{sh}, Path.of(System.getProperty("cairn.auto", "."), sh + ".png"));
            System.exit(0);
        }
        map.loadBuilds(buildsFile);
        zombiesOn = false;
        px = PX0; pz = PZ0;
        hp = 100f;
        latest[0] = map.build((int) px, (int) pz, BUILD_R, 1f, RiverMap.LEVELS - 1);
        builtX = (int) px; builtZ = (int) pz;
        System.out.printf("Riverside backdrop: %d of your active models placed%n", map.modelObjects);
        Mods.itemChanges(inv);
        Mods.startCode();
        SeasonPacks.find(mod, realHome);
        Broadcasts.read(gameMedia);
        Music.find(gameMedia);
        menu.screen = GameMenu.Screen.TITLE;

        int[] glfwW = new int[1];
        float[] wheel = {0f};
        glfwSetInputMode(win, GLFW_STICKY_KEYS, GLFW_TRUE);   // a very quick tap is never missed
        glfwSetInputMode(win, GLFW_STICKY_MOUSE_BUTTONS, GLFW_TRUE);
        glfwSetScrollCallback(win, (w, dx, dy) -> { wheel[0] += (float) dy; if (frontShown) Cairn.frontEnd.wheel((float) dy); else if (inWorld && !menu.isOpen()) Mods.mouseWheel((float) dy); });
        glfwSetMouseButtonCallback(win, (w, b, act, m) -> { if (frontShown) Cairn.frontEnd.mouse(b, act == GLFW_PRESS); else if (inWorld && menu != null && !menu.isOpen()) Mods.mouseButton(b, act == GLFW_PRESS); });
        glfwSetCharCallback(win, (w, c) -> {
            if (frontShown) { Cairn.frontEnd.typed(c); return; }
            if (chat.swallow) { chat.swallow = false; return; }
            if (chat.open) chat.type(c); else menu.type(c);
        });
        glfwSetKeyCallback(win, (w, key, sc, action, mods) -> {
            // Alt+Enter: from the key event's own modifier state (polling Alt is fooled by an Alt left "held" after Alt+Tab),
            // never AltGr (Ctrl+Alt) and never while typing, so sending a chat line can't flip fullscreen
            if (key == GLFW_KEY_ENTER && action == GLFW_PRESS && (mods & GLFW_MOD_ALT) != 0 && (mods & GLFW_MOD_CONTROL) == 0
                    && !chat.open && !chat.began && !cairnMenu.open && !fixedSize && (menu == null || !menu.typing())) { fullscreenWanted = true; return; }
            if (frontShown) {
                // Esc leaves a mod's game-menu panel (Crossed's difficulty cards) and goes back to Cairn's world create
                if (key == GLFW_KEY_ESCAPE && action == GLFW_PRESS && frontRequested) {
                    frontRequested = false;
                    try { Cairn.frontEnd.show(false); } catch (RuntimeException ignored) { }
                    frontShown = false;
                    if (menu != null) menu.syncFromSandbox();   // the mod's difficulty choice feeds Cairn's world-create screen
                    return;
                }
                Cairn.frontEnd.key(key, action != GLFW_RELEASE); return;   // the game's own menus have the keyboard
            }
            if (chat.open) { if (action != GLFW_RELEASE) chat.key(key); return; }
            if (inWorld && menu != null && !menu.isOpen()) { if (action == GLFW_PRESS) Mods.keyPressed(key); else if (action == GLFW_RELEASE) Mods.keyReleased(key); }
            if (action != GLFW_PRESS || menu == null) return;
            boolean binding = menu.waitingFor != null;
            menu.keyDown(key);
            if (!binding && inWorld && !director && !menu.isOpen() && !inv.open && !panel() && !Trailer.on && (key == Controls.k("chat") || key == GLFW_KEY_SLASH))
                chat.begin(key == GLFW_KEY_SLASH ? "/" : "");
        });
        glfwFocusWindow(win);

        ViewMode view = VpStyle.ON ? ViewMode.FIRST : map.vanillaLook ? ViewMode.ISO : ViewMode.OVERVIEW;
        ViewMode[] cycle = VpStyle.ON ? new ViewMode[]{ViewMode.FIRST, ViewMode.THIRD} : new ViewMode[]{ViewMode.OVERVIEW, ViewMode.FIRST, ViewMode.ISO};
        VpStyle.start();
        rig.setMode(view);
        MouseLook.reset((float) Math.atan2(fx, fz), 0f);
        MouseLook.setActive(true);
        boolean captured = false, wantCapture = false;
        double[] mx = new double[1], my = new double[1];
        double lastX = 0, lastY = 0;
        long last = System.nanoTime();
        int frames = 0;
        double fpsSum = 0;

        // scripted run, for checking only; -Dcairn.robot clicks with the real mouse and keyboard
        Path autoDir = auto == null ? null : Path.of(auto);
        if (autoDir != null) Files.createDirectories(autoDir);
        boolean robotTest = System.getProperty("cairn.robot") != null;
        java.awt.Robot robot = robotTest ? new java.awt.Robot() : null;
        int[] wx = new int[1], wy = new int[1];
        float autoT = 0f, autoNext = 5f, testX = 0f, testZ = 0f;
        int autoStep = 0;
        boolean wasDown = false;

        while (!glfwWindowShouldClose(win)) {
            if (realGameOn) {
                // the offline game is running inside this window: keep the window alive, draw nothing, wait for it to close.
                // Windows' own message pump, not glfwPollEvents: that one looks at the active window, which is now the game's,
                // and would follow a pointer that belongs to the game's process.
                try (org.lwjgl.system.MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
                    org.lwjgl.system.windows.MSG msg = org.lwjgl.system.windows.MSG.malloc(st);
                    for (int n = 0; n < 200 && org.lwjgl.system.windows.User32.PeekMessage(msg, 0L, 0, 0, org.lwjgl.system.windows.User32.PM_REMOVE); n++) {
                        org.lwjgl.system.windows.User32.TranslateMessage(msg);
                        org.lwjgl.system.windows.User32.DispatchMessage(msg);
                    }
                }
                if (RealGame.closeAsked) { RealGame.closeAsked = false; RealGame.stop(); }
                if (RealGame.running()) { try { Thread.sleep(30); } catch (InterruptedException ignored) { } continue; }
                realGameOn = false;
                int code = RealGame.finished();
                RealGame.destroyHost();
                glfwShowWindow(win);
                glfwFocusWindow(win);
                menu.toast(code == 0 ? "Back in Cairn." : "The offline game closed with an error (code " + code + "). Its log is in its UserData folder.");
                last = System.nanoTime();
            }
            long now = System.nanoTime();
            Perf.frameStart();
            float dt = Math.min(0.1f, (now - last) / 1e9f);
            if (Trailer.on) dt = Trailer.tick();
            // a mod can pause or speed up the world (Kenshi's pause and speeds); the camera and windows keep real time
            realDt = dt;
            if (!Trailer.on && inWorld && Cairn.worldSpeed != 1f && !menu.isOpen()) dt *= Cairn.worldSpeed;
            // ---- fullscreen: F11 or Alt+Enter, or the button; and a window dragged to a new size
            if (!fixedSize) {
                if (!fsChecked) { fsChecked = true; try { if (Files.isRegularFile(windowFile()) && Files.readString(windowFile()).trim().equals("fullscreen")) setFullscreen(win, true); } catch (Exception e) { System.out.println("window choice: " + e); } }
                boolean fsKey = pressed(win, GLFW_KEY_F11);
                if (fsKey && !chat.open && !chat.began && !cairnMenu.open && (menu == null || !menu.typing())) fullscreenWanted = true;
            }
            if (fullscreenWanted) { fullscreenWanted = false; setFullscreen(win, !fullscreen); }
            matchWindow(win);
            SeasonPacks.update(lastDt);
            if (Mods.chooseWanted) { Mods.chooseWanted = false; if (fullscreen) setFullscreen(win, false); Mods.choose(); }
            lastDt = dt;
            if (inWorld && map != null) updateSwim(dt);
            // ---- the designer saved something, or pressed Play
            if (!Trailer.on && System.currentTimeMillis() > nextBuildCheck && !building) {
                nextBuildCheck = System.currentTimeMillis() + 500;
                long seenNow = Files.isRegularFile(buildsFile) ? Files.getLastModifiedTime(buildsFile).toMillis() : 0;
                if (seenNow != buildsSeen) {
                    buildsSeen = seenNow;
                    map.loadBuilds(buildsFile);
                    Cairn.reapplyBuilds();
                    builtLit = -1f;
                    if (inWorld) menu.toast("Your build was updated.");
                    System.out.println("BUILD loaded: " + map.placed.size() + " objects, " + map.placedWalls.size() + " walls, " + map.placedFloors.size() + " floors");
                }
                Path mark = buildsFile.resolveSibling("_play.txt");
                if (Files.isRegularFile(mark) && Files.size(mark) > 0) {
                    String[] at = Files.readString(mark).trim().split("\\s+");
                    Files.delete(mark);
                    pendingPlay = new int[]{Integer.parseInt(at[0]), Integer.parseInt(at[1])};
                    if (!inWorld) { menu.name = "Builder"; menu.preset = 0; menu.action = "start"; }
                }
            }
            if (pendingPlay != null && inWorld && !building) {
                float sx = pendingPlay[0] + 0.5f, sz = pendingPlay[1] + 0.5f;
                pendingPlay = null;
                for (int r = 0; r < 20 && map.blockedAt(sx, sz, 0.3f, 0); r++) sz += 1f;
                level = 0; playerZ = 0f;
                enterWorld(sx, sz);
                zs = new float[0][18];
                menu.screen = null;
                menu.toast("Testing your build. No zombies while you look around.");
                System.out.printf("BUILD play: standing at (%.1f, %.1f)%n", px, pz);
            }
            last = now;
            frames++;
            fpsSum += dt;
            glfwPollEvents();

            // read once a frame: a quick click only reports itself the first time it's asked
            boolean modMouse = Cairn.mouseHeld() || Cairn.mouseTaken;   // a mod's window is under the mouse: its clicks aren't swings
            boolean leftNow = !modMouse && glfwGetMouseButton(win, GLFW_MOUSE_BUTTON_LEFT) == GLFW_PRESS, rightNow = !modMouse && glfwGetMouseButton(win, GLFW_MOUSE_BUTTON_RIGHT) == GLFW_PRESS;
            boolean focused = glfwGetWindowAttrib(win, GLFW_FOCUSED) == GLFW_TRUE;
            boolean scripted = autoDir != null || robotTest;
            boolean play = !menu.isOpen() && !director;
            if (play) time += dt;
            // nothing you type, and nothing in the Cairn menu, reaches the game's own keys
            boolean typingNow = chat.open || chat.began || cairnMenu.open, justTyped = typedLast;
            chat.began = false;      // opened and closed inside one slow frame still counts as typing
            typedLast = typingNow;
            // a key still down when typing ends isn't a new press
            if (typingNow || justTyped) for (Controls.Action ac : Controls.ALL) { int kc = Controls.k(ac.id()); if (kc >= 0 && kc < was.length) was[kc] = glfwGetKey(win, kc) == GLFW_PRESS; }
            boolean keys = play && (focused || scripted) && !Trailer.on && !typingNow && !justTyped;
            if (Chat.god && inWorld) hp = Math.max(hp, 100f);

            if ((focused || scripted) && pressed(win, GLFW_KEY_ESCAPE)) {
                if (director) { director = false; glfwSetInputMode(win, GLFW_CURSOR, GLFW_CURSOR_NORMAL); captured = false; }
                else if (works.active()) works.cancel();
                else if (menu.waitingFor != null) { menu.waitingFor = null; }
                else if (play && panel()) { healthOpen = false; skillsOpen = false; craftOpen = false; buildOpen = false; cairnMenu.open = false; }
                else if (play && inv.open) inv.open = false;
                else if (play) { wantCapture = false; menu.screen = GameMenu.Screen.PAUSE; play = false; keys = false; }
                else if (menu.screen != GameMenu.Screen.TITLE) menu.back();
            }
            if (!play && pressed(win, GLFW_KEY_BACKSPACE)) menu.backspace();
            int change = 0;
            // ---- F7: a tap changes the camera, holding it opens the Cairn menu
            boolean ctrlDown = glfwGetKey(win, GLFW_KEY_LEFT_CONTROL) == GLFW_PRESS || glfwGetKey(win, GLFW_KEY_RIGHT_CONTROL) == GLFW_PRESS;
            boolean f7Key = (focused || scripted) && inWorld && !chat.open && !Trailer.on && glfwGetKey(win, GLFW_KEY_F7) == GLFW_PRESS;
            if (f7Key && ctrlDown && !ctrlF7Down && !menu.isOpen()) {
                if (director) { director = false; glfwSetInputMode(win, GLFW_CURSOR, GLFW_CURSOR_NORMAL); captured = false; play = !menu.isOpen(); }
                else { enterDirector(win); play = false; keys = false; }
                f7Fired = true; f7Held = 0f;
            }
            ctrlF7Down = f7Key && ctrlDown;
            boolean f8Key = (focused || scripted) && inWorld && !chat.open && !menu.isOpen() && !Trailer.on && glfwGetKey(win, GLFW_KEY_F8) == GLFW_PRESS;
            if (f8Key && !f8Down && !og) nextShader();
            f8Down = f8Key;
            boolean f7 = f7Key && play && !ctrlDown;
            if (f7) {
                f7Held += dt;
                if (f7Held > 0.45f && !f7Fired) { f7Fired = true; cairnMenu.open = !cairnMenu.open; if (cairnMenu.open) { inv.open = false; healthOpen = false; skillsOpen = false; craftOpen = false; worldMap.open = false; wantCapture = false; } Sound.play(cairnMenu.open ? "PZ_OpenBag" : "PZ_CloseBag", 0.5f); }
            } else {
                if (f7Held > 0f && !f7Fired) { if (cairnMenu.open) cairnMenu.open = false; else if (Controls.k("camera") == GLFW_KEY_F7 && !panel() && !inv.open) change = 1; }
                f7Held = 0f; f7Fired = false;
            }
            if (keys && Controls.k("camera") != GLFW_KEY_F7 && !panel() && pressed(win, Controls.k("camera"))) change = 1;
            if (og) { change = 0; if (inWorld && view != ViewMode.ISO && !director) { view = ViewMode.ISO; rig.setMode(view); wantCapture = false; } }
            chat.runQueued();
            if (keys && inWorld && pressed(win, Controls.k("map"))) { worldMap.open = !worldMap.open; if (robotTest) System.out.println("ROBOT: map key seen, step " + autoStep + ", typedLast " + typedLast + " at " + System.currentTimeMillis()); healthOpen = false; skillsOpen = false; craftOpen = false; if (worldMap.open) { inv.open = false; worldMap.centre(px, pz, 0f); } }
            if (play && inWorld) { Mods.frame(dt); Broadcasts.frame(dt); Animals.step(dt); Horses.step(dt); Duel.step(dt); }
            Music.frame(dt);
            if (keys && inWorld && pressed(win, Controls.k("build"))) { buildOpen = !buildOpen; if (robotTest) System.out.println("ROBOT: build key seen, open " + buildOpen + ", left down " + (glfwGetMouseButton(win, 0) == GLFW_PRESS)); healthOpen = false; skillsOpen = false; craftOpen = false; if (buildOpen) inv.open = false; }
            if (keys && inWorld && (pressed(win, Controls.k("move")) || takeSide("move")) && land.busyDone == null && vehicles.driving == null && !panel() && !inv.open && !Living.pickUp()) {
                int[] mv2 = works.moveableNear(px, pz, level);
                if (mv2 != null) works.pickUp(mv2, land); else menu.toast("There's nothing here you can move.");
            }
            if (keys && inWorld && (pressed(win, Controls.k("land")) || takeSide("land")) && land.busyDone == null && vehicles.driving == null && !panel() && !inv.open) land.act(map, inv, px, pz, level, rnd);
            if (keys && inWorld) for (int wk = 1; wk <= 4; wk++) if (pressed(win, Controls.k("weapon" + wk))) pickWeapon(wk - 1);
            if ((focused || scripted) && pressed(win, GLFW_KEY_F1) && menu.screen != GameMenu.Screen.CONTROLS) {
                if (play) { wantCapture = false; menu.screen = GameMenu.Screen.PAUSE; play = false; keys = false; }
                menu.openControls();
            }
            if (keys && inWorld && pressed(win, Controls.k("reload"))) reload();
            if (keys && pressed(win, Controls.k("flashlight"))) flashlight = !flashlight;
            if (keys && pressed(win, Controls.k("mouse"))) wantCapture = !wantCapture;
            if (VpStyle.ON && inWorld && (focused || scripted) && !chat.open && !menu.isOpen()) {
                if (pressed(win, GLFW_KEY_DELETE)) { VpStyle.open = !VpStyle.open; wantCapture = !VpStyle.open && view == ViewMode.FIRST; }
                if (keys && !VpStyle.open && pressed(win, GLFW_KEY_O)) {
                    boolean shiftO = glfwGetKey(win, GLFW_KEY_LEFT_SHIFT) == GLFW_PRESS || glfwGetKey(win, GLFW_KEY_RIGHT_SHIFT) == GLFW_PRESS;
                    if (glfwGetKey(win, GLFW_KEY_INSERT) == GLFW_PRESS) { if (!director) enterDirector(win); }
                    else if (shiftO) vpWant = view == ViewMode.FIRST ? ViewMode.THIRD : ViewMode.FIRST;
                    else vpWant = view == ViewMode.FIRST ? ViewMode.ISO : ViewMode.FIRST;
                }
            }
            if (keys && !og && pressed(win, Controls.k("look"))) menu.action = "look";
            if (keys && inWorld && Horses.on() && Horses.near(Horses.REACH) != null && pressed(win, Controls.k("smash")) && Horses.gear()) { }
            else if (keys && inWorld && pressed(win, Controls.k("smash")) && windowNear != null && climbT < 0f) workWindow(windowNear, true);
            else if (keys && inWorld && vehicles.near != null && pressed(win, Controls.k("smash"))) {
                Inventory.Stack can = null;
                for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.PetrolCan")) can = st;
                if (can == null) menu.toast("You need a petrol can.");
                else { inv.carried.remove(can); vehicles.near.fuel = Math.min(1f, vehicles.near.fuel + 0.45f); Sound.play("PZ_GetWater", 0.6f); menu.toast("Fuel: " + Math.round(vehicles.near.fuel * 100f) + "%"); }
            }
            if (keys && inWorld && pressed(win, Controls.k("sleep"))) toggleSleep();
            if (keys && inWorld && pressed(win, Controls.k("health"))) { healthOpen = !healthOpen; skillsOpen = false; craftOpen = false; if (healthOpen) inv.open = false; }
            if (keys && inWorld && pressed(win, Controls.k("skills"))) { skillsOpen = !skillsOpen; healthOpen = false; craftOpen = false; if (skillsOpen) inv.open = false; }
            if (keys && inWorld && pressed(win, Controls.k("craft"))) { craftOpen = !craftOpen; healthOpen = false; skillsOpen = false; if (craftOpen) inv.open = false; }
            if (keys && inWorld && pressed(win, Controls.k("barricade"))) {
                boolean rm = glfwGetKey(win, Controls.k("run")) == GLFW_PRESS;
                if (windowNear != null) barricade(windowNear, true, rm);
                else if (doorNear != null) barricade(doorNear, false, rm);
                else menu.toast("Stand at a door or window to barricade it.");
            }
            if (keys && (pressed(win, Controls.k("volumeDown")) || pressed(win, Controls.k("volumeUp")))) {
                boolean up = glfwGetKey(win, Controls.k("volumeUp")) == GLFW_PRESS;
                Sound.master = Math.max(0f, Math.min(1f, Math.round((Sound.master + (up ? 0.1f : -0.1f)) * 10f) / 10f));
                menu.toast("Volume " + Math.round(Sound.master * 100f) + "%");
                try { Files.writeString(soundFile, String.valueOf(Sound.master)); } catch (Exception noSave) { System.out.println("volume not saved: " + noSave); }
            }
            if (keys && inWorld && pressed(win, Controls.k("drink")) && (waterNear || riverNear) && !needs.asleep) drinkHere();
            if (keys && inWorld) {
                if (pressed(win, Controls.k("inventory"))) { inv.open = !inv.open; healthOpen = false; skillsOpen = false; craftOpen = false; Sound.play(inv.open ? "PZ_OpenBag" : "PZ_CloseBag", 0.5f); }
                if (pressed(win, Controls.k("interact"))) {
                    if (panel()) { healthOpen = false; skillsOpen = false; craftOpen = false; }
                    else if (inv.open) inv.open = false;
                    else if (vehicles.driving != null) vehicles.leave(map);
                    else if (Horses.riding != null) Horses.interact();
                    else if (climbT >= 0f) { }
                    // a seat you're facing comes first: E sits you down (or gets you up again)
                    else if (Poses.active()) Poses.standUp();
                    else if (Poses.facingSeat() != null) Poses.sitOn(Poses.facingSeat());
                    else if (Living.interact()) { }
                    else if (Broadcasts.interact()) { }
                    else if (Horses.interact()) { }
                    else if (Animals.interact()) { }
                    else if (windowNear != null) {
                        boolean n = windowNear[2] == 1;
                        String sp = map.windowSprite(windowNear[0], windowNear[1], level, n);
                        if (sp == null || map.windowState(windowNear[0], windowNear[1], level, n) != 0) climbWindow(windowNear);
                        else workWindow(windowNear, false);
                    }
                    else if (switchNear != null) toggleSwitch(switchNear);
                    else if (doorNear != null) toggleDoor(doorNear);
                    else if (Poses.seatNear() != null && (inv.nearestBox == null || inv.prompt == null)) Poses.sitOn(Poses.seatNear());
                    else if (vehicles.near != null && (inv.nearestTile == null || Math.hypot(inv.nearestTile[0] + 0.5f - px, inv.nearestTile[1] + 0.5f - pz) > 1.1f)) vehicles.enter(vehicles.near);
                    else if (inv.nearestBox != null) inv.openOn(inv.nearestBox);
                }
            }

            // ---- the scripted check: every screen, a new game, saving, the main menu, continuing
            if (autoDir != null) {
                autoT += dt;
                if (autoT > autoNext && pendingSave == null) {
                    String[] names = new String[System.getProperty("cairn.tour") != null ? 2 + TOUR_SHOTS : System.getProperty("cairn.livecheck") != null ? LIVE_STEPS : System.getProperty("cairn.modcheck") != null ? 14 : System.getProperty("cairn.fpcheck") != null ? 2 + FP_SHOTS : System.getProperty("cairn.survey") != null ? 2 + 4 * 7 : System.getProperty("cairn.works") != null ? 16 : 2 + 16 + 6 + 6];
                    if (System.getProperty("cairn.tour") != null || System.getProperty("cairn.livecheck") != null || System.getProperty("cairn.modcheck") != null || System.getProperty("cairn.fpcheck") != null || System.getProperty("cairn.survey") != null || System.getProperty("cairn.works") != null) { names[0] = "01_title"; names[1] = "02_started"; for (int nn = 2; nn < names.length; nn++) names[nn] = String.format("v%02d", nn); }
                    else {
                    for (int nn = 24; nn < 30; nn++) names[nn] = "i" + nn;
                    names[18] = "d1_before"; names[19] = "d2_director"; names[20] = "d3_flown"; names[21] = "s1_shader"; names[22] = "s2_shader"; names[23] = "s3_shader";
                    names[0] = "01_title"; names[1] = "02_started";
                    for (int nn = 0; nn < 8; nn++) { names[2 + nn * 2] = "b" + nn + "_cairn"; names[3 + nn * 2] = "b" + nn + "_vanilla"; }
                    }
                    if (autoStep < names.length) { pendingSave = autoDir.resolve(names[autoStep] + ".jpg");
                        System.out.printf("%s: world %s, at (%.0f, %.0f), %d zombies, day %d %.1fh, hp %.0f, %d saves, avg %.0f fps%n", names[autoStep], locationName, px, pz, zs.length, dayNumber, hour, hp, menu.saveList.size(), frames / fpsSum); frames = 0; fpsSum = 0; }
                    autoStep++;
                    autoApply = autoStep;
                    autoNext = autoT + 2.2f;
                } else if (autoApply > 0 && pendingSave == null) {
                    int step = autoApply;
                    autoApply = 0;
                    if (autoYaw != 9f) { MouseLook.reset(autoYaw, -0.1f); autoYaw = 9f; }
                    switch (step) {
                        case 1 -> { if (System.getProperty("cairn.creatorcheck") != null) {
                                // Cairn's character creator, with a few choices made: what's offered and how it looks
                                menu.screen = GameMenu.Screen.CHARACTER; menu.name = "Looker"; menu.female = false; menu.skin = 2; menu.hairColour = 3; menu.beard = "";
                                menu.outfit.clear(); menu.outfit.put("Jacket", "Base.Jacket_Padded"); menu.outfit.put("Hat", "Base.Hat_BaseballCap");
                                int slots = 0; for (String[] sl : GameMenu.SLOTS) slots += menu.slotItems(sl).size();
                                System.out.println("CHECK creator: " + people.hairNames(false).size() + " male hair, " + people.hairNames(true).size() + " female hair, " + people.beardNames().size() + " beards, " + people.voices().size() + " voices " + people.voices().stream().map(v -> v[0]).toList() + ", " + slots + " clothes to choose");
                            }
                            else if (System.getProperty("cairn.menucheck") != null) System.out.println("CHECK title: game menu shown " + frontShown + ", failed " + frontBroken); else { menu.name = "Looker"; menu.preset = 0; menu.fromPreset(); menu.sbZombies = 6; menu.action = "start"; } }
                        default -> {
                            if (autoStep == 18) { menu.action = map.vanillaLook ? "look" : ""; }
                            if (autoStep - liveOff() == 19 && System.getProperty("cairn.avoid") == null && System.getProperty("cairn.fpcheck") == null && System.getProperty("cairn.tour") == null) { enterDirector(win); System.out.printf("CHECK director on: world paused %s, camera (%.0f, %.0f, %.0f)%n", director, dirX, dirY, dirZ); hour = 11f; }
                            if (autoStep - liveOff() == 20 && System.getProperty("cairn.avoid") == null && System.getProperty("cairn.fpcheck") == null && System.getProperty("cairn.tour") == null) { dirX += 30f; dirZ += 30f; dirY = 25f; dirPitch = -0.6f; float kpx = px; System.out.printf("CHECK flown to (%.0f, %.0f, %.0f), player still at %.0f%n", dirX, dirY, dirZ, kpx); }
                            if (autoStep - liveOff() >= 21 && autoStep - liveOff() <= 23 && System.getProperty("cairn.fpcheck") == null && System.getProperty("cairn.tour") == null) { System.out.println("CHECK F8 gives " + cairn.render.ext.ArfLink.cycle() + "; " + cairn.render.ext.ArfLink.status()); }
                            if (System.getProperty("cairn.works") != null) worksStep(autoStep);
                            if (System.getProperty("cairn.tour") != null) { tourStep(autoStep - 2, win); if (fpWant != null) { view = fpWant; rig.setMode(view); fpWant = null; } }
                            else if (System.getProperty("cairn.livecheck") != null) { liveStep(autoStep - 2, win); if (fpWant != null) { view = fpWant; rig.setMode(view); fpWant = null; } }
                            else if (System.getProperty("cairn.modcheck") != null) { modStep(autoStep - 2, win); if (fpWant != null) { view = fpWant; rig.setMode(view); fpWant = null; } }
                            else if (System.getProperty("cairn.fpcheck") != null) { fpStep(autoStep - 2, win); if (fpWant != null) { view = fpWant; rig.setMode(view); fpWant = null; } }
                            else if (System.getProperty("cairn.survey") != null) { surveyStep(autoStep - 2, win); }
                            else if (System.getProperty("cairn.works") == null) {
                            if (autoStep - liveOff() == 18 && System.getProperty("cairn.avoid") != null) avoidStart();
                            if (autoStep >= 19 && autoStep <= 22 && System.getProperty("cairn.avoid") != null) avoidReport();
                            if (autoStep == 24) { director = false; glfwSetInputMode(win, GLFW_CURSOR, GLFW_CURSOR_NORMAL); view = ViewMode.ISO; rig.setMode(view); hour = 11f; System.out.println("CHECK next: iso, day, shader on"); }
                            if (autoStep == 25) { hour = 3f; System.out.println("CHECK next: iso, night, shader on"); }
                            if (autoStep == 26) { enterDirector(win); System.out.println("CHECK next: director, night, shader on"); }
                            if (autoStep == 27) { for (int k = 0; k < 30 && cairn.render.ext.ArfLink.status().contains("pack ARF"); k++) { if (cairn.render.ext.ArfLink.cycle().equals("off")) break; } System.out.println("CHECK next: director, night, shader off"); }
                            if (autoStep == 28) { director = false; glfwSetInputMode(win, GLFW_CURSOR, GLFW_CURSOR_NORMAL); System.out.println("CHECK next: iso, night, shader off"); }
                            if (autoStep >= 2 && autoStep < 18) {
                                if (autoStep == 2) { zombiesOn = false; zs = new float[0][18]; surveyBuildings(); System.out.println("STATS\n" + map.roofStats((int) px, (int) pz, 220)); turn = Float.parseFloat(System.getProperty("cairn.turn", "0")); }
                                hour = 11f; zoom = Float.parseFloat(System.getProperty("cairn.zoom", "1.7"));
                                int bi = (autoStep - 2) / 2;
                                if ((autoStep - 2) % 2 == 0) {
                                    if (bi < survey.size()) { int[] bb = survey.get(bi); px = (bb[0] + bb[2]) / 2f; pz = bb[3] + 2.5f; if (System.getProperty("cairn.corner") != null) { px = bb[2] + 2.5f; } if (System.getProperty("cairn.fp") != null) { px = bb[2] + 3f; pz = bb[3] + 3f; view = ViewMode.FIRST; rig.setMode(view); MouseLook.reset((float) Math.atan2(-1f, -1f), 0.02f); } level = 0; playerZ = 0f; builtLit = -1f; System.out.println("CHECK building " + bi + " x " + bb[0] + "-" + bb[2] + " y " + bb[1] + "-" + bb[3] + " tiles " + bb[4] + " floors " + bb[5]); if (bi == 6) System.out.println("GRID\n" + map.roofGrid(bb[0], bb[1], bb[2], bb[3])); }
                                }
                                menu.action = "look";
                            }
                            }
                        }
                    }
                }
                if (autoStep > (System.getProperty("cairn.tour") != null ? 2 + TOUR_SHOTS : System.getProperty("cairn.livecheck") != null ? LIVE_STEPS : System.getProperty("cairn.modcheck") != null ? 14 : System.getProperty("cairn.fpcheck") != null ? 2 + FP_SHOTS : System.getProperty("cairn.works") != null ? 16 : 30) && pendingSave == null && autoApply == 0) { break; }
            }
            // ---- the same flow with the real mouse and keyboard, only while this window has the focus
            if (robotTest) {
                autoT += dt;
                if (autoT < 0.5f) glfwSetWindowPos(win, 40, 40);     // well clear of the taskbar
                if (!focused && autoT > 2f) { System.out.println("ROBOT: window has no focus, test skipped"); break; }
                if (autoT > autoNext && reloadLeft <= 0f) {
                    glfwGetWindowPos(win, wx, wy);
                    int[][] clicks = {{1000, 300}, {270, 372}, {1425, 845}, {1425, 845}, {1425, 845}, {1425, 845}, {1425, 860}};
                    if (autoStep == 0 && !robotAimed) {
                        robotAimed = true;
                        robot.mouseMove(wx[0] + clicks[0][0], wy[0] + clicks[0][1]);
                        autoStep--;
                    } else if (autoStep < clicks.length) {
                        robot.mouseMove(wx[0] + clicks[autoStep][0], wy[0] + clicks[autoStep][1]);
                        Thread.sleep(120);
                        glfwPollEvents();
                        robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                        Thread.sleep(60);
                        robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                        int[] cw = new int[1], ch = new int[1], fw = new int[1], fh = new int[1];
                        glfwGetWindowSize(win, cw, ch); glfwGetFramebufferSize(win, fw, fh);
                        java.awt.Point ap = java.awt.MouseInfo.getPointerInfo().getLocation();
                        System.out.printf("ROBOT: clicked button %d, screen now %s; cursor seen at %.0f,%.0f window %d,%d size %dx%d framebuffer %dx%d os pointer %d,%d clicks seen %d%n", autoStep, menu.screen, mx[0], my[0], wx[0], wy[0], cw[0], ch[0], fw[0], fh[0], ap.x, ap.y, clicksSeen);
                    } else if (autoStep == clicks.length) {
                        System.out.println("ROBOT: in world " + inWorld + " at " + locationName);
                        System.out.printf("ROBOT: screen %s, points %d, profession %s, name [%s], fps %.0f, clicks seen %d%n", menu.screen, menu.points(), menu.professions.get(menu.profession).name(), menu.name, fpsShown, clicksSeen);
                        testX = px; testZ = pz;
                        if (System.getProperty("cairn.robotFrom") != null) { zombiesOn = false; zs = new float[0][18]; robotGrass(); autoStep = clicks.length + 85; }
                        else robot.keyPress(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 1) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_W);
                        System.out.printf("ROBOT: W moved %.2f tiles%n", Math.hypot(px - testX, pz - testZ));
                        inv.reset();
                        inv.refreshNear(px, pz, level);
                        Inventory.Box fl = inv.floorBox((int) Math.floor(px), (int) Math.floor(pz));
                        fl.items.add(new Inventory.Stack(inv.items.get("Base.Apple")));
                        fl.items.add(new Inventory.Stack(inv.items.get("Base.BaseballBat")));
                        robot.keyPress(java.awt.event.KeyEvent.VK_TAB); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_TAB);
                    } else if (autoStep == clicks.length + 2) {
                        System.out.println("ROBOT: Tab opened the inventory: " + inv.open);
                        inv.openOn(inv.floorBox((int) Math.floor(px), (int) Math.floor(pz)));
                        realClick(robot, win, wx, wy, 1100, 188, false);     // first row on the right: the floor
                    } else if (autoStep == clicks.length + 3) {
                        System.out.println("ROBOT: click took an item, carrying " + inv.carried.size());
                        realClick(robot, win, wx, wy, 1100, 188, false);
                    } else if (autoStep == clicks.length + 4) {
                        System.out.println("ROBOT: second click, carrying " + inv.carried.size());
                        realClick(robot, win, wx, wy, 300, 188, true);       // right-click your first row: the apple
                    } else if (autoStep == clicks.length + 5) {
                        realClick(robot, win, wx, wy, 360, 208, false);      // Eat
                    } else if (autoStep == clicks.length + 6) {
                        System.out.printf("ROBOT: ate from the menu, carrying %d, hunger total %.0f%n", inv.carried.size(), inv.food[0]);
                        realClick(robot, win, wx, wy, 300, 188, true);       // the bat
                    } else if (autoStep == clicks.length + 7) {
                        realClick(robot, win, wx, wy, 360, 208, false);      // Hold
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.Hat_BaseballCap")));
                    } else if (autoStep == clicks.length + 8) {
                        System.out.println("ROBOT: holding " + (inv.equipped == null ? "nothing" : inv.equipped.item.name));
                        realClick(robot, win, wx, wy, 300, 188, true);       // the cap: clothing sorts first
                    } else if (autoStep == clicks.length + 9) {
                        realClick(robot, win, wx, wy, 360, 208, false);      // Wear
                    } else if (autoStep == clicks.length + 10) {
                        System.out.println("ROBOT: wearing " + inv.worn.stream().map(st -> st.item.name).toList());
                        robot.keyPress(java.awt.event.KeyEvent.VK_V); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_V);
                    } else if (autoStep == clicks.length + 11) {
                        System.out.println("ROBOT: V key, vanilla look " + map.vanillaLook + ", view " + view);
                        robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 12) {
                        System.out.println("ROBOT: Esc closed the inventory: " + !inv.open);
                        robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 13) {
                        System.out.println("ROBOT: Esc again opened " + menu.screen);
                        realClick(robot, win, wx, wy, 270, 615, false);      // Look button on the pause menu
                    } else if (autoStep == clicks.length + 14) {
                        System.out.println("ROBOT: Look button, vanilla look " + map.vanillaLook + ", file says " + Files.readString(lookFile));
                        menu.screen = null;
                        // beside a real door
                        int[] rd = null;
                        rsearch:
                        for (int r = 1; r < 80; r++) for (int k = 0; k < 8 * r; k++) {
                            double ang = k * Math.PI * 2 / (8 * r);
                            int tx = (int) Math.floor(px + Math.cos(ang) * r), tz = (int) Math.floor(pz + Math.sin(ang) * r);
                            rd = map.nearestDoor(tx + 0.5f, tz + 0.5f, 0, 0.7f);
                            if (rd != null && !map.blockedAt(rd[0] + 0.5f, rd[1] + 0.5f, 0.28f, 0)) break rsearch;
                            rd = null;
                        }
                        testDoor = rd; px = rd[0] + 0.5f; pz = rd[1] + 0.5f; level = 0; playerZ = 0f;
                        zs = new float[0][18];
                    } else if (autoStep == clicks.length + 15) {
                        robot.keyPress(java.awt.event.KeyEvent.VK_E); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_E);
                    } else if (autoStep == clicks.length + 16) {
                        System.out.println("ROBOT: E on a door, open now " + map.doorOpen(testDoor[0], testDoor[1], 0, testDoor[2] == 1));
                        robot.keyPress(java.awt.event.KeyEvent.VK_E); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_E);
                    } else if (autoStep == clicks.length + 17) {
                        System.out.println("ROBOT: E again, open now " + map.doorOpen(testDoor[0], testDoor[1], 0, testDoor[2] == 1));
                        // the foot of a real staircase
                        testStair = null;
                        s2:
                        for (int r = 1; r < 200; r++) for (int k = 0; k < 8 * r; k++) {
                            double ang = k * Math.PI * 2 / (8 * r);
                            int tx = (int) Math.floor(px + Math.cos(ang) * r), tz = (int) Math.floor(pz + Math.sin(ang) * r);
                            int part = map.stairAt(tx, tz, 0);
                            if (part == 1 || part == 4) { testStair = new int[]{tx, tz, part}; break s2; }
                        }
                        if (testStair[2] == 1) { px = testStair[0] + 0.5f; pz = testStair[1] + 1.4f; } else { px = testStair[0] + 1.4f; pz = testStair[1] + 0.5f; }
                        level = 0; playerZ = map.heightAt(px, pz, 0);
                        robot.keyPress(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 18) {
                        System.out.printf("ROBOT: holding W on the stairs: level %d, height %.2f%n", level, playerZ);
                    } else if (autoStep == clicks.length + 19) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_W);
                        System.out.printf("ROBOT: top of the stairs: level %d, height %.2f at (%.2f, %.2f), stair %s, facing (%.2f, %.2f)%n", level, playerZ, px, pz, java.util.Arrays.toString(testStair), fx, fz);
                        // on the landing and off to one side: you shouldn't need to line up
                        if (testStair[2] == 1) { px = testStair[0] - 0.4f; pz = testStair[1] - 2.45f; } else { px = testStair[0] - 2.45f; pz = testStair[1] - 0.4f; }
                        if (map.blockedAt(px, pz, 0.25f, 1)) { if (testStair[2] == 1) px = testStair[0] + 0.5f; else pz = testStair[1] + 0.5f; }
                        level = 1; playerZ = map.heightAt(px, pz, 1);
                        System.out.printf("ROBOT: stood on the landing at (%.2f, %.2f), blocked there %s%n", px, pz, map.blockedAt(px, pz, 0.25f, 1));
                        robot.keyPress(java.awt.event.KeyEvent.VK_S);
                    } else if (autoStep == clicks.length + 20) {
                        System.out.printf("ROBOT: holding S: level %d, height %.2f%n", level, playerZ);
                    } else if (autoStep == clicks.length + 21) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_S);
                        System.out.printf("ROBOT: back down: level %d, height %.2f at (%.2f, %.2f)%n", level, playerZ, px, pz);
                        for (int dir = 0; dir < 4; dir++) {
                            float[] sim = {px, pz, level};
                            float ddx = dir == 0 ? 0.03f : dir == 1 ? -0.03f : 0f, ddz = dir == 2 ? 0.03f : dir == 3 ? -0.03f : 0f;
                            for (int k = 0; k < 150; k++) sim = map.step(sim[0], sim[1], (int) sim[2], ddx, ddz, 0.28f);
                            System.out.printf("ROBOT: walking straight %d from there ends level %d at (%.2f, %.2f)%n", dir, (int) sim[2], sim[0], sim[1]);
                        }
                        testWindow = null;
                        rw:
                        for (int r = 1; r < 120; r++) for (int k = 0; k < 8 * r; k++) {
                            double ang = k * Math.PI * 2 / (8 * r);
                            int tx = (int) Math.floor(px + Math.cos(ang) * r), tz = (int) Math.floor(pz + Math.sin(ang) * r);
                            int[] w = map.nearestWindow(tx + 0.5f, tz + 0.5f, 0, 0.6f);
                            if (w == null || !map.windowCanOpen(map.windowSprite(w[0], w[1], 0, w[2] == 1))) continue;
                            float ax = w[0] + 0.5f, az = w[1] + 0.5f, bx = w[2] == 1 ? ax : ax - 1f, bz = w[2] == 1 ? az - 1f : az;
                            if (map.blockedAt(ax, az, 0.28f, 0) || map.blockedAt(bx, bz, 0.28f, 0) || !map.inside(ax, az, 0)) continue;
                            testWindow = w; px = ax; pz = az; level = 0; playerZ = 0f; break rw;
                        }
                        Thread.sleep(200);
                    } else if (autoStep == clicks.length + 22) {
                        System.out.println("ROBOT: at a window, prompt " + (windowNear == null ? "none" : windowPrompt()));
                        robot.keyPress(java.awt.event.KeyEvent.VK_E); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_E);
                    } else if (autoStep == clicks.length + 23) {
                        System.out.println("ROBOT: E opened it, state " + map.windowState(testWindow[0], testWindow[1], 0, testWindow[2] == 1));
                        System.out.printf("ROBOT: before climbing (%.2f, %.2f)%n", px, pz);
                        robot.keyPress(java.awt.event.KeyEvent.VK_E); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_E);
                    } else if (autoStep == clicks.length + 24) {
                        System.out.printf("ROBOT: E climbed: (%.2f, %.2f) inside %s%n", px, pz, map.inside(px, pz, 0));
                        robot.keyPress(java.awt.event.KeyEvent.VK_G); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_G);
                    } else if (autoStep == clicks.length + 25) {
                        System.out.println("ROBOT: G closed it, state " + map.windowState(testWindow[0], testWindow[1], 0, testWindow[2] == 1));
                        robot.keyPress(java.awt.event.KeyEvent.VK_G); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_G);
                    } else if (autoStep == clicks.length + 26) {
                        System.out.println("ROBOT: G smashed it, state " + map.windowState(testWindow[0], testWindow[1], 0, testWindow[2] == 1));
                        zs = new float[0][18]; needs.tired = 0.9f; needs.thirst = 0.6f;
                        rq:
                        for (int r = 1; r < 200; r++) for (int k = 0; k < 8 * r; k++) {
                            double ang = k * Math.PI * 2 / (8 * r);
                            float tx = (float) Math.floor(px + Math.cos(ang) * r) + 0.5f, tz = (float) Math.floor(pz + Math.sin(ang) * r) + 0.5f;
                            if (!map.blockedAt(tx, tz, 0.28f, 0) && map.within(tx, tz, 0, 1.5f, map.waterTiles, map.dirtyWater)) { px = tx; pz = tz; level = 0; playerZ = 0f; break rq; }
                        }
                        Thread.sleep(100);
                    } else if (autoStep == clicks.length + 27) {
                        System.out.printf("ROBOT: by water %s, thirst %.2f%n", waterNear, needs.thirst);
                        robot.keyPress(java.awt.event.KeyEvent.VK_Q); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_Q);
                    } else if (autoStep == clicks.length + 28) {
                        System.out.printf("ROBOT: Q drank, thirst %.2f%n", needs.thirst);
                        robot.keyPress(java.awt.event.KeyEvent.VK_Z); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_Z);
                    } else if (autoStep == clicks.length + 29) {
                        System.out.printf("ROBOT: Z, asleep %s, hour %.2f%n", needs.asleep, hour);
                    } else if (autoStep == clicks.length + 30) {
                        System.out.printf("ROBOT: still asleep %s, hour %.2f, tired %.2f%n", needs.asleep, hour, needs.tired);
                        robot.keyPress(java.awt.event.KeyEvent.VK_Z); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_Z);
                    } else if (autoStep == clicks.length + 31) {
                        System.out.printf("ROBOT: Z again, asleep %s%n", needs.asleep);
                        robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT); robot.keyPress(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 32) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_W); robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT);
                        System.out.printf("ROBOT: breath after a short sprint %.2f, sound played %d, loudest %.2f%n", needs.endurance, Sound.played, Sound.peak);
                        health.add(Health.L_ARM, Health.CUT);
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.Bandage")));
                        robot.keyPress(java.awt.event.KeyEvent.VK_H); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_H);
                    } else if (autoStep == clicks.length + 33) {
                        System.out.printf("ROBOT: H opened health %s, bleeding %d%n", healthOpen, health.bleedingLevel());
                        float bb = W / 2f + 500f - 170f + 70f, yy = H / 2f - 300f + 84f + 16f;
                        realClick(robot, win, wx, wy, (int) bb, (int) yy, false);
                    } else if (autoStep == clicks.length + 34) {
                        System.out.printf("ROBOT: clicked Bandage, bleeding %d, wounds %d%n", health.bleedingLevel(), health.wounds.size());
                        robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 35) {
                        System.out.printf("ROBOT: Esc closed health %s, pause menu %s%n", !healthOpen, menu.isOpen());
                        zs = new float[0][18]; hp = 100f; health.reset();
                        Inventory.Stack rg = new Inventory.Stack(inv.items.get("Base.Pistol")); inv.carried.add(rg); inv.equipped = rg;
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.Bullets9mmBox")));
                        robot.keyPress(java.awt.event.KeyEvent.VK_R); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_R);
                    } else if (autoStep == clicks.length + 36) {
                        System.out.printf("ROBOT: R reloaded: %d in the gun, %d more%n", inv.equipped.ammo, roundsCarried(inv.equipped.item.ammoType));
                        rounds0 = inv.equipped.ammo;
                        robot.keyPress(java.awt.event.KeyEvent.VK_SPACE); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_SPACE);
                    } else if (autoStep == clicks.length + 37) {
                        System.out.printf("ROBOT: Space fired: %d to %d%n", rounds0, inv.equipped.ammo);
                        inv.equipped = null;
                        vehicles.spawnNear(px, pz, map);
                        // beside the car with the longest clear road ahead of it
                        Vehicles.Car rc = null; float bestRoom = -1f;
                        for (Vehicles.Car c : vehicles.cars) {
                            float sy = (float) Math.sin(c.yaw), cy = (float) Math.cos(c.yaw), room = 0f;
                            while (room < 20f && !map.blockedAt(c.x + sy * (c.kind.halfL + room), c.z + cy * (c.kind.halfL + room), 0.9f, 0)) room += 1f;
                            if (room > bestRoom && Math.hypot(c.x - px, c.z - pz) < 110f) { bestRoom = room; rc = c; }
                        }
                        testCar = rc;
                        float sy = (float) Math.sin(rc.yaw), cy = (float) Math.cos(rc.yaw);
                        rc.fuel = 0.8f; rc.body = 100f;
                        px = rc.x + cy * (rc.kind.halfW + 0.7f); pz = rc.z - sy * (rc.kind.halfW + 0.7f);
                        if (map.blockedAt(px, pz, 0.28f, 0)) { px = rc.x - cy * (rc.kind.halfW + 0.7f); pz = rc.z + sy * (rc.kind.halfW + 0.7f); }
                        level = 0; playerZ = 0f; hour = 11f;
                        System.out.printf("ROBOT: at %s with %.0f tiles clear ahead%n", rc.kind.id, bestRoom);
                        Thread.sleep(200);
                    } else if (autoStep == clicks.length + 38) {
                        System.out.println("ROBOT: near a car " + (vehicles.near != null) + ", doors " + (doorNear != null) + ", windows " + (windowNear != null));
                        robot.keyPress(java.awt.event.KeyEvent.VK_E); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_E);
                    } else if (autoStep == clicks.length + 39) {
                        System.out.println("ROBOT: E got in: " + (vehicles.driving != null));
                        carX = testCar.x; carZ = testCar.z;
                        robot.keyPress(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 40) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_W);
                        System.out.printf("ROBOT: W drove: moved %.1f, speed %.1f, body %.0f%n", Math.hypot(testCar.x - carX, testCar.z - carZ), testCar.speed, testCar.body);
                        carYaw = testCar.yaw;
                        testCar.speed = Math.max(testCar.speed, 5f);
                        robot.keyPress(java.awt.event.KeyEvent.VK_D);
                    } else if (autoStep == clicks.length + 41) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_D);
                        System.out.printf("ROBOT: D steered: yaw %.2f to %.2f, right turn is downwards%n", carYaw, testCar.yaw);
                        robot.keyPress(java.awt.event.KeyEvent.VK_SPACE);
                    } else if (autoStep == clicks.length + 42) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_SPACE);
                        System.out.printf("ROBOT: Space braked: speed %.2f, sound played %d%n", testCar.speed, Sound.played);
                        robot.keyPress(java.awt.event.KeyEvent.VK_E); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_E);
                    } else if (autoStep == clicks.length + 43) {
                        System.out.println("ROBOT: E got out: " + (vehicles.driving == null));
                        robot.keyPress(java.awt.event.KeyEvent.VK_K); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_K);
                    } else if (autoStep == clicks.length + 44) {
                        System.out.println("ROBOT: K opened skills: " + skillsOpen);
                        robot.keyPress(java.awt.event.KeyEvent.VK_B); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_B);
                    } else if (autoStep == clicks.length + 45) {
                        System.out.println("ROBOT: B opened crafting: " + craftOpen + ", skills closed " + !skillsOpen);
                        robot.keyPress(java.awt.event.KeyEvent.VK_B); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_B);
                        for (String id : new String[]{"Base.Hammer", "Base.Plank", "Base.Nails"}) inv.carried.add(new Inventory.Stack(inv.items.get(id)));
                        int[] rd2 = null;
                        for (int r = 1; r < 90 && rd2 == null; r++) for (int k = 0; k < 8 * r && rd2 == null; k++) {
                            double ang = k * Math.PI * 2 / (8 * r);
                            int tx = (int) Math.floor(px + Math.cos(ang) * r), tz = (int) Math.floor(pz + Math.sin(ang) * r);
                            int[] c = map.nearestDoor(tx + 0.5f, tz + 0.5f, 0, 0.7f);
                            if (c != null && !map.blockedAt(c[0] + 0.5f, c[1] + 0.5f, 0.28f, 0) && map.nearestWindow(c[0] + 0.5f, c[1] + 0.5f, 0, 1.3f) == null) rd2 = c;
                        }
                        testDoor = rd2; px = rd2[0] + 0.5f; pz = rd2[1] + 0.5f;
                        Thread.sleep(100);
                    } else if (autoStep == clicks.length + 46) {
                        System.out.println("ROBOT: at a door " + (doorNear != null));
                        robot.keyPress(java.awt.event.KeyEvent.VK_X); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_X);
                    } else if (autoStep == clicks.length + 47) {
                        System.out.println("ROBOT: X barricaded: " + map.barricades);
                        map.barricades.clear(); builtLit = -1f;
                        px += 0f;
                        // ---- right mouse aims at the pointer
                        Inventory.Stack rgun = new Inventory.Stack(inv.items.get("Base.Pistol")); rgun.ammo = 15; inv.carried.add(rgun); inv.equipped = rgun;
                        testFx = fx; testFz = fz;
                        robot.mouseMove(wx[0] + 1300, wy[0] + 200); Thread.sleep(80);
                        robot.mousePress(java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
                    } else if (autoStep == clicks.length + 48) {
                        System.out.printf("ROBOT: right mouse held: aiming %s, facing (%.2f, %.2f) was (%.2f, %.2f), pointer at (%.1f, %.1f), you (%.1f, %.1f), spread %.1f%n", aiming, fx, fz, testFx, testFz, aimX, aimZ, px, pz, spreadDegrees());
                        rounds0 = inv.equipped.ammo;
                        robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(60); robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                    } else if (autoStep == clicks.length + 49) {
                        robot.mouseRelease(java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
                        System.out.printf("ROBOT: left click fired %d to %d%n", rounds0, inv.equipped.ammo);
                        robot.keyPress(java.awt.event.KeyEvent.VK_1); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_1);
                    } else if (autoStep == clicks.length + 50) {
                        System.out.println("ROBOT: key 1 now holding " + (inv.equipped == null ? "nothing" : inv.equipped.item.name));
                        robot.keyPress(java.awt.event.KeyEvent.VK_F1); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_F1);
                    } else if (autoStep == clicks.length + 51) {
                        System.out.println("ROBOT: F1 opened " + menu.screen);
                        realClick(robot, win, wx, wy, 300, 160 + 7 * 39 + 15, false);     // the Reload line
                    } else if (autoStep == clicks.length + 52) {
                        System.out.println("ROBOT: waiting for a key for " + menu.waitingFor);
                        robot.keyPress(java.awt.event.KeyEvent.VK_P); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_P);
                    } else if (autoStep == clicks.length + 53) {
                        System.out.println("ROBOT: reload is now " + Controls.of("reload") + ", waiting " + menu.waitingFor);
                        Controls.reset();
                        robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 54) {
                        System.out.println("ROBOT: Esc back to " + menu.screen);
                        menu.screen = null; menu.action = "resume";
                        Thread.sleep(50);
                        robot.keyPress(java.awt.event.KeyEvent.VK_M); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_M);
                    } else if (autoStep == clicks.length + 55) {
                        System.out.println("ROBOT: M opened the map " + worldMap.open + ", ready " + worldMap.isReady());
                        testX = px; testZ = pz;
                        realClick(robot, win, wx, wy, 100, 66 + 9 * 42 + 15, false);      // Rosewood in the list
                    } else if (autoStep == clicks.length + 56) {
                        System.out.println("ROBOT: clicked a town: mark " + java.util.Arrays.toString(worldMap.marker));
                        realClick(robot, win, wx, wy, 1500, 850, false);                  // the travel button
                    } else if (autoStep == clicks.length + 57) {
                        System.out.printf("ROBOT: travelled from (%.0f, %.0f) to (%.0f, %.0f), %s, map open %s%n", testX, testZ, px, pz, locationName, worldMap.open);
                        robotGrass();
                        zombiesOn = false; zs = new float[0][18]; hour = 11f;
                        inv.carried.clear(); inv.worn.clear(); inv.equipped = null;
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.Shovel")));
                        tapKey(robot, java.awt.event.KeyEvent.VK_TAB);
                    } else if (autoStep == clicks.length + 58) {
                        realClick(robot, win, wx, wy, 300, 188, true);
                    } else if (autoStep == clicks.length + 59) {
                        System.out.println("ROBOT: spade menu " + inv.lastOpts);
                        realClick(robot, win, wx, wy, 360, 208 + 36 * inv.lastOpts.indexOf("Dig a plot here"), false);
                    } else if (autoStep == clicks.length + 60) {
                        System.out.println("ROBOT: busy [" + land.busyLabel + "]");
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/1_digging.jpg");
                    } else if (autoStep == clicks.length + 61) {
                    } else if (autoStep == clicks.length + 62) {
                        System.out.println("ROBOT: plots dug " + land.plots.size());
                        inv.carried.clear();
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.CarrotSeed")));
                        realClick(robot, win, wx, wy, 300, 188, true);
                    } else if (autoStep == clicks.length + 63) {
                        System.out.println("ROBOT: seed menu " + inv.lastOpts);
                        realClick(robot, win, wx, wy, 360, 208 + 36 * inv.lastOpts.indexOf("Plant it"), false);
                    } else if (autoStep == clicks.length + 64) {
                        Land.Plot rp = land.plots.isEmpty() ? null : land.plots.get(0);
                        System.out.println("ROBOT: planted " + (rp == null || rp.crop == null ? "nothing" : rp.crop.id()) + ", seeds left " + inv.carried.size());
                        Inventory.Stack rb = new Inventory.Stack(inv.items.get("Base.WaterBottle")); rb.ammo = 5; inv.carried.add(rb);
                        rp.water = 0f;
                        tapKey(robot, java.awt.event.KeyEvent.VK_TAB);
                    } else if (autoStep == clicks.length + 65) {
                        Land.Plot rp = land.plots.get(0);
                        px = rp.x + 0.5f; pz = rp.z + 1.2f;
                        System.out.println("ROBOT: inventory shut " + !inv.open + ", prompt [" + land.prompt(map, inv, px, pz, level) + "]");
                        tapKey(robot, java.awt.event.KeyEvent.VK_J);
                    } else if (autoStep == clicks.length + 66) {
                        Land.Plot rp = land.plots.get(0);
                        System.out.printf("ROBOT: J watered: soil %.2f, bottle %s%n", rp.water, Land.label(inv.carried.get(0)));
                        rp.grown = rp.crop.hours() + 1f; land.tick(0.01f, false, 25f, 6, inv, true, rnd);
                        System.out.println("ROBOT: ripe prompt [" + land.prompt(map, inv, px, pz, level) + "]");
                        tapKey(robot, java.awt.event.KeyEvent.VK_J);
                    } else if (autoStep == clicks.length + 67) {
                        System.out.println("ROBOT: busy [" + land.busyLabel + "]");
                    } else if (autoStep == clicks.length + 68) {
                    } else if (autoStep == clicks.length + 69) {
                        System.out.println("ROBOT: harvested; carrying " + inv.carried.stream().map(st -> st.item.name).toList());
                        inv.carried.clear();
                        Inventory.Stack rb = new Inventory.Stack(inv.items.get("Base.WaterBottle")); inv.carried.add(rb);
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.FishingRod")));
                        boolean wet = false;
                        s69:
                        for (int r = 1; r < 400; r++) for (int k = 0; k < 8 * r; k++) {
                            double ang = k * Math.PI * 2 / (8 * r);
                            float tx = (float) Math.floor(px + Math.cos(ang) * r) + 0.5f, tz = (float) Math.floor(pz + Math.sin(ang) * r) + 0.5f;
                            if (!map.blockedAt(tx, tz, 0.3f, 0) && map.waterWithin(tx, tz, 0, 2.2f) && !map.within(tx, tz, 0, 1.5f, map.cleanWater, null)) { px = tx; pz = tz; playerZ = 0f; level = 0; wet = true; break s69; }
                        }
                        System.out.println("ROBOT: found water to stand by " + wet + " at " + px + "," + pz);
                        needs.thirst = 0.8f; health.sick = 0f;
                    } else if (autoStep == clicks.length + 70) {
                        System.out.println("ROBOT: near the river " + riverNear + ", prompt [" + land.prompt(map, inv, px, pz, level) + "]");
                        tapKey(robot, java.awt.event.KeyEvent.VK_Q);
                    } else if (autoStep == clicks.length + 71) {
                        System.out.printf("ROBOT: Q at the river: thirst %.2f, sick %.2f, bottle%s%n", needs.thirst, health.sick, Land.label(inv.carried.get(0)));
                        tapKey(robot, java.awt.event.KeyEvent.VK_J);
                    } else if (autoStep == clicks.length + 72) {
                        System.out.println("ROBOT: busy [" + land.busyLabel + "]");
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/2_fishing.jpg");
                        robot.keyPress(java.awt.event.KeyEvent.VK_W); Thread.sleep(250); robot.keyRelease(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 73) {
                        System.out.println("ROBOT: walking off stopped it: busy [" + land.busyLabel + "]");
                        tapKey(robot, java.awt.event.KeyEvent.VK_J);
                        autoNext = autoT + 16f;
                        autoStep++;
                        continue;
                    } else if (autoStep == clicks.length + 74) {
                        System.out.printf("ROBOT: fished: Fishing xp %.0f, carrying %s%n", skills.xp.getOrDefault("Fishing", 0f), inv.carried.stream().map(st -> st.item.name).toList());
                        robotGrass();
                        inv.carried.clear();
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.Log")));
                        inv.carried.add(new Inventory.Stack(inv.items.get("Base.Matches")));
                        tapKey(robot, java.awt.event.KeyEvent.VK_J);
                    } else if (autoStep == clicks.length + 75) {
                        System.out.println("ROBOT: busy [" + land.busyLabel + "]");
                    } else if (autoStep == clicks.length + 76) {
                    } else if (autoStep == clicks.length + 77) {
                        System.out.printf("ROBOT: searched: Foraging xp %.0f, carrying %s%n", skills.xp.getOrDefault("PlantScavenging", 0f), inv.carried.stream().map(st -> st.item.name).toList());
                        inv.carried.removeIf(st -> !st.item.id.equals("Base.Log") && !st.item.id.equals("Base.Matches"));
                        tapKey(robot, java.awt.event.KeyEvent.VK_TAB);
                    } else if (autoStep == clicks.length + 78) {
                        realClick(robot, win, wx, wy, 300, 188, true);
                    } else if (autoStep == clicks.length + 79) {
                        System.out.println("ROBOT: first row menu " + inv.lastOpts);
                        if (inv.lastOpts.contains("Make or feed a fire")) realClick(robot, win, wx, wy, 360, 208 + 36 * inv.lastOpts.indexOf("Make or feed a fire"), false);
                        else { realClick(robot, win, wx, wy, 900, 860, false); autoStep = clicks.length + 80; }
                    } else if (autoStep == clicks.length + 80) {
                        autoStep = clicks.length + 83;
                    } else if (autoStep == clicks.length + 81) {
                        realClick(robot, win, wx, wy, 300, 228, true);
                    } else if (autoStep == clicks.length + 82) {
                        System.out.println("ROBOT: second row menu " + inv.lastOpts);
                        realClick(robot, win, wx, wy, 360, 248 + 36 * inv.lastOpts.indexOf("Make or feed a fire"), false);
                    } else if (autoStep == clicks.length + 83) {
                        System.out.println("ROBOT: busy [" + land.busyLabel + "]");
                    } else if (autoStep == clicks.length + 84) {
                    } else if (autoStep == clicks.length + 85) {
                        System.out.println("ROBOT: fires lit " + land.fires.size() + ", warmth here " + land.warmth(px, pz));
                        tapKey(robot, java.awt.event.KeyEvent.VK_TAB);
                        hour = 22f;
                    } else if (autoStep == clicks.length + 86) {
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/3_fire_night.jpg");
                        testView = view;
                        tapKey(robot, java.awt.event.KeyEvent.VK_F7);
                    } else if (autoStep == clicks.length + 87) {
                        System.out.println("ROBOT: F7 tap changed camera " + testView + " to " + view + ", menu open " + cairnMenu.open);
                        tapKey(robot, java.awt.event.KeyEvent.VK_F7);
                    } else if (autoStep == clicks.length + 88) {
                        System.out.println("ROBOT: second tap, camera " + view);
                        robot.keyPress(java.awt.event.KeyEvent.VK_F7); Thread.sleep(40);
                    } else if (autoStep == clicks.length + 89) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_F7);
                        System.out.println("ROBOT: holding F7 opened the Cairn menu: " + cairnMenu.open + ", camera " + view);
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/4_cairn_menu.jpg");
                    } else if (autoStep == clicks.length + 90) {
                        realClick(robot, win, wx, wy, 300, 60 + 66 + 48 + 20, false);   // the second tab
                    } else if (autoStep == clicks.length + 91) {
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/5_cairn_menu_tab.jpg");
                        tapKey(robot, java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 92) {
                        System.out.println("ROBOT: Esc closed the Cairn menu: " + !cairnMenu.open + ", pause menu " + menu.isOpen());
                        hour = 11f;
                        tapKey(robot, java.awt.event.KeyEvent.VK_T);
                    } else if (autoStep == clicks.length + 93) {
                        System.out.println("ROBOT: T opened typing: " + chat.open);
                        typeText(robot, "hello");
                        tapKey(robot, java.awt.event.KeyEvent.VK_ENTER);
                    } else if (autoStep == clicks.length + 94) {
                        System.out.println("ROBOT: Enter closed it: " + !chat.open);
                        tapKey(robot, java.awt.event.KeyEvent.VK_SLASH);
                    } else if (autoStep == clicks.length + 95) {
                        System.out.println("ROBOT: slash opened typing: " + chat.open);
                        typeText(robot, "time 3");
                        tapKey(robot, java.awt.event.KeyEvent.VK_ENTER);
                    } else if (autoStep == clicks.length + 96) {
                        System.out.printf("ROBOT: /time 3: hour %.1f%n", hour);
                        tapKey(robot, java.awt.event.KeyEvent.VK_SLASH);
                        typeText(robot, "give carr");
                        tapKey(robot, java.awt.event.KeyEvent.VK_TAB);
                    } else if (autoStep == clicks.length + 97) {
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/6_typing.jpg");
                        System.out.println("ROBOT: map stayed shut while typing: " + !worldMap.open + ", typing open " + chat.open);
                        inv.carried.clear();
                        tapKey(robot, java.awt.event.KeyEvent.VK_ENTER);
                    } else if (autoStep == clicks.length + 98) {
                        System.out.println("ROBOT: /give with Tab: carrying " + inv.carried.stream().map(st -> st.item.name).toList() + ", walk blocked while typing checked next");
                        tapKey(robot, java.awt.event.KeyEvent.VK_T);
                        testX = px; testZ = pz;
                        robot.keyPress(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 99) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_W);
                        System.out.printf("ROBOT: W while typing moved %.2f tiles%n", Math.hypot(px - testX, pz - testZ));
                        tapKey(robot, java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 100) {
                        System.out.println("ROBOT: Esc cancelled typing: " + !chat.open + ", pause menu " + menu.isOpen());
                        tapKey(robot, java.awt.event.KeyEvent.VK_SLASH);
                        typeText(robot, "tp rosewood");
                        tapKey(robot, java.awt.event.KeyEvent.VK_ENTER);
                    } else if (autoStep == clicks.length + 101) {
                        System.out.printf("ROBOT: /tp went to (%.0f, %.0f) %s%n", px, pz, locationName);
                        tapKey(robot, java.awt.event.KeyEvent.VK_SLASH);
                        typeText(robot, "nonsense");
                        tapKey(robot, java.awt.event.KeyEvent.VK_ENTER);
                    } else if (autoStep == clicks.length + 102) {
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/7_after_commands.jpg");
                    } else if (autoStep == clicks.length + 103) {
                        testX = px; testZ = pz;
                        robot.keyPress(java.awt.event.KeyEvent.VK_CONTROL); Thread.sleep(40); tapKey(robot, java.awt.event.KeyEvent.VK_F7); Thread.sleep(40); robot.keyRelease(java.awt.event.KeyEvent.VK_CONTROL);
                    } else if (autoStep == clicks.length + 104) {
                        System.out.printf("ROBOT: Ctrl+F7 director %s, menu open %s, camera at (%.0f, %.0f, %.0f)%n", director, cairnMenu.open, dirX, dirY, dirZ);
                        dirFlownFrom = dirX + dirZ;
                        robot.keyPress(java.awt.event.KeyEvent.VK_W);
                    } else if (autoStep == clicks.length + 105) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_W);
                        System.out.printf("ROBOT: W flew the camera %.1f, player moved %.2f%n", Math.abs(dirX + dirZ - dirFlownFrom), Math.hypot(px - testX, pz - testZ));
                        tapKey(robot, java.awt.event.KeyEvent.VK_F8);
                    } else if (autoStep == clicks.length + 106) {
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/8_director_shader.jpg");
                    } else if (autoStep == clicks.length + 107) {
                        tapKey(robot, java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 108) {
                        System.out.println("ROBOT: Esc left director: " + !director + ", pause menu " + menu.isOpen());
                        pendingSave = java.nio.file.Path.of("F:/cairn-build/editor/shots/autorobot/9_after_director.jpg");
                    } else if (autoStep == clicks.length + 109) {
                        tapKey(robot, java.awt.event.KeyEvent.VK_F8);
                    } else if (autoStep == clicks.length + 110) {
                        robot.keyPress(java.awt.event.KeyEvent.VK_N);
                    } else if (autoStep == clicks.length + 111) {
                        robot.keyRelease(java.awt.event.KeyEvent.VK_N);
                        System.out.println("ROBOT: N opened Build: " + buildOpen + " (key down " + (glfwGetKey(win, GLFW_KEY_N) == GLFW_PRESS) + ", keys " + keys + ", play " + play + ", inWorld " + inWorld + ", was " + was[GLFW_KEY_N] + ", og " + og + ")");
                        tapKey(robot, java.awt.event.KeyEvent.VK_ESCAPE);
                    } else if (autoStep == clicks.length + 112) {
                        System.out.println("ROBOT: Esc closed Build: " + !buildOpen + ", pause menu " + menu.isOpen());
                        inv.carried.clear();
                        tapKey(robot, java.awt.event.KeyEvent.VK_U);
                    } else if (autoStep == clicks.length + 113) {
                        System.out.println("ROBOT: U with nothing near: busy [" + land.busyLabel + "], no crash");
                        System.out.println("ROBOT: done");
                        break;
                    }
                    autoStep++;
                    autoNext = autoT + 1.5f;
                }
            }

            if (change != 0) {
                int i = 0;
                for (int k = 0; k < cycle.length; k++) if (cycle[k] == view) i = k;
                view = cycle[(i + change) % cycle.length];
                rig.setMode(view);
                wantCapture = view == ViewMode.FIRST;
                if (view == ViewMode.FIRST) MouseLook.reset((float) Math.atan2(fx, fz), 0f);
            }
            if (vpWant != null) {
                view = vpWant; vpWant = null;
                rig.setMode(view);
                wantCapture = view == ViewMode.FIRST;
                if (view == ViewMode.FIRST) MouseLook.reset((float) Math.atan2(fx, fz), 0f);
                menu.toast(view == ViewMode.FIRST ? "First person" : view == ViewMode.THIRD ? "Third person" : "First person off");
            }
            boolean first = view == ViewMode.FIRST;
            viewNow = view;
            syncLuaInv();
            aiming = keys && inWorld && rightNow && !works.active() && !inv.open && !panel() && vehicles.driving == null && !needs.asleep && climbT < 0f;
            aimZoom += ((aiming && first ? 1f : 0f) - aimZoom) * Math.min(1f, dt * 12f);
            if (forceAim >= 0f) { aiming = forceAim > 0.5f; aimZoom = forceAim; }
            // ---- a short right-click (not a held aim) opens the game's right-click menu for the tile under the mouse
            if (rightNow && !ctxRightWas) ctxRightAt = System.nanoTime();
            if (!rightNow && ctxRightWas && inWorld && !first && keys && !inv.open && !panel() && vehicles.driving == null && !needs.asleep
                    && Cairn.contextMenu != null && System.nanoTime() - ctxRightAt < 350_000_000L) {
                cursorAt(win, mx, my);
                float[] g = groundUnder(mx[0], my[0]);
                if (g != null) {
                    try { Cairn.contextMenu.accept(new int[]{(int) Math.floor(g[0]), (int) Math.floor(g[1]), level}); }
                    catch (RuntimeException e) { System.out.println("right-click menu: " + e); }
                }
            }
            ctxRightWas = rightNow;
            // ---- where the mouse is pointing on the ground
            if (inWorld && !first && !inv.open && !panel() && focused && ModelPass.view != null && ModelPass.proj != null) {
                cursorAt(win, mx, my);
                org.joml.Matrix4f unproject = new org.joml.Matrix4f(ModelPass.proj).mul(ModelPass.view).invert();
                org.joml.Vector3f a0 = unproject.transformProject(new org.joml.Vector3f((float) (mx[0] / W * 2 - 1), (float) (1 - my[0] / H * 2), -1f));
                org.joml.Vector3f a1 = unproject.transformProject(new org.joml.Vector3f((float) (mx[0] / W * 2 - 1), (float) (1 - my[0] / H * 2), 1f));
                float planeY = playerZ * CameraRig.LEVEL_HEIGHT + groundHere() + 1.0f;
                if (Math.abs(a1.y - a0.y) > 1e-4f) {
                    float tt = (planeY - a0.y) / (a1.y - a0.y);
                    aimX = a0.x + (a1.x - a0.x) * tt; aimZ = a0.z + (a1.z - a0.z) * tt;
                    float adx = aimX - px, adz = aimZ - pz, adl = (float) Math.hypot(adx, adz);
                    if (adl > 0.3f && (aiming || (keys && leftNow && vehicles.driving == null))) { fx = adx / adl; fz = adz / adl; }
                }
            }

            // ---- mouse
            if (play && !inv.open && !panel() && first && autoDir == null && !wantCapture && leftNow && focused && !VpStyle.ON) wantCapture = true;
            boolean midNow = glfwGetMouseButton(win, GLFW_MOUSE_BUTTON_MIDDLE) == GLFW_PRESS;
            if (VpStyle.ON && first && play && !panel() && !inv.open && midNow && !vpMidWas) wantCapture = !wantCapture;
            vpMidWas = midNow;
            boolean shouldCapture = play && first && wantCapture && focused && autoDir == null && !inv.open && !panel();
            if (shouldCapture != captured) {
                captured = shouldCapture;
                glfwSetInputMode(win, GLFW_CURSOR, captured ? GLFW_CURSOR_DISABLED : GLFW_CURSOR_NORMAL);
                glfwGetCursorPos(win, mx, my);
                lastX = mx[0]; lastY = my[0];
            }
            if (captured) {
                glfwGetCursorPos(win, mx, my);
                MouseLook.addMouse(mx[0] - lastX, my[0] - lastY);
                lastX = mx[0]; lastY = my[0];
            }
            MouseLook.configure(CairnSettings.number("mouseSensitivity", 1f, 0.1f, 5f) * (1f - 0.55f * aimZoom), CairnSettings.flag("invertMouse", false));
            float scopeK = inv.equipped != null && inv.equipped.item.ranged && GunModels.of(people, inv.equipped.item).scopeZoom < 1f ? 0.28f : 0.62f;
            rig.setFov(CairnSettings.fov() * (1f - (1f - scopeK) * aimZoom));

            // ---- turning and zoom outside first person
            if (keys && glfwGetKey(win, Controls.k("turnLeft")) == GLFW_PRESS) turn -= dt * 1.6f;
            if (keys && glfwGetKey(win, Controls.k("turnRight")) == GLFW_PRESS) turn += dt * 1.6f;
            rig.setIsoYaw(turn);
            if (inWorld && !first && !panel() && !inv.open && glfwGetMouseButton(win, GLFW_MOUSE_BUTTON_MIDDLE) == GLFW_PRESS) {
                cursorAt(win, mx, my);
                if (middleDown) turn += (float) (mx[0] - middleX) * 0.005f;
                middleX = mx[0]; middleDown = true;
            } else middleDown = false;
            float wheelNow = wheel[0];
            if (inv.open || panel()) wheel[0] = 0f;
            if (director) { dirSpeed = Math.max(1f, Math.min(80f, dirSpeed * (float) Math.pow(1.2, wheelNow))); wheel[0] = 0f; directorFrame(win, realDt); }
            if (wheel[0] != 0f) { zoom = Math.max(0.7f, Math.min(4f, zoom * (float) Math.pow(0.88, wheel[0]))); wheel[0] = 0f; }

            // ---- walking: relative to where you look in first person, to the screen otherwise
            float fwdX, fwdZ;
            if (first) { fwdX = MouseLook.forwardX(); fwdZ = MouseLook.forwardY(); }
            else {
                float c = (float) Math.cos(turn), n = (float) Math.sin(turn);
                fwdX = -(c - n) / (float) Math.sqrt(2);
                fwdZ = -(n + c) / (float) Math.sqrt(2);
            }
            float rightX = -fwdZ, rightZ = fwdX;
            float mv = 0, ms = 0;
            if (keys) {
                if (glfwGetKey(win, Controls.k("forward")) == GLFW_PRESS) mv += 1;
                if (glfwGetKey(win, Controls.k("back")) == GLFW_PRESS) mv -= 1;
                if (glfwGetKey(win, Controls.k("right")) == GLFW_PRESS) ms += 1;
                if (glfwGetKey(win, Controls.k("left")) == GLFW_PRESS) ms -= 1;
            }
            if (Cairn.keysOff) { mv = 0; ms = 0; }
            if (climbT >= 0f || needs.asleep) { mv = 0; ms = 0; }
            if (vehicles.driving != null) {
                float turned = vehicles.drive(mv, -ms, keys && glfwGetKey(win, Controls.k("attack")) == GLFW_PRESS, dt * (play ? 1f : 0f), map);
                if (first && turned != 0f) MouseLook.reset((float) Math.atan2(MouseLook.forwardX(), MouseLook.forwardY()) + turned, MouseLook.pitch());
                fx = (float) Math.sin(vehicles.driving.yaw); fz = (float) Math.cos(vehicles.driving.yaw);
                mv = 0; ms = 0;
            }
            // on horseback the keys ride the horse: forward trots (with sneak a walk, with run a gallop), the sides steer
            if (Horses.riding != null) {
                if (Horses.auto != null) { mv = Horses.auto[0]; ms = Horses.auto[1]; }
                Horses.turnNow = ms;
                boolean hRun = Horses.auto != null ? Horses.auto[2] > 0f : keys && glfwGetKey(win, Controls.k("run")) == GLFW_PRESS;
                boolean hSlow = Horses.auto == null && keys && glfwGetKey(win, Controls.k("sneak")) == GLFW_PRESS;
                boolean hJump = Horses.auto != null ? Horses.auto[3] > 0f : keys && glfwGetKey(win, Controls.k("jump")) == GLFW_PRESS;
                float turned = Horses.ride(mv, ms, hRun, hSlow, hJump, dt * (play ? 1f : 0f));
                if (first && turned != 0f) MouseLook.reset((float) Math.atan2(MouseLook.forwardX(), MouseLook.forwardY()) + turned, MouseLook.pitch());
                mv = 0; ms = 0;
            }
            float dx = fwdX * mv + rightX * ms, dz = fwdZ * mv + rightZ * ms;
            // a mod walking you somewhere (a squad order): the keys win if you press them
            float[] goal = Cairn.walkTo;
            boolean goalRun = false;
            if (goal != null && mv == 0 && ms == 0 && vehicles.driving == null && climbT < 0f && !needs.asleep && play) {
                float gx = goal[0] - px, gz = goal[1] - pz, gl = (float) Math.hypot(gx, gz);
                if (gl < 0.4f) { Cairn.walkTo = null; Cairn.walkWay.reset(); }
                else {
                    float[] w = Cairn.walkWay.next(px, pz, level, goal[0], goal[1], dt);
                    if (w != null) { gx = w[0] - px; gz = w[1] - pz; }
                    dx = gx; dz = gz; goalRun = Cairn.walkRun;
                }
            } else if (goal != null && (mv != 0 || ms != 0)) Cairn.walkTo = null;
            rightXNow = rightX; rightZNow = rightZ;
            float l = (float) Math.hypot(dx, dz);
            // sitting or in an emote: pressing to move gets you up first (with the get-up move), then you walk
            if (l > 0.01f && Poses.active() && vehicles.driving == null) { Poses.standUp(); dx = 0f; dz = 0f; l = 0f; }
            Poses.step(dt);
            float wantVX = 0f, wantVZ = 0f;
            if (l > 0.01f) {
                dx /= l; dz /= l;
                sneaking = glfwGetKey(win, Controls.k("sneak")) == GLFW_PRESS;
                float speed = Chat.speed * (sneaking ? 1.7f : (glfwGetKey(win, Controls.k("run")) == GLFW_PRESS || goalRun) && needs.canRun() && !aiming ? 5.5f * skills.sprint() : aiming ? 2f : 3.2f) * inv.speedFactor() * needs.moveFactor() * health.speedFactor() * Living.snowSlow() * AnimVars.speedScale(running);
                wantVX = dx * speed; wantVZ = dz * speed;
                if (!first && !aiming) {
                    // the body swings round to the way you're heading
                    float have = (float) Math.atan2(fx, fz), want = (float) Math.atan2(dx, dz), da = want - have;
                    while (da > Math.PI) da -= (float) (Math.PI * 2); while (da < -Math.PI) da += (float) (Math.PI * 2);
                    float na = have + da * Math.min(1f, dt * 16f);
                    fx = (float) Math.sin(na); fz = (float) Math.cos(na);
                }
            }
            // weight: you gather speed over a few steps and take a moment to stop
            if (vehicles.driving != null || Horses.riding != null || !play) { velX = 0f; velZ = 0f; }
            else {
                boolean stopping = wantVX == 0f && wantVZ == 0f;
                float k = Math.min(1f, dt * (stopping ? 13f : 10f));
                velX += (wantVX - velX) * k; velZ += (wantVZ - velZ) * k;
                if (stopping && Math.hypot(velX, velZ) < 0.25f) { velX = 0f; velZ = 0f; }
                if (velX != 0f || velZ != 0f) {
                    float bx = px, bz = pz;
                    move(velX * dt, velZ * dt);
                    // walking into a wall takes the speed out of you
                    if (dt > 0f) { float gone = (float) Math.hypot(px - bx, pz - bz) / dt, had = (float) Math.hypot(velX, velZ); if (had > 0.01f && gone < had * 0.5f) { velX *= 0.5f; velZ *= 0.5f; } }
                }
            }
            if (first) { fx = fwdX; fz = fwdZ; }

            if (play && inWorld) {
                updateClimb(dt);
                updateZombies(dt);
                float gameHours = needs.asleep ? dt * SLEEP_HOURS_PER_SECOND : dt * 24f / (dayMinutes * 60f);
                hour += gameHours;
                float threat = 0f;
                if (zombiesOn) for (float[] q : zs) if (Math.abs(q[9] - playerZ) < 1.5f) threat = Math.max(threat, (q[11] >= 2f ? 1f : 0.3f) * (1f - (float) Math.hypot(q[0] - px, q[1] - pz) / 9f));
                if (inv.food[0] != 0f || inv.food[1] != 0f) { needs.consume(inv.food[0], inv.food[1]); inv.food[0] = 0f; inv.food[1] = 0f; }
                needs.hungerRate = skills.hungerRate() * needsFactor; needs.thirstRate = skills.thirstRate() * needsFactor; needs.tiredRate = skills.tiredRate(); needs.panicRate = skills.panicRate() * (skills.has("hemophobic") && health.bleedingLevel() > 0 ? 2f : 1f); needs.breathRate = skills.breath();
                health.healRate = skills.healRate(); health.infectionRate = skills.infection();
                Sound.hearing = skills.hearing();
                // ---- weather, warmth, power and water
                if (!Trailer.on) weather = world.nextWeather(gameHours, weather, rnd);
                boolean underCover = map.inside(px, pz, level);
                float fromCold = world.update(gameHours, world.airTemp(dayNumber, hour, weather) + land.warmth(px, pz), inv.insulation(), underCover, weather > 0, moving, running, needs.asleep, skills.coldFactor());
                hp += fromCold;
                boolean pwNow = world.powerOn(dayNumber), wtNow = world.waterOn(dayNumber);
                if (pwNow != powerWas) { powerWas = pwNow; map.powerOn = pwNow; builtLit = -1f; if (!pwNow) { Sound.play("lightswitch", 0.6f); menu.toast("The power just went out. It isn't coming back."); } }
                if (wtNow != waterWas) { waterWas = wtNow; if (!wtNow) menu.toast("The taps have run dry."); }
                if (craftNow != null) {
                    craftBusy -= dt;
                    if (craftBusy <= 0f) {
                        if (crafting.canMake(craftNow, inv.carried) && Mods.recipeTest(craftNow.id, craftNow.onTest)) {
                            crafting.make(craftNow, inv);
                            Mods.recipeMade(craftNow.id, craftNow.onCreate, new java.util.ArrayList<Object>(crafting.lastMade), new java.util.ArrayList<>(crafting.lastUsed));
                            if (!craftNow.xpSkill.isEmpty()) gain(craftNow.xpSkill, craftNow.xpAmount);
                            Sound.play("PZ_PutInBag", 0.5f);
                            menu.toast("You made: " + craftNow.label);
                        }
                        craftNow = null;
                    }
                }
                landWait += gameHours;
                if (landWait >= 0.2f) { land.tick(landWait, weather > 0, world.airTemp(dayNumber, hour, weather), world.date(dayNumber)[0], inv, world.powerOn(dayNumber), rnd); Living.stepGenerators(landWait, 0f); Living.stepSnow(landWait); landWait = 0f; }
                Living.stepFire(gameHours, weather > 0 && !Living.snowing(), dt);
                Living.burnPeople(dt);
                if (!Living.gens.isEmpty()) Living.stepGenerators(0f, dt);
                if (land.busyDone != null) {
                    land.busyLeft -= dt;
                    if (moving || hurt > 0.5f) { land.busyDone = null; land.busyLabel = null; menu.toast("You stopped."); }
                    else if (land.busyLeft <= 0f) { Runnable done = land.busyDone; land.busyDone = null; land.busyLabel = null; done.run(); }
                }
                float fromNeeds = needs.update(dt, gameHours, running, moving, Math.max(0f, threat));
                if (fromNeeds > 0f && (health.bleedingLevel() > 0 || health.illLevel() >= 2)) fromNeeds = 0f;
                hp = Math.min(100f, hp + fromNeeds + health.update(dt, gameHours));
                if (health.illLevel() > lastIll) menu.toast(health.illLevel() == 1 ? "You feel a little queasy." : health.illLevel() == 2 ? "You're running a fever." : "Something is very wrong with you.");
                lastIll = health.illLevel();
                if (needs.asleep) {
                    boolean close = false;
                    for (float[] q : zs) if (Math.hypot(q[0] - px, q[1] - pz) < 7f) close = true;
                    if (close || hurt > 0.5f) { needs.asleep = false; menu.toast("Something woke you!"); }
                    else if (needs.tired <= 0.03f) { needs.asleep = false; menu.toast("You woke up rested."); }
                }
                if (needs.hungerLevel() > lastHungerLevel && needs.hungerLevel() >= 2) menu.toast("You're getting hungry.");
                if (needs.thirstLevel() > lastThirstLevel && needs.thirstLevel() >= 2) menu.toast("You need a drink.");
                if (needs.tiredLevel() > lastTiredLevel && needs.tiredLevel() >= 2) menu.toast("You need some sleep. Press Z, best near a bed.");
                lastHungerLevel = needs.hungerLevel(); lastThirstLevel = needs.thirstLevel(); lastTiredLevel = needs.tiredLevel();
                if (hour >= 24f) { hour -= 24f; dayNumber++; }
                period = periodFor(hour);
                if (hp <= 0f && Mods.playerDying() && hp > 0f) { }
                else if (hp <= 0f) {
                    deaths++;
                    Mods.playerDied();
                    menu.message = String.format("%s survived until day %d, %02d:%02d, with %d kills.", character, dayNumber, (int) hour, (int) ((hour - (int) hour) * 60f), kills);
                    if (health.illLevel() >= 3) menu.message = String.format("The infection took %s on day %d. Nobody came.", character, dayNumber);
                    menu.screen = GameMenu.Screen.DEAD;
                    wantCapture = false;
                    play = false;
                    Sound.play(Sound.pick("PZ_MaleDeath_0", 7, 1), 0.9f);
                }
                // reach new map cells before you get there
                if (!building && System.currentTimeMillis() > nextCellCheck) {
                    nextCellCheck = System.currentTimeMillis() + 800;
                    if (map.loadAround(px, pz, Math.max(110, BUILD_R + 60))) { map.loadOpenDoorArt(); builtLit = -1f; }
                }
            } else if (!inWorld) {
                turn += dt * 0.035f;           // the title screen slowly looks around
                zoom = 2.3f;
            }
            swingCd = Math.max(0f, swingCd - dt);
            target = play ? findTarget(first) : -1;
            // first person on foot: the jump key jumps (where it's also the attack key, the mouse attacks)
            boolean onFoot = first && vehicles.driving == null && Horses.riding == null && !director && climbT < 0f && !needs.asleep;
            boolean jumpKey = keys && onFoot && glfwGetKey(win, Controls.k("jump")) == GLFW_PRESS;
            // what you're standing on: the ground, or the top of whatever you're above (a crate, a table)
            float floorH = onFoot && level == 0 ? map.platformAt(px, pz, level, jumpH + STEP_UP) : 0f;
            if (jumpKey && !jumpWas && jumpH <= floorH + 0.03f && play) { jumpV = 5.0f; makeNoise(px, pz, 3f); }   // a good metre and a quarter
            jumpWas = jumpKey;
            float jdt = Math.min(dt, 0.05f);
            if (floorH > jumpH && jumpV <= 0f) { jumpH = Math.min(floorH, jumpH + 3.5f * jdt); jumpV = 0f; }     // stepping up onto something low
            else if (jumpH > floorH || jumpV > 0f) {
                float was = jumpH;
                jumpV -= 9.8f * jdt;
                jumpH += jumpV * jdt;
                if (jumpH <= floorH) { jumpH = floorH; jumpV = 0f; if (was > floorH + 0.05f) Sound.play("PZ_FootSteps_Concrete_03", 0.4f); }
            }
            if (!onFoot) { jumpH = 0f; jumpV = 0f; }
            boolean attackIsJump = (onFoot || Horses.riding != null) && Controls.k("attack") == Controls.k("jump");
            boolean hit = keys && (!attackIsJump && glfwGetKey(win, Controls.k("attack")) == GLFW_PRESS
                    || (leftNow && (!first || captured) && !(og && sideHover)));
            aimFirst = first;
            if (!hit) triggerHeld = false;
            if (keys && inWorld && works.active() && !panel() && !inv.open) {
                if (leftNow && !placeLeft) works.confirm(land);
                if (rightNow && !placeRight) works.turn();
            }
            placeLeft = leftNow; placeRight = rightNow;
            if (hit && play && inWorld && !inv.open && !panel() && !Trailer.on && !works.active()) swing();
            gunFlash = Math.max(0f, gunFlash - dt); gunKick = Math.max(0f, gunKick - dt * 7f);
            Guns.update(dt, inv.equipped != null && inv.equipped.item.ranged ? inv.equipped.item : null, running);
            if (Guns.magDropped && !magThrown && inv.equipped != null && inv.equipped.item.ranged) {
                magThrown = true;
                Guns.mags.add(new float[]{Guns.port.x, Guns.port.y - 0.25f, Guns.port.z, -0.5f, (float) Math.atan2(fx, fz), 1.2f});
                Sound.play("stormy9mmClipEject", 0.5f);
            }
            if (!Guns.magDropped) magThrown = false;
            spreadNow = Math.max(0f, spreadNow - dt * (hit ? 2.5f : 7f));
            if (cycleWait > 0f) { cycleWait -= dt; if (cycleWait <= 0f && cycleSound != null) { Sound.play(cycleSound, 0.55f); cycleSound = null; } }
            if (travelWanted != null) { float[] go = travelWanted; travelWanted = null; travel(go); }
            if (reloadLeft > 0f && play) {
                reloadLeft -= dt;
                if (reloadLeft <= 0f && reloading != null) {
                    boolean oneAtATime = Guns.oneAtATime(reloading.item);
                    int got = takeRounds(reloading.item.ammoType, oneAtATime ? 1 : reloading.item.clip - reloading.ammo);
                    reloading.ammo += got;
                    gain("Reloading", oneAtATime ? 0.5f : 2f);
                    if (oneAtATime && got > 0 && reloading.ammo < reloading.item.clip && roundsCarried(reloading.item.ammoType) > 0) {
                        reloadLeft = Math.max(0.45f, 0.75f - 0.03f * skills.of("Reloading"));
                        Guns.reloadTotal = reloadLeft;
                        Sound.play(reloading.item.reloadKind.contains("shotgun") ? "stormyShotgunInsertRound" : "stormyRifleInsertRound", 0.6f);
                    } else {
                    Sound.play(reloading.item.reloadKind.contains("shotgun") ? "stormyShotgunPump" : reloading.item.reloadKind.contains("bolt") ? "stormyRifleCock" : "stormy9mmClipLoad", 0.7f);
                    reloading = null;
                    }
                }
            }
            if (play && inWorld) {
                // Viewpoint style in first person: what you look at, not what's nearest you, gets the keys
                boolean aimPick = VpStyle.ON && viewNow == ViewMode.FIRST && vehicles.driving == null;
                float ax = aimPick ? px + MouseLook.forwardX() * 0.9f : px, az = aimPick ? pz + MouseLook.forwardY() * 0.9f : pz;
                inv.refreshNear(px, pz, level, ax, az);
                doorNear = map.nearestDoor(ax, az, level, aimPick ? 1.3f : 1.5f);
                switchNear = map.nearestSwitch(ax, az, level, aimPick ? 1.1f : 1.2f);
                if (switchNear != null && doorNear != null) {
                    float[] sw = RiverMap.switchPlace(switchNear[0], switchNear[1], switchNear[2]);
                    float dd = (float) Math.hypot(doorNear[0] + (doorNear[2] == 1 ? 0.5f : 0f) - ax, doorNear[1] + (doorNear[2] == 1 ? 0f : 0.5f) - az);
                    if (Math.hypot(sw[0] - ax, sw[1] - az) > dd) switchNear = null; else doorNear = null;
                }
                windowNear = map.nearestWindow(ax, az, level, aimPick ? 1.1f : 1.25f);
                vehicles.spawnNear(px, pz, map);
                if (vehicles.driving == null) vehicles.findNear(px, pz); else vehicles.near = null;
                riverNear = level == 0 && map.waterWithin(px, pz, 0, 2.6f);
                waterNear = map.within(px, pz, level, 1.5f, map.waterTiles, world.waterOn(dayNumber) ? map.dirtyWater : map.noWaterLeft);
                bedNear = map.within(px, pz, level, 1.6f, map.bedTiles, null);
                if (windowNear != null) {
                    float wdist = (float) Math.hypot(windowNear[0] + (windowNear[2] == 1 ? 0.5f : 0f) - ax, windowNear[1] + (windowNear[2] == 1 ? 0f : 0.5f) - az);
                    if (doorNear != null && Math.hypot(doorNear[0] + (doorNear[2] == 1 ? 0.5f : 0f) - ax, doorNear[1] + (doorNear[2] == 1 ? 0f : 0.5f) - az) < wdist) windowNear = null;
                    else doorNear = null;
                    if (windowNear != null && inv.nearestTile != null && Math.hypot(inv.nearestTile[0] + 0.5f - ax, inv.nearestTile[1] + 0.5f - az) < wdist * 0.8f) windowNear = null;
                }
                // the thing nearest you gets the E key
                if (doorNear != null && inv.nearestTile != null) {
                    float dd = (float) Math.hypot(doorNear[0] + (doorNear[2] == 1 ? 0.5f : 0f) - ax, doorNear[1] + (doorNear[2] == 1 ? 0f : 0.5f) - az);
                    float bd2 = (float) Math.hypot(inv.nearestTile[0] + 0.5f - ax, inv.nearestTile[1] + 0.5f - az);
                    if (bd2 < dd) doorNear = null;
                }
            }

            if (pollSettings()) System.out.println("settings changed: picture updated");

            // ---- camera
            float half = orthoHalf * zoom;
            hurt = Math.max(0f, hurt - dt * 1.2f);
            boolean open2 = !director && !first && rig.blend() >= 1f && inWorld && (map.inside(px, pz, level) || level > 0 || map.stairAt((int) Math.floor(px), (int) Math.floor(pz), level) != 0);
            int wantTop = Trailer.on ? Trailer.top : open2 ? level + (map.stairAt((int) Math.floor(px), (int) Math.floor(pz), level) != 0 ? 1 : 0) : RiverMap.LEVELS - 1;
            float wantLit = !inWorld || period != 2 ? 1f : 0.1f;
            if (Trailer.on) period = periodFor(hour);
            // the world is built a little ahead of where you're heading, so its edge stays out of sight at a run or in a car
            float leadX = vehicles.driving != null ? (float) Math.sin(vehicles.driving.yaw) * vehicles.driving.speed : velX, leadZ = vehicles.driving != null ? (float) Math.cos(vehicles.driving.yaw) * vehicles.driving.speed : velZ;
            leadX *= 1.5f; leadZ *= 1.5f;
            float leadMax = BUILD_R * 0.3f, leadLen = (float) Math.hypot(leadX, leadZ);
            if (leadLen > leadMax) { leadX *= leadMax / leadLen; leadZ *= leadMax / leadLen; }
            int bx = (int) (director ? dirX : px + leadX), bz = (int) (director ? dirZ : pz + leadZ);
            lodChecked += dt;
            if (lodChecked > 0.5f && !Trailer.on) {
                lodChecked = 0f;
                int r2 = Math.round(cairn.host.CairnSettings.number("lodDistance", 56f, 40f, 200f) / 4f) * 4;
                if (r2 != BUILD_R && !building) { BUILD_R = r2; try { if (map.loadAround(px, pz, Math.max(110, r2 + 60))) map.loadOpenDoorArt(); } catch (Exception e) { System.out.println("cells not read: " + e); } builtLit = -1f; }
            }
            int moveBy = Math.max(14, BUILD_R / 5);
            boolean stale = Math.abs(bx - builtX) > moveBy || Math.abs(bz - builtZ) > moveBy || wantLit != builtLit || wantTop != topShown || builtVanilla != map.vanillaLook;
            if (stale && !building) {
                building = true;
                builtX = bx; builtZ = bz; builtLit = wantLit; topShown = wantTop; builtVanilla = map.vanillaLook;
                final int o2 = wantTop;
                Thread th = new Thread(() -> {
                    long buildStart = System.currentTimeMillis();
                    try { latest[0] = map.build(bx, bz, BUILD_R, wantLit, o2); if (System.getProperty("cairn.far") != null) System.out.printf("CHECK rebuilt radius %d in %d ms, fps %.0f%n", BUILD_R, System.currentTimeMillis() - buildStart, 1f / Math.max(0.001f, lastDt)); }
                    catch (Throwable e) { System.out.println("world build failed: " + e); e.printStackTrace(System.out); }
                    building = false;
                });
                th.setDaemon(true);
                th.setPriority(Thread.NORM_PRIORITY - 1);      // on a CPU with few fast cores, drawing comes first
                th.start();
            }
            StaticBatch world = latest[0];
            if (Trailer.on) Trailer.stale = stale || building || world == null || !inWorld;
            moving = l > 0.01f || Trailer.walking;
            running = moving && !sneaking && !aiming && (glfwGetKey(win, Controls.k("run")) == GLFW_PRESS && needs.canRun() || Trailer.sprinting);
            // ---- what you sound like, to you and to them
            if (play && inWorld) {
                Sound.listen(px, pz, rightXNow, rightZNow);
                if (moving && climbT < 0f && !needs.asleep) {
                    stepWait -= dt * (running ? 1.55f : sneaking ? 0.6f : 1f);
                    if (stepWait <= 0f) {
                        stepWait = 0.46f;
                        float vol = sneaking ? 0.13f : running ? 0.5f : 0.3f;
                        switch (map.surfaceAt((int) Math.floor(px), (int) Math.floor(pz), level)) {
                            case 0 -> Sound.any("PZ_grassFoot_0", 5, 1, vol);
                            case 1 -> Sound.any("PZ_WoodFoot_0", 7, 1, vol);
                            case 3 -> Sound.any("foottile", 4, 1, vol);
                            default -> Sound.any("PZ_FootSteps_Concrete_0", 8, 1, vol);
                        }
                        makeNoise(px, pz, (sneaking ? 2.5f : running ? 15f : 6f) * skills.noise());
                        if (running) { gain("Sprinting", 0.45f); gain("Fitness", 0.3f); }
                        else if (sneaking) { gain("Sneak", 0.8f); gain("Lightfoot", 0.5f); }
                    }
                }
                breathWait -= dt;
                if (needs.enduranceLevel() >= 3 && breathWait <= 0f) { breathWait = 3.2f; Sound.play(inv.female ? Sound.pick("female_outofbreath_0", 4, 1) : Sound.pick("male_outofbreath_0", 8, 1), 0.4f); }
                boolean in = map.inside(px, pz, level);
                float out = (in ? 0.12f : 0.4f) * (needs.asleep ? 0.3f : 1f);
                Sound.loop("ambientOutsideDayBirds", period == 0 && weather == 0 ? out : 0f);
                Sound.loop("ambientOutsideForestEvening", period == 1 && weather == 0 ? out : 0f);
                Sound.loop("ambientOutsideCricketsNight", period == 2 && weather == 0 ? out : 0f);
                Sound.loop("ambientOutsideLightRainWoods", weather == 1 ? out * 1.2f : 0f);
                Sound.loop("ambientOutsideHeavyRain", weather >= 2 ? out * 1.3f : 0f);
                Sound.loop("ambientInsideWind", in ? 0.16f : 0f);
                Sound.loop("heart", hp < 30f ? 0.45f : 0f);
            }
            if (play) clipTime += dt;
            SwingFeel.update(dt);
            if (inWorld) Net.frame(dt, px, pz, playerZ, (float) Math.atan2(fx, fz), 0);
            if (attackTime >= 0f) { attackTime += SwingFeel.holding() ? 0f : dt; if (hasPeople && attackTime > cAttack.seconds()) attackTime = -1f; }
            // seated, the third-person camera comes round in front and looks back at you (your back is to the wall or the chair)
            float camFx = fx, camFz = fz;
            if (Poses.seated() && view == ViewMode.THIRD) { float[] d = seatedCamDir(); camFx = d[0]; camFz = d[1]; }
            float[] camAt = Cairn.camAt;
            float camPx = camAt != null && !first ? camAt[0] : px, camPz = camAt != null && !first ? camAt[1] : pz;
            CameraState to = rig.pose(view, camPx, camPz, playerZ + (groundHere() + jumpH - Poses.eyeDrop(dt)) / CameraRig.LEVEL_HEIGHT - (vehicles.driving != null ? 0.17f : 0f) + Horses.eyeLift() / CameraRig.LEVEL_HEIGHT, camFx, camFz, half, camRadius(), realDt);
            float blend = rig.blend();
            CameraState from = blend < 1f ? rig.pose(rig.previous(), camPx, camPz, playerZ + (groundHere() + jumpH - Poses.eyeDrop(0f) + Horses.eyeLift()) / CameraRig.LEVEL_HEIGHT, fx, fz, half, camRadius(), 0f) : to;
            if (Trailer.on && Trailer.cam != null) { to = Trailer.cam; from = to; blend = 1f; }
            if (first && !director && !Trailer.on) { to = SwingFeel.apply(to); if (blend >= 1f) from = to; }
            if (!director) lastCam = to;
            else { to = directorCam(); from = to; blend = 1f; }
            draw(world, from, to, blend, !director && (first || (Trailer.on && Trailer.first)));
            fpsShown += (1f / Math.max(realDt, 0.0005f) - fpsShown) * 0.05f;
            if (inWorld && !director) hud(first, fpsShown);
            if (Trailer.on && inWorld) {
                if (view != ViewMode.ISO) { view = ViewMode.ISO; rig.setMode(view); }
            }
            if (inWorld && (play || director)) {
                begin2D();
                if (!Trailer.on) menu.toastFrame(realDt);
                if (!Trailer.on && works.active()) {
                    String what = works.placing != null ? works.placing.label : works.placingItem.item.name;
                    String tip = what + ":  left click to put it in front of you" + (works.placing != null && works.faceNames.length > 1 ? ",  right click to turn it (" + works.faceNames[works.face] + ")" : "") + ",  Esc to cancel";
                    quad(W / 2f - menu.textWidth(tip, 20, false) / 2f - 12f, 110f, W / 2f + menu.textWidth(tip, 20, false) / 2f + 12f, 146f, 0f, 0f, 0f, 0.65f);
                    menu.text(tip, W / 2f - menu.textWidth(tip, 20, false) / 2f, 114f, 20, false, 0.94f, 0.6f, 0.37f);
                }
                if (!Trailer.on && inWorld) chat.frame(realDt);
                if (healthOpen) {
                    cursorAt(win, mx, my);
                    healthScreen(mx[0], my[0], leftNow && !healthLeft);
                    healthLeft = leftNow;
                } else if (worldMap.open) {
                    cursorAt(win, mx, my);
                    worldMap.frame(mx[0], my[0], leftNow, rightNow, wheelNow, px, pz, menu);
                } else if (Cooking.open) {
                    cursorAt(win, mx, my);
                    Cooking.frame(mx[0], my[0], leftNow && !vpLeft);
                    vpLeft = leftNow;
                } else if (VpStyle.open) {
                    cursorAt(win, mx, my);
                    VpStyle.frame(mx[0], my[0], leftNow && !vpLeft, leftNow);
                    vpLeft = leftNow;
                } else if (cairnMenu.open) {
                    cursorAt(win, mx, my);
                    cairnMenu.frame(mx[0], my[0], leftNow && !cairnLeft, leftNow, wheelNow);
                    cairnLeft = leftNow;
                } else if (buildOpen) {
                    cursorAt(win, mx, my);
                    buildScreen(mx[0], my[0], leftNow && !buildLeft, wheelNow);
                    buildLeft = leftNow;
                } else if (skillsOpen) {
                    skillsScreen();
                } else if (craftOpen) {
                    cursorAt(win, mx, my);
                    craftScreen(mx[0], my[0], leftNow && !craftLeft, wheelNow);
                    craftLeft = leftNow;
                } else if (inv.open && luaInvShown) {
                    cursorAt(win, mx, my);
                    invLeft = leftNow; invRight = rightNow;
                } else if (inv.open) {
                    cursorAt(win, mx, my);
                    boolean ld = leftNow, rd = rightNow;
                    inv.frame(mx[0], my[0], ld && !invLeft, rd && !invRight, wheelNow);
                    invLeft = ld; invRight = rd;
                } else {
                    invLeft = true; invRight = true;
                    if (VpStyle.ON && vehicles.driving == null && !inv.open && !panel()) {
                        cursorAt(win, mx, my);
                        boolean lc = leftNow && !vpHotLeft;
                        int pick = VpStyle.hotbar(mx[0], my[0], lc && !captured);
                        if (pick >= 0) pickWeapon(pick);
                    }
                    vpHotLeft = leftNow;
                    String promptNow = Horses.riding != null ? Horses.prompt() : vehicles.driving != null ? Controls.of("interact") + ": get out   |   " + Controls.of("forward") + " " + Controls.of("back") + ": drive   |   " + Controls.of("left") + " " + Controls.of("right") + ": steer   |   " + Controls.of("attack") + ": brake" : switchNear != null ? Controls.of("interact") + ": light switch" : windowNear != null ? windowPrompt() : doorNear != null ? (map.barricades.containsKey(RiverMap.doorKey(doorNear[0], doorNear[1], level, doorNear[2] == 1)) ? "Barricaded (" + map.barricades.get(RiverMap.doorKey(doorNear[0], doorNear[1], level, doorNear[2] == 1)) + " of 4)   |   " + Controls.of("barricade") + ": add   |   " + Controls.of("run") + "+" + Controls.of("barricade") + ": take off" : map.doorOpen(doorNear[0], doorNear[1], level, doorNear[2] == 1) ? Controls.of("interact") + ": close door   |   " + Controls.of("barricade") + ": barricade" : Controls.of("interact") + ": open door   |   " + Controls.of("barricade") + ": barricade") : vehicles.near != null && (inv.nearestTile == null || Math.hypot(inv.nearestTile[0] + 0.5f - px, inv.nearestTile[1] + 0.5f - pz) > 1.1f) ? Controls.of("interact") + ": get in   |   " + Controls.of("smash") + ": pour petrol" : Poses.active() ? Controls.of("interact") + " or move: get up   |   /emote wave, /emote shrug..." : Poses.facingSeat() != null ? Controls.of("interact") + ": sit" + (inv.prompt != null ? "   |   " + inv.prompt : "") : inv.prompt != null ? inv.prompt : Poses.seatNear() != null ? Controls.of("interact") + ": sit" : null;
                    if (promptNow == null && vehicles.driving == null) promptNow = Living.prompt();
                    if (promptNow == null && vehicles.driving == null) promptNow = Broadcasts.prompt();
                    if (promptNow == null && vehicles.driving == null) promptNow = Horses.prompt();
                    if (promptNow == null && vehicles.driving == null) promptNow = Animals.prompt();
                    // a mod's window over the hint bars hides them (they'd draw on top of it)
                    boolean hintsCovered = Cairn.uiAt(W / 2.0, H - 76.0) || Cairn.uiAt(W / 2.0, H - 116.0) || Cairn.modWindowOpen;
                    String promptRaw = promptNow;
                    if (hintsCovered) promptNow = null;
                    if (promptNow != null && !Trailer.on && VpStyle.ON && viewNow == ViewMode.FIRST && vehicles.driving == null) {
                        VpStyle.prompt(promptNow);
                    } else if (promptNow != null && !Trailer.on) {
                        int tw = menu.textWidth(promptNow, 22, false);
                        float up = VpStyle.ON && vehicles.driving == null ? 72f : 0f;     // above the Viewpoint-style hotbar
                        quad((W - tw) / 2f - 16, H - 96 - up, (W + tw) / 2f + 16, H - 56 - up, 0f, 0f, 0f, 0.65f);
                        menu.text(promptNow, (W - tw) / 2f, H - 92 - up, 22, false, 0.95f, 0.93f, 0.9f);
                    }
                    if (vehicles.driving != null) {
                        Vehicles.Car dc = vehicles.driving;
                        menu.text(String.format("%.0f mph   |   Fuel %d%%   |   Body %d%%", Math.abs(dc.speed) * 3.6f, Math.round(dc.fuel * 100f), Math.round(dc.body)), 28, H - 100, 20, false, 0.94f, 0.6f, 0.37f);
                    } else if (inv.equipped != null && inv.equipped.item.ranged && !Trailer.on) menu.text(reloadLeft > 0f ? "Reloading..." : String.format("%s   %d / %d   (%d more)   " + Controls.of("reload") + ": reload", inv.equipped.item.name, inv.equipped.ammo, inv.equipped.item.clip, roundsCarried(inv.equipped.item.ammoType)), 28, H - 100, 18, false, 0.94f, 0.6f, 0.37f);
                    else if (inv.equipped != null && !Trailer.on) menu.text("Holding: " + inv.equipped.item.name, 28, H - 100, 18, false, 0.94f, 0.6f, 0.37f);
                    String landWord = vehicles.driving == null ? land.prompt(map, inv, px, pz, level) : null;
                    int[] liftable = vehicles.driving == null && !works.active() ? works.moveableNear(px, pz, level) : null;
                    String[] benchName = new String[1];
                    works.tagsNear(px, pz, level, benchName);
                    String extra = (liftable != null ? Controls.of("move") + ": pick up " + map.moveName(map.names.get(liftable[3])) + "   " : "") + (benchName[0] != null ? Controls.of("craft") + ": use " + benchName[0] + "   " : "") + (landWord != null ? Controls.of("land") + ": " + landWord + "   " : "") + (waterNear || riverNear ? Controls.of("drink") + (cleanWaterHere() ? ": drink   " : ": drink (not clean)   ") : "") + (needs.tired >= 0.25f ? (bedNear ? Controls.of("sleep") + ": sleep in the bed" : Controls.of("sleep") + ": sleep on the floor") : bedNear ? "Bed" : "");
                    Cairn.prompts = Cairn.splitPrompts(promptRaw, extra);
                    if (!hintsCovered && !extra.isEmpty() && !extra.equals("Bed") && !needs.asleep && !Trailer.on) {
                        int tw = menu.textWidth(extra, 18, false);
                        float up2 = VpStyle.ON && vehicles.driving == null ? 72f : 0f;
                        quad((W - tw) / 2f - 12, H - 130 - up2, (W + tw) / 2f + 12, H - 102 - up2, 0f, 0f, 0f, 0.55f);
                        menu.text(extra, (W - tw) / 2f, H - 128 - up2, 18, false, 0.9f, 0.88f, 0.84f);
                    }
                }
                end2D();
            }
            if (!inWorld) { glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, RW, RH); }
            // ---- the menus
            if (menu.isOpen()) {
                begin2D();
                cursorAt(win, mx, my);
                boolean down = leftNow;
                if (down && !wasDown) clicksSeen++;
                if (cairnMenu.open && !inWorld) {
                    // the full settings menu, opened from the title
                    cairnMenu.frame(mx[0], my[0], down && !wasDown, down, wheelNow);
                    menu.text("Esc: back to the menu", 40, H - 34, 18, false, 0.8f, 0.78f, 0.74f);
                    if (glfwGetKey(win, GLFW_KEY_ESCAPE) == GLFW_PRESS) cairnMenu.open = false;
                } else if (syncFrontEnd()) {
                    // the game's own main menu, options and creators (its Lua), instead of Cairn's title
                    Cairn.frontEnd.frame(dt);
                    Cairn.frontEnd.draw();
                } else menu.frame(mx[0], my[0], down && !wasDown, dt);
                wasDown = down;
                end2D();
            } else wasDown = true;
            String act = menu.takeAction();
            if (act != null && act.startsWith("spawnvehicle:")) {
                // the spawn menu's vehicle: placed in front of you (Cairn.spawnVehicle), as the game's debug spawn does
                String kind = act.substring(13);
                if (!Cairn.spawnVehicle(kind, 0)) menu.toast("No room for a " + kind + " here.");
                else menu.toast("Spawned a " + kind + ".");
                act = null;
            }
            // a world starting or loading, however it was asked for: the game's own main menu goes away
            if (act != null && (act.equals("start") || act.startsWith("load:")) && Cairn.frontEnd != null) {
                frontShown = false;
                try { Cairn.frontEnd.show(false); } catch (RuntimeException e) { System.out.println("game menu not hidden: " + e); }
            }
            if (act != null) {
                switch (act.startsWith("load:") ? "load" : act) {
                    case "start" -> {
                        view = startView(); rig.setMode(view); wantCapture = view == ViewMode.FIRST && VpStyle.ON;
                        startNewGame();
                        Mods.newGameRules(); Mods.worldRules();
                    }
                    case "load" -> {
                        view = startView(); rig.setMode(view); wantCapture = view == ViewMode.FIRST && VpStyle.ON;
                        loadGame(Path.of(act.substring(5)));
                    }
                    case "reload" -> {
                        view = startView(); rig.setMode(view); wantCapture = view == ViewMode.FIRST && VpStyle.ON;
                        hp = 100f;
                        loadGame(saveFile);
                        Mods.worldRules();
                    }
                    case "save" -> { saveGame(); menu.toast("Saved."); }
                    case "modrestart" -> { if (Mods.restart()) glfwSetWindowShouldClose(win, true); }
                    case "look" -> {
                        map.vanillaLook = !map.vanillaLook;
                        menu.vanilla = map.vanillaLook;
                        saveLookChoice();
                        if (view != ViewMode.FIRST) { view = startView(); rig.setMode(view); }
                        menu.toast(map.vanillaLook ? "Vanilla look: the game's own art, plants and light" : "Cairn 3D look");
                    }
                    case "resume" -> { menu.screen = null; }
                    case "menu", "deadmenu" -> {
                        if (act.equals("menu")) saveGame();
                        inWorld = false; zombiesOn = false;
                        view = startView(); rig.setMode(view); wantCapture = view == ViewMode.FIRST && VpStyle.ON;
                        menu.refreshSaves();
                        menu.screen = GameMenu.Screen.TITLE;
                    }
                    case "quit" -> { saveGame(); glfwSetWindowShouldClose(win, true); }
                    case "realgame" -> {
                        long holder = RealGame.makeHost(org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(win), fullscreen);
                        String why = holder == 0 ? "Couldn't make the game's window." : RealGame.start(holder, RW, RH);
                        if (why == null) { realGameOn = true; glfwHideWindow(win); }
                        else { RealGame.destroyHost(); menu.toast(why); }
                    }
                    case "vanilla" -> {
                        setOg(!og);
                        System.out.println("CHECK OG mode " + og);
                        if (og && menu.screen == GameMenu.Screen.TITLE) { view = ViewMode.ISO; rig.setMode(view); wantCapture = false; }
                    }
                    default -> { }
                }
            }
            if (Trailer.on && inWorld) { Trailer.overlay(); Trailer.endFrame(); }
            if (pendingSave != null) { save(pendingSave); pendingSave = null; }
            Perf.beforeSwap();
            glfwSwapBuffers(win);
            Perf.afterSwap();
            // ---- frame rate: none by default; VSync or a limit if you set one
            fpsCheck += lastDt;
            if (fpsCheck > 0.5f && (autoDir == null || System.getProperty("cairn.livecheck") != null)) {
                fpsCheck = 0f;
                boolean v = CairnSettings.flag("vsync", false);
                if (v != vsyncNow) { vsyncNow = v; glfwSwapInterval(v ? 1 : 0); }
                fpsLimit = CairnSettings.number("maxFps", 0f, 0f, 1000f);
                // the map you've walked through stays in memory until memory runs short
                Runtime rt = Runtime.getRuntime();
                long used = rt.totalMemory() - rt.freeMemory();
                if (used > rt.maxMemory() * 0.72) {
                    int keep = Math.max(2, (BUILD_R + 60) / 256 + 2);
                    int gone = map.forgetFar(director ? dirX : px, director ? dirZ : pz, keep);
                    if (gone > 0) System.out.printf("map memory: %d MB of %d MB in use, let go of %d far cells%n", used >> 20, rt.maxMemory() >> 20, gone);
                }
            }
            if (fpsLimit >= 15f) {
                long want = (long) (1e9 / fpsLimit), nowNs = System.nanoTime();
                while (nowNs - frameStart < want) { long left = want - (nowNs - frameStart); if (left > 2_000_000L) Thread.sleep(1); else Thread.onSpinWait(); nowNs = System.nanoTime(); }
            }
            frameStart = System.nanoTime();
        }
        saveGame();
        CairnSettings.flush();
        glfwDestroyWindow(win);
        glfwTerminate();
        System.exit(0);
    }
}
