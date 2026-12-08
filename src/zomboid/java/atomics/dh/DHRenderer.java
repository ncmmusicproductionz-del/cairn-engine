/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import org.lwjgl.opengl.*;

/**
 * Draws the LOD world into PZ3D's 3D scene, right after the real world is drawn.
 *
 * Main path: our own FBO = PZ3D's scene colour texture + a private depth buffer, with its own far
 * projection; fragments are kept only where the scene depth is 1.0 (sky), so the real world always
 * wins and LOD shows only beyond it. Fallback (scene not texture-backed, e.g. MSAA): draw straight
 * into the scene FBO at depth 1.0, far-to-near.
 */
public final class DHRenderer {
    private DHRenderer() {}

    private static final RegionManager MANAGER = new RegionManager();

    /** Memory the LOD world holds: { map cells in Java (bytes), meshes in video memory (bytes) }. */
    public static long[] memory() {
        return new long[]{(long) MANAGER.cells.size() * CellCache.CELL_BYTES, MANAGER.gpuBytes};
    }

    /** Far blocks drawn (tests, status). */
    static int farDrawn() { return MANAGER.farDrawn(); }
    private static int program, fbo, depthRb, rbW, rbH;
    private static int uMVP, uOffset, uOrigin, uSky, uLight, uDirect, uAmbient, uFog, uInner, uUseDepth, uDepth, uBright, uTrees, uHasTrees;
    private static int uCut, uDay, uTime, uExtras, uSwatch, uHasSwatch;

    /**
     * Where the real (full detail) 3D world is, in world tiles: the LOD world leaves a square of
     * innerRadius around it. Set by Cairn every frame (NaN = around the camera, the old way).
     * Around the camera was wrong whenever the camera isn't at the player (photo mode): the hole
     * flew with the camera and left LOD-less ground under it.
     */
    public static volatile double cutX = Double.NaN, cutY = Double.NaN;

    /** Tree picture atlas for distant trees (8 slots of 256x512; set per season by Cairn). Null = drawn shapes. */
    public static volatile String treeAtlasPath;
    private static String loadedAtlas;
    private static int treeTex;

    /** Render thread: (re)load the tree atlas when the season's file changes. */
    private static void ensureTrees() {
        String want = treeAtlasPath;
        if (java.util.Objects.equals(want, loadedAtlas)) return;
        loadedAtlas = want;
        if (treeTex != 0) { GL11.glDeleteTextures(treeTex); treeTex = 0; }
        if (want == null) return;
        try {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.File(want));
            int w = img.getWidth(), h = img.getHeight();
            int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
            java.nio.ByteBuffer px = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
            for (int c : argb) px.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
            px.flip();
            int prev = GL11.glGetInteger(32873);
            treeTex = GL11.glGenTextures();
            GL11.glBindTexture(3553, treeTex);
            GL11.glPixelStorei(3317, 1);
            GL11.glTexImage2D(3553, 0, 32856, w, h, 0, 6408, 5121, px);
            GL30.glGenerateMipmap(3553);
            GL11.glTexParameteri(3553, 10241, 9987);   // LINEAR_MIPMAP_LINEAR
            GL11.glTexParameteri(3553, 10240, 9729);   // LINEAR
            GL11.glTexParameteri(3553, 10242, 33071);  // clamp
            GL11.glTexParameteri(3553, 10243, 33071);
            GL11.glBindTexture(3553, prev);
            DHLog.info("LOD trees: " + want);
        } catch (Throwable t) {
            DHLog.error("LOD tree atlas failed: " + want, t);
            treeTex = 0;
        }
    }
    private static boolean programFailed;
    private static long lastFrame;
    private static int worldToken;
    private static volatile String path = "idle";
    private static volatile String lastStatus = "not rendered yet";
    private static volatile boolean releaseRequested, forgetCells;
    static volatile long frameMicros;
    private static volatile int lastDrawn, lastCulled;

    /** frustum planes (a,b,c,d) from a column-major view-projection matrix */
    private static float[][] planes(float[] m) {
        float[][] p = new float[6][4];
        for (int i = 0; i < 3; i++) {
            for (int k = 0; k < 4; k++) {
                p[i * 2][k] = m[k * 4 + 3] + m[k * 4 + i];
                p[i * 2 + 1][k] = m[k * 4 + 3] - m[k * 4 + i];
            }
        }
        return p;
    }

    private static boolean visible(float[][] p, float x0, float y0, float z0, float x1, float y1, float z1) {
        for (float[] q : p) {
            float x = q[0] >= 0 ? x1 : x0, y = q[1] >= 0 ? y1 : y0, z = q[2] >= 0 ? z1 : z0;
            if (q[0] * x + q[1] * y + q[2] * z + q[3] < 0) return false;
        }
        return true;
    }

    private static final String VS =
            "#version 330 core\n" +
            "layout(location=0) in vec3 aPos;\n" +
            "layout(location=1) in vec4 aCol;\n" +
            "uniform mat4 uMVP; uniform vec3 uOffset; uniform vec2 uOrigin;\n" +
            "out vec3 vRel; out vec3 vCol; flat out int vKind; out vec2 vWorld; out float vZ;\n" +
            "void main(){ vRel=aPos+uOffset; vCol=aCol.rgb; vKind=int(aCol.a*255.0+0.5); vWorld=aPos.xy+uOrigin; vZ=aPos.z;\n" +
            "  gl_Position=uMVP*vec4(vRel,1.0); }\n";

    private static final String FS =
            "#version 330 core\n" +
            "in vec3 vRel; in vec3 vCol; flat in int vKind; in vec2 vWorld; in float vZ;\n" +
            "uniform sampler2D uDepth; uniform int uUseDepth;\n" +
            "uniform vec3 uSky, uLight, uDirect, uAmbient, uFog; uniform float uInner, uBright;\n" +
            "uniform sampler2D uTrees; uniform int uHasTrees;\n" +
            "uniform vec2 uCut; uniform float uDay, uTime; uniform int uExtras;\n" +
            "uniform sampler2D uSwatch; uniform int uHasSwatch;\n" +
            "out vec4 fragColor;\n" +
            "float h21(vec2 p){ p=fract(p*vec2(123.34,456.21)); p+=dot(p,p+45.32); return fract(p.x*p.y); }\n" +
            "float vnoise(vec2 p){ vec2 i=floor(p), f=fract(p); f=f*f*(3.0-2.0*f);\n" +
            "  return mix(mix(h21(i),h21(i+vec2(1,0)),f.x),mix(h21(i+vec2(0,1)),h21(i+vec2(1,1)),f.x),f.y); }\n" +
            "void main(){\n" +
            // derivatives first: after a discard they are undefined on most GPUs
            "  vec3 n=normalize(cross(dFdx(vRel), dFdy(vRel)));\n" +
            "  int tb=int(vCol.b*255.0+0.5);\n" +
            "  vec2 tuv=vec2((float(tb&7)+clamp(vCol.r,0.004,0.996))/8.0, clamp(vCol.g,0.002,0.998));\n" +
            "  vec2 tgx=dFdx(tuv), tgy=dFdy(tuv);\n" +
            // windows: the coordinate along a wall, and how big one window is on screen
            "  float along=abs(n.x)>abs(n.y)?vWorld.y:vWorld.x;\n" +
            "  float winPx=max(fwidth(along/1.6),fwidth(vZ/2.44949));\n" +
            "  float grain=fwidth(vWorld.x*0.6);\n" +
            // real wall / roof sprites: walls repeat one square per tile across and per floor up, roofs per tile
            "  vec2 wallUV=vec2(along, -vZ/2.44949); vec2 wdx=dFdx(wallUV), wdy=dFdy(wallUV);\n" +
            "  vec2 rdx=dFdx(vWorld), rdy=dFdy(vWorld);\n" +
            "  if(uUseDepth==1 && texelFetch(uDepth, ivec2(gl_FragCoord.xy), 0).r < 1.0) discard;\n" +
            "  if(vKind>=2 && max(abs(vRel.x-uCut.x),abs(vRel.y-uCut.y)) < uInner) discard;\n" +
            "  if(dot(n,-vRel)<0.0) n=-n;\n" +
            "  vec3 base=vCol; vec3 glow=vec3(0.0);\n" +
            // trees: crossed cards carrying the game's tree pictures (season atlas), cut out by alpha
            "  if(vKind==3){\n" +
            "    vec2 uv=vec2(clamp(vCol.r,0.004,0.996), vCol.g); vec4 t;\n" +
            "    if(uHasTrees==1) t=textureGrad(uTrees, tuv, tgx, tgy);\n" +
            "    else { float crown=length((uv-vec2(0.5,0.38))/vec2(0.45,0.36));\n" +
            "      t = crown<1.0 ? vec4(0.45,0.6,0.38,1.0) : (abs(uv.x-0.5)<0.035 && uv.y>0.55) ? vec4(0.55,0.45,0.36,1.0) : vec4(0.0); }\n" +
            "    if(t.a<0.5) discard;\n" +
            "    base=t.rgb*t.rgb*(0.82+0.36*float(tb>>3)/31.0);\n" +
            "    n=normalize(normalize(-vRel)*0.45+vec3(0.0,0.0,0.8));\n" +
            "  }\n" +
            "  if(vKind==4 || vKind==5){\n" +
            "    int slot=int(vCol.r*255.0+0.5)+int(vCol.g*255.0+0.5)*256;\n" +
            "    vec2 org=vec2(float(slot%32),float(slot/32))*32.0+2.0;\n" +
            "    vec2 q=vKind==4?wallUV:vWorld; vec2 gx=(vKind==4?wdx:rdx)*(28.0/1024.0), gy=(vKind==4?wdy:rdy)*(28.0/1024.0);\n" +
            "    vec2 uv=(org+fract(q)*28.0)/1024.0;\n" +
            "    vec3 t=uHasSwatch==1?textureGrad(uSwatch,uv,gx,gy).rgb:vec3(0.6);\n" +
            "    base=t*vCol.b*2.2;\n" +
            "  }\n" +
            "  if(vKind<=1){ n=vec3(0.0,0.0,1.0);\n" +
            // detailed ground: smooth grain instead of a different shade per tile (no pixel look)
            "    if((uExtras&4)!=0){ float g=vnoise(vWorld*0.6)*0.6+vnoise(vWorld*2.3)*0.4; base*=mix(1.0,0.86+0.28*g,1.0-smoothstep(0.35,1.0,grain)); }\n" +
            "    else base*=0.93+0.14*h21(floor(vWorld)); }\n" +
            // windows on the walls of distant buildings, some of them lit at night
            "  if((vKind==2 || vKind==4) && (uExtras&1)!=0 && abs(n.z)<0.3 && vZ>0.4){\n" +
            "    float fu=fract(along/1.6), fl=vZ/2.44949, fz=fract(fl);\n" +
            "    float win=step(0.28,fu)*step(fu,0.74)*step(0.36,fz)*step(fz,0.78);\n" +
            "    float fade=1.0-smoothstep(0.3,0.6,winPx);\n" +
            "    float lit=step(0.58,h21(vec2(floor(along/1.6),floor(fl))+floor(vWorld/23.0)*7.0));\n" +
            "    base=mix(base, mix(base*0.35,vec3(0.13,0.16,0.2),0.6), win*fade*0.9);\n" +
            "    glow+=win*fade*lit*(1.0-uDay)*vec3(1.0,0.74,0.42)*0.9;\n" +
            "  }\n" +
            "  float diff=max(dot(n,uLight),0.0);\n" +
            "  vec3 c=base*(uAmbient+uDirect*diff)*uBright+glow;\n" +
            "  if(vKind==1){\n" +
            "    if((uExtras&2)!=0){\n" +
            // water: small moving waves, the sky mirrored at a grazing look, the sun glinting
            "      vec2 q=vWorld*0.7; float t=uTime;\n" +
            "      vec2 sl=vec2(cos(q.x*1.3+t*1.1)+cos(q.y*0.9-t*0.8+q.x*0.4), cos(q.y*1.2+t*0.9)+cos(q.x*0.7+t*1.3-q.y*0.5));\n" +
            "      vec3 wn=normalize(vec3(sl*0.06,1.0)); vec3 V=normalize(-vRel);\n" +
            "      float fr=0.04+0.96*pow(1.0-max(dot(wn,V),0.0),5.0);\n" +
            "      vec3 R=reflect(-V,wn); float gl=pow(max(dot(R,uLight),0.0),160.0)*uDay*2.5;\n" +
            "      c=mix(c*0.8,uSky,clamp(0.25+fr,0.0,0.95))+vec3(gl);\n" +
            "    } else c=mix(c,uSky*0.9,0.35);\n" +
            "  }\n" +
            "  float d=length(vRel);\n" +
            "  float edge=smoothstep(uFog.x,uFog.y,d);\n" +
            "  float air=(1.0-exp(-d/max(uFog.y*1.6,1.0)))*uFog.z;\n" +
            "  c=mix(c,uSky,clamp(max(edge,air),0.0,1.0));\n" +
            "  fragColor=vec4(c,1.0);\n" +
            "}\n";

    /** Called by LodAutoPatch once per 3D frame, on the render thread, with the GL context current. */
    public static void render(double camX, double camY, double camZ, float dx, float dy, float dz, float fov,
                              float[] sky, float[] light, float[] direct, float[] ambient, int innerRadius) {
        long t0 = System.nanoTime();
        if (releaseRequested) {
            releaseRequested = false;
            MANAGER.releaseAll(!forgetCells);
            forgetCells = false;
        }
        if (!DHConfig.enabled) {
            if (MANAGER.regionCount() > 0) MANAGER.releaseAll(true);
            Swatches.release();
            path = "disabled";
            return;
        }
        if (lastFrame != 0 && t0 - lastFrame > 20_000_000_000L) { MANAGER.releaseAll(true); Swatches.release(); } // 3D was off a while
        lastFrame = t0;
        int token = worldToken();
        if (token != worldToken) {
            if (worldToken != 0) DHLog.info("world changed - resetting LOD");
            worldToken = token;
            MANAGER.releaseAll(false);
        }

        int[] vp = new int[4];
        GL11.glGetIntegerv(2978, vp);
        int w = vp[0] + vp[2], h = vp[1] + vp[3];
        if (vp[2] <= 0 || vp[3] <= 0) return;

        int sceneFbo = GL11.glGetInteger(36006);
        int prevProgram = GL11.glGetInteger(35725), prevVao = GL11.glGetInteger(34229), prevArray = GL11.glGetInteger(34964);
        int prevActive = GL11.glGetInteger(34016);
        GL13.glActiveTexture(33984);
        int prevTex0 = GL11.glGetInteger(32873);
        boolean depthTest = GL11.glIsEnabled(2929), blend = GL11.glIsEnabled(3042), cull = GL11.glIsEnabled(2884);
        int depthFunc = GL11.glGetInteger(2932);
        boolean depthMask = GL11.glGetInteger(2930) != 0;
        int[] colorMask = new int[4];
        GL11.glGetIntegerv(3107, colorMask);
        int depthTex = 0, prevCompare = -1, prevTex1 = -1, prevTex2 = -1;
        boolean drew = false;
        try {
            MANAGER.update(camX, camY);
            if (MANAGER.drawList.isEmpty()) { path = "waiting for meshes"; return; }
            if (!ensureProgram()) { path = "shader failed"; return; }

            int colorTex = sceneFbo == 0 ? 0 : attachment(36064);
            depthTex = sceneFbo == 0 ? 0 : attachment(36096);
            // Cairn port: only ask for a combined depth-stencil attachment when nothing is attached
            // as plain depth; querying it while depth and stencil differ is GL_INVALID_OPERATION.
            if (depthTex == 0 && sceneFbo != 0 && attachmentType(36096) == 0) depthTex = attachment(33306);
            boolean texPath = colorTex != 0 && depthTex != 0 && bindOwnFbo(colorTex, w, h);
            if (!texPath) depthTex = 0;

            GL11.glViewport(vp[0], vp[1], vp[2], vp[3]);
            GL11.glColorMask(true, true, true, true);
            GL11.glDisable(3042);
            GL11.glDisable(2884);
            GL11.glEnable(2929);
            GL20.glUseProgram(program);
            if (texPath) {
                GL11.glDepthMask(true);
                GL11.glClearDepth(1.0);
                GL11.glClear(256);
                GL11.glDepthFunc(513); // LESS
                GL11.glBindTexture(3553, depthTex);
                try {
                    prevCompare = GL11.glGetTexParameteri(3553, 34892);
                    if (prevCompare != 0) GL11.glTexParameteri(3553, 34892, 0);
                } catch (Throwable ignored) { prevCompare = -1; }
                GL20.glUniform1i(uUseDepth, 1);
                path = "depth-tested";
            } else {
                GL11.glDepthMask(false);
                GL11.glDepthRange(1.0, 1.0);
                GL11.glDepthFunc(515); // LEQUAL against the scene: only sky pixels pass
                GL20.glUniform1i(uUseDepth, 0);
                path = "fallback (painter)";
            }
            GL20.glUniform1i(uDepth, 0);
            ensureTrees();
            GL13.glActiveTexture(33985);              // unit 1: tree pictures
            prevTex1 = GL11.glGetInteger(32873);
            GL11.glBindTexture(3553, treeTex);
            GL13.glActiveTexture(33984);
            GL20.glUniform1i(uTrees, 1);
            GL20.glUniform1i(uHasTrees, treeTex != 0 ? 1 : 0);
            int sw = Swatches.upload();                // unit 2: the real wall and roof squares
            GL13.glActiveTexture(33986);
            prevTex2 = GL11.glGetInteger(32873);
            GL11.glBindTexture(3553, sw);
            GL13.glActiveTexture(33984);
            GL20.glUniform1i(uSwatch, 2);
            GL20.glUniform1i(uHasSwatch, sw != 0 ? 1 : 0);

            int R = Math.max(256, DHConfig.lodDistance);
            float aspect = vp[2] / (float) vp[3];
            float far = R * 1.25f + 700f + (float) Math.abs(camZ) * 2f;
            float[] mvp = viewProj(fov, aspect, 0.5f, far, dx, dy, dz);
            GL20.glUniformMatrix4fv(uMVP, false, mvp);
            float[][] planes = planes(mvp);
            float haze = Math.max(0f, Math.min(2f, DHConfig.haze));
            GL20.glUniform3f(uFog, R * (0.85f - 0.275f * haze), R, 0.22f * haze);
            GL20.glUniform3f(uSky, sky[0], sky[1], sky[2]);
            GL20.glUniform3f(uLight, light[0], light[1], light[2]);
            GL20.glUniform3f(uDirect, direct[0], direct[1], direct[2]);
            GL20.glUniform3f(uAmbient, ambient[0], ambient[1], ambient[2]);
            GL20.glUniform1f(uInner, Math.max(0, innerRadius));
            double cx = Double.isNaN(cutX) ? camX : cutX, cy = Double.isNaN(cutY) ? camY : cutY;
            GL20.glUniform2f(uCut, (float) (cx - camX), (float) (cy - camY));
            GL20.glUniform1f(uDay, Math.max(0f, Math.min(1f, direct[0] / 0.65f)));
            GL20.glUniform1f(uTime, (float) ((System.nanoTime() / 1_000_000L) % 3_600_000L) / 1000f);
            GL20.glUniform1i(uExtras, (DHConfig.windows ? 1 : 0) | (DHConfig.waterShine ? 2 : 0) | (DHConfig.richGround ? 4 : 0));
            GL20.glUniform1f(uBright, DHConfig.brightness);

            int n = MANAGER.drawList.size();
            int culled = 0, drawn = 0;
            for (int k = 0; k < n; k++) {
                RegionManager.Region r = MANAGER.drawList.get(texPath ? k : n - 1 - k);
                double ox = (double) r.rx * RegionManager.RS, oy = (double) r.ry * RegionManager.RS;
                float bx = (float) (ox - camX), by = (float) (oy - camY), bz = (float) -camZ;
                if (!visible(planes, bx, by, bz - 1f, bx + r.size, by + r.size, bz + 60f)) { culled++; continue; }
                drawn++;
                GL20.glUniform3f(uOffset, (float) (ox - camX), (float) (oy - camY), (float) -camZ);
                GL20.glUniform2f(uOrigin, (float) (ox % 8192.0), (float) (oy % 8192.0));
                GL30.glBindVertexArray(r.vao);
                GL31.glDrawElementsInstanced(4, r.count, 5125, 0L, 1);
            }
            drew = true;
            lastDrawn = drawn; lastCulled = culled;
        } catch (Throwable t) {
            DHLog.error("LOD render failed (" + path + ")", t);
            path = "error: " + t;
        } finally {
            try {
                if (prevCompare > 0) { GL11.glBindTexture(3553, depthTex); GL11.glTexParameteri(3553, 34892, prevCompare); }
                if (fbo != 0) {
                    GL30.glBindFramebuffer(36160, fbo);
                    GL30.glFramebufferTexture2D(36160, 36064, 3553, 0, 0);
                }
                GL30.glBindFramebuffer(36160, sceneFbo);
                GL11.glDepthRange(0.0, 1.0);
                GL30.glBindVertexArray(prevVao);
                GL15.glBindBuffer(34962, prevArray);
                GL20.glUseProgram(prevProgram);
                if (prevTex1 >= 0) { GL13.glActiveTexture(33985); GL11.glBindTexture(3553, prevTex1); GL13.glActiveTexture(33984); }
                if (prevTex2 >= 0) { GL13.glActiveTexture(33986); GL11.glBindTexture(3553, prevTex2); GL13.glActiveTexture(33984); }
                GL11.glBindTexture(3553, prevTex0);
                GL13.glActiveTexture(prevActive);
                if (depthTest) GL11.glEnable(2929); else GL11.glDisable(2929);
                if (blend) GL11.glEnable(3042); else GL11.glDisable(3042);
                if (cull) GL11.glEnable(2884); else GL11.glDisable(2884);
                GL11.glDepthFunc(depthFunc);
                GL11.glDepthMask(depthMask);
                GL11.glColorMask(colorMask[0] != 0, colorMask[1] != 0, colorMask[2] != 0, colorMask[3] != 0);
                GL11.glViewport(vp[0], vp[1], vp[2], vp[3]);
            } catch (Throwable t) {
                DHLog.error("LOD state restore failed", t);
            }
            frameMicros = (System.nanoTime() - t0) / 1000;
            if (drew) lastStatus = null;
        }
    }

    private static int attachmentType(int point) {
        try {
            return GL30.glGetFramebufferAttachmentParameteri(36160, point, 36048);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static int attachment(int point) {
        try {
            if (GL30.glGetFramebufferAttachmentParameteri(36160, point, 36048) != 5890) return 0; // not a texture
            return GL30.glGetFramebufferAttachmentParameteri(36160, point, 36049);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean bindOwnFbo(int colorTex, int w, int h) {
        if (fbo == 0) fbo = GL30.glGenFramebuffers();
        if (depthRb == 0 || rbW != w || rbH != h) {
            if (depthRb == 0) depthRb = GL30.glGenRenderbuffers();
            GL30.glBindRenderbuffer(36161, depthRb);
            GL30.glRenderbufferStorage(36161, 33190, w, h); // DEPTH_COMPONENT24
            GL30.glBindRenderbuffer(36161, 0);
            rbW = w; rbH = h;
        }
        GL30.glBindFramebuffer(36160, fbo);
        GL30.glFramebufferTexture2D(36160, 36064, 3553, colorTex, 0);
        GL30.glFramebufferRenderbuffer(36160, 36096, 36161, depthRb);
        GL11.glDrawBuffer(36064);
        if (GL30.glCheckFramebufferStatus(36160) != 36053) {
            DHLog.once("own LOD framebuffer incomplete - using fallback path");
            GL30.glFramebufferTexture2D(36160, 36064, 3553, 0, 0);
            return false;
        }
        return true;
    }

    /** PZ3D's view (ViewMath.projection) with the translation removed: camera-relative, z up, y flipped. */
    private static float[] viewProj(float fov, float aspect, float near, float far, float dx, float dy, float dz) {
        float fx = dx, fy = -dy, fz = dz;
        float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
        if (fl < 1e-6f) { fx = 1; fy = 0; fz = 0; fl = 1; }
        fx /= fl; fy /= fl; fz /= fl;
        float ux = 0, uy = 0, uz = 1;
        float sx = fy * uz - fz * uy, sy = fz * ux - fx * uz, sz = fx * uy - fy * ux;
        float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1e-5f) { ux = 0; uy = 1; uz = 0; sx = fy * uz - fz * uy; sy = fz * ux - fx * uz; sz = fx * uy - fy * ux; sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz); }
        sx /= sl; sy /= sl; sz /= sl;
        float vx = sy * fz - sz * fy, vy = sz * fx - sx * fz, vz = sx * fy - sy * fx;
        // view rotation * scale(1,-1,1), column-major
        float[] v = {
                sx, vx, -fx, 0,
                -sy, -vy, fy, 0,
                sz, vz, -fz, 0,
                0, 0, 0, 1};
        float f = (float) (1.0 / Math.tan(fov * 0.5));
        float[] p = new float[16];
        p[0] = f / aspect; p[5] = f; p[10] = (far + near) / (near - far); p[11] = -1; p[14] = 2 * far * near / (near - far);
        float[] m = new float[16];
        for (int c = 0; c < 4; c++)
            for (int r = 0; r < 4; r++) {
                float s = 0;
                for (int k = 0; k < 4; k++) s += p[k * 4 + r] * v[c * 4 + k];
                m[c * 4 + r] = s;
            }
        return m;
    }

    private static boolean ensureProgram() {
        if (program != 0) return true;
        if (programFailed) return false;
        int vs = compile(35633, VS), fs = compile(35632, FS);
        if (vs == 0 || fs == 0) { programFailed = true; return false; }
        int p = GL20.glCreateProgram();
        GL20.glAttachShader(p, vs);
        GL20.glAttachShader(p, fs);
        GL20.glLinkProgram(p);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        if (GL20.glGetProgrami(p, 35714) == 0) {
            DHLog.info("LOD shader link failed: " + GL20.glGetProgramInfoLog(p));
            programFailed = true;
            return false;
        }
        program = p;
        uMVP = GL20.glGetUniformLocation(p, "uMVP");
        uOffset = GL20.glGetUniformLocation(p, "uOffset");
        uOrigin = GL20.glGetUniformLocation(p, "uOrigin");
        uSky = GL20.glGetUniformLocation(p, "uSky");
        uLight = GL20.glGetUniformLocation(p, "uLight");
        uDirect = GL20.glGetUniformLocation(p, "uDirect");
        uAmbient = GL20.glGetUniformLocation(p, "uAmbient");
        uFog = GL20.glGetUniformLocation(p, "uFog");
        uInner = GL20.glGetUniformLocation(p, "uInner");
        uUseDepth = GL20.glGetUniformLocation(p, "uUseDepth");
        uDepth = GL20.glGetUniformLocation(p, "uDepth");
        uBright = GL20.glGetUniformLocation(p, "uBright");
        uTrees = GL20.glGetUniformLocation(p, "uTrees");
        uHasTrees = GL20.glGetUniformLocation(p, "uHasTrees");
        uCut = GL20.glGetUniformLocation(p, "uCut");
        uDay = GL20.glGetUniformLocation(p, "uDay");
        uTime = GL20.glGetUniformLocation(p, "uTime");
        uExtras = GL20.glGetUniformLocation(p, "uExtras");
        uSwatch = GL20.glGetUniformLocation(p, "uSwatch");
        uHasSwatch = GL20.glGetUniformLocation(p, "uHasSwatch");
        DHLog.info("LOD shader ready");
        return true;
    }

    private static int compile(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, 35713) == 0) {
            DHLog.info("LOD shader compile failed: " + GL20.glGetShaderInfoLog(s));
            GL20.glDeleteShader(s);
            return 0;
        }
        return s;
    }

    private static int worldToken() {
        int t = 17;
        try { t = 31 * t + System.identityHashCode(zombie.iso.IsoWorld.instance); } catch (Throwable ignored) { }
        try { t = 31 * t + System.identityHashCode(zombie.iso.IsoLot.MapFiles); } catch (Throwable ignored) { }
        return t;
    }

    /** Ask the render thread to drop all LOD meshes (and optionally the parsed map cells). */
    public static void requestRebuild(boolean alsoCells) {
        forgetCells |= alsoCells;
        releaseRequested = true;
    }

    public static String status() {
        CellCache c = MANAGER.cells;
        return "LOD " + (DHConfig.enabled ? "on" : "off") + ", " + path
                + " | regions " + lastDrawn + " drawn, " + lastCulled + " culled, " + MANAGER.regionCount() + " total, " + MANAGER.queued() + " queued"
                + " | " + (MANAGER.triangles / 1000) + "k tris, " + (MANAGER.gpuBytes >> 20) + " MB"
                + " | cells " + c.size() + " (read " + c.parsed + ", cache " + c.fromDisk + ", fallback " + c.fallback + ", failed " + c.failed + ")"
                + " | " + Swatches.status()
                + " | tile colours " + TileColors.computed + " read, " + TileColors.missing + " missing"
                + " | " + (frameMicros / 1000.0) + " ms/frame"
                + " | distance " + DHConfig.lodDistance + ", quality " + DHConfig.quality + ", real radius " + (DHConfig.realRadius <= 0 ? "full" : String.valueOf(DHConfig.realRadius))
                + (lastStatus != null ? " | " + lastStatus : "");
    }
}
