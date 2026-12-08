/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.data.TextureData;
import cairn.asset.image.ImageDecoder;
import cairn.render.gl.FileTextures;
import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL30.glGenVertexArrays;
import static org.lwjgl.opengl.GL20.glUseProgram;

/**
 * Draws one of AtomicHD's equirectangular skyboxes (2:1, horizon across the middle) behind the
 * world. It writes colour only and leaves depth at 1.0, so the LOD world and ARF still see these
 * pixels as sky. Skyboxes cross-fade when the weather or time picks a different one.
 */
final class SkyPass {

    private static final String VERT = """
            #version 330
            out vec2 v_ndc;
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2) * 2.0 - 1.0;
                v_ndc = p;
                gl_Position = vec4(p, 1.0, 1.0);
            }
            """;

    private static final String FRAG = """
            #version 330
            in vec2 v_ndc;
            uniform mat4 u_invViewProj;
            uniform vec3 u_eye;
            uniform sampler2D u_skyA;
            uniform sampler2D u_skyB;
            uniform float u_mix;
            uniform float u_brightness;
            uniform vec3 u_fogColor;
            uniform float u_fog;
            uniform vec3 u_cloud;   // drift x, drift z, cover (below 0: no clouds)
            out vec4 o_color;
            float hash(vec2 p) { return fract(sin(dot(mod(p, 4096.0), vec2(127.1, 311.7))) * 43758.5453); }
            float noise(vec2 p) {
                vec2 i = floor(p), f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
            }
            float layers(vec2 p) {
                float sum = 0.0, amp = 0.5;
                for (int i = 0; i < 5; i++) { sum += noise(p) * amp; p = p * 2.03 + 11.3; amp *= 0.5; }
                return sum;
            }
            const float PI = 3.14159265;
            void main() {
                vec4 p = u_invViewProj * vec4(v_ndc, 1.0, 1.0);
                vec3 d = normalize(p.xyz / p.w - u_eye);
                // x east, y up, z south. u: west at 0/1, east at 0.5. v: zenith at 0.
                float u = fract(0.5 + atan(d.z, d.x) / (2.0 * PI));
                float v = acos(clamp(d.y, -1.0, 1.0)) / PI;
                vec2 uv = vec2(u, v);
                vec3 a = texture(u_skyA, uv).rgb;
                vec3 b = texture(u_skyB, uv).rgb;
                vec3 c = mix(a, b, u_mix) * u_brightness;
                // a moving cloud layer over the painted sky, thinning into the distance
                if (u_cloud.z >= 0.0 && d.y > 0.01) {
                    vec2 q = d.xz / (d.y + 0.14) * 1.1 + u_cloud.xy * 0.012;
                    float cut = mix(0.62, 0.34, u_cloud.z);
                    float n = layers(q);
                    float amt = smoothstep(cut, cut + 0.22, n) * smoothstep(0.01, 0.16, d.y) * 0.85;
                    // lit from above: the thick middles go darker
                    float thick = smoothstep(cut + 0.08, cut + 0.36, n);
                    vec3 cloud = mix(vec3(1.0, 0.98, 0.95), vec3(0.58, 0.60, 0.65), thick) * u_brightness;
                    c = mix(c, cloud, amt);
                }
                // fog thickens toward the horizon
                float h = 1.0 - clamp(abs(d.y) * 3.0, 0.0, 1.0);
                c = mix(c, u_fogColor, clamp(u_fog * (0.4 + 0.6 * h), 0.0, 1.0));
                o_color = vec4(c, 1.0);
            }
            """;

    private static final float FADE_SECONDS = 4f;

    private ShaderProgram program;
    private int vao;
    private boolean failed;
    private String current, previous;
    private float cloudX, cloudZ, cloudCover = -1f;
    private long cloudNanos;

    /** This frame's cloud cover (below 0: none), drifting with the wind. */
    void clouds(float cover, float wind) {
        cloudCover = cover;
        long t = System.nanoTime();
        float dt = cloudNanos == 0 ? 0f : Math.min(0.25f, (t - cloudNanos) / 1e9f);
        cloudNanos = t;
        float speed = 0.6f + 3f * wind;
        cloudX = (cloudX + dt * speed) % 4096f;
        cloudZ = (cloudZ + dt * speed * 0.4f) % 4096f;
    }

    private long switchNanos;
    private final Map<String, float[]> horizon = new ConcurrentHashMap<>();
    private final Matrix4f inv = new Matrix4f();
    private final float[] m16 = new float[16];

    /** Display-space horizon colour of the skybox being shown, or null. */
    float[] horizonColor() {
        return current == null ? null : horizon.get(current);
    }

    /** Main/any thread: start loading a skybox file. */
    void request(String path) {
        FileTextures.INSTANCE.request(path, () -> {
            TextureData d = ImageDecoder.decodeFile(Path.of(path));
            horizon.put(path, averageRow(d, 0.47f));
            return d;
        }, true, false);
    }

    /**
     * Render thread. Draws the sky if {@code path} is loaded. Returns false (nothing drawn) when
     * there is no skybox to show yet.
     */
    boolean draw(String path, Matrix4f viewProj, float[] eye, float brightness, float[] fogDisplay, float fog) {
        if (failed || path == null) { current = null; return false; }
        request(path);
        int idB = FileTextures.INSTANCE.id(path);
        if (idB == 0) {
            if (current == null) return false;
            path = current; // keep showing the old one while the new one loads
            idB = FileTextures.INSTANCE.id(path);
        }
        if (!path.equals(current)) {
            previous = current;
            current = path;
            switchNanos = System.nanoTime();
        }
        float t = previous == null ? 1f : Math.min(1f, (System.nanoTime() - switchNanos) / 1e9f / FADE_SECONDS);
        if (t >= 1f) previous = null;
        int idA = previous == null ? idB : FileTextures.INSTANCE.id(previous);
        if (idA == 0) idA = idB;
        if (program == null) {
            try {
                program = new ShaderProgram("cairn_sky", VERT, FRAG);
                vao = glGenVertexArrays();
            } catch (Throwable e) {
                failed = true;
                RenderStatus.log("skybox shader failed, using the plain sky colour: " + e);
                return false;
            }
        }
        boolean depthTest = glIsEnabled(GL_DEPTH_TEST), cull = glIsEnabled(GL_CULL_FACE);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDepthMask(false);
        glUseProgram(program.id);
        viewProj.invert(inv);
        program.mat4("u_invViewProj", inv.get(m16));
        program.vec3("u_eye", eye[0], eye[1], eye[2]);
        program.f("u_mix", previous == null ? 1f : t);
        program.vec3("u_cloud", cloudX, cloudZ, cloudCover);
        program.f("u_brightness", brightness);
        program.vec3("u_fogColor", fogDisplay[0], fogDisplay[1], fogDisplay[2]);
        program.f("u_fog", fog);
        program.i("u_skyA", 0);
        program.i("u_skyB", 1);
        glActiveTexture(GL_TEXTURE0 + 1);
        glBindTexture(GL_TEXTURE_2D, idB);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, idA);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        org.lwjgl.opengl.GL33.glBindSampler(1, 0);
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glActiveTexture(GL_TEXTURE0 + 1);
        glBindTexture(GL_TEXTURE_2D, 0);
        glActiveTexture(GL_TEXTURE0);
        glDepthMask(true);
        if (depthTest) glEnable(GL_DEPTH_TEST);
        if (cull) glEnable(GL_CULL_FACE);
        return true;
    }

    /** Average colour (0..1, as stored) of the row at height {@code v}. */
    private static float[] averageRow(TextureData d, float v) {
        int y = Math.min(d.height - 1, Math.max(0, Math.round(v * (d.height - 1))));
        ByteBuffer b = d.rgba;
        double r = 0, g = 0, bl = 0;
        for (int x = 0; x < d.width; x++) {
            int i = (y * d.width + x) * 4;
            r += b.get(i) & 0xFF;
            g += b.get(i + 1) & 0xFF;
            bl += b.get(i + 2) & 0xFF;
        }
        float n = d.width * 255f;
        return new float[]{(float) (r / n), (float) (g / n), (float) (bl / n)};
    }
}
