/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.crowd;

import java.nio.file.Files;
import java.nio.file.Path;

/** Dependency-free self-test: java cairn.render.crowd.HordeLayoutTest */
public final class HordeLayoutTest {

    private static final Path RENDERER = Path.of(
            "src/main/java/cairn/render/crowd/CrowdRenderer.java");

    private static int passed, failed;

    private static void check(String what, boolean ok, Object got) {
        if (ok) { passed++; System.out.println("PASS " + what); }
        else { failed++; System.out.println("FAIL " + what + " -> " + got); }
    }

    private static float dist(float x, float z, float tx, float tz) {
        return (float) Math.hypot(x - tx, z - tz);
    }

    private static int occurrences(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) n++;
        return n;
    }

    public static void main(String[] args) throws Exception {
        check("spacing pins the outer radius",
                Math.abs(HordeLayout.spacing(2000, 40f) * (float) Math.sqrt(2000f + 6f) - 40f) < 0.01f,
                HordeLayout.spacing(2000, 40f));
        check("outer radius from view", HordeLayout.outerRadius(44) == 42f, HordeLayout.outerRadius(44));
        check("outer radius has a floor", HordeLayout.outerRadius(2) == 8f, HordeLayout.outerRadius(2));

        float[] still = HordeLayout.place(7, 0f, HordeLayout.Params.fixed(), 10f, 20f);
        float staticRadius = 0.95f * (float) Math.sqrt(13f) + HordeLayout.KEEP_OUT;
        float gotRadius = dist(still[0], still[1], 10f, 20f);
        check("walk off keeps the old spiral radius", Math.abs(gotRadius - staticRadius) < 0.36f, gotRadius);
        check("walk off faces the target from the spiral",
                Math.cos(still[2]) * (0f - still[0]) / gotRadius
                        + (-Math.sin(still[2])) * (0f - still[1]) / gotRadius > 0.999f,
                still[2]);

        HordeLayout.Params walking = new HordeLayout.Params(0f, 0f, 0f, 0.95f, 2f);
        float speed = 0.85f + 0.3f * HordeLayout.rnd(7, 3);
        float[] t0 = HordeLayout.place(7, 0f, walking, 0f, 0f);
        float[] t1 = HordeLayout.place(7, 1f, walking, 0f, 0f);
        float drop = dist(t0[0], t0[1], 0f, 0f) - dist(t1[0], t1[1], 0f, 0f);
        check("walking closes distance by speed per second", Math.abs(drop - 2f * speed) < 0.01f, drop);

        float maxR = 0.95f * (float) Math.sqrt(13f);
        float wrapTime = (maxR - HordeLayout.rnd(7, 6) * maxR) / (2f * speed);
        float[] wrapped = HordeLayout.place(7, wrapTime, walking, 0f, 0f);
        check("walking recycles at the outer edge",
                Math.abs(dist(wrapped[0], wrapped[1], 0f, 0f) - (maxR + HordeLayout.KEEP_OUT)) < 0.36f,
                dist(wrapped[0], wrapped[1], 0f, 0f));

        boolean facing = true;
        for (int id = 0; id < 10; id++) {
            float[] p = HordeLayout.place(id, 3f, new HordeLayout.Params(30f, 0f, -10f, 1.2f, 2f), 0f, 0f);
            float dx = 30f - p[0], dz = -10f - p[1];
            float len = (float) Math.hypot(dx, dz);
            float dot = (float) ((Math.cos(p[2]) * dx - Math.sin(p[2]) * dz) / len);
            if (!(dot > 0.999f)) facing = false;
        }
        check("all zombies face the target", facing, facing);

        float big = HordeLayout.spacing(100000, HordeLayout.outerRadius(160));
        float[] huge = HordeLayout.place(99999, 1e5f, new HordeLayout.Params(0f, 0f, 0f, big, 2f), 0f, 0f);
        check("100k at long time stays finite",
                !Float.isNaN(huge[0]) && !Float.isNaN(huge[1]) && !Float.isNaN(huge[2]) && huge[2] >= -3.15f && huge[2] <= 3.15f,
                huge[0] + "," + huge[1] + "," + huge[2]);

        check("frozen real-zombie params", HordeLayout.Params.fixed().walk() == 0f
                && HordeLayout.Params.fixed().spacing() == 0.95f, HordeLayout.Params.fixed());

        String src = Files.readString(RENDERER);
        check("both shaders include the shared placement snippet",
                occurrences(src, "HORDE_PLACE") >= 3, occurrences(src, "HORDE_PLACE"));
        check("shaders declare the target and walk uniforms",
                src.contains("uniform vec4 u_target") && src.contains("uniform float u_spacing, u_walk"),
                "uniforms missing");
        check("cull shader has the time uniform", occurrences(src, "uniform float u_time;") >= 2,
                occurrences(src, "uniform float u_time;"));
        check("render takes layout params", src.contains("HordeLayout.Params layout"), "signature missing");
        check("settings keys", HordeLayout.WALK_SETTING.equals("odinHordeWalk")
                && HordeLayout.FIT_SETTING.equals("odinHordeFit"),
                HordeLayout.WALK_SETTING + "/" + HordeLayout.FIT_SETTING);

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
