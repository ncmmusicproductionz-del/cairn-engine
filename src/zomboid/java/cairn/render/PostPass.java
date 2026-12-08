/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * Cairn's finishing pass (when ARF isn't doing post-processing): ambient occlusion from the depth
 * buffer, eye adaptation, a gentle cinematic grade, then the picture goes into the game's view.
 *
 * Ambient occlusion darkens creases (where walls meet floors, under furniture, between stacked
 * things) the way soft daylight does. It runs at half resolution (full on Ultra) and is blurred
 * with a depth-aware filter so it never bleeds across edges.
 *
 * Render thread.
 */
final class PostPass {

    private ShaderProgram ao, adapt, composite, bloomDown, bloomUp;
    private final LookSettings look = new LookSettings();
    private static final int BLOOM_LEVELS = 6;
    private final int[] bloomFbo = new int[BLOOM_LEVELS], bloomTex = new int[BLOOM_LEVELS];
    private final int[] bloomW = new int[BLOOM_LEVELS], bloomH = new int[BLOOM_LEVELS];
    private int bloomLevels, bloomForW, bloomForH;
    private final long startNanos = System.nanoTime();
    private float sunU, sunV;
    private boolean sunOn;

    /** Where the sun is on screen this frame (0..1), or visible = false (behind, iso view, night). */
    void sun(float u, float v, boolean visible) { sunU = u; sunV = v; sunOn = visible; }
    private final Matrix4f invViewProj = new Matrix4f();
    private int airShadowTex;
    private final Matrix4f airShadowMat = new Matrix4f();
    private float airSun, airMist, airWet;
    private float cloudCover, cloudX, cloudZ;
    private long cloudNanos;

    /** This frame's cloud cover; the cloud field drifts with the wind (never wraps, so never jumps). */
    void clouds(float cover, float wind) {
        cloudCover = cover;
        long t = System.nanoTime();
        float dt = cloudNanos == 0 ? 0f : Math.min(0.25f, (t - cloudNanos) / 1e9f);
        cloudNanos = t;
        float speed = 0.6f + 3f * wind;
        cloudX = (cloudX + dt * speed) % 4096f;
        cloudZ = (cloudZ + dt * speed * 0.4f) % 4096f;
    }

    private boolean upscaling;

    /** The picture is smaller than the screen this frame: sample it with a sharper filter. */
    void upscaled(boolean on, boolean temporal) { upscaling = on; upscaledAlready = on && temporal; }

    private boolean upscaledAlready;

    private int lampLightTex;

    /** The deferred lamps' light picture for the next {@link #run} (0 = none). */
    void lampLight(int tex) { lampLightTex = tex; }

    private static final int AIR_LAMPS = 8;
    private final float[] airLampPos = new float[AIR_LAMPS * 4], airLampCol = new float[AIR_LAMPS * 4];
    private int airLampCount;
    private float airLampGain;

    /** The lit lamps this frame, nearest first: their glow hangs in the air. */
    void lamps(float[] pos, float[] col, int n, float gain) {
        airLampCount = Math.min(n, AIR_LAMPS);
        airLampGain = gain;
        System.arraycopy(pos, 0, airLampPos, 0, airLampCount * 4);
        System.arraycopy(col, 0, airLampCol, 0, airLampCount * 4);
    }
    private boolean wideLens;
    private final Matrix4f airViewProj = new Matrix4f();
    private final float[] airSky = new float[3], airSunCol = {1f, 0.9f, 0.72f};

    /**
     * The air for the next {@link #run}: render space to screen, the sun's shadow map (0 = none) and
     * how much mist the weather adds. Strength 0 skips the march.
     */
    void air(Matrix4f viewProj, int shadowTex, Matrix4f shadowMat, float sun, float weatherMist, float r, float g, float b) {
        viewProj.invert(invViewProj);
        airShadowTex = shadowTex;
        airShadowMat.set(shadowMat);
        airSun = shadowTex != 0 ? sun : 0f;
        airMist = weatherMist;
        airViewProj.set(viewProj);
        airSky[0] = r; airSky[1] = g; airSky[2] = b;
    }

    /** Rain on open ground this frame (0..1), and whether the first-person lens applies. */
    void surface(float wet, boolean wide) { airWet = wet; wideLens = wide; }

    private boolean failed;
    private int vao;
    private int aoFbo, aoTex, aoW, aoH;
    private final int[] expFbo = new int[2], expTex = new int[2];
    private int expCur;
    private long lastNanos;
    private final Matrix4f inv = new Matrix4f();
    private final float[] m16 = new float[16];

    boolean failed() { return failed; }

    private static final String FULLSCREEN = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String VIEW_POS = """
            uniform sampler2D u_depth;
            uniform mat4 u_invProj;
            vec3 viewPos(vec2 uv) {
                float d = textureLod(u_depth, uv, 0.0).r;
                vec4 v = u_invProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
                return v.xyz / v.w;
            }
            """;

    private static String aoSource() {
        return """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform mat4 u_proj;
            uniform vec2 u_texel;
            uniform float u_radius;
            uniform int u_samples;
            uniform float u_ortho;
            """ + VIEW_POS + """
            void main() {
                float d = textureLod(u_depth, v_uv, 0.0).r;
                if (d >= 0.99999) { o = vec4(1.0, 1e6, 0.0, 1.0); return; }
                vec3 P = viewPos(v_uv);
                // surface normal from the closer neighbour on each axis (clean at silhouettes)
                vec3 r = viewPos(v_uv + vec2(u_texel.x, 0.0)) - P, l = P - viewPos(v_uv - vec2(u_texel.x, 0.0));
                vec3 t = viewPos(v_uv + vec2(0.0, u_texel.y)) - P, b = P - viewPos(v_uv - vec2(0.0, u_texel.y));
                vec3 dx = abs(r.z) < abs(l.z) ? r : l;
                vec3 dy = abs(t.z) < abs(b.z) ? t : b;
                vec3 N = normalize(cross(dx, dy));
                vec3 V = u_ortho > 0.5 ? vec3(0.0, 0.0, 1.0) : normalize(-P);
                if (dot(N, V) < 0.0) N = -N;
                // Kernel rotation from a 5x5 tile of 25 different angles. The composite pass blurs
                // exactly 5x5, so every blurred pixel sees each angle once: the result does not
                // depend on where the tile sits, and nothing swims as the camera moves.
                ivec2 cell = ivec2(gl_FragCoord.xy) % 5;
                float a = (float(((cell.x + cell.y * 5) * 7) % 25) + 0.5) / 25.0 * 6.2831853;
                vec3 rv = vec3(cos(a), sin(a), 0.0);
                vec3 T = rv - N * dot(rv, N);
                T = dot(T, T) < 1e-4 ? normalize(cross(N, vec3(0.0, 1.0, 0.0)) + 1e-3) : normalize(T);
                vec3 B = cross(N, T);
                // walk outward in four directions and keep the highest horizon seen in each: the
                // higher it stands above the surface, the less open sky reaches this point
                float reach = u_ortho > 0.5 ? u_proj[0][0] * u_radius : u_proj[0][0] * u_radius / max(-P.z, 0.1);
                reach = clamp(reach * 0.5, 3.0 * u_texel.x, 0.12);
                int steps = max(2, u_samples / 4);
                float aspect = u_texel.x / u_texel.y;
                float open = 0.0;
                for (int i = 0; i < 4; i++) {
                    float ang = a + float(i) * 0.7853982;
                    vec2 way = vec2(cos(ang), sin(ang) / aspect) * reach;
                    for (int side = -1; side <= 1; side += 2) {
                        float horizon = 0.0;
                        for (int j = 1; j <= steps; j++) {
                            vec3 S = viewPos(v_uv + way * float(side) * float(j) / float(steps)) - P;
                            float len2 = dot(S, S);
                            float fade = clamp(1.0 - len2 / (u_radius * u_radius * 4.0), 0.0, 1.0);
                            horizon = max(horizon, dot(N, S) / sqrt(max(len2, 1e-5)) * fade);
                        }
                        open += 1.0 - clamp(horizon - 0.06, 0.0, 1.0);
                    }
                }
                o = vec4(clamp(open / 8.0, 0.0, 1.0), -P.z, 0.0, 1.0);
            }
            """;
    }

    private static final String ADAPT = """
            #version 330
            out vec4 o;
            uniform sampler2D u_color;
            uniform sampler2D u_prev;
            uniform float u_rate;
            void main() {
                // A 16x16 grid over the middle of the view; each tap sits on a texel corner, so the
                // linear filter averages four pixels. The log brightness goes into 32 bins; the
                // darkest and brightest tenth are dropped (a lamp or a black corner can't swing it),
                // and the brightest tenth's level is kept so windows and white walls aren't blown out.
                vec2 size = vec2(textureSize(u_color, 0));
                float bins[32];
                for (int i = 0; i < 32; i++) bins[i] = 0.0;
                for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                    vec2 uv = (vec2(x, y) + 0.5) / 16.0;
                    uv = 0.5 + (uv - 0.5) * 0.8;
                    uv = floor(uv * size) / size;
                    vec3 c = textureLod(u_color, uv, 0.0).rgb;
                    float l = clamp(log2(max(dot(c, vec3(0.2126, 0.7152, 0.0722)), 0.004)), -8.0, 2.0);
                    bins[min(31, int((l + 8.0) / 10.0 * 32.0))] += 1.0;
                }
                float lo = 25.6, hi = 230.4, run = 0.0, w = 0.0, sum = 0.0, p90 = 2.0;
                bool found = false;
                for (int i = 0; i < 32; i++) {
                    float n = bins[i];
                    float mid = -8.0 + (float(i) + 0.5) * 10.0 / 32.0;
                    float take = max(0.0, min(run + n, hi) - max(run, lo));
                    w += take; sum += take * mid;
                    if (!found && run + n >= hi) { p90 = -8.0 + (float(i) + 1.0) * 10.0 / 32.0; found = true; }
                    run += n;
                }
                float now = exp2(w > 0.0 ? sum / w : -1.5), bright = exp2(p90);
                vec2 prev = texelFetch(u_prev, ivec2(0), 0).rg;
                if (prev.x <= 0.0) prev = vec2(now, bright);
                // opening up to a dark room is slow, closing down to a bright one quicker, like an eye
                float r = now > prev.x ? min(1.0, u_rate * 1.8) : u_rate;
                o = vec4(mix(prev.x, now, r), mix(prev.y, bright, min(1.0, u_rate * 1.8)), 0.0, 1.0);
            }
            """;

    // Bloom: a chain of half-size images (13-tap downsample, tent upsample, added level by level),
    // so bright skies, lamps and sunlit whites glow softly at every size without flicker.
    private static final String BLOOM_DOWN = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_src;
            uniform vec2 u_srcTexel;
            uniform float u_first;
            vec3 tap(vec2 uv) {
                vec3 c = textureLod(u_src, uv, 0.0).rgb;
                return u_first > 0.5 ? pow(max(c, vec3(0.0)), vec3(2.2)) : c;
            }
            void main() {
                vec2 t = u_srcTexel;
                vec3 a = tap(v_uv + t * vec2(-2, 2)), b = tap(v_uv + t * vec2(0, 2)), c = tap(v_uv + t * vec2(2, 2));
                vec3 d = tap(v_uv + t * vec2(-2, 0)), e = tap(v_uv), f = tap(v_uv + t * vec2(2, 0));
                vec3 g = tap(v_uv + t * vec2(-2, -2)), h = tap(v_uv + t * vec2(0, -2)), i = tap(v_uv + t * vec2(2, -2));
                vec3 j = tap(v_uv + t * vec2(-1, 1)), k = tap(v_uv + t * vec2(1, 1));
                vec3 l = tap(v_uv + t * vec2(-1, -1)), m = tap(v_uv + t * vec2(1, -1));
                vec3 s = e * 0.125 + (a + c + g + i) * 0.03125 + (b + d + f + h) * 0.0625 + (j + k + l + m) * 0.125;
                if (u_first > 0.5) {
                    // soft knee: only what is close to white glows; no single bright pixel flares
                    float lum = dot(s, vec3(0.2126, 0.7152, 0.0722));
                    float knee = clamp(lum - 0.45, 0.0, 0.4);
                    knee = knee * knee / 1.6;
                    s *= max(knee, lum - 0.65) / max(lum, 1e-4) / (1.0 + lum * 0.5);
                }
                o = vec4(max(s, vec3(0.0)), 1.0);
            }
            """;

    private static final String BLOOM_UP = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_src;
            uniform vec2 u_srcTexel;
            void main() {
                vec2 t = u_srcTexel;
                vec3 s = textureLod(u_src, v_uv, 0.0).rgb * 4.0;
                s += (textureLod(u_src, v_uv + vec2(t.x, 0.0), 0.0).rgb + textureLod(u_src, v_uv - vec2(t.x, 0.0), 0.0).rgb
                    + textureLod(u_src, v_uv + vec2(0.0, t.y), 0.0).rgb + textureLod(u_src, v_uv - vec2(0.0, t.y), 0.0).rgb) * 2.0;
                s += textureLod(u_src, v_uv + t, 0.0).rgb + textureLod(u_src, v_uv - t, 0.0).rgb
                    + textureLod(u_src, v_uv + vec2(t.x, -t.y), 0.0).rgb + textureLod(u_src, v_uv + vec2(-t.x, t.y), 0.0).rgb;
                o = vec4(s / 16.0, 1.0);
            }
            """;

    private static final String COMPOSITE = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            // the lens: Panini draws a wide view's edges closer to their true size
            uniform float u_panini;
            uniform vec2 u_lensTan;
            vec2 screenUv() { return v_uv; }
            vec2 g_uv;
            #define v_uv g_uv
            vec2 paniniUv(vec2 uv) {
                float d = 1.0;
                float edge = atan(u_lensTan.x);
                float xmax = (d + 1.0) / (d + cos(edge)) * sin(edge);
                vec2 p = (uv * 2.0 - 1.0) * vec2(xmax, u_lensTan.y);
                float k = p.x * p.x / ((d + 1.0) * (d + 1.0));
                float disc = max(0.0, k * k * d * d - (k + 1.0) * (k * d * d - 1.0));
                float clon = (-k * d + sqrt(disc)) / (k + 1.0);
                float S = (d + 1.0) / (d + clon);
                float lon = atan(p.x, S * clon);
                float lat = atan(p.y, S);
                vec2 flat_ = vec2(tan(lon), tan(lat) / cos(lon)) / u_lensTan;
                return mix(uv, flat_ * 0.5 + 0.5, u_panini);
            }
            uniform sampler2D u_color;
            uniform sampler2D u_ao;
            uniform sampler2D u_exposure;
            uniform sampler2D u_bloom;
            uniform vec2 u_aoTexel;
            uniform vec2 u_texel;
            uniform float u_aoOn;
            uniform float u_grade;
            uniform float u_daylight;
            uniform float u_time;
            // the Look settings (LookSettings)
            uniform float u_ev, u_contrast, u_sat, u_vig, u_bloomAmt, u_sharpen, u_grain, u_fringe, u_aoStr, u_compare;
            uniform float u_dof, u_ortho, u_shafts;
            uniform vec2 u_sunUv;
            uniform vec3 u_wb;
            uniform int u_tonemap;
            // the air: sunlight and mist gathered along the view ray
            uniform float u_airSun, u_airMist;
            uniform float u_wet;
            uniform sampler2D u_lampLight;
            uniform float u_lampOn;
            uniform float u_upscale;
            uniform vec3 u_cloud;   // drift x, drift z, strength
            uniform float u_cloudCover;
            float cloudHash(vec2 p) { return fract(sin(dot(mod(p, 4096.0), vec2(127.1, 311.7))) * 43758.5453); }
            float cloudNoise(vec2 p) {
                vec2 i = floor(p), f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(mix(cloudHash(i), cloudHash(i + vec2(1.0, 0.0)), f.x),
                           mix(cloudHash(i + vec2(0.0, 1.0)), cloudHash(i + vec2(1.0, 1.0)), f.x), f.y);
            }
            uniform vec4 u_lampPos[8];
            uniform vec4 u_lampCol[8];
            uniform int u_lampCount;
            uniform float u_lampHaze;
            uniform mat4 u_viewProj;
            uniform mat4 u_invViewProj, u_airShadowMat;
            uniform sampler2DShadow u_airShadow;
            uniform vec3 u_airSky, u_airSunCol;
            """ + VIEW_POS + """
            float lum(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
            vec3 fetch(vec2 uv) { return textureLod(u_color, uv, 0.0).rgb; }
            vec3 aces(vec3 x) {
                x *= 0.75;
                return clamp(x * (2.51 * x + 0.03) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
            }
            // Khronos PBR Neutral: keeps hues and saturation, only compresses near white
            vec3 neutral(vec3 c) {
                float x = min(c.r, min(c.g, c.b));
                c -= x < 0.08 ? x - 6.25 * x * x : 0.04;
                float peak = max(c.r, max(c.g, c.b));
                if (peak < 0.76) return c;
                float d = 0.24;
                float np = 1.0 - d * d / (peak + d - 0.76);
                c *= np / peak;
                float g = 1.0 - 1.0 / (0.15 * (peak - np) + 1.0);
                return mix(c, vec3(np), g);
            }
            // Catmull-Rom filter: keeps edges crisp when a smaller picture fills the screen
            vec3 upscaleFetch(vec2 uv) {
                vec2 size = 1.0 / u_texel;
                vec2 at = uv * size - 0.5;
                vec2 base = floor(at), f = at - base;
                vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
                vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
                vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
                vec2 w3 = f * f * (-0.5 + 0.5 * f);
                vec2 w12 = w1 + w2;
                vec2 t0 = (base - 0.5) * u_texel, t3 = (base + 2.5) * u_texel;
                vec2 t12 = (base + 0.5 + w2 / w12) * u_texel;
                vec3 r = vec3(0.0);
                r += fetch(vec2(t12.x, t0.y)) * w12.x * w0.y;
                r += fetch(vec2(t0.x, t12.y)) * w0.x * w12.y;
                r += fetch(t12) * w12.x * w12.y;
                r += fetch(vec2(t3.x, t12.y)) * w3.x * w12.y;
                r += fetch(vec2(t12.x, t3.y)) * w12.x * w3.y;
                float sum = w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y;
                return max(r / sum, vec3(0.0));
            }
            // rain on open ground: the picture mirrored in it, marched along the reflected ray
            vec3 wetGround(vec3 c) {
                float dz = textureLod(u_depth, v_uv, 0.0).r;
                if (dz >= 0.99999) return c;
                vec2 ndc = v_uv * 2.0 - 1.0;
                vec4 pa = u_invViewProj * vec4(ndc, dz * 2.0 - 1.0, 1.0);
                vec4 pb = u_invViewProj * vec4(ndc, -1.0, 1.0);
                vec3 P = pa.xyz / pa.w, E = pb.xyz / pb.w;
                vec3 N = normalize(cross(dFdx(P), dFdy(P)));
                if (N.y < 0.0) N = -N;
                if (N.y < 0.92) return c;
                vec3 V = normalize(P - E), Rf = reflect(V, N);
                // puddles: patches of the ground, not all of it
                float patchy = sin(P.x * 1.7 + sin(P.z * 0.9)) * sin(P.z * 1.3 + sin(P.x * 0.7));
                float pool = smoothstep(-0.2, 0.5, patchy);
                float fres = 0.12 + 0.75 * pow(1.0 - max(dot(-V, N), 0.0), 3.0);
                float t = 0.2;
                for (int i = 0; i < 14; i++) {
                    vec3 q = P + Rf * t;
                    vec4 cl = u_viewProj * vec4(q, 1.0);
                    vec3 sp = cl.xyz / cl.w * 0.5 + 0.5;
                    if (sp.x < 0.0 || sp.y < 0.0 || sp.x > 1.0 || sp.y > 1.0) break;
                    float scene = textureLod(u_depth, sp.xy, 0.0).r;
                    if (scene < sp.z && sp.z - scene < 0.02) {
                        vec2 e = abs(sp.xy - 0.5) * 2.0;
                        float edge = 1.0 - smoothstep(0.7, 1.0, max(e.x, e.y));
                        return mix(c, fetch(sp.xy), fres * pool * u_wet * edge);
                    }
                    t *= 1.28;
                }
                return c;
            }
            void main() {
                g_uv = u_panini > 0.001 ? paniniUv(screenUv()) : screenUv();
                // the Look settings apply with the grade (never in the vanilla look); while comparing,
                // the left half shows the picture without them
                bool user = u_grade > 0.5 && !(u_compare > 0.5 && v_uv.x < 0.5);
                float sharpen = user ? u_sharpen : 0.0;
                if (u_upscale > 0.1) sharpen = max(sharpen, 0.45);
                float fringe = user ? u_fringe : 0.0;
                vec3 c = u_upscale > 0.5 ? upscaleFetch(v_uv) : fetch(v_uv);
                float dof = user ? u_dof : 0.0;
                if (dof > 0.001) {
                    // depth of field: in the iso view a tilt-shift band (the middle stays sharp, like a
                    // model town); in perspective, sharp at the distance of what's in the middle
                    float coc;
                    if (u_ortho > 0.5) coc = smoothstep(0.10, 0.42, abs(v_uv.y - 0.5));
                    else {
                        float zc = -viewPos(vec2(0.5)).z, z = -viewPos(v_uv).z;
                        coc = clamp(abs(z - zc) / max(zc, 1.0) * 1.6, 0.0, 1.0);
                    }
                    coc *= dof;
                    if (coc > 0.02) {
                        // a golden-angle spiral of 24 taps: an even, round blur without ghost copies
                        vec3 acc = c;
                        float rad = coc * 7.0;
                        for (int i = 0; i < 24; i++) {
                            float r = sqrt((float(i) + 0.5) / 24.0) * rad;
                            float a = float(i) * 2.39996;
                            acc += fetch(v_uv + vec2(cos(a), sin(a)) * r * u_texel);
                        }
                        c = acc / 25.0;
                        sharpen *= 1.0 - coc;
                    }
                }
                if (fringe > 0.001) {
                    // lens fringe: red and blue drift apart toward the corners
                    vec2 q = v_uv - 0.5;
                    vec2 dd = q * dot(q, q) * fringe * 0.035;
                    c.r = fetch(v_uv + dd).r;
                    c.b = fetch(v_uv - dd).b;
                }
                if (sharpen > 0.001) {
                    // contrast-adaptive sharpening: strong on soft detail, gentle on hard edges
                    vec3 n = fetch(v_uv + vec2(0.0, u_texel.y)), s = fetch(v_uv - vec2(0.0, u_texel.y));
                    vec3 e = fetch(v_uv + vec2(u_texel.x, 0.0)), w = fetch(v_uv - vec2(u_texel.x, 0.0));
                    vec3 mn = min(c, min(min(n, s), min(e, w)));
                    vec3 mx = max(c, max(max(n, s), max(e, w)));
                    vec3 amp = sqrt(clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-4)), 0.0, 1.0));
                    vec3 wgt = amp * (-1.0 / mix(8.0, 4.5, sharpen));
                    c = clamp((c + (n + s + e + w) * wgt) / (1.0 + 4.0 * wgt), 0.0, 1.0);
                }
                if (user && u_wet > 0.01) c = wetGround(c);
                if (u_aoOn > 0.5) {
                    float d = textureLod(u_depth, v_uv, 0.0).r;
                    if (d < 0.99999) {
                        float z = -viewPos(v_uv).z;
                        float sum = 0.0, wsum = 0.0;
                        for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
                            vec2 s = textureLod(u_ao, v_uv + vec2(x, y) * u_aoTexel, 0.0).rg;
                            float w = exp(-abs(s.g - z) / max(z * 0.02, 0.02));
                            sum += s.r * w;
                            wsum += w;
                        }
                        float ao = wsum > 1e-4 ? sum / wsum : 1.0;
                        ao = mix(1.0, ao, 0.85);
                        ao = pow(ao, user ? u_aoStr : 1.0);
                        // light bounces off bright surfaces into their own creases (less grey on white walls)
                        vec3 alb = clamp(c, 0.0, 1.0);
                        vec3 A = 2.0404 * alb - 0.3324, B = -4.7951 * alb + 0.6417, Cc = 2.7552 * alb + 0.6903;
                        c *= max(vec3(ao), ((ao * A + B) * ao + Cc) * ao);
                    }
                }
                if (u_grade > 0.5) {
                    float ev = user ? u_ev : 0.0, con = user ? u_contrast : 1.0, sat = user ? u_sat : 1.0;
                    float vig = user ? u_vig : 1.0, bl = user ? u_bloomAmt : 0.0;
                    vec3 wb = user ? u_wb : vec3(1.0);
                    int tm = user ? u_tonemap : 1;
                    // eye adaptation: dark interiors open up a little, bright noon settles; night stays night
                    vec2 meter = texelFetch(u_exposure, ivec2(0), 0).rg;
                    float hi = mix(1.06, 1.22, u_daylight);
                    float e = clamp(0.36 / max(meter.x, 0.02), mix(1.0, 0.82, u_daylight), hi);
                    // the brightest tenth of the view (a window, a white wall in sun) stays just short of white
                    if (meter.y > 0.0) e = min(e, max(0.82, pow(0.94 / meter.y, 2.2)));
                    vec3 lin = pow(max(c, vec3(0.0)), vec3(2.2)) * e * exp2(ev);
                    if (u_lampOn > 0.5) lin += min(texture(u_lampLight, v_uv).rgb, vec3(1.6));
                    if (bl > 0.001) lin += textureLod(u_bloom, v_uv, 0.0).rgb * bl * 0.4;
                    if (user && u_cloud.z > 0.001 && u_daylight > 0.01) {
                        // shadows of passing clouds: soft patches, more of them under a fuller sky
                        float cz = textureLod(u_depth, v_uv, 0.0).r;
                        if (cz < 0.99999) {
                            vec4 cw = u_invViewProj * vec4(v_uv * 2.0 - 1.0, cz * 2.0 - 1.0, 1.0);
                            vec2 g = cw.xz / cw.w * 0.028 + u_cloud.xy * 0.028;
                            float n = cloudNoise(g) * 0.55 + cloudNoise(g * 2.3 + 7.1) * 0.3 + cloudNoise(g * 5.1 + 3.7) * 0.15;
                            float cut = mix(0.72, 0.34, u_cloudCover);
                            lin *= 1.0 - smoothstep(cut, cut + 0.18, n) * u_cloud.z * u_daylight * 0.45;
                        }
                    }
                    if (user && u_lampHaze > 0.001 && u_lampCount > 0) {
                        // each lamp's glow in the air: light fading with distance, summed exactly along the ray
                        vec2 ndc = v_uv * 2.0 - 1.0;
                        float dz = textureLod(u_depth, v_uv, 0.0).r;
                        vec4 pa = u_invViewProj * vec4(ndc, dz * 2.0 - 1.0, 1.0);
                        vec4 pb = u_invViewProj * vec4(ndc, -1.0, 1.0);
                        vec3 P = pa.xyz / pa.w, E = pb.xyz / pb.w;
                        vec3 way = normalize(P - E);
                        float full = length(P - E);
                        vec3 glow = vec3(0.0);
                        for (int i = 0; i < u_lampCount; i++) {
                            vec3 toLamp = u_lampPos[i].xyz - P;
                            float along = dot(toLamp, -way);
                            float reach = u_lampPos[i].w;
                            float side2 = max(dot(toLamp, toLamp) - along * along, 0.04);
                            if (side2 > reach * reach) continue;
                            float c = sqrt(side2);
                            // back from the surface, at most the part of the ray near the lamp
                            float t0 = -along, t1 = min(full, reach * 2.0) - along;
                            float edge = 1.0 - side2 / (reach * reach);
                            glow += u_lampCol[i].rgb * (atan(t1 / c) - atan(t0 / c)) / c * edge * edge * edge;
                        }
                        lin += glow * u_lampHaze * 0.035;
                    }
                    if (user && (u_airSun > 0.001 || u_airMist > 0.001)) {
                        vec2 ndc = v_uv * 2.0 - 1.0;
                        float dz = textureLod(u_depth, v_uv, 0.0).r;
                        vec4 pa = u_invViewProj * vec4(ndc, dz * 2.0 - 1.0, 1.0);
                        vec4 pb = u_invViewProj * vec4(ndc, -1.0, 1.0);
                        vec3 P = pa.xyz / pa.w, E = pb.xyz / pb.w;
                        vec3 way = normalize(P - E);
                        // the void behind the world: stop at the ground instead
                        if (dz >= 0.99999 && way.y < -0.01) P = E + way * (-E.y / way.y);
                        float span = min(length(P - E), 14.0);
                        // a different start for each pixel turns banding into fine noise
                        float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                        float sun = 0.0, mistAcc = 0.0;
                        for (int i = 0; i < 10; i++) {
                            vec3 q = P - way * span * (float(i) + jit) / 10.0;
                            float low = exp(-max(q.y, 0.0) / 1.4);
                            mistAcc += low;
                            if (u_airSun > 0.001) {
                                vec3 sc = (u_airShadowMat * vec4(q, 1.0)).xyz;
                                if (sc.x > 0.0 && sc.y > 0.0 && sc.x < 1.0 && sc.y < 1.0 && sc.z < 1.0)
                                    sun += texture(u_airShadow, sc) * (0.35 + 0.65 * low);
                            }
                        }
                        lin += u_airSunCol * sun * 0.1 * span / 14.0 * u_airSun * 0.16;
                        float haze = 1.0 - exp(-mistAcc * 0.1 * span * u_airMist * 0.09);
                        lin = mix(lin, u_airSky * mix(0.25, 1.0, u_daylight), haze);
                    }
                    float sh = user ? u_shafts : 0.0;
                    if (sh > 0.001) {
                        // sun shafts: march toward the sun through the picture, gathering open sky
                        vec2 dl = (u_sunUv - v_uv) / 24.0;
                        vec2 uv = v_uv;
                        float decay = 1.0, gather = 0.0;
                        for (int i = 0; i < 24; i++) {
                            uv += dl;
                            if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) break;
                            float open = textureLod(u_depth, uv, 0.0).r >= 0.99999 ? 1.0 : 0.0;
                            // only the bright sky close to the sun shines through the gaps
                            float glow = exp(-length((uv - u_sunUv) * vec2(1.6, 1.0)) * 6.0);
                            gather += open * max(lum(fetch(uv)) - 0.55, 0.0) * 2.2 * glow * decay;
                            decay *= 0.93;
                        }
                        float near = 1.0 - smoothstep(0.55, 1.1, length((u_sunUv - 0.5) * vec2(1.6, 1.0)));
                        lin += vec3(1.0, 0.86, 0.62) * gather / 24.0 * sh * near * 0.9 * u_daylight;
                    }
                    lin *= wb;
                    if (abs(con - 1.0) > 0.001) lin = 0.18 * pow(max(lin, vec3(1e-5)) / 0.18, vec3(con));
                    if (tm == 2) lin = aces(lin);
                    else if (tm == 3) lin = neutral(lin);
                    else {
                        // soft shoulder instead of clipping
                        vec3 over = max(lin - 0.8, vec3(0.0));
                        lin = min(lin, vec3(0.8)) + over / (1.0 + over / 0.2);
                    }
                    c = pow(max(lin, vec3(0.0)), vec3(1.0 / 2.2));
                    if (tm == 1) {
                        // filmic S-curve around the midtones (keeps overall brightness)
                        vec3 s = c * c * (3.0 - 2.0 * c);
                        c = mix(c, s + (c - s) * 0.35, 0.3);
                        c *= 1.03;
                    }
                    float l = lum(c);
                    c = mix(vec3(l), c, 1.08 * sat);
                    // warm light / cool shade
                    c += (vec3(-0.010, 0.0, 0.016) * (1.0 - l) + vec3(0.018, 0.008, -0.016) * l) * (0.4 + 0.6 * u_daylight);
                    vec2 q = v_uv - 0.5;
                    c *= 1.0 - 0.22 * vig * dot(q, q) * dot(q, q) * 4.0;
                    if (user && u_grain > 0.001) {
                        // film grain, strongest in the shadows and midtones, new every frame
                        vec2 p = gl_FragCoord.xy + fract(u_time * 7.31) * vec2(311.7, 183.3);
                        float g = fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
                        c += g * u_grain * 0.09 * (1.0 - 0.6 * clamp(l, 0.0, 1.0));
                    }
                }
                // the compare line
                if (u_grade > 0.5 && u_compare > 0.5 && abs(v_uv.x - 0.5) < u_texel.x) c = vec3(1.0, 0.82, 0.4);
                // dither against banding in skies and dark rooms
                float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                c += (n - 0.5) / 255.0;
                o = vec4(clamp(c, 0.0, 1.0), 1.0);
            }
            """;

    private boolean ensurePrograms() {
        if (failed) return false;
        if (composite != null) return true;
        try {
            ao = new ShaderProgram("cairn_ao", FULLSCREEN, aoSource());
            adapt = new ShaderProgram("cairn_adapt", FULLSCREEN, ADAPT);
            composite = new ShaderProgram("cairn_composite", FULLSCREEN, COMPOSITE);
            try {
                bloomDown = new ShaderProgram("cairn_bloom_down", FULLSCREEN, BLOOM_DOWN);
                bloomUp = new ShaderProgram("cairn_bloom_up", FULLSCREEN, BLOOM_UP);
            } catch (RuntimeException e) {
                bloomDown = bloomUp = null;
                RenderStatus.log("bloom unavailable: " + e.getMessage());
            }
            vao = glGenVertexArrays();
            for (int i = 0; i < 2; i++) {
                expTex[i] = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, expTex[i]);
                glTexImage2D(GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL30.GL_RG16F, 1, 1, 0, org.lwjgl.opengl.GL30.GL_RG, GL_FLOAT, new float[]{0f, 0f});
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                expFbo[i] = glGenFramebuffers();
                glBindFramebuffer(GL_FRAMEBUFFER, expFbo[i]);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, expTex[i], 0);
            }
            glBindTexture(GL_TEXTURE_2D, 0);
            return true;
        } catch (RuntimeException e) {
            failed = true;
            RenderStatus.log("post-processing unavailable (ambient occlusion / colour grade off): " + e.getMessage());
            return false;
        }
    }

    /** Frees the occlusion buffer (render thread); made again when next needed. */
    public void releaseTargets() {
        if (aoFbo != 0) { glDeleteFramebuffers(aoFbo); glDeleteTextures(aoTex); }
        aoFbo = aoTex = aoW = aoH = 0;
        releaseBloom();
    }

    private void releaseBloom() {
        for (int i = 0; i < bloomLevels; i++) {
            glDeleteFramebuffers(bloomFbo[i]);
            glDeleteTextures(bloomTex[i]);
            bloomFbo[i] = bloomTex[i] = 0;
        }
        bloomLevels = bloomForW = bloomForH = 0;
    }

    /** The bloom chain for a w x h frame: half size, then halving down to about 8 pixels. */
    private void ensureBloom(int w, int h) {
        if (bloomLevels > 0 && w == bloomForW && h == bloomForH) return;
        releaseBloom();
        bloomForW = w; bloomForH = h;
        int bw = Math.max(1, w / 2), bh = Math.max(1, h / 2);
        for (int i = 0; i < BLOOM_LEVELS; i++) {
            bloomW[i] = bw; bloomH[i] = bh;
            bloomTex[i] = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, bloomTex[i]);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_R11F_G11F_B10F, bw, bh, 0, GL_RGB, GL_FLOAT, (java.nio.ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            bloomFbo[i] = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[i]);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, bloomTex[i], 0);
            bloomLevels = i + 1;
            if (bw <= 8 || bh <= 8) break;
            bw = Math.max(1, bw / 2); bh = Math.max(1, bh / 2);
        }
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    /** Builds the bloom picture into level 0 of the chain. */
    private void runBloom(int colorTex, int w, int h) {
        ensureBloom(w, h);
        glUseProgram(bloomDown.id);
        glActiveTexture(GL_TEXTURE0);
        bloomDown.i("u_src", 0);
        int src = colorTex, sw = w, sh = h;
        for (int i = 0; i < bloomLevels; i++) {
            glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[i]);
            glViewport(0, 0, bloomW[i], bloomH[i]);
            glBindTexture(GL_TEXTURE_2D, src);
            bloomDown.vec2("u_srcTexel", 1f / sw, 1f / sh);
            bloomDown.f("u_first", i == 0 ? 1f : 0f);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            src = bloomTex[i]; sw = bloomW[i]; sh = bloomH[i];
        }
        glUseProgram(bloomUp.id);
        bloomUp.i("u_src", 0);
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE);
        for (int i = bloomLevels - 1; i > 0; i--) {
            glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[i - 1]);
            glViewport(0, 0, bloomW[i - 1], bloomH[i - 1]);
            glBindTexture(GL_TEXTURE_2D, bloomTex[i]);
            bloomUp.vec2("u_srcTexel", 1f / bloomW[i], 1f / bloomH[i]);
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }
        glDisable(GL_BLEND);
    }

    private void ensureAo(int w, int h) {
        if (aoFbo != 0 && w == aoW && h == aoH) return;
        if (aoFbo != 0) { glDeleteFramebuffers(aoFbo); glDeleteTextures(aoTex); }
        aoW = w; aoH = h;
        aoTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, aoTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RG16F, w, h, 0, GL_RG, GL_FLOAT, (java.nio.ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        aoFbo = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, aoFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, aoTex, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    /**
     * Finishes the frame from a resolved colour + depth texture into {@code destFbo}.
     * Returns false if post-processing can't run (the caller then copies the frame as before).
     *
     * @param aoLevel 0 off, 1 half resolution (12 samples), 2 full resolution (16 samples)
     */
    boolean run(int colorTex, int depthTex, int w, int h, int destFbo, int dx, int dy, int dw, int dh,
                Matrix4f proj, boolean ortho, int aoLevel, boolean grading, float daylight) {
        if (!ensurePrograms()) return false;
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 1f : Math.min(1f, (now - lastNanos) / 1e9f);
        lastNanos = now;

        glDisable(GL_DEPTH_TEST);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glDisable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
        glColorMask(true, true, true, true);
        glBindVertexArray(vao);
        for (int u = 0; u < 7; u++) org.lwjgl.opengl.GL33.glBindSampler(u, 0);
        proj.invert(inv);
        look.refresh();
        boolean bloomOn = grading && bloomUp != null && (look.bloom > 0.001f) && w >= 32 && h >= 32;
        if (bloomOn) runBloom(colorTex, w, h);

        // 1. ambient occlusion
        boolean aoOn = aoLevel > 0;
        if (aoOn) {
            int aw = aoLevel >= 2 ? w : Math.max(1, w / 2), ah = aoLevel >= 2 ? h : Math.max(1, h / 2);
            ensureAo(aw, ah);
            glBindFramebuffer(GL_FRAMEBUFFER, aoFbo);
            glViewport(0, 0, aw, ah);
            glUseProgram(ao.id);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, depthTex);
            ao.i("u_depth", 0);
            ao.mat4("u_invProj", inv.get(m16));
            ao.mat4("u_proj", proj.get(m16));
            ao.vec2("u_texel", 1f / aw, 1f / ah);
            ao.f("u_radius", 0.55f);
            ao.i("u_samples", aoLevel >= 2 ? 16 : 12);
            ao.f("u_ortho", ortho ? 1f : 0f);
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }

        // 2. eye adaptation (1x1, eased over about a second)
        int next = 1 - expCur;
        if (grading) {
            glBindFramebuffer(GL_FRAMEBUFFER, expFbo[next]);
            glViewport(0, 0, 1, 1);
            glUseProgram(adapt.id);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, colorTex);
            glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, expTex[expCur]);
            adapt.i("u_color", 0);
            adapt.i("u_prev", 1);
            adapt.f("u_rate", 1f - (float) Math.exp(-dt * 1.6f));
            glDrawArrays(GL_TRIANGLES, 0, 3);
            expCur = next;
        }

        // 3. composite into the game's view
        glBindFramebuffer(GL_FRAMEBUFFER, destFbo);
        glViewport(dx, dy, dw, dh);
        glUseProgram(composite.id);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, colorTex);
        glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, aoOn ? aoTex : 0);
        glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D, depthTex);
        glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE3);
        glBindTexture(GL_TEXTURE_2D, expTex[expCur]);
        glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE4);
        glBindTexture(GL_TEXTURE_2D, bloomOn ? bloomTex[0] : 0);
        composite.i("u_bloom", 4);
        glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE6);
        glBindTexture(GL_TEXTURE_2D, grading ? lampLightTex : 0);
        composite.i("u_lampLight", 6);
        composite.f("u_lampOn", grading && lampLightTex != 0 ? 1f : 0f);
        // low-end PCs and ARF skip the air (no occlusion asked for: aoLevel 0)
        boolean air = grading && aoLevel > 0;
        glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE5);
        glBindTexture(GL_TEXTURE_2D, air ? airShadowTex : 0);
        composite.i("u_airShadow", 5);
        composite.mat4("u_airShadowMat", airShadowMat.get(m16));
        composite.mat4("u_invViewProj", invViewProj.get(m16));
        composite.f("u_airSun", air ? airSun * look.volumetric : 0f);
        composite.vec3("u_cloud", cloudX, cloudZ, air ? look.cloudShadow : 0f);
        composite.f("u_cloudCover", cloudCover);
        // 1 = sharper filter and sharpening; 0.4 = sharpening only (the temporal pass already upscaled)
        composite.f("u_upscale", upscaledAlready ? 0.4f : upscaling ? 1f : 0f);
        composite.i("u_lampCount", air ? airLampCount : 0);
        composite.f("u_lampHaze", air ? look.lampHaze * airLampGain : 0f);
        if (air && airLampCount > 0) {
            composite.vec4v("u_lampPos", airLampPos, airLampCount);
            composite.vec4v("u_lampCol", airLampCol, airLampCount);
        }
        composite.f("u_wet", air && !ortho ? 0f : air ? airWet * look.wet : 0f);
        composite.mat4("u_viewProj", airViewProj.get(m16));
        composite.f("u_panini", wideLens && !ortho ? look.panini : 0f);
        composite.vec2("u_lensTan", 1f / proj.m00(), 1f / proj.m11());
        composite.f("u_airMist", air ? look.mist * (0.5f + airMist) : 0f);
        composite.vec3("u_airSky", airSky[0], airSky[1], airSky[2]);
        composite.vec3("u_airSunCol", airSunCol[0], airSunCol[1], airSunCol[2]);
        composite.vec2("u_texel", 1f / w, 1f / h);
        composite.f("u_time", ((now - startNanos) / 1_000_000L % 1_000_000L) / 1000f);
        composite.f("u_ev", look.exposure);
        composite.f("u_contrast", look.contrast);
        composite.f("u_sat", look.saturation);
        composite.f("u_vig", look.vignette);
        composite.f("u_bloomAmt", bloomOn ? look.bloom : 0f);
        composite.f("u_sharpen", look.sharpen);
        composite.f("u_grain", look.grain);
        composite.f("u_fringe", look.fringe);
        composite.f("u_aoStr", look.aoStrength);
        composite.f("u_compare", look.compare ? 1f : 0f);
        composite.i("u_tonemap", look.tonemap);
        composite.f("u_dof", look.dof);
        composite.f("u_ortho", ortho ? 1f : 0f);
        composite.f("u_shafts", sunOn && !ortho ? look.shafts : 0f);
        composite.vec2("u_sunUv", sunU, sunV);
        // white balance: warm/cool along orange-blue, tint along green-magenta, average kept at 1
        float wr = 1f + 0.10f * look.warmth + 0.04f * look.tint, wg = 1f - 0.07f * look.tint, wbb = 1f - 0.10f * look.warmth + 0.04f * look.tint;
        float wn = 3f / (wr + wg + wbb);
        composite.vec3("u_wb", wr * wn, wg * wn, wbb * wn);
        composite.i("u_color", 0);
        composite.i("u_ao", 1);
        composite.i("u_depth", 2);
        composite.i("u_exposure", 3);
        composite.mat4("u_invProj", inv.get(m16));
        composite.vec2("u_aoTexel", aoOn ? 1f / aoW : 0f, aoOn ? 1f / aoH : 0f);
        composite.f("u_aoOn", aoOn ? 1f : 0f);
        composite.f("u_grade", grading ? 1f : 0f);
        composite.f("u_daylight", daylight);
        glDrawArrays(GL_TRIANGLES, 0, 3);

        for (int u = 6; u >= 0; u--) {
            glActiveTexture(GL_TEXTURE0 + u);
            glBindTexture(GL_TEXTURE_2D, 0);
        }
        glBindVertexArray(0);
        glDepthMask(true);
        return true;
    }
}
