/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.ext;

import atomics.arf.Arf;
import atomics.arf.ArfFrame;
import atomics.arf.ArfLuaSupport;
import atomics.arf.ArfRuntime;
import atomics.arf.ArfWorldPrograms;
import atomics.arf.ArfWorldShaders;
import atomics.shaders.AtomicShaders;
import cairn.render.RenderStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Cairn's connection to ARF (AtomicHD's render framework): PBR world lighting in Cairn's scene
 * shader, and ARF's post-processing / shader-pack pipeline on Cairn's frame. ARF itself is
 * unchanged; this class only feeds it.
 */
public final class ArfLink {

    private static volatile boolean broken;

    private ArfLink() {}

    /** Main thread, once: install the bundled packs and pick ARF-Example on first run. */
    public static void init() {
        try {
            String first = ArfLuaSupport.firstRun();
            AtomicShaders.applyCairnDefault();
            RenderStatus.log("ARF " + Arf.VERSION + ": " + first + " (packs in " + AtomicShaders.folder() + "). Shader packs are "
                    + (AtomicShaders.isEnabled() ? "on (" + AtomicShaders.selected() + ")" : "off - F8 cycles them on"));
        } catch (Throwable t) {
            broken = true;
            RenderStatus.log("ARF could not start, continuing without it: " + t);
        }
    }

    /** True when ARF should run this frame (enabled, not switched off after an error). */
    public static boolean wanted() {
        if (broken) return false;
        try {
            return AtomicShaders.isEnabled() && Arf.active();
        } catch (Throwable t) {
            broken = true;
            return false;
        }
    }

    /** Render thread: let ARF add its PBR lighting to Cairn's lighting library. */
    public static String processLights(String lights) {
        String out = lights;
        try {
            out = ArfWorldShaders.process("lights.glsl", lights);
        } catch (Throwable t) {
            RenderStatus.log("ARF PBR lighting unavailable: " + t);
        }
        if (!out.contains("arfSurface")) out = out + "\nvec4 arfSurface=vec4(0.8,0.0,1.0,0.0);\n";
        return out;
    }

    public static boolean pbrPatched(String processed) {
        return processed.contains("ARF_LIGHTS_BEGIN");
    }

    /** Render thread: ARF uploads its PBR switches (arf_Pbr, specular, wetness) to this program each frame. */
    public static void registerProgram(int program) {
        try { ArfWorldPrograms.recorded("cairn", "scene.frag", null, program); } catch (Throwable ignored) { }
    }

    /** Render thread, before drawing the world. */
    public static void worldFrame() {
        try { ArfRuntime.worldFrame(); } catch (Throwable t) { broken = true; }
    }

    /**
     * Render thread, after the world is drawn into {@code sceneFbo}: run ARF's pipeline in place.
     * Camera values are in ARF's space (x east, y south, z up), relative to (ox, oy, oz).
     */
    public static boolean post(int sceneFbo, int w, int h,
                               float x, float y, float z, float ox, float oy, float oz,
                               float dx, float dy, float dz, float fovRad, float far,
                               float sunX, float sunY, float sunZ, float hour, float daylight,
                               float skyR, float skyG, float skyB, boolean thirdPerson,
                               float rain, float snow, float fog, boolean outdoors, int day) {
        try {
            ArfFrame f = new ArfFrame(sceneFbo, w, h, x, y, z, ox, oy, oz, dx, dy, dz, fovRad, far,
                    sunX, sunY, sunZ, -sunX, -sunY, Math.abs(sunZ), hour, daylight, skyR, skyG, skyB,
                    thirdPerson, rain, snow, fog, outdoors, false, day);
            return ArfRuntime.frame(f, null);
        } catch (Throwable t) {
            broken = true;
            RenderStatus.log("ARF post-processing failed, turned off for this session: " + t);
            return false;
        }
    }

    // ------------------------------------------------------------------ pack switching (main thread)

    /** Off -> each ARF pack in the folder -> off. Returns a label for the log. */
    public static String cycle() {
        try {
            List<String> packs = new ArrayList<>();
            for (String e : AtomicShaders.entries()) packs.add(e.substring(0, e.lastIndexOf('|')));
            if (!AtomicShaders.isEnabled()) {
                AtomicShaders.setEnabled(true);
                AtomicShaders.select(packs.isEmpty() ? "" : packs.get(0));
            } else {
                int i = packs.indexOf(AtomicShaders.selected());
                if (i + 1 >= packs.size()) AtomicShaders.setEnabled(false);
                else AtomicShaders.select(packs.get(i + 1));
            }
            ArfRuntime.reload();
            if (!AtomicShaders.isEnabled()) return "off";
            String sel = AtomicShaders.selected();
            return sel.isEmpty() ? "ARF default" : sel;
        } catch (Throwable t) {
            return "unavailable (" + t + ")";
        }
    }

    public static String status() {
        try { return ArfRuntime.describe(); } catch (Throwable t) { return "ARF unavailable"; }
    }
}
