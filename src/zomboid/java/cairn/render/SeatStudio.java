package cairn.render;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;

import static org.lwjgl.opengl.GL11.*;

/**
 * The seat studio: every vehicle Cairn knows, and you sitting in it in the driving pose, written out exactly as Cairn
 * draws them (its own draw calls recorded), for Blender to lay out side by side. Seats moved by hand there come back
 * through vehicle_seats.txt (Vehicles.loadSeatAdjustments). Run with -Dcairn.seatstudio=1 (or =folder).
 */
final class SeatStudio {
    private SeatStudio() {}

    record Part(Characters.Mesh mesh, int tex, float[] model, float[] pal, boolean glass, float fold) {}
    /** While recording: what Cairn draws goes here as well as to the screen. */
    static List<Part> rec;
    static void record(Characters.Mesh m, int tex, Matrix4f model, float[] pal, boolean glass) { record(m, tex, model, pal, glass, -1f); }
    /** fold: as the shader's, a vertex whose bones shrank it below this is left out (first-person arms without the body). */
    static void record(Characters.Mesh m, int tex, Matrix4f model, float[] pal, boolean glass, float fold) {
        if (rec != null && m != null && m.idx != null) rec.add(new Part(m, tex, model.get(new float[16]), pal, glass, fold));
    }

    static Path folder() {
        String p = System.getProperty("cairn.seatstudio");
        if (p != null && !p.isBlank() && !p.equals("1") && !p.equals("true")) return Path.of(p);
        return Mods.dir.getParent().getParent().resolve("blender/seat_studio");
    }

    static void export() {
        Path dir = folder();
        try {
            Files.createDirectories(dir.resolve("tex"));
            Vehicles v = TestArea.vehicles;
            Characters ch = TestArea.people;
            Characters.Clip drive = TestArea.driveClip();
            Characters.Mesh body = TestArea.playerLook.meshes.get(0);
            List<Vehicles.Kind> ks = new ArrayList<>(v.kinds.values());
            ks.sort(Comparator.comparing(k -> k.id));
            Map<Integer, String> texFiles = new HashMap<>();
            StringBuilder man = new StringBuilder("[\n");
            ch.beginDraw(0.3f, 0.9f, 0.3f, 1f, 1f, 1f);
            int done = 0;
            for (Vehicles.Kind k : ks) {
                if (k.mesh == null) continue;
                // the vehicle, drawn alone at the map's origin, facing +z
                Vehicles.Car c = new Vehicles.Car();
                c.kind = k; c.x = 0f; c.z = 0f; c.yaw = 0f; c.fuel = 1f; c.body = 100f; c.paint = 0;
                v.cars.add(c); v.only = c; rec = new ArrayList<>();
                try { v.draw(ch, c.x, c.z, 0); } catch (Exception e) { System.out.println("seat studio: " + k.id + " not drawn: " + e); }
                finally { v.only = null; v.cars.remove(c); }
                List<Part> car = rec;
                // you, in the driving pose, where Cairn seats you in it
                float sx = k.seatX + k.seatAdjX, sz = k.seatZ + k.seatAdjZ, y = Vehicles.sitY(k, ch, body, drive, 0f);
                rec = new ArrayList<>();
                ch.use(null);
                if (k.seatAdjPitch != 0f) {
                    float[] dp = Vehicles.driverPlace(k, ch, body, drive, 0f, sx, sz, TestArea.YAW_FIX);
                    float keep = ch.tiltX; ch.tiltX = dp[3];
                    try { ch.draw(TestArea.playerLook, drive, 0f, dp[0], dp[1] - Ground.at(dp[0], dp[2]), dp[2], TestArea.YAW_FIX, 1f, 1f, 1f); } finally { ch.tiltX = keep; }
                } else ch.draw(TestArea.playerLook, drive, 0f, sx, y - Ground.at(sx, sz), sz, TestArea.YAW_FIX, 1f, 1f, 1f);
                List<Part> you = rec;
                rec = null;
                String id = k.id;
                writeObj(dir, id + "_vehicle", car, texFiles);
                writeObj(dir, id + "_rider", you, texFiles);
                man.append(done == 0 ? "" : ",\n").append(String.format(Locale.ROOT,
                    "  {\"id\": \"%s\", \"modded\": %b, \"seat\": [%.4f, %.4f, %.4f], \"adjust\": [%.4f, %.4f, %.4f, %.2f], \"vehicle\": \"%s_vehicle.obj\", \"rider\": \"%s_rider.obj\", \"length\": %.3f, \"width\": %.3f}",
                    id, k.modded, sx, Vehicles.hipHeight(k), sz, k.seatAdjX, k.seatAdjY, k.seatAdjZ, k.seatAdjPitch, id, id, k.halfL * 2f, k.halfW * 2f));
                done++;
            }
            ch.endDraw();
            man.append("\n]\n");
            Files.writeString(dir.resolve("manifest.json"), man.toString());
            System.out.println("CHECK seat studio: " + done + " vehicles written to " + dir + ", pose " + drive.name);
        } catch (Exception e) { rec = null; System.out.println("seat studio failed: " + e); e.printStackTrace(System.out); }
    }

    /**
     * The hands studio: every weapon and held tool in your hands in first person, as Cairn draws it, with the camera at
     * the origin (the view made the identity while it draws). Each item: its arms and its model as .obj, and its exact
     * in-hand matrix, for Blender to set its Grip marker on. -Dcairn.handstudio=1 (or =folder).
     */
    static void exportHands() {
        String p = System.getProperty("cairn.handstudio");
        Path dir = p != null && !p.isBlank() && !p.equals("1") && !p.equals("true") ? Path.of(p) : Mods.dir.getParent().getParent().resolve("blender/hand_studio");
        Matrix4f keepView = new Matrix4f(ModelPass.view);
        Inventory.Stack keepHeld = TestArea.inv.equipped;
        try {
            Files.createDirectories(dir.resolve("tex"));
            Characters ch = TestArea.people;
            Map<Integer, String> texFiles = new HashMap<>();
            java.util.TreeMap<String, Inventory.Item> items = new java.util.TreeMap<>();
            for (Inventory.Item it : TestArea.inv.items.values()) if (it.ranged || !it.weaponSprite.isEmpty()) items.putIfAbsent(it.id, it);
            StringBuilder man = new StringBuilder("[\n");
            ModelPass.view.identity();
            ch.beginDraw(0.3f, 0.9f, 0.3f, 1f, 1f, 1f);
            int done = 0;
            for (Inventory.Item it : items.values()) {
                TestArea.fpHold(it.id);
                if (TestArea.inv.equipped == null) continue;
                TestArea.attackTime = -1f; TestArea.aimZoom = 0f;
                TestArea.lastItemWorld = null;
                rec = new ArrayList<>();
                try { if (it.ranged) TestArea.drawGunFirst(); else TestArea.drawHandsFirst(); }
                catch (Exception e) { System.out.println("hands studio: " + it.id + " not drawn: " + e); }
                List<Part> all = rec; rec = null;
                if (TestArea.lastItemWorld == null) continue;          // nothing in the hands (no model)
                List<Part> arms = new ArrayList<>(), item = new ArrayList<>();
                for (Part q : all) (q.pal() != null ? arms : item).add(q);
                if (item.isEmpty()) continue;
                String f = it.id.replace('.', '_').replaceAll("[^A-Za-z0-9_]", "");
                writeObj(dir, f + "_arms", arms, texFiles);
                writeObj(dir, f + "_item", item, texFiles);
                float[] w = TestArea.lastItemWorld.get(new float[16]);
                StringBuilder ws = new StringBuilder();
                for (int i = 0; i < 16; i++) ws.append(i == 0 ? "" : ", ").append(String.format(Locale.ROOT, "%.6f", w[i]));
                man.append(done == 0 ? "" : ",\n").append(String.format(Locale.ROOT,
                    "  {\"id\": \"%s\", \"name\": \"%s\", \"gun\": %b, \"arms\": \"%s_arms.obj\", \"item\": \"%s_item.obj\", \"world\": [%s], \"fit\": %s, \"cat\": \"%s\", \"grip\": \"%s\"}",
                    it.id, it.name.replace("\"", "'"), it.ranged, f, f, ws, ItemFit.text(it.id), it.categories.replace("\"", ""), it.ranged ? "gun" : TestArea.gripOf(it) + (TestArea.twoHanded(it) ? "2" : "")));
                done++;
            }
            ch.endDraw();
            man.append("\n]\n");
            Files.writeString(dir.resolve("manifest.json"), man.toString());
            Files.writeString(dir.resolve("lens.txt"), String.format(Locale.ROOT, "fov %.3f\naspect %.4f\n", cairn.host.CairnSettings.fov() * 0.86f, TestArea.W / (float) TestArea.H));
            System.out.println("CHECK hands studio: " + done + " items written to " + dir);
        } catch (Exception e) { rec = null; System.out.println("hands studio failed: " + e); e.printStackTrace(System.out); }
        finally { ModelPass.view.set(keepView); TestArea.inv.equipped = keepHeld; }
    }

    /** The player body's bones at bind (rest) pose, in the mesh's own space: name -> 16 floats (column-major). -Dcairn.bindexport=file */
    static void exportBind(String file) {
        try {
            Characters.Mesh m = TestArea.playerLook.meshes.get(0);
            StringBuilder b = new StringBuilder("{");
            for (int i = 0; i < m.bones.length; i++) {
                float[] f = new Matrix4f(m.offsets[i]).invert().get(new float[16]);
                b.append(i == 0 ? "" : ",").append("\n \"").append(m.bones[i]).append("\": [");
                for (int k = 0; k < 16; k++) b.append(k == 0 ? "" : ", ").append(String.format(Locale.ROOT, "%.5f", f[k]));
                b.append("]");
            }
            b.append(String.format(Locale.ROOT, ",\n \"_unit\": [%.6f]\n}%n", TestArea.people.unit));
            Files.writeString(Path.of(file), b.toString());
            System.out.println("CHECK bind export: " + m.bones.length + " bones -> " + file);
        } catch (Exception e) { System.out.println("bind export failed: " + e); }
    }

    /** One .obj (+ .mtl): each part's triangles, skinned as the shader does and placed by its model matrix (metres, y up). */
    static void writeObj(Path dir, String name, List<Part> parts, Map<Integer, String> texFiles) throws Exception {
        StringBuilder o = new StringBuilder("mtllib " + name + ".mtl\n"), mtl = new StringBuilder();
        java.util.Set<Integer> mats = new java.util.LinkedHashSet<>();
        int base = 1, pi = 0;
        for (Part p : parts) {
            Characters.Mesh m = p.mesh();
            Matrix4f model = new Matrix4f().set(p.model());
            int nv = m.bindPos.length / 3;
            o.append("o ").append(name).append('_').append(pi++).append('\n');
            Vector3f q = new Vector3f(), acc = new Vector3f(), tmp = new Vector3f();
            Matrix4f b = new Matrix4f(), blend = new Matrix4f();
            boolean[] gone = new boolean[nv];
            for (int i = 0; i < nv; i++) {
                q.set(m.bindPos[i * 3], m.bindPos[i * 3 + 1], m.bindPos[i * 3 + 2]);
                if (p.pal() != null && m.boneW != null && p.fold() > 0f) {
                    // the shader's test: how much the blended bones keep of this vertex
                    float[] bl = new float[16];
                    for (int s = 0; s < 4; s++) { float w = m.boneW[i][s]; int bi = m.boneIdx[i][s]; if (w <= 0f || bi * 16 + 15 >= p.pal().length) continue; for (int e = 0; e < 16; e++) bl[e] += p.pal()[bi * 16 + e] * w; }
                    gone[i] = (float) Math.sqrt(bl[0] * bl[0] + bl[1] * bl[1] + bl[2] * bl[2]) < p.fold();
                }
                if (p.pal() != null && m.boneW != null) {
                    acc.zero(); float sum = 0f;
                    for (int s = 0; s < 4; s++) {
                        float w = m.boneW[i][s];
                        if (w <= 0f) continue;
                        int bi = m.boneIdx[i][s];
                        if (bi * 16 + 15 >= p.pal().length) continue;
                        b.set(p.pal(), bi * 16);
                        b.transformPosition(q, tmp);
                        acc.add(tmp.mul(w)); sum += w;
                    }
                    if (sum > 0.001f) q.set(acc);
                }
                model.transformPosition(q);
                o.append(String.format(Locale.ROOT, "v %.5f %.5f %.5f\n", q.x, q.y, q.z));
            }
            for (int i = 0; i < nv; i++) o.append(String.format(Locale.ROOT, "vt %.5f %.5f\n", m.uv[i * 2], m.uv[i * 2 + 1]));
            String mat = "t" + p.tex();
            if (p.tex() != 0 && mats.add(p.tex())) {
                String tf = texFiles.computeIfAbsent(p.tex(), t -> saveTexture(dir, t));
                mtl.append("newmtl ").append(mat).append("\nKd 1 1 1\n").append(tf == null ? "" : "map_Kd tex/" + tf + "\n").append(p.glass() ? "d 0.45\n" : "").append('\n');
            }
            o.append("usemtl ").append(mat).append('\n');
            for (int i = 0; i + 2 < m.idx.length; i += 3) {
                if (gone[m.idx[i]] || gone[m.idx[i + 1]] || gone[m.idx[i + 2]]) continue;
                int a = m.idx[i] + base, c = m.idx[i + 1] + base, d = m.idx[i + 2] + base;
                o.append("f ").append(a).append('/').append(a).append(' ').append(c).append('/').append(c).append(' ').append(d).append('/').append(d).append('\n');
            }
            base += nv;
        }
        Files.writeString(dir.resolve(name + ".obj"), o.toString());
        Files.writeString(dir.resolve(name + ".mtl"), mtl.toString());
    }

    /** A GL texture as a PNG (its rows are stored top first, as the image was). */
    private static String saveTexture(Path dir, int tex) {
        try {
            glBindTexture(GL_TEXTURE_2D, tex);
            int w = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH), h = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_HEIGHT);
            if (w <= 0 || h <= 0) return null;
            ByteBuffer px = BufferUtils.createByteBuffer(w * h * 4);
            glPixelStorei(GL_PACK_ALIGNMENT, 1);
            glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, px);
            BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int i = (y * w + x) * 4;
                im.setRGB(x, y, (px.get(i + 3) & 255) << 24 | (px.get(i) & 255) << 16 | (px.get(i + 1) & 255) << 8 | (px.get(i + 2) & 255));
            }
            String f = "tex_" + tex + ".png";
            javax.imageio.ImageIO.write(im, "png", dir.resolve("tex").resolve(f).toFile());
            return f;
        } catch (Exception e) { System.out.println("seat studio texture " + tex + ": " + e); return null; }
    }
}
