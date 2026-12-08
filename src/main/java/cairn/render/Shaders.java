/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

/**
 * Cairn's GLSL. One forward shader for the world: the game's own per-tile light (so lamps,
 * darkness and indoors all match the 2D view) shaped by the sun, with sun shadows from a cached
 * shadow map, smooth lamp light at night, surface detail and distance fog. The ARF variant feeds
 * the same shadows and lamps into ARF's PBR lighting.
 */
final class Shaders {
    private Shaders() {}

    static final String VERTEX = """
            #version 330
            in vec3 a_pos;
            in vec3 a_nrm;
            in vec2 a_uv;
            in vec4 a_col;
            in vec4 a_light;            // rgb the game's light, w a material tag (2 = water)
            in vec4 a_rect;
            in vec4 a_i0; in vec4 a_i1; in vec4 a_i2; in vec4 a_i3;   // an instanced draw: this copy's place (model matrix columns)
            in vec3 a_ilight;                                         // and its light
            uniform mat4 u_viewProj;
            uniform mat4 u_model;
            uniform float u_time;
            uniform float u_instanced;
            uniform float u_lgOn;                 // light grid: baked light x (light now / baked), per square
            uniform vec4 u_lgArea;                // x0, z0, squares across, lowest level
            uniform float u_lgLevels;
            uniform float u_lgH;                  // level height
            uniform sampler2DArray u_lightGrid;
            out vec3 v_wpos;
            out vec3 v_nrm;
            out vec2 v_uv;
            out vec3 v_col;
            out vec3 v_light;
            out vec4 v_rect;
            out float v_mat;
            void main() {
                bool inst = u_instanced > 0.5;
                mat4 M = inst ? mat4(a_i0, a_i1, a_i2, a_i3) : u_model;
                vec4 L = inst ? vec4(a_ilight, a_light.w) : a_light;
                vec4 w = M * vec4(a_pos, 1.0);
                if (L.w > 2.5 && L.w < 3.5) {
                    // plants (tag 3): the wind leans them, more the higher up, in slow gusts that cross the land
                    float h = clamp(w.y, 0.0, 7.0);
                    float ph = u_time * 1.7 + w.x * 0.31 + w.z * 0.23;
                    float gust = 0.55 + 0.45 * sin(u_time * 0.37 + w.x * 0.05 + w.z * 0.03);
                    float a = h * 0.024 * gust;
                    w.x += sin(ph) * a;
                    w.z += cos(ph * 0.83) * a * 0.7;
                }
                v_wpos = w.xyz;
                v_nrm = mat3(M) * a_nrm;
                v_uv = a_uv;
                v_col = a_col.rgb;
                v_light = L.rgb;
                if (u_lgOn > 0.5 && !inst) {
                    // look half a square out along the face, so a wall takes the square it faces
                    vec3 n = normalize(mat3(M) * a_nrm + 1e-6);
                    vec3 p = w.xyz + n * 0.5;
                    float lev = clamp(floor(p.y / u_lgH + 0.02) - u_lgArea.w, 0.0, u_lgLevels - 1.0);
                    vec2 uv = (p.xz - u_lgArea.xy) / u_lgArea.z;
                    v_light *= texture(u_lightGrid, vec3(uv, lev)).rgb;
                }
                v_mat = L.w;
                // an empty art rect (the world batch packs it in 16 bits) means: never clip
                v_rect = a_rect.z > a_rect.x ? a_rect : vec4(-1e9, -1e9, 1e9, 1e9);
                gl_Position = u_viewProj * w;
            }
            """;

    /**
     * Sun shadows (PCF over a cached shadow map), night point lights and surface detail; shared by
     * Cairn's own scene shader and the ARF one. Positions and normals are in render space
     * (x east, y up, z south).
     */
    static final String COMMON = """
            uniform sampler2DShadow u_shadowMap;
            uniform mat4 u_shadowMat;     // render space -> shadow map (uv, depth) in 0..1
            uniform vec4 u_shadow;        // x strength (0 = off), y world size of a texel, z taps, w filter radius (texels)
            uniform vec3 u_shadowArea;    // centre (x, z) and radius of the shadowed area
            uniform vec4 u_plPos[32];     // point lights: position, radius
            uniform vec4 u_plCol[32];     // colour * intensity
            uniform int u_plCount;
            uniform float u_plGain;       // 0 = lamps off (day / option off)
            uniform float u_plDeferred;   // 1 = the lamps are drawn afterwards (DeferredLights)
            uniform float u_bounce;       // how much light bounces back off the ground and sky
            uniform float u_detail;       // surface detail strength (statics only)
            uniform vec4 u_spPos[8];      // light cones: position, reach
            uniform vec4 u_spDir[8];      // direction, cos of the outer cone (-1 = all round)
            uniform vec4 u_spCol[8];      // colour * intensity, cos of the inner cone
            uniform int u_spCount;
            const vec2 CAIRN_DISK[16] = vec2[](
                vec2(-0.613,0.617), vec2(0.170,-0.040), vec2(-0.299,0.791), vec2(0.645,0.493),
                vec2(-0.651,0.718), vec2(0.421,0.027), vec2(-0.817,-0.271), vec2(-0.705,-0.668),
                vec2(0.977,-0.108), vec2(0.063,-0.968), vec2(-0.244,-0.411), vec2(0.475,-0.725),
                vec2(0.287,0.906), vec2(-0.937,0.218), vec2(0.704,-0.371), vec2(-0.150,0.272));
            float cairnNoise(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }
            float cairnShadow(vec3 P, vec3 N, vec3 L) {
                if (u_shadow.x <= 0.0) return 1.0;
                float edge = length(P.xz - u_shadowArea.xy) / u_shadowArea.z;
                float fade = 1.0 - smoothstep(0.8, 1.0, edge);
                if (fade <= 0.0) return 1.0;
                float ndl = dot(N, L);
                // normal offset, larger on surfaces the light grazes (no acne on walls and roofs)
                vec3 off = N * u_shadow.y * (0.8 + 2.2 * (1.0 - clamp(abs(ndl), 0.0, 1.0))) + L * u_shadow.y * 0.6;
                vec3 c = (u_shadowMat * vec4(P + off, 1.0)).xyz;
                if (c.x <= 0.0 || c.y <= 0.0 || c.x >= 1.0 || c.y >= 1.0 || c.z >= 1.0) return 1.0;
                // Rotate the filter by a noise locked to the shadow map's own texels (which are
                // locked to the world), not to the screen: screen noise stays put while the world
                // moves under it, so penumbras would swim and sparkle whenever the camera moves.
                float a = cairnNoise(floor(c.xy * vec2(textureSize(u_shadowMap, 0)) * 2.0)) * 6.2831853;
                mat2 rot = mat2(cos(a), sin(a), -sin(a), cos(a));
                vec2 texel = u_shadow.w / vec2(textureSize(u_shadowMap, 0));
                int taps = int(u_shadow.z);
                float sum = 0.0;
                for (int i = 0; i < 16; i++) {
                    if (i >= taps) break;
                    sum += texture(u_shadowMap, vec3(c.xy + rot * CAIRN_DISK[i] * texel, c.z));
                }
                float lit = sum / float(max(taps, 1));
                return mix(1.0, lit, fade * u_shadow.x);
            }
            // Lamps: diffuse light reaching P. gate = how much the game itself lights this spot,
            // so a lamp never shines through a wall the game's lighting stops.
            vec3 cairnLamps(vec3 P, vec3 N, float gate) {
                vec3 sum = vec3(0.0);
                if (u_plGain <= 0.0 || gate <= 0.0 || u_plDeferred > 0.5) return sum;
                for (int i = 0; i < 32; i++) {
                    if (i >= u_plCount) break;
                    vec3 d = u_plPos[i].xyz - P;
                    float r = u_plPos[i].w;
                    float d2 = dot(d, d);
                    if (d2 >= r * r) continue;
                    float dist = sqrt(d2);
                    float f = 1.0 - dist / r;
                    float ndl = dot(N, d / max(dist, 1e-3));
                    sum += u_plCol[i].rgb * (f * f) * (0.25 + 0.75 * max(ndl, 0.0));
                }
                return min(sum * u_plGain * gate, vec3(1.6));
            }
            // Light cones: flashlights and headlights. gate as for lamps.
            vec3 cairnSpots(vec3 P, vec3 N, float gate) {
                vec3 sum = vec3(0.0);
                if (u_spCount <= 0) return sum;
                for (int i = 0; i < 8; i++) {
                    if (i >= u_spCount) break;
                    vec3 d = u_spPos[i].xyz - P;
                    float r = u_spPos[i].w;
                    float d2 = dot(d, d);
                    if (d2 >= r * r) continue;
                    float dist = sqrt(d2);
                    vec3 L = d / max(dist, 1e-3);
                    float cone = 1.0;
                    if (u_spDir[i].w > -0.5) cone = smoothstep(u_spDir[i].w, u_spCol[i].w, dot(-L, u_spDir[i].xyz));
                    if (cone <= 0.0) continue;
                    float f = 1.0 - dist / r;
                    float ndl = dot(N, L);
                    sum += u_spCol[i].rgb * cone * (f * f) * (0.12 + 0.88 * max(ndl, 0.0));
                }
                return min(sum * mix(0.25, 1.0, gate), vec3(2.0));
            }
            // The bulbs themselves glow (lamp shades, street lamp heads).
            vec3 cairnGlow(vec3 P) {
                vec3 g = vec3(0.0);
                if (u_plGain <= 0.0) return g;
                for (int i = 0; i < 32; i++) {
                    if (i >= u_plCount) break;
                    float d = length(u_plPos[i].xyz - P);
                    float k = 1.0 - smoothstep(0.08, 0.42, d);
                    g += u_plCol[i].rgb * k * k * 0.9;
                }
                return g * u_plGain;
            }
            float cairnHash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
            float cairnValue(vec2 p) {
                vec2 i = floor(p), f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(mix(cairnHash(i), cairnHash(i + vec2(1, 0)), f.x), mix(cairnHash(i + vec2(0, 1)), cairnHash(i + vec2(1, 1)), f.x), f.y);
            }
            // Fine grit and blotches on ground, walls and roofs; fades out before it could shimmer.
            float cairnDetail(vec3 P, vec3 N) {
                if (u_detail <= 0.0) return 1.0;
                vec3 an = abs(N);
                vec2 p = an.y > max(an.x, an.z) ? P.xz : (an.x > an.z ? P.zy : P.xy);
                float fw = length(fwidth(p));
                float big = cairnValue(p * 1.7) - 0.5;
                float fine = cairnValue(p * 9.0) - 0.5;
                float n = big * 0.55 * (1.0 - smoothstep(0.25, 0.6, fw * 1.7))
                        + fine * 0.45 * (1.0 - smoothstep(0.12, 0.35, fw * 9.0));
                return 1.0 + n * 0.16 * u_detail;
            }
            """;

    static final String FRAGMENT = """
            #version 330
            in vec3 v_wpos;
            in vec3 v_nrm;
            in vec2 v_uv;
            in vec3 v_col;
            in vec3 v_light;
            in vec4 v_rect;
            in float v_mat;
            uniform float u_time;
            uniform sampler2D u_waves;
            uniform float u_wavesOn;
            uniform vec4 u_ripples[12];
            uniform int u_rippleCount;
            uniform sampler2D u_albedo;
            uniform float u_texGamma;    // 1 = texture holds sRGB values in a linear GL format (game atlases)
            uniform float u_premul;      // 1 = Cairn's mipmapped atlas copy (premultiplied alpha)
            uniform vec4 u_baseColor;
            uniform vec3 u_emissive;
            uniform float u_alphaCutoff;
            uniform float u_a2c;         // 1 = alpha to coverage (multisampled target): soft cut-out edges
            uniform vec3 u_sunDir;
            uniform float u_daylight;
            uniform vec3 u_sky;
            uniform vec2 u_fogCenter;
            uniform vec2 u_fog;
            uniform float u_ssaa;        // 1 = game atlas without mipmaps: filter it in the shader
            uniform vec4 u_weather;      // x wet ground, y snow cover, z level height, w statics (1) or not
            uniform vec3 u_eye;
            uniform float u_vanilla;     // 1 = the game's own look: sprite x the game's light, nothing else
            uniform vec4 u_seeThrough;   // the player on screen (px x, y, depth 0..1, radius px): trees in front fade
            layout(location = 0) out vec4 o_color;
            layout(location = 1) out vec4 o_albedo;   // G-buffer: surface colour (square root), a = lamps reach it
            layout(location = 2) out vec4 o_normal;   // G-buffer: surface direction
            """ + COMMON + """

            vec3 toLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

            // A game atlas page has no mipmaps, so a texel-sized detail seen from far away lands on
            // a pixel or misses it from one frame to the next (sparkle, crawling fences). When the
            // pixel covers more than a texel, average a rotated grid of taps across the pixel's
            // footprint instead: no extra memory, and only the minified pixels pay for it.
            vec4 cairnFootprint(vec2 uv, vec2 dx, vec2 dy, float texels) {
                vec4 lo = v_rect.x < 0.0 ? vec4(0.0, 0.0, 1.0, 1.0) : v_rect;
                vec4 sum = vec4(0.0);
                const vec2 G[4] = vec2[](vec2(-0.125, -0.375), vec2(0.375, -0.125), vec2(0.125, 0.375), vec2(-0.375, 0.125));
                for (int i = 0; i < 4; i++) {
                    vec2 q = clamp(uv + dx * G[i].x + dy * G[i].y, lo.xy, lo.zw);
                    vec4 c = textureLod(u_albedo, q, 0.0);
                    sum += vec4(c.rgb * c.a, c.a);      // premultiplied: no dark fringes from clear texels
                }
                if (texels > 3.0) {
                    // very small on screen: four more taps between the first ones
                    for (int i = 0; i < 4; i++) {
                        vec2 q = clamp(uv + dx * G[i].y * 0.9 - dy * G[i].x * 0.9, lo.xy, lo.zw);
                        vec4 c = textureLod(u_albedo, q, 0.0);
                        sum += vec4(c.rgb * c.a, c.a);
                    }
                    sum *= 0.5;
                }
                sum *= 0.25;
                return vec4(sum.rgb / max(sum.a, 1e-4), sum.a);
            }

            void main() {
                // Everything that needs screen derivatives runs before any discard: after a
                // discard, neighbouring pixels are gone and derivatives are undefined on most GPUs.
                vec2 duvx = dFdx(v_uv), duvy = dFdy(v_uv);
                vec2 tsize = vec2(textureSize(u_albedo, 0));
                float texels = sqrt(max(dot(duvx * tsize, duvx * tsize), dot(duvy * tsize, duvy * tsize)));
                vec4 tex = texture(u_albedo, v_uv);           // pack textures (SRGB8) are linearized by the GPU
                if (u_premul > 0.5) {
                    // Cairn's mipmapped copy: colour and coverage both from the mip chain (stable at
                    // any distance). Small mips lose coverage on thin shapes (wire, leaves): give a
                    // little of it back per level, then the edge is sharpened below.
                    tex.rgb /= max(tex.a, 1e-4);
                    float lod = max(0.0, log2(max(texels, 1e-4)));
                    tex.a = clamp(tex.a * (1.0 + lod * 0.25), 0.0, 1.0);
                } else if (u_ssaa > 0.5 && texels > 1.25) {
                    tex = cairnFootprint(v_uv, duvx, duvy, texels);
                }
                float alpha = tex.a * u_baseColor.a;
                float aw = clamp(fwidth(alpha), 1e-3, 0.25);
                // Filtered cut-outs: the edge is where the filtered coverage crosses the cutoff;
                // spread it over about one pixel (sharp, yet it moves smoothly instead of crawling).
                bool filtered = u_premul > 0.5 || u_ssaa > 0.5;
                float sharp = clamp((alpha - u_alphaCutoff) / max(fwidth(alpha), 1e-4) + 0.5, 0.0, 1.0);
                vec3 n = normalize(v_nrm);
                if (!gl_FrontFacing) n = -n;
                float detail = cairnDetail(v_wpos, n);
                // see-through art on a door slab (material 4: a glass door's panes): a fine dither as thick as the
                // art's own alpha, so the glass shows tinted like the game draws it instead of being cut away
                if (v_mat > 3.5 && v_mat < 4.5 && alpha >= 0.03 && alpha < 0.95) {
                    ivec2 q = ivec2(gl_FragCoord.xy) & 3;
                    float bay[16] = float[](0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);
                    if ((bay[q.y * 4 + q.x] + 0.5) / 16.0 > clamp(alpha * 1.4, 0.25, 1.0)) discard;
                    alpha = 1.0;
                    sharp = 1.0;
                }

                // Outside the sprite's trimmed region the game frame is transparent.
                if (v_uv.x < v_rect.x || v_uv.y < v_rect.y || v_uv.x > v_rect.z || v_uv.y > v_rect.w) discard;
                // trees (material 3) between the camera and the player go see-through near the player, like the game
                if (v_mat > 2.5 && v_mat < 3.5 && u_seeThrough.w > 0.0) {
                    vec2 sd = gl_FragCoord.xy - u_seeThrough.xy;
                    float r2 = dot(sd, sd), rr = u_seeThrough.w * u_seeThrough.w;
                    if (r2 < rr && gl_FragCoord.z < u_seeThrough.z) {
                        ivec2 q = ivec2(gl_FragCoord.xy) & 1;
                        // three pixels in four go near the middle, one in two toward the edge of the circle
                        bool keep = r2 < rr * 0.55 ? (q.x == 0 && q.y == 0) : (q.x == q.y);
                        if (!keep) discard;
                    }
                }
                float coverage = 1.0;
                if (u_vanilla > 0.5 && u_alphaCutoff > 0.0) {
                    // the game blends its sprites: see-through art (wire mesh, glass, leaf edges)
                    // keeps its own alpha as coverage on the multisampled target
                    if (alpha < 0.03) discard;
                    if (u_a2c > 0.5) coverage = alpha;
                    else if (alpha < u_alphaCutoff) discard;
                } else if (u_alphaCutoff > 0.0 && filtered) {
                    if (alpha < 0.02) discard;
                    if (u_a2c > 0.5) {
                        coverage = sharp;
                        if (coverage <= 0.0) discard;
                    } else if (sharp < 0.5) discard;
                } else if (u_a2c > 0.5 && u_alphaCutoff > 0.0) {
                    // soften the cut-out edge over about one pixel for the multisampling; clearly
                    // transparent texels are always dropped
                    if (alpha < u_alphaCutoff - aw || alpha < 0.08) discard;
                    coverage = clamp((alpha - u_alphaCutoff) / aw + 0.5, 0.0, 1.0);
                    if (coverage <= 0.0) discard;
                } else if (alpha < u_alphaCutoff) discard;
                bool statics = u_weather.w > 0.5;
                // how open to the sky this spot is, judged from the game's own light
                float lum0 = dot(min(v_light, vec3(1.25)), vec3(0.2126, 0.7152, 0.0722));
                float open0 = smoothstep(0.5, 0.85, lum0 / max(mix(0.22, 0.95, u_daylight), 0.2));
                if (statics && v_mat > 1.5 && v_mat < 2.5) {
                    // Water: moving waves, the sky mirrored by Fresnel, sun glints, lamps at
                    // night and rain rings, over the map's own water colour. Every view, every turn.
                    // the water's own hue from a far-off, blurred look at its art: no painted lines or tiles under the live water
                    vec3 texW = textureLod(u_albedo, v_uv, 6.0).rgb;
                    vec3 own = toLinear(u_texGamma > 0.5 || u_premul > 0.5 ? texW : pow(max(texW, vec3(0.0)), vec3(1.0 / 2.2))) * toLinear(v_col);
                    // the map's water hue, without the ripples the game paints into its water art
                    // (those would sit still under the moving waves)
                    own = mix(vec3(0.045, 0.10, 0.12), own, 0.3);
                    vec2 p = v_wpos.xz;
                    float t = u_time;
                    vec2 g = vec2(0.0);
                    float hsum = 0.0;
                    float e = 0.07;
                    for (int k = 0; k < 3; k++) {
                        float sc = 0.9 * pow(2.1, float(k));
                        vec2 q = p * sc + vec2(t * (0.35 + 0.17 * float(k)), -t * (0.27 + 0.11 * float(k)));
                        float h0 = cairnValue(q);
                        hsum += (h0 - 0.5) / float(k + 1);
                        g += vec2(cairnValue(q + vec2(e, 0.0)) - h0, cairnValue(q + vec2(0.0, e)) - h0) / e * (0.10 / sc);
                    }
                    if (u_wavesOn > 0.5) {
                        // the wave patch at two sizes, turned apart so its repeat doesn't show
                        vec4 w1 = texture(u_waves, p / 40.0);
                        vec4 w2 = texture(u_waves, vec2(p.y, -p.x) / 13.7 + 0.37);
                        g = w1.xy + w2.xy * 0.55;
                        hsum = (w1.z + w2.z * 0.5) * 0.5;
                    }
                    if (u_weather.x > 0.02) {
                        // rain: rings spreading on the surface, one per cell, each on its own clock
                        vec2 cellId = floor(p * 2.5);
                        vec2 f = fract(p * 2.5) - 0.5;
                        float ph = fract(t * 0.9 + cairnHash(cellId) * 7.0);
                        vec2 off = vec2(cairnHash(cellId + 3.1), cairnHash(cellId + 7.7)) * 0.5 - 0.25;
                        float r = length(f - off);
                        float ring = sin((r - ph * 0.45) * 60.0) * (1.0 - ph) * smoothstep(0.02, 0.0, abs(r - ph * 0.45) - 0.03);
                        g += normalize(f - off + 1e-4) * ring * 0.35 * u_weather.x;
                    }
                    // rings where someone went into the water or is swimming: x, z, age (s), strength
                    for (int ri = 0; ri < 12; ri++) {
                        if (ri >= u_rippleCount) break;
                        vec4 rp = u_ripples[ri];
                        vec2 dv = p - rp.xy;
                        float rr = length(dv);
                        float front = 0.15 + rp.z * 1.7;                      // the ring spreads outwards
                        float env = rp.w * exp(-rp.z * 1.1) * smoothstep(1.1, 0.0, abs(rr - front));
                        float ring = sin((rr - front) * 16.0) * env;
                        g += normalize(dv + 1e-4) * ring * 0.55;
                        hsum += ring * 0.25;
                    }
                    vec3 wn = normalize(vec3(-g.x, 1.0, -g.y));
                    vec3 V = normalize(u_eye - v_wpos);
                    float ndv = max(dot(wn, V), 0.0);
                    float fres = 0.02 + 0.98 * pow(1.0 - ndv, 5.0);
                    fres = max(fres, 0.18);                       // the iso view looks down: keep some sky in it
                    vec3 gameLight = toLinear(clamp(v_light, 0.0, 1.25));
                    vec3 deep = mix(own * 0.55, vec3(0.020, 0.060, 0.075), 0.55) * gameLight;
                    vec3 R = reflect(-V, wn);
                    vec3 skyR = u_sky * (0.55 + 0.45 * smoothstep(-0.2, 0.6, R.y));
                    float rs = max(dot(R, u_sunDir), 0.0);
                    float sunSpec = pow(rs, 900.0) * 1.4 + pow(rs, 40.0) * 0.08;   // small sparkles, a soft sheen
                    vec3 wc = mix(deep, skyR * mix(0.35, 1.0, u_daylight), fres);
                    // crests catch a little more sky, troughs a little less: the surface moves from every angle
                    wc *= 1.0 + 0.28 * hsum;
                    wc += vec3(1.0, 0.95, 0.85) * min(sunSpec, 1.2) * u_daylight * open0;
                    float gate0 = smoothstep(0.03, 0.3, lum0);
                    wc += (cairnLamps(v_wpos + vec3(0.0, 0.3, 0.0), wn, gate0) + cairnSpots(v_wpos, wn, gate0)) * 0.25;
                    if (u_vanilla < 0.5) {
                        float dw = length(v_wpos.xz - u_fogCenter);
                        wc = mix(wc, u_sky, smoothstep(u_fog.x, u_fog.y, dw));
                    }
                    o_color = vec4(pow(max(wc, vec3(0.0)), vec3(1.0 / 2.2)), 1.0);
                    return;
                }
                if (u_vanilla > 0.5) {
                    // As the game draws a sprite: its colour times the light the game gives the
                    // square (vertex colour), in the same (display) colour space, nothing more.
                    vec3 c = (u_texGamma > 0.5 || u_premul > 0.5) ? tex.rgb : pow(max(tex.rgb, vec3(0.0)), vec3(1.0 / 2.2));
                    c = c * v_col * u_baseColor.rgb * clamp(v_light, 0.0, 1.0);
                    if (statics) {
                        // the weather on the game's own art: snow on roofs and tops (the game paints
                        // the ground's), wet roofs and streets with puddles mirroring the sky
                        if (u_weather.y > 0.001) {
                            float lvl = fract(v_wpos.y / max(u_weather.z, 0.1));
                            float notFloor = (n.y < 0.97 || (lvl > 0.04 && lvl < 0.96)) ? 1.0 : 0.0;
                            float drift = smoothstep(0.3, 0.7, cairnValue(v_wpos.xz * 2.1) * 0.5 + u_weather.y * 0.6);
                            drift = mix(drift, 1.0, smoothstep(0.35, 0.9, u_weather.y));      // once it lies, it lies all over the roof
                            float snowK = clamp(u_weather.y * 1.15, 0.0, 1.0) * open0 * smoothstep(0.3, 0.7, n.y) * notFloor * drift;
                            float lump = cairnValue(v_wpos.xz * 5.3);
                            vec3 snowCol = mix(vec3(0.80, 0.86, 0.95), vec3(0.97, 0.98, 1.0), smoothstep(0.2, 0.9, n.y) * (0.75 + 0.25 * lump));
                            c = mix(c, snowCol * clamp(v_light * 1.08, 0.0, 1.0), snowK);
                        }
                        if (u_weather.x > 0.001) {
                            float wk = u_weather.x * open0 * smoothstep(0.55, 0.92, n.y);
                            float pn = cairnValue(v_wpos.xz * 0.37 + vec2(17.0, 3.0)) * 0.7 + cairnValue(v_wpos.xz * 1.3) * 0.3;
                            float green = clamp((c.g - (c.r + c.b) * 0.5) * 10.0, 0.0, 1.0);
                            float pd = smoothstep(0.6, 0.72, pn) * wk * step(0.97, n.y) * smoothstep(0.35, 0.8, u_weather.x) * (1.0 - green);
                            c *= 1.0 - 0.22 * wk - 0.2 * pd;
                            vec3 Vw = normalize(u_eye - v_wpos);
                            float fw = 0.04 + 0.96 * pow(1.0 - max(dot(n, Vw), 0.0), 5.0);
                            vec3 sk = pow(max(u_sky, vec3(0.0)), vec3(1.0 / 2.2)) * clamp(v_light, 0.0, 1.0);
                            c += sk * (wk * 0.12 + pd * 0.5) * max(fw, 0.25);
                        }
                    }
                    if (!statics && u_alphaCutoff <= 0.0) {
                        // the game's 3D models (cars, props, people): the game lights them from one side, so a
                        // gentle sun-side / shade-side keeps them from looking flat and pasted on; tops a bit brighter
                        vec3 Lm = normalize(vec3(u_sunDir.x, max(u_sunDir.y, 0.45), u_sunDir.z));
                        float dm = dot(n, Lm);
                        float shade = 0.74 + 0.30 * clamp(dm, 0.0, 1.0) - 0.08 * clamp(-dm, 0.0, 1.0) + 0.06 * clamp(n.y, 0.0, 1.0);
                        c *= mix(1.0, shade, clamp(u_daylight * 0.7 + 0.3, 0.0, 1.0));
                    }
                    if (statics && n.y > 0.25 && n.y < 0.97) {
                        // sloped roofs: a gentle sun-side / shade-side difference so a roof's shape reads (the game's
                        // flat art has the same light all over); walls and floors keep the art's own shading
                        float slope = clamp(dot(n, normalize(vec3(u_sunDir.x, max(u_sunDir.y, 0.35), u_sunDir.z))), 0.0, 1.0);
                        c *= 0.80 + 0.32 * slope;
                    }
                    if (statics && u_shadow.x > 0.0) {
                        // iso sun shadows (option isoShadows): soft, slightly cool, outdoors by day only
                        float ndlV = dot(n, u_sunDir);
                        float shV = ndlV > 0.0 ? cairnShadow(v_wpos, n, u_sunDir) : 0.35;
                        float kV = (1.0 - shV) * u_daylight * open0;
                        c *= mix(vec3(1.0), vec3(0.58, 0.62, 0.74), kV);
                    }
                    o_color = vec4(c + u_emissive, coverage);
                    return;
                }
                vec3 texc = u_texGamma > 0.5 ? toLinear(tex.rgb) : tex.rgb;
                vec3 albedo = toLinear(v_col) * texc * u_baseColor.rgb;
                albedo *= detail;
                float ndl = max(dot(n, u_sunDir), 0.0);
                vec3 light = toLinear(v_light);
                // How open to the sky this spot is, judged from the game's own light.
                float lum = dot(min(v_light, vec3(1.25)), vec3(0.2126, 0.7152, 0.0722));
                float open = smoothstep(0.5, 0.85, lum / max(mix(0.22, 0.95, u_daylight), 0.2));
                float sh = ndl > 0.0 ? cairnShadow(v_wpos, n, u_sunDir) : 1.0;

                // Weather on the world (statics only): wet, darker ground with puddles in the rain,
                // snow settling on roofs and tops (the game paints the snow on the ground itself).
                float wetK = 0.0, pud = 0.0;
                if (u_weather.w > 0.5 && u_weather.x > 0.001) {
                    wetK = u_weather.x * open * smoothstep(0.55, 0.92, n.y);
                    if (wetK > 0.0) {
                        float pn = cairnValue(v_wpos.xz * 0.37 + vec2(17.0, 3.0)) * 0.7 + cairnValue(v_wpos.xz * 1.3) * 0.3;
                        // puddles gather on hard ground (paths, roads, floors), not on grass
                        float green = clamp((albedo.g - (albedo.r + albedo.b) * 0.5) * 14.0, 0.0, 1.0);
                        pud = smoothstep(0.6, 0.72, pn) * wetK * step(0.97, n.y) * smoothstep(0.35, 0.8, u_weather.x) * (1.0 - green);
                        albedo *= 1.0 - 0.36 * wetK - 0.28 * pud;
                    }
                }
                if (u_weather.w > 0.5 && u_weather.y > 0.001) {
                    float lvl = fract(v_wpos.y / max(u_weather.z, 0.1));
                    float notFloor = (n.y < 0.97 || (lvl > 0.04 && lvl < 0.96)) ? 1.0 : 0.0;
                    float drift = smoothstep(0.3, 0.7, cairnValue(v_wpos.xz * 2.1) * 0.5 + u_weather.y * 0.6);
                    drift = mix(drift, 1.0, smoothstep(0.35, 0.9, u_weather.y));
                    float snowK = clamp(u_weather.y * 1.15, 0.0, 1.0) * open * smoothstep(0.3, 0.7, n.y) * notFloor * drift;
                    float lump = cairnValue(v_wpos.xz * 5.3);
                    albedo = mix(albedo, mix(vec3(0.76, 0.82, 0.92), vec3(0.92, 0.94, 0.98), smoothstep(0.2, 0.9, n.y) * (0.75 + 0.25 * lump)), snowK);
                }
                float inShadow = (1.0 - sh) * open * u_daylight;
                float shape = 0.62 * (1.0 - 0.16 * inShadow) + 0.55 * ndl * u_daylight * mix(1.0, sh, open)
                        + 0.18 * max(n.y, 0.0);

                vec3 col = albedo * light * shape * 1.15 + u_emissive;
                float gate = smoothstep(0.03, 0.3, lum);
                // bounced light: warm from the sunlit ground, cool from the sky, strongest in shade
                float below = 0.5 - 0.5 * n.y, above = 0.5 + 0.5 * n.y;
                col += albedo * light * u_bounce * u_daylight * open * (0.55 + 0.45 * (1.0 - sh))
                        * (vec3(0.30, 0.24, 0.17) * below + u_sky * 0.16 * above);
                o_albedo = vec4(sqrt(clamp(albedo, 0.0, 1.0)), gate);
                o_normal = vec4(n * 0.5 + 0.5, 1.0);
                col += albedo * cairnLamps(v_wpos, n, gate) + cairnGlow(v_wpos);
                col += albedo * cairnSpots(v_wpos, n, gate);
                if (wetK > 0.0) {
                    // a wet sheen and puddles: the sky, the sun and the lights mirrored
                    vec3 V = normalize(u_eye - v_wpos);
                    float ndv = max(dot(n, V), 0.0);
                    float fres = 0.04 + 0.96 * pow(1.0 - ndv, 5.0);
                    vec3 R = reflect(-V, n);
                    float sunSpec = pow(max(dot(R, u_sunDir), 0.0), 90.0) * u_daylight * sh;
                    float k = wetK * 0.3 + pud;
                    vec3 refl = u_sky * max(fres, 0.12 * pud) + vec3(sunSpec * 1.6);
                    refl += (cairnLamps(v_wpos, n, gate) + cairnSpots(v_wpos, vec3(0.0, 1.0, 0.0), gate)) * 0.35 * pud;
                    col += refl * k;
                }

                float d = length(v_wpos.xz - u_fogCenter);
                float fog = smoothstep(u_fog.x, u_fog.y, d);
                col = mix(col, u_sky, fog);

                o_color = vec4(pow(col, vec3(1.0 / 2.2)), coverage);
            }
            """;

    /** Depth-only pass for the sun's shadow map: cut-out sprites (leaves, fences) cast their shape. */
    static final String SHADOW_VERTEX = """
            #version 330
            in vec3 a_pos;
            in vec2 a_uv;
            in vec4 a_rect;
            uniform mat4 u_lightViewProj;
            uniform mat4 u_model;
            out vec2 v_uv;
            out vec4 v_rect;
            void main() {
                v_uv = a_uv;
                // an empty art rect (the world batch packs it in 16 bits) means: never clip
                v_rect = a_rect.z > a_rect.x ? a_rect : vec4(-1e9, -1e9, 1e9, 1e9);
                gl_Position = u_lightViewProj * (u_model * vec4(a_pos, 1.0));
            }
            """;

    static final String SHADOW_FRAGMENT = """
            #version 330
            in vec2 v_uv;
            in vec4 v_rect;
            uniform sampler2D u_albedo;
            uniform float u_alphaTest;
            void main() {
                if (v_uv.x < v_rect.x || v_uv.y < v_rect.y || v_uv.x > v_rect.z || v_uv.y > v_rect.w) discard;
                if (u_alphaTest > 0.5 && textureLod(u_albedo, v_uv, 0.0).a < 0.5) discard;
            }
            """;

    /** Soft ground shadows under characters and vehicles (the game draws those models itself). */
    static final String BLOB_VERTEX = """
            #version 330
            in vec3 a_pos;
            uniform mat4 u_viewProj;
            uniform mat4 u_model;
            out vec2 v_local;
            out vec3 v_wpos;
            void main() {
                v_local = a_pos.xz;
                vec4 w = u_model * vec4(a_pos, 1.0);
                v_wpos = w.xyz;
                gl_Position = u_viewProj * w;
            }
            """;

    static final String BLOB_FRAGMENT = """
            #version 330
            in vec2 v_local;
            in vec3 v_wpos;
            uniform float u_strength;
            uniform float u_soft;
            uniform vec2 u_fogCenter;
            uniform vec2 u_fog;
            out vec4 o_color;
            void main() {
                float r = length(v_local);
                if (r >= 1.0) discard;
                float a = (1.0 - smoothstep(u_soft, 1.0, r)) * u_strength;
                a *= 1.0 - smoothstep(u_fog.x, u_fog.y, length(v_wpos.xz - u_fogCenter));
                o_color = vec4(0.0, 0.0, 0.0, a);
            }
            """;

    /**
     * Cairn's scene lighting, written to the lighting interface ARF's world_pbr.glsl expects
     * (litSurface + sun/sky/ambient/enclosure/point-light/torch symbols). ARF renames our
     * litSurface to pz3dLitSurface (its "PBR off" path) and appends its GGX lighting.
     *
     * Space: ARF works z-up (x east, y south, z up); the scene shader converts before calling.
     * Light sources Cairn doesn't have yet (point-light grid, torches, shadow maps) are present
     * but empty, so ARF's loops simply do nothing until the lighting subsystem fills them.
     */
    static final String LIGHTS = COMMON + """
            bool lightingEnabled=true;
            vec3 ambientLight=vec3(0.4);
            vec3 directLight=vec3(0.0);
            vec3 skyDirection=vec3(0.0,0.0,1.0);
            vec3 secondaryDirect=vec3(0.0);
            vec3 secondaryDirection=vec3(0.0);
            vec3 skyColor=vec3(0.5,0.6,0.75);
            vec2 cairnEnclosure=vec2(0.5,1.0);
            float cairnDaylight=1.0;
            // x = bounce/secondary weight, y = open sky (1 outdoors, 0 deep indoors)
            vec2 enclosureAt(vec3 position,vec3 normal){return cairnEnclosure;}
            vec3 cairnSun=vec3(0.0,1.0,0.0);   // render space
            float cairnLampGate=1.0;
            float skyVisibility(vec3 position,vec3 normal){
                return cairnShadow(vec3(position.x,position.z,position.y),vec3(normal.x,normal.z,normal.y),cairnSun);}
            float actorVisibility(vec3 position,vec3 normal){return 1.0;}
            ivec2 lightSpan(vec3 position){return ivec2(0,u_plGain>0.0?u_plCount:0);}
            int lightIndex(ivec2 span,int k){return span.x+k;}
            vec4 pointLight(int i){return vec4(u_plPos[i].x,u_plPos[i].z,u_plPos[i].y,u_plPos[i].w);}
            vec4 lightColor(int i){return vec4(u_plCol[i].rgb*u_plGain*cairnLampGate,0.0);}
            float pointVisibility(int i,vec3 position,vec3 normal){return 1.0;}
            const bool pointShadowEnabled=false;
            uniform int torchCount;
            uniform vec4 torchPosition[6];
            uniform vec4 torchDirection[6];
            uniform mat4 torchProjection[6];
            uniform sampler2D torchDepth;
            uniform float torchPower[6];
            uniform vec3 torchColor[6];
            // Cairn's own shading (used when ARF PBR is off): the game's light, shaped by the sun.
            vec3 litSurface(vec3 color,vec3 position,vec3 normal,float legacy){
                vec3 gameLight=ambientLight/0.62;
                vec3 n=normalize(normal);
                float ndl=max(dot(n,skyDirection),0.0);
                float open=cairnEnclosure.y;
                float sh=ndl>0.0?skyVisibility(position,n):1.0;
                float shape=0.62*(1.0-0.16*(1.0-sh)*open*cairnDaylight)+0.55*ndl*cairnDaylight*mix(1.0,sh,open)+0.18*max(n.z,0.0);
                vec3 P=vec3(position.x,position.z,position.y),N=vec3(n.x,n.z,n.y);
                return color*gameLight*shape*1.08+color*cairnLamps(P,N,cairnLampGate)+color*cairnSpots(P,N,cairnLampGate);
            }
            """;

    /** Scene fragment shader for the ARF path; {@code lights} is LIGHTS after ARF processed it. */
    static String pbrFragment(String lights) {
        return """
            #version 330 core
            uniform vec3 eye;
            """ + lights + """

            in vec3 v_wpos;
            in vec3 v_nrm;
            in vec2 v_uv;
            in vec3 v_col;
            in vec3 v_light;
            in vec4 v_rect;
            uniform sampler2D u_albedo;
            uniform float u_texGamma;
            uniform float u_premul;
            uniform vec4 u_baseColor;
            uniform vec3 u_emissive;
            uniform float u_alphaCutoff;
            uniform vec3 u_sunArf;
            uniform vec3 u_sunColor;
            uniform float u_daylight;
            uniform vec3 u_skyDisplay;
            uniform vec2 u_fogCenter;
            uniform vec2 u_fog;
            uniform vec4 u_arfSurface;
            uniform vec4 u_seeThrough;   // the player on screen (px x, y, depth 0..1, radius px): trees in front fade
            in float v_mat;
            uniform vec4 u_weather;
            uniform sampler2D u_waves;
            uniform float u_wavesOn;
            uniform float u_time;
            uniform vec3 u_sky;
            uniform vec3 u_sunDir;
            uniform vec4 u_ripples[12];
            uniform int u_rippleCount;
            out vec4 o_color;

            // water (material 2) in the world: waves, the sky by Fresnel, the sun's sparkle, swimmers' rings
            vec3 cairnWater(vec3 own){
                vec2 p=v_wpos.xz;
                vec2 g=vec2(0.0);float hsum=0.0;
                if(u_wavesOn>0.5){
                    vec4 w1=texture(u_waves,p/40.0);
                    vec4 w2=texture(u_waves,vec2(p.y,-p.x)/13.7+0.37);
                    g=w1.xy+w2.xy*0.55;hsum=(w1.z+w2.z*0.5)*0.5;
                }else{
                    float t=u_time;
                    for(int k=0;k<3;k++){
                        float sc=0.9*pow(2.1,float(k));
                        vec2 q=p*sc+vec2(t*(0.35+0.17*float(k)),-t*(0.27+0.11*float(k)));
                        float h0=cairnValue(q);hsum+=(h0-0.5)/float(k+1);
                        g+=vec2(cairnValue(q+vec2(0.07,0.0))-h0,cairnValue(q+vec2(0.0,0.07))-h0)/0.07*(0.10/sc);
                    }
                }
                // rings where someone went into the water or is swimming: x, z, age (s), strength
                for (int ri = 0; ri < 12; ri++) {
                    if (ri >= u_rippleCount) break;
                    vec4 rp = u_ripples[ri];
                    vec2 dv = p - rp.xy;
                    float rr = length(dv);
                    float front = 0.15 + rp.z * 1.7;                  // the ring spreads outwards
                    float env = rp.w * exp(-rp.z * 1.1) * smoothstep(1.1, 0.0, abs(rr - front));
                    float ring = sin((rr - front) * 16.0) * env;
                    g += normalize(dv + 1e-4) * ring * 0.55;
                    hsum += ring * 0.25;
                }
                vec3 wn=normalize(vec3(-g.x,1.0,-g.y));
                vec3 E=vec3(eye.x,eye.z,eye.y);
                vec3 V=normalize(E-v_wpos);
                float fres=max(0.02+0.98*pow(1.0-max(dot(wn,V),0.0),5.0),0.18);
                vec3 lin=pow(max(own,vec3(0.0)),vec3(2.2));
                lin=mix(vec3(0.045,0.10,0.12),lin,0.3);
                vec3 gameLight=pow(clamp(v_light,0.0,1.25),vec3(2.2));
                vec3 deep=mix(lin*0.55,vec3(0.020,0.060,0.075),0.55)*gameLight;
                vec3 Rr=reflect(-V,wn);
                vec3 skyR=u_sky*(0.55+0.45*smoothstep(-0.2,0.6,Rr.y));
                float rs=max(dot(Rr,u_sunDir),0.0);
                float spec=pow(rs,900.0)*1.4+pow(rs,40.0)*0.08;
                vec3 wc=mix(deep,skyR*mix(0.35,1.0,u_daylight),fres);
                wc*=1.0+0.28*hsum;
                wc+=vec3(1.0,0.95,0.85)*min(spec,1.2)*u_daylight;
                return pow(max(wc,vec3(0.0)),vec3(1.0/2.2));
            }

            void main(){
                vec3 n0=normalize(v_nrm);if(!gl_FrontFacing)n0=-n0;
                float detail=cairnDetail(v_wpos,n0);
                vec4 tex=texture(u_albedo,v_uv);
                if(v_uv.x<v_rect.x||v_uv.y<v_rect.y||v_uv.x>v_rect.z||v_uv.y>v_rect.w)discard;
                // trees between the camera and the player go see-through with a shader pack on too (as in the plain shader)
                if(v_mat>2.5&&v_mat<3.5&&u_seeThrough.w>0.0){
                    vec2 sd=gl_FragCoord.xy-u_seeThrough.xy;
                    float r2=dot(sd,sd),rr=u_seeThrough.w*u_seeThrough.w;
                    if(r2<rr&&gl_FragCoord.z<u_seeThrough.z){
                        ivec2 q=ivec2(gl_FragCoord.xy)&1;
                        bool keep=r2<rr*0.55?(q.x==0&&q.y==0):(q.x==q.y);
                        if(!keep)discard;
                    }
                }
                if(u_premul>0.5){tex.rgb/=max(tex.a,1e-4);tex.a=textureLod(u_albedo,v_uv,0.0).a;}
                float alpha=tex.a*u_baseColor.a;
                if(v_mat>3.5&&v_mat<4.5&&alpha>=0.03&&alpha<0.95){
                    ivec2 q=ivec2(gl_FragCoord.xy)&3;
                    float bay[16]=float[](0.0,8.0,2.0,10.0,12.0,4.0,14.0,6.0,3.0,11.0,1.0,9.0,15.0,7.0,13.0,5.0);
                    if((bay[q.y*4+q.x]+0.5)/16.0>clamp(alpha*1.4,0.25,1.0))discard;
                    alpha=1.0;
                }
                if(alpha<u_alphaCutoff)discard;
                // ARF lights in display space (like the game's art): game atlases are already
                // display values; SRGB8 pack textures come back linear, so re-encode them.
                vec3 texc=u_texGamma>0.5?tex.rgb:pow(max(tex.rgb,vec3(0.0)),vec3(1.0/2.2));
                vec3 albedo=v_col*texc*pow(max(u_baseColor.rgb,vec3(0.0)),vec3(1.0/2.2));
                if(u_weather.w>0.5&&v_mat>1.5&&v_mat<2.5){
                    vec3 wcol=cairnWater(mix(vec3(0.2,0.35,0.4),textureLod(u_albedo,v_uv,6.0).rgb*v_col,0.3));
                    float dw=length(v_wpos.xz-u_fogCenter);
                    o_color=vec4(mix(wcol,u_skyDisplay,smoothstep(u_fog.x,u_fog.y,dw)),1.0);
                    return;
                }

                vec3 n=normalize(v_nrm);
                if(!gl_FrontFacing)n=-n;
                vec3 P=vec3(v_wpos.x,v_wpos.z,v_wpos.y);
                vec3 N=vec3(n.x,n.z,n.y);

                vec3 gl=min(v_light,vec3(1.25));
                float lum=dot(gl,vec3(0.2126,0.7152,0.0722));
                float expected=mix(0.22,0.95,u_daylight);
                float open=smoothstep(0.5,0.85,lum/max(expected,0.2));
                ambientLight=gl*0.62;
                skyColor=u_skyDisplay;
                skyDirection=u_sunArf;
                cairnDaylight=u_daylight;
                directLight=u_sunColor*u_daylight*open;
                cairnEnclosure=vec2(0.35+0.35*open,open);
                cairnSun=vec3(u_sunArf.x,u_sunArf.z,u_sunArf.y);
                cairnLampGate=smoothstep(0.03,0.3,lum);
                arfSurface=u_arfSurface;
                albedo*=detail;

                vec3 lit=litSurface(albedo,P,N,1.0)+u_emissive+pow(cairnGlow(v_wpos),vec3(1.0/2.2));
                float d=length(v_wpos.xz-u_fogCenter);
                lit=mix(lit,u_skyDisplay,smoothstep(u_fog.x,u_fog.y,d));
                o_color=vec4(max(lit,vec3(0.0)),1.0);
            }
            """;
    }
}
