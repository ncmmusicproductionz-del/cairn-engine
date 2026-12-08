/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE): derived versions must credit AtomicHD.
 */
package game;

import cairn.asset.data.MeshData;
import cairn.asset.gltf.GltfLoader;
import cairn.render.gl.GlBackend;
import cairn.render.gl.ShaderProgram;
import cairn.view.CameraState;
import cairn.view.OrbitCamera;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.glBindVertexArray;

/**
 * A minimal game on the Cairn engine: a window, a ground, a player you walk with WASD,
 * a third-person orbit camera (hold the right mouse button and move the mouse), and every
 * .glb/.gltf model in this game's assets/models folder placed in a ring.
 *
 * Start here: change the scene in {@link #setup()} and the game logic in {@link #update(float)}.
 */
public final class StarterGame {

    // ---- shader: simple sun + sky lighting
    static final String VS = """
            #version 330 core
            layout(location=0) in vec3 aPos;
            layout(location=1) in vec3 aNrm;
            uniform mat4 uProj, uView, uModel;
            out vec3 vNrm; out vec3 vWorld;
            void main() {
                vec4 w = uModel * vec4(aPos, 1.0);
                vWorld = w.xyz;
                vNrm = mat3(uModel) * aNrm;
                gl_Position = uProj * uView * w;
            }""";
    static final String FS = """
            #version 330 core
            in vec3 vNrm; in vec3 vWorld;
            uniform vec3 uColor;
            out vec4 frag;
            void main() {
                vec3 n = normalize(vNrm);
                vec3 sun = normalize(vec3(0.4, 0.8, 0.3));
                float d = max(dot(n, sun), 0.0);
                vec3 sky = mix(vec3(0.25, 0.22, 0.2), vec3(0.55, 0.65, 0.8), n.y * 0.5 + 0.5);
                vec3 c = uColor * (sky * 0.6 + vec3(1.0, 0.95, 0.85) * d);
                float fog = clamp(length(vWorld) / 120.0, 0.0, 1.0);
                frag = vec4(mix(c, vec3(0.62, 0.72, 0.85), fog * fog), 1.0);
            }""";

    record Thing(GlBackend.GlMesh mesh, Matrix4f model, float r, float g, float b) {}

    final Path assets;
    long window;
    int width = 1280, height = 720;
    ShaderProgram shader;
    final GlBackend gpu = GlBackend.INSTANCE;
    final List<Thing> things = new ArrayList<>();
    GlBackend.GlMesh cube;

    // player and camera
    float px, pz, yaw = 0f, camYaw = (float) Math.PI, camPitch = -0.35f;
    double lastMx, lastMy;

    StarterGame(Path assets) { this.assets = assets; }

    public static void main(String[] args) throws Exception {
        Path assets = Path.of(args.length > 0 ? args[0] : "assets");
        new StarterGame(assets).run();
    }

    void run() throws Exception {
        if (!glfwInit()) throw new IllegalStateException("GLFW did not start");
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        window = glfwCreateWindow(width, height, "My Cairn Game", 0, 0);
        glfwMakeContextCurrent(window);
        glfwSwapInterval(1);
        GL.createCapabilities();
        glfwSetFramebufferSizeCallback(window, (w, wi, he) -> { width = wi; height = he; });

        setup();

        double last = glfwGetTime();
        while (!glfwWindowShouldClose(window)) {
            double now = glfwGetTime();
            float dt = (float) Math.min(0.1, now - last);
            last = now;
            glfwPollEvents();
            update(dt);
            draw();
            glfwSwapBuffers(window);
        }
        glfwTerminate();
    }

    // ------------------------------------------------------------------ your game starts here

    /** Build the scene once. */
    void setup() throws Exception {
        shader = new ShaderProgram("starter", VS, FS);
        cube = (GlBackend.GlMesh) gpu.createMesh(Meshes.box(0.5f));

        // ground: one big flat box
        things.add(new Thing(cube, new Matrix4f().translate(0, -0.5f, 0).scale(200, 1, 200), 0.35f, 0.5f, 0.28f));
        // a few pillars
        for (int i = 0; i < 8; i++) {
            float a = (float) (i * Math.PI / 4);
            things.add(new Thing(cube, new Matrix4f().translate((float) Math.sin(a) * 25, 2, (float) Math.cos(a) * 25).scale(1.5f, 4, 1.5f), 0.7f, 0.65f, 0.55f));
        }
        // every model in assets/models, in a ring
        Path models = assets.resolve("models");
        if (Files.isDirectory(models)) {
            List<Path> files;
            try (var s = Files.list(models)) {
                files = s.filter(p -> p.toString().endsWith(".glb") || p.toString().endsWith(".gltf")).sorted().toList();
            }
            for (int i = 0; i < files.size(); i++) {
                MeshData md = GltfLoader.loadMesh(files.get(i));
                float a = (float) (i * 2 * Math.PI / Math.max(1, files.size()));
                Matrix4f m = new Matrix4f().translate((float) Math.sin(a) * 8, -md.boundsMin[1], (float) Math.cos(a) * 8);
                things.add(new Thing((GlBackend.GlMesh) gpu.createMesh(md), m, 0.8f, 0.8f, 0.85f));
                System.out.println("model: " + files.get(i).getFileName());
            }
        }
    }

    /** Game logic, every frame. dt is in seconds. */
    void update(float dt) {
        // mouse look while the right button is held
        double[] mx = new double[1], my = new double[1];
        glfwGetCursorPos(window, mx, my);
        if (glfwGetMouseButton(window, GLFW_MOUSE_BUTTON_RIGHT) == GLFW_PRESS) {
            camYaw -= (float) (mx[0] - lastMx) * 0.005f;
            camPitch = Math.max(-1.3f, Math.min(0.4f, camPitch - (float) (my[0] - lastMy) * 0.005f));
        }
        lastMx = mx[0];
        lastMy = my[0];

        // WASD, relative to the camera
        float f = 0, s = 0, speed = 6f * dt;
        if (key(GLFW_KEY_W)) f += 1;
        if (key(GLFW_KEY_S)) f -= 1;
        if (key(GLFW_KEY_A)) s += 1;
        if (key(GLFW_KEY_D)) s -= 1;
        if (key(GLFW_KEY_LEFT_SHIFT)) speed *= 2;
        if (f != 0 || s != 0) {
            float fx = -(float) Math.sin(camYaw), fz = -(float) Math.cos(camYaw);
            px += (fx * f + fz * -s) * speed;
            pz += (fz * f - fx * -s) * speed;
            yaw = (float) Math.atan2(fx * f + fz * -s, fz * f - fx * -s);
        }
        if (key(GLFW_KEY_ESCAPE)) glfwSetWindowShouldClose(window, true);
    }

    void draw() {
        glViewport(0, 0, width, height);
        glClearColor(0.62f, 0.72f, 0.85f, 1);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);

        CameraState cam = OrbitCamera.pose(px, 1.6f, pz, camYaw, camPitch, 6f, 0.4f, 0.3f, 50f, 60f, 0.1f, 500f);
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(cam.fovYDeg()), width / (float) Math.max(1, height), cam.near(), cam.far());
        Matrix4f view = new Matrix4f().lookAt(cam.eyeX(), cam.eyeY(), cam.eyeZ(), cam.targetX(), cam.targetY(), cam.targetZ(), 0, 1, 0);

        GL20Calls.use(shader);
        shader.mat4("uProj", proj.get(new float[16]));
        shader.mat4("uView", view.get(new float[16]));
        for (Thing t : things) drawMesh(t.mesh(), t.model(), t.r(), t.g(), t.b());
        // the player: a capsule-ish box
        drawMesh(cube, new Matrix4f().translate(px, 0.9f, pz).rotateY(yaw).scale(0.6f, 1.8f, 0.4f), 0.85f, 0.4f, 0.2f);
    }

    void drawMesh(GlBackend.GlMesh m, Matrix4f model, float r, float g, float b) {
        shader.mat4("uModel", model.get(new float[16]));
        shader.vec3("uColor", r, g, b);
        glBindVertexArray(m.vao());
        glDrawElements(GL_TRIANGLES, m.indexCount(), GL_UNSIGNED_INT, 0);
    }

    boolean key(int k) { return glfwGetKey(window, k) == GLFW_PRESS; }

    /** Tiny helper so the starter doesn't depend on how ShaderProgram binds itself. */
    static final class GL20Calls {
        static void use(ShaderProgram p) { org.lwjgl.opengl.GL20.glUseProgram(p.id); }
    }

    /** Procedural meshes in Cairn's vertex layout. */
    static final class Meshes {
        static MeshData box(float h) {
            float[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
            float[] v = new float[6 * 4 * MeshData.STRIDE];
            int[] idx = new int[36];
            int vi = 0, ii = 0;
            for (int f = 0; f < 6; f++) {
                float[] n = faces[f];
                float[] u = Math.abs(n[1]) > 0 ? new float[]{1, 0, 0} : new float[]{0, 1, 0};
                float[] w = {n[1] * u[2] - n[2] * u[1], n[2] * u[0] - n[0] * u[2], n[0] * u[1] - n[1] * u[0]};
                int base = vi / MeshData.STRIDE;
                for (int c = 0; c < 4; c++) {
                    float su = (c == 0 || c == 3) ? -1 : 1, sw = (c < 2) ? -1 : 1;
                    v[vi] = (n[0] + u[0] * su + w[0] * sw) * h;
                    v[vi + 1] = (n[1] + u[1] * su + w[1] * sw) * h;
                    v[vi + 2] = (n[2] + u[2] * su + w[2] * sw) * h;
                    v[vi + 3] = n[0]; v[vi + 4] = n[1]; v[vi + 5] = n[2];
                    v[vi + 6] = (su + 1) / 2; v[vi + 7] = (sw + 1) / 2;
                    v[vi + 8] = u[0]; v[vi + 9] = u[1]; v[vi + 10] = u[2]; v[vi + 11] = 1;
                    vi += MeshData.STRIDE;
                }
                int[] q = {0, 1, 2, 0, 2, 3};
                for (int k : q) idx[ii++] = base + k;
            }
            // face winding doesn't matter: culling is off in the starter
            return new MeshData(v, idx, List.of(new MeshData.SubMesh(0, 0, 36)),
                    new float[]{-h, -h, -h}, new float[]{h, h, h});
        }
    }
}
