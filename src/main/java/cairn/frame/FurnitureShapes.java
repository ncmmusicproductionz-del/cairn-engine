/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import cairn.frame.Shaper.Mat;

/**
 * Cairn's 3D furniture: parametric models for the kinds of furniture Project Zomboid draws as
 * sprites (kitchens, appliances, seating, beds, storage, bathrooms, lamps, street lights...).
 * Pure geometry: the world scanner decides the kind, facing, size and colour of each piece;
 * materials are AtomicHD's texture library, tinted with the sprite's real colour so every
 * variant keeps the colour it has in the game.
 *
 * One piece covers one tile. Furniture spanning several tiles (sofas, beds, counters, tables)
 * is built per tile and joins up: a piece is told which of its neighbours belong to the same
 * object so it leaves out inner arms, legs and side panels.
 */
public final class FurnitureShapes {

    private FurnitureShapes() {}

    public enum Kind {
        COUNTER, SINK_COUNTER, SINK, STOVE, FRIDGE, MICROWAVE, DISHWASHER, WASHER, DRYER,
        TABLE, DESK, CHAIR, STOOL, BENCH, SOFA, ARMCHAIR, BED,
        SHELF, BOOKCASE, DRESSER, WARDROBE, TOILET, BATH, TV,
        LAMP, STREET_LIGHT, VENDING,
        // small things and street furniture
        CONE, TOASTER, COFFEE_MAKER, RADIO, PHONE, COMPUTER, CASH_REGISTER,
        MAILBOX, POSTBOX, TRASH_BIN, DUMPSTER, HYDRANT, BARREL, CRATE, PLANT_POT, AC_UNIT,
        STOP_SIGN, PARKING_METER, GENERATOR,
        // yards, parks and nature
        ROCK, STUMP, DOG_HOUSE, SWING, SAT_DISH, FLAMINGO, GNOME, SHOWER,
        WALL_CABINET, HOOD, PALLET, FLAG_POLE, ARCADE, PINBALL, PIANO, JUKEBOX, MANNEQUIN,
        PLANTER, LOG_STACK, WATER_DISPENSER, SLIDE, ANTENNA, PARASOL, CLOTHESLINE,
        // from the sprite exports (sprite_models.txt)
        PICNIC_TABLE, SANDBAGS, LUMBER, OFFICE_CHAIR, ROUND_TABLE, PIPE, CEILING_LIGHT, TUBE_LIGHT,
        TYRE, TROUGH, OUTHOUSE, HAY_BALE, BOOKS, BRANCHES, CABLES, WALL_AC, WALL_SHELF, LOCKER,
        SHOP_SHELF, GOODS, METAL_SHELF, RAILS, BARRIER, PAYPHONE,
        // the game's own power line pieces: pole (ground level), crossarm top (level above), wires
        UTILITY_POLE, POLE_TOP, WIRES,
        // on a wall (the piece's back is against the tile's wall)
        LIGHT_SWITCH, WALL_PHONE, WALL_LAMP
    }

    /** Textures by name (AtomicHD's library). Either may return null while loading: then plain colour. */
    public interface Materials {
        TexInfo tiling(String name);
        TexInfo picture(String name);
    }

    /**
     * @param height  height of the game art above y0 (render units; one floor = 2.449)
     * @param tint    the sprite's average colour (sRGB 0..1)
     * @param lit     lamps: switched on
     * @param left,right,back,front  a neighbouring tile on that local side is part of the same object
     */
    public record Piece(Kind kind, float cx, float cz, float y0, float yaw, float height, float[] tint, boolean lit,
                        boolean left, boolean right, boolean back, boolean front) {}

    private static final float[] WHITE = {1, 1, 1};

    public static void build(Shaper sh, Piece p, Materials m, float[] light) {
        sh.place(p.cx(), p.y0(), p.cz(), p.yaw()).light(light);
        float h = p.height();
        float[] t = p.tint() == null ? new float[]{0.7f, 0.7f, 0.7f} : p.tint();
        switch (p.kind()) {
            case COUNTER -> counter(sh, p, m, t, false);
            case SINK_COUNTER -> counter(sh, p, m, t, true);
            case DISHWASHER -> appliance(sh, m, t, "enamel_white", null, clamp(h, 0.8f, 1.0f), 0.48f, 0.42f, true);
            case SINK -> pedestalSink(sh, m, t);
            case STOVE -> stove(sh, m, t, clamp(h, 0.85f, 1.15f));
            case FRIDGE -> appliance(sh, m, t, "enamel_white", "fridge_front", clamp(h, 1.4f, 2.1f), 0.45f, 0.42f, false);
            case MICROWAVE -> microwave(sh, m, t);
            case WASHER, DRYER -> washer(sh, m, t, clamp(h, 0.8f, 1.05f));
            case TABLE -> table(sh, p, m, t, clamp(h, 0.45f, 1.1f));
            case DESK -> desk(sh, p, m, t, clamp(h, 0.65f, 0.85f));
            case CHAIR -> chair(sh, m, t, true);
            case STOOL -> chair(sh, m, t, false);
            case BENCH -> bench(sh, p, m, t);
            case SOFA -> sofa(sh, p, m, t, false);
            case ARMCHAIR -> sofa(sh, p, m, t, true);
            case BED -> bed(sh, p, m, t);
            case SHELF -> shelf(sh, p, m, t, clamp(h, 0.8f, 2.4f));
            case BOOKCASE -> bookcase(sh, p, m, t, clamp(h, 0.9f, 2.2f));
            case DRESSER -> dresser(sh, p, m, t, clamp(h, 0.5f, 1.4f));
            case WARDROBE -> wardrobe(sh, p, m, t, clamp(h, 1.5f, 2.3f));
            case TOILET -> toilet(sh, m, t);
            case BATH -> bath(sh, p, m, t);
            case TV -> tv(sh, m, clamp(h, 0.3f, 1.0f));
            case LAMP -> lamp(sh, m, t, p.lit(), h, light);
            case STREET_LIGHT -> streetLight(sh, m, p.lit(), clamp(h, 3.2f, 6.2f), light);
            case VENDING -> vending(sh, m, t, p.lit(), clamp(h, 1.6f, 2.1f), light);
            case CONE -> cone(sh, m, clamp(h, 0.45f, 0.9f));
            case TOASTER -> toaster(sh, m, t);
            case COFFEE_MAKER -> coffeeMaker(sh, m, t);
            case RADIO -> radio(sh, m, t);
            case PHONE -> phone(sh, m, t);
            case COMPUTER -> computer(sh, m, t);
            case CASH_REGISTER -> cashRegister(sh, m, t);
            case MAILBOX -> mailbox(sh, m, t);
            case POSTBOX -> postbox(sh, m, clamp(h, 1.0f, 1.4f));
            case TRASH_BIN -> trashBin(sh, m, t, clamp(h, 0.6f, 1.2f));
            case DUMPSTER -> dumpster(sh, p, m, t, clamp(h, 1.0f, 1.6f));
            case HYDRANT -> hydrant(sh, m, t);
            case BARREL -> barrel(sh, m, t, clamp(h, 0.8f, 1.1f));
            case CRATE -> crate(sh, m, t, clamp(h, 0.3f, 1.2f));
            case PLANT_POT -> plantPot(sh, m, t, clamp(h, 0.3f, 1.6f));
            case AC_UNIT -> acUnit(sh, m, clamp(h, 0.6f, 1.1f));
            case STOP_SIGN -> stopSign(sh, m, clamp(h, 2.0f, 2.8f));
            case PARKING_METER -> parkingMeter(sh, m);
            case GENERATOR -> generator(sh, m, t);
            case ROCK -> rock(sh, m, t, clamp(h, 0.15f, 1.4f), p.cx() * 31 + p.cz() * 17);
            case STUMP -> stump(sh, m, t);
            case DOG_HOUSE -> dogHouse(sh, p, m, t);
            case SWING -> swing(sh, p, m, t);
            case SAT_DISH -> satDish(sh, m);
            case FLAMINGO -> flamingo(sh, m);
            case GNOME -> gnome(sh, m);
            case SHOWER -> shower(sh, p, m, t);
            case WALL_CABINET -> wallCabinet(sh, p, m, t, clamp(h, 0.3f, 1.4f));
            case HOOD -> hood(sh, m, t);
            case PALLET -> pallet(sh, m, t, h);
            case FLAG_POLE -> flagPole(sh, m);
            case ARCADE -> arcade(sh, m, t, p.lit());
            case PINBALL -> pinball(sh, m, t);
            case PIANO -> piano(sh, m, t);
            case JUKEBOX -> jukebox(sh, m, t);
            case MANNEQUIN -> mannequin(sh, m);
            case PLANTER -> planter(sh, p, m, t);
            case LOG_STACK -> logStack(sh, m, h);
            case WATER_DISPENSER -> waterDispenser(sh, m);
            case SLIDE -> slide(sh, p, m, t);
            case ANTENNA -> antenna(sh, m);
            case PARASOL -> parasol(sh, m, t);
            case CLOTHESLINE -> clothesPost(sh, m, p.left() || p.right());
            case LIGHT_SWITCH -> lightSwitch(sh, m, t, p.lit());
            case WALL_PHONE -> wallPhone(sh, m, t);
            case WALL_LAMP -> wallLamp(sh, m, t, p.lit(), light);
            case PICNIC_TABLE -> picnicTable(sh, p, m, t);
            case SANDBAGS -> sandbags(sh, m, t, clamp(h, 0.25f, 0.9f), p.cx() * 13 + p.cz() * 7);
            case LUMBER -> lumber(sh, m, t, p.cx() * 11 + p.cz() * 5);
            case OFFICE_CHAIR -> officeChair(sh, m, t);
            case ROUND_TABLE -> roundTable(sh, m, t, clamp(h, 0.6f, 0.95f));
            case PIPE -> pipe(sh, m, t, clamp(h, 1.0f, 6f));
            case CEILING_LIGHT -> ceilingLight(sh, m, p.lit(), h, false, light);
            case TUBE_LIGHT -> ceilingLight(sh, m, p.lit(), h, true, light);
            case TYRE -> tyre(sh, m);
            case TROUGH -> trough(sh, p, m, t);
            case OUTHOUSE -> outhouse(sh, m, t);
            case HAY_BALE -> hayBale(sh, m);
            case BOOKS -> books(sh, m, t, p.cx() * 7 + p.cz() * 3);
            case BRANCHES -> branches(sh, p, m, false);
            case CABLES -> branches(sh, p, m, true);
            case WALL_AC -> wallAc(sh, m);
            case WALL_SHELF -> wallShelf(sh, p, m, t);
            case LOCKER -> locker(sh, p, m, t, clamp(h, 1.5f, 2.1f));
            case SHOP_SHELF -> shopShelf(sh, p, m, t, clamp(h, 0.8f, 2.2f));
            case GOODS -> goods(sh, m, h, p.cx() * 17 + p.cz() * 29);
            case METAL_SHELF -> metalShelf(sh, p, m, clamp(h, 1.2f, 2.2f));
            case RAILS -> rails(sh, p, m, h >= 0.5f);
            case BARRIER -> barrier(sh, p, m);
            case PAYPHONE -> payphone(sh, m);
            case UTILITY_POLE -> utilityPole(sh, p, m, false);
            case POLE_TOP -> utilityPole(sh, p, m, true);
            case WIRES -> wires(sh, p, m, h >= 1.5f ? 2 : 1);
        }
        sh.geo().untextured().color(1, 1, 1);
    }

    // ------------------------------------------------------------------ helpers

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private static Mat tiled(Materials m, String name, float scale) { return Mat.tiled(m.tiling(name), scale); }

    private static Mat pic(Materials m, String name) { return Mat.picture(m.picture(name)); }

    private static float luma(float[] c) { return 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]; }

    /** Tint for a light, neutral texture: the sprite's colour, lifted a little so textures don't go muddy. */
    private static float[] paint(float[] t) {
        return new float[]{clamp(t[0] * 1.15f + 0.04f, 0, 1), clamp(t[1] * 1.15f + 0.04f, 0, 1), clamp(t[2] * 1.15f + 0.04f, 0, 1)};
    }

    /** Gentle tint for textures that already have their own colour (wood): keeps the grain's colour. */
    private static float[] stain(float[] t) {
        float l = Math.max(0.05f, luma(t));
        float k = clamp(0.55f / l, 0.6f, 1.8f);
        return new float[]{clamp(0.45f + 0.55f * t[0] * k, 0, 1.2f), clamp(0.45f + 0.55f * t[1] * k, 0, 1.2f), clamp(0.45f + 0.55f * t[2] * k, 0, 1.2f)};
    }

    private static boolean light(float[] t) { return luma(t) > 0.55f; }

    private static String woodFor(float[] t) {
        float l = luma(t);
        return l > 0.62f ? "wood_painted_white" : l > 0.38f ? "wood_oak" : "wood_walnut";
    }

    private static String drawersFor(float[] t) {
        float l = luma(t);
        return l > 0.6f ? "drawers_white" : l > 0.35f ? "drawers_oak" : "drawers_walnut";
    }

    private static void legs(Shaper sh, Mat m, float x, float z, float r, float yTop) {
        sh.box(m, x - r, x + r, 0, yTop, z - r, z + r, Shaper.SIDES, null);
    }

    // ------------------------------------------------------------------ kitchen

    private static void counter(Shaper sh, Piece p, Materials m, float[] t, boolean sink) {
        float top = 0.92f;
        int sides = Shaper.FRONT | Shaper.BACK | (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT);
        // toe kick
        sh.color(0.18f, 0.17f, 0.16f).box(null, -0.5f, 0.5f, 0, 0.09f, -0.5f, 0.36f, sides, null);
        // cabinet body with door fronts
        sh.color(light(t) ? paint(t) : stain(t));
        Mat body = light(t) ? tiled(m, "wood_painted_white", 1f) : tiled(m, "wood_oak", 1f);
        Mat doors = light(t) ? pic(m, "cabinet_shaker_white") : pic(m, "cabinet_oak_panel");
        sh.box(body, -0.5f, 0.5f, 0.09f, top - 0.04f, -0.5f, 0.42f, sides, doors);
        // worktop, slightly overhanging the front
        sh.color(WHITE).box(tiled(m, "stone_countertop", 1.2f), -0.5f, 0.5f, top - 0.04f, top, -0.5f, 0.47f,
                Shaper.TOP | Shaper.FRONT | (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT) | Shaper.BOTTOM, null);
        if (sink) {
            Mat steel = tiled(m, "metal_brushed", 2f);
            sh.color(0.62f, 0.64f, 0.66f).box(steel, -0.32f, 0.32f, top - 0.012f, top + 0.004f, -0.3f, 0.22f, Shaper.TOP, null);
            sh.color(0.3f, 0.31f, 0.33f).box(steel, -0.27f, 0.27f, top - 0.008f, top + 0.006f, -0.26f, 0.18f, Shaper.TOP, null);
            sh.color(0.72f, 0.73f, 0.75f);
            sh.prism(steel, 0, -0.38f, 0.025f, 0.025f, top, top + 0.28f, 8, false, false);
            sh.box(steel, -0.022f, 0.022f, top + 0.24f, top + 0.28f, -0.38f, -0.2f);
        }
    }

    private static void appliance(Shaper sh, Materials m, float[] t, String body, String front, float h,
                                  float halfW, float depth, boolean underCounter) {
        sh.color(paint(t));
        Mat b = tiled(m, body, 1f);
        Mat f = front == null ? b : pic(m, front);
        sh.box(b, -halfW, halfW, 0.01f, h, -0.5f, depth, Shaper.ALL & ~Shaper.BOTTOM, f);
        if (underCounter) sh.color(WHITE).box(tiled(m, "stone_countertop", 1.2f), -0.5f, 0.5f, h, h + 0.04f, -0.5f, 0.47f);
        // handle
        sh.color(0.75f, 0.76f, 0.78f).box(tiled(m, "metal_brushed", 2f), -halfW + 0.06f, halfW - 0.06f, h - 0.14f, h - 0.11f, depth, depth + 0.03f);
    }

    private static void stove(Shaper sh, Materials m, float[] t, float h) {
        sh.color(paint(t));
        sh.box(tiled(m, "enamel_white", 1f), -0.47f, 0.47f, 0.01f, h, -0.45f, 0.42f, Shaper.ALL & ~Shaper.BOTTOM, pic(m, "stove_front"));
        // cooktop and burners
        sh.color(0.12f, 0.12f, 0.13f).box(tiled(m, "plastic_black", 1f), -0.46f, 0.46f, h, h + 0.012f, -0.44f, 0.41f);
        Mat steel = tiled(m, "metal_brushed", 2f);
        sh.color(0.25f, 0.25f, 0.26f);
        for (int i = 0; i < 4; i++) {
            float x = (i % 2 == 0) ? -0.21f : 0.21f, z = (i < 2) ? -0.18f : 0.16f;
            sh.prism(steel, x, z, 0.1f, 0.1f, h + 0.012f, h + 0.022f, 10, true, false);
        }
        // back panel with the controls
        sh.color(paint(t)).box(tiled(m, "enamel_white", 1f), -0.47f, 0.47f, h, h + 0.16f, -0.5f, -0.44f);
    }

    private static void microwave(Shaper sh, Materials m, float[] t) {
        sh.color(paint(t));
        sh.box(tiled(m, "plastic_white", 1f), -0.27f, 0.27f, 0.0f, 0.3f, -0.2f, 0.18f, Shaper.ALL & ~Shaper.BOTTOM, pic(m, "microwave_front"));
    }

    private static void washer(Shaper sh, Materials m, float[] t, float h) {
        sh.color(paint(t)).box(tiled(m, "enamel_white", 1f), -0.42f, 0.42f, 0.01f, h, -0.42f, 0.4f);
        sh.color(0.1f, 0.12f, 0.14f).box(tiled(m, "glass_frosted", 1f), -0.2f, 0.2f, h * 0.25f, h * 0.25f + 0.4f, 0.4f, 0.42f);
        sh.color(0.82f, 0.82f, 0.84f).box(tiled(m, "plastic_white", 1f), -0.42f, 0.42f, h - 0.12f, h, 0.38f, 0.41f);
    }

    private static void pedestalSink(Shaper sh, Materials m, float[] t) {
        Mat por = tiled(m, "porcelain", 1f);
        sh.color(paint(t));
        sh.prism(por, 0, -0.18f, 0.09f, 0.07f, 0, 0.72f, 10, false, false);
        sh.box(por, -0.27f, 0.27f, 0.72f, 0.86f, -0.45f, 0.08f);
        sh.color(0.55f, 0.6f, 0.65f).box(por, -0.2f, 0.2f, 0.86f, 0.865f, -0.36f, 0.02f, Shaper.TOP, null);
        sh.color(0.75f, 0.76f, 0.78f).prism(tiled(m, "metal_brushed", 2f), 0, -0.41f, 0.02f, 0.02f, 0.86f, 1.02f, 8, true, false);
    }

    // ------------------------------------------------------------------ tables and seating

    private static void table(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        int sides = (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT) | (p.back() ? 0 : Shaper.BACK) | (p.front() ? 0 : Shaper.FRONT);
        float x0 = p.left() ? -0.5f : -0.46f, x1 = p.right() ? 0.5f : 0.46f, z0 = p.back() ? -0.5f : -0.46f, z1 = p.front() ? 0.5f : 0.46f;
        sh.box(wood, x0, x1, h - 0.05f, h, z0, z1, Shaper.TOP | Shaper.BOTTOM | sides, null);
        float lx = 0.4f, lz = 0.4f;
        for (int i = 0; i < 4; i++) {
            boolean right = (i & 1) != 0, front = (i & 2) != 0;
            if (right ? p.right() : p.left()) continue;
            if (front ? p.front() : p.back()) continue;
            legs(sh, wood, right ? lx : -lx, front ? lz : -lz, 0.03f, h - 0.05f);
        }
    }

    private static void desk(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        sh.box(wood, -0.5f, 0.5f, h - 0.04f, h, -0.45f, 0.42f, Shaper.ALL, null);
        if (!p.left()) sh.box(wood, -0.48f, -0.44f, 0, h - 0.04f, -0.43f, 0.4f);
        if (!p.right()) {
            sh.box(wood, 0.1f, 0.48f, 0, h - 0.04f, -0.43f, 0.4f, Shaper.ALL & ~Shaper.BOTTOM, pic(m, drawersFor(t)));
        }
        sh.box(wood, -0.46f, 0.46f, h * 0.35f, h - 0.04f, -0.43f, -0.41f, Shaper.FRONT | Shaper.BACK, null);
    }

    private static void chair(Shaper sh, Materials m, float[] t, boolean back) {
        Mat wood = tiled(m, woodFor(t), 1.5f);
        sh.color(stain(t));
        float seat = 0.46f;
        for (int i = 0; i < 4; i++) legs(sh, wood, (i & 1) == 0 ? -0.18f : 0.18f, (i & 2) == 0 ? -0.18f : 0.18f, 0.022f, seat - 0.04f);
        sh.color(paint(t)).box(tiled(m, "fabric_grey", 2f), -0.22f, 0.22f, seat - 0.04f, seat, -0.22f, 0.22f, Shaper.ALL, null);
        if (back) {
            sh.color(stain(t));
            sh.box(wood, -0.21f, -0.17f, seat, seat + 0.5f, -0.22f, -0.18f);
            sh.box(wood, 0.17f, 0.21f, seat, seat + 0.5f, -0.22f, -0.18f);
            sh.box(wood, -0.21f, 0.21f, seat + 0.32f, seat + 0.5f, -0.22f, -0.19f);
        }
    }

    private static void bench(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        sh.box(wood, p.left() ? -0.5f : -0.47f, p.right() ? 0.5f : 0.47f, 0.4f, 0.45f, -0.2f, 0.2f, Shaper.ALL, null);
        if (!p.left()) sh.box(wood, -0.42f, -0.36f, 0, 0.4f, -0.17f, 0.17f);
        if (!p.right()) sh.box(wood, 0.36f, 0.42f, 0, 0.4f, -0.17f, 0.17f);
    }

    private static void sofa(Shaper sh, Piece p, Materials m, float[] t, boolean armchair) {
        Mat fab = tiled(m, "fabric_grey", 1.6f);
        float[] c = paint(t);
        float x0 = -0.5f, x1 = 0.5f;
        boolean armL = armchair || !p.left(), armR = armchair || !p.right();
        // legs
        sh.color(0.2f, 0.15f, 0.1f);
        Mat wood = tiled(m, "wood_walnut", 2f);
        if (armL) { legs(sh, wood, -0.44f, -0.38f, 0.025f, 0.1f); legs(sh, wood, -0.44f, 0.34f, 0.025f, 0.1f); }
        if (armR) { legs(sh, wood, 0.44f, -0.38f, 0.025f, 0.1f); legs(sh, wood, 0.44f, 0.34f, 0.025f, 0.1f); }
        sh.color(c);
        int ends = (p.left() && !armchair ? 0 : Shaper.LEFT) | (p.right() && !armchair ? 0 : Shaper.RIGHT);
        // base and seat cushion
        sh.box(fab, x0, x1, 0.1f, 0.3f, -0.42f, 0.38f, Shaper.FRONT | Shaper.BACK | Shaper.BOTTOM | ends, null);
        float cx0 = armL ? -0.37f : -0.5f, cx1 = armR ? 0.37f : 0.5f;
        sh.color(c[0] * 1.06f, c[1] * 1.06f, c[2] * 1.06f).box(fab, cx0, cx1, 0.3f, 0.44f, -0.24f, 0.4f, Shaper.TOP | Shaper.FRONT | ends, null);
        // back
        sh.color(c).box(fab, x0, x1, 0.3f, 0.86f, -0.45f, -0.24f, Shaper.TOP | Shaper.FRONT | Shaper.BACK | ends, null);
        // arms
        if (armL) sh.box(fab, -0.5f, -0.37f, 0.3f, 0.62f, -0.45f, 0.4f);
        if (armR) sh.box(fab, 0.37f, 0.5f, 0.3f, 0.62f, -0.45f, 0.4f);
    }

    private static void bed(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_walnut", 1f);
        boolean head = !p.back();          // no bed tile behind: the headboard goes here
        boolean foot = !p.front();
        float z0 = p.back() ? -0.5f : -0.46f, z1 = p.front() ? 0.5f : 0.46f;
        float x0 = p.left() ? -0.5f : -0.46f, x1 = p.right() ? 0.5f : 0.46f;
        sh.color(0.45f, 0.33f, 0.22f).box(wood, x0, x1, 0.1f, 0.3f, z0, z1, Shaper.SIDES, null);
        for (int i = 0; i < 4; i++) {
            boolean right = (i & 1) != 0, front = (i & 2) != 0;
            if ((right ? p.right() : p.left()) || (front ? p.front() : p.back())) continue;
            legs(sh, wood, right ? 0.42f : -0.42f, front ? 0.42f : -0.42f, 0.04f, 0.1f);
        }
        float[] c = paint(t);
        sh.color(c).box(tiled(m, "bedding_white", 1.2f), x0 + 0.02f, x1 - 0.02f, 0.3f, 0.52f, z0 + 0.02f, z1 - 0.02f,
                Shaper.TOP | (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT) | (foot ? Shaper.FRONT : 0), null);
        if (head) {
            sh.color(0.96f, 0.96f, 0.94f).box(tiled(m, "bedding_white", 2f), x0 + 0.08f, x1 - 0.08f, 0.52f, 0.62f, -0.4f, -0.12f);
            sh.color(0.45f, 0.33f, 0.22f).box(wood, x0, x1, 0.1f, 1.05f, -0.5f, -0.44f);
        }
        if (foot) sh.color(0.45f, 0.33f, 0.22f).box(wood, x0, x1, 0.1f, 0.55f, 0.44f, 0.5f);
    }

    // ------------------------------------------------------------------ storage

    private static void shelf(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat metal = tiled(m, "metal_painted_grey", 1f);
        sh.color(paint(t));
        if (!p.left()) { legs(sh, metal, -0.47f, -0.38f, 0.025f, h); legs(sh, metal, -0.47f, 0.38f, 0.025f, h); }
        if (!p.right()) { legs(sh, metal, 0.47f, -0.38f, 0.025f, h); legs(sh, metal, 0.47f, 0.38f, 0.025f, h); }
        int boards = Math.max(3, Math.round(h / 0.45f));
        for (int i = 0; i < boards; i++) {
            float y = 0.08f + (h - 0.12f) * i / (boards - 1);
            sh.box(metal, -0.5f, 0.5f, y, y + 0.025f, -0.42f, 0.42f, Shaper.ALL, null);
        }
        sh.box(metal, -0.5f, 0.5f, 0.08f, h, -0.43f, -0.42f, Shaper.FRONT | Shaper.BACK, null);
    }

    private static void bookcase(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        sh.box(wood, -0.48f, 0.48f, 0, h, -0.4f, -0.37f, Shaper.FRONT | Shaper.BACK, null);
        if (!p.left()) sh.box(wood, -0.5f, -0.46f, 0, h, -0.4f, 0.2f);
        if (!p.right()) sh.box(wood, 0.46f, 0.5f, 0, h, -0.4f, 0.2f);
        int rows = Math.max(2, Math.round(h / 0.4f));
        for (int i = 0; i <= rows; i++) {
            float y = (h - 0.03f) * i / rows;
            sh.box(wood, -0.48f, 0.48f, y, y + 0.03f, -0.4f, 0.2f, Shaper.TOP | Shaper.BOTTOM | Shaper.FRONT, null);
            if (i < rows) {
                float top = (h - 0.03f) * (i + 1) / rows;
                sh.color(WHITE).box(tiled(m, "wood_oak", 1f), -0.45f, 0.45f, y + 0.03f, Math.min(top - 0.05f, y + 0.3f), -0.36f, 0.12f,
                        Shaper.FRONT | Shaper.TOP, pic(m, "books_row"));
                sh.color(stain(t));
            }
        }
    }

    private static void dresser(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        sh.box(wood, -0.46f, 0.46f, 0.06f, h - 0.03f, -0.42f, 0.32f, Shaper.ALL & ~Shaper.BOTTOM, pic(m, drawersFor(t)));
        sh.box(wood, -0.48f, 0.48f, h - 0.03f, h, -0.44f, 0.35f, Shaper.ALL, null);
        legs(sh, wood, -0.42f, 0.28f, 0.025f, 0.06f);
        legs(sh, wood, 0.42f, 0.28f, 0.025f, 0.06f);
        legs(sh, wood, -0.42f, -0.38f, 0.025f, 0.06f);
        legs(sh, wood, 0.42f, -0.38f, 0.025f, 0.06f);
    }

    private static void wardrobe(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        sh.box(wood, p.left() ? -0.5f : -0.47f, p.right() ? 0.5f : 0.47f, 0.04f, h, -0.45f, 0.3f,
                Shaper.TOP | Shaper.BACK | (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT) | Shaper.FRONT, pic(m, "cabinet_oak_panel"));
    }

    // ------------------------------------------------------------------ bathroom

    private static void toilet(Shaper sh, Materials m, float[] t) {
        Mat por = tiled(m, "porcelain", 1f);
        sh.color(paint(t));
        sh.prism(por, 0, 0.0f, 0.14f, 0.12f, 0, 0.36f, 12, false, false);
        sh.prism(por, 0, 0.08f, 0.17f, 0.2f, 0.32f, 0.42f, 12, true, false);
        sh.color(0.85f, 0.85f, 0.85f).prism(por, 0, 0.08f, 0.2f, 0.2f, 0.42f, 0.44f, 12, true, false);
        sh.color(paint(t)).box(por, -0.21f, 0.21f, 0.36f, 0.8f, -0.44f, -0.26f);
    }

    private static void bath(Shaper sh, Piece p, Materials m, float[] t) {
        Mat en = tiled(m, "enamel_white", 1f);
        sh.color(paint(t));
        float x0 = p.left() ? -0.5f : -0.47f, x1 = p.right() ? 0.5f : 0.47f, z0 = p.back() ? -0.5f : -0.45f, z1 = p.front() ? 0.5f : 0.45f;
        int sides = (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT) | (p.back() ? 0 : Shaper.BACK) | (p.front() ? 0 : Shaper.FRONT);
        sh.box(en, x0, x1, 0, 0.55f, z0, z1, sides, null);
        // rim and the tub inside
        sh.box(en, x0, x1, 0.55f, 0.57f, z0, z1, Shaper.TOP, null);
        sh.color(0.78f, 0.82f, 0.86f).box(en, p.left() ? -0.5f : -0.4f, p.right() ? 0.5f : 0.4f, 0.5f, 0.575f,
                p.back() ? -0.5f : -0.38f, p.front() ? 0.5f : 0.38f, Shaper.TOP, null);
    }

    /** A shower stall: tiled back wall, tray, frosted glass sides and door, chrome head and mixer. */
    private static void shower(Shaper sh, Piece p, Materials m, float[] t) {
        float hgt = 2.05f;
        Mat tile = tiled(m, "bathroom_tile", 2.5f), en = tiled(m, "enamel_white", 1f), glass = tiled(m, "glass_frosted", 1f);
        sh.color(0.95f, 0.95f, 0.95f).box(en, -0.47f, 0.47f, 0, 0.1f, -0.47f, 0.45f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(0.7f, 0.72f, 0.75f).box(en, -0.06f, 0.06f, 0.1f, 0.102f, -0.06f, 0.06f, Shaper.TOP, null);   // drain
        sh.color(paint(t)).box(tile, -0.48f, 0.48f, 0, hgt, -0.5f, -0.46f, Shaper.FRONT | Shaper.TOP, null);
        sh.color(0.82f, 0.88f, 0.92f);
        if (!p.left()) sh.box(glass, -0.48f, -0.46f, 0.1f, hgt - 0.1f, -0.46f, 0.45f, Shaper.ALL, null);
        if (!p.right()) sh.box(glass, 0.46f, 0.48f, 0.1f, hgt - 0.1f, -0.46f, 0.45f, Shaper.ALL, null);
        sh.box(glass, -0.46f, 0.46f, 0.1f, hgt - 0.1f, 0.44f, 0.46f, Shaper.ALL, null);
        Mat chrome = tiled(m, "metal_brushed", 3f);
        sh.color(0.85f, 0.86f, 0.88f);
        sh.box(chrome, -0.02f, 0.02f, 1.75f, 1.9f, -0.46f, -0.3f, Shaper.ALL, null);
        sh.prism(chrome, 0, -0.28f, 0.07f, 0.04f, 1.72f, 1.78f, 10, true, true);
        sh.prism(chrome, 0, -0.45f, 0.04f, 0.04f, 1.1f, 1.2f, 8, true, false);
    }

    /** An upper cabinet on the wall (y0 is its bottom): carcass, two doors, small handles. */
    private static void wallCabinet(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat wood = tiled(m, "cabinet_oak_panel", 1f);
        float x0 = p.left() ? -0.5f : -0.48f, x1 = p.right() ? 0.5f : 0.48f;
        sh.color(stain(t)).box(wood, x0, x1, 0, h, -0.5f, -0.16f, Shaper.ALL, null);
        sh.color(stain(t)).box(null, x0 + 0.02f, -0.01f, 0.03f, h - 0.03f, -0.16f, -0.15f, Shaper.FRONT, pic(m, "cabinet_shaker_white"));
        sh.color(stain(t)).box(null, 0.01f, x1 - 0.02f, 0.03f, h - 0.03f, -0.16f, -0.15f, Shaper.FRONT, pic(m, "cabinet_shaker_white"));
        sh.color(0.75f, 0.75f, 0.76f);
        sh.box(tiled(m, "metal_brushed", 3f), -0.05f, -0.035f, 0.08f, 0.2f, -0.15f, -0.13f, Shaper.ALL, null);
        sh.box(tiled(m, "metal_brushed", 3f), 0.035f, 0.05f, 0.08f, 0.2f, -0.15f, -0.13f, Shaper.ALL, null);
    }

    /** Extractor hood (y0 is its bottom): a shallow canopy narrowing into a chimney. */
    private static void hood(Shaper sh, Materials m, float[] t) {
        Mat steel = tiled(m, "metal_brushed", 2f);
        sh.color(luma(t) > 0.05f ? paint(t) : new float[]{0.8f, 0.8f, 0.82f});
        sh.box(steel, -0.45f, 0.45f, 0, 0.1f, -0.5f, 0.05f, Shaper.ALL, null);
        sh.quad(steel, -0.45f, 0.1f, 0.05f, 0.45f, 0.1f, 0.05f, 0.18f, 0.32f, -0.3f, -0.18f, 0.32f, -0.3f);
        sh.quad(steel, -0.45f, 0.1f, 0.05f, -0.18f, 0.32f, -0.3f, -0.18f, 0.32f, -0.5f, -0.45f, 0.1f, -0.5f);
        sh.quad(steel, 0.45f, 0.1f, -0.5f, 0.18f, 0.32f, -0.5f, 0.18f, 0.32f, -0.3f, 0.45f, 0.1f, 0.05f);
        sh.box(steel, -0.18f, 0.18f, 0.32f, 0.9f, -0.5f, -0.3f, Shaper.SIDES | Shaper.FRONT, null);
        sh.color(0.15f, 0.15f, 0.15f).box(null, -0.4f, 0.4f, -0.002f, 0f, -0.45f, 0.0f, Shaper.BOTTOM, null);
    }

    /** A wooden pallet, with a stack of bricks when the art is tall. */
    private static void pallet(Shaper sh, Materials m, float[] t, float h) {
        Mat wood = tiled(m, "wood_rough", 2f);
        sh.color(0.75f, 0.62f, 0.45f);
        for (float x : new float[]{-0.42f, 0f, 0.42f}) sh.box(wood, x - 0.05f, x + 0.05f, 0, 0.08f, -0.45f, 0.45f, Shaper.ALL & ~Shaper.BOTTOM, null);
        for (int i = 0; i < 5; i++) {
            float z = -0.4f + i * 0.2f;
            sh.box(wood, -0.47f, 0.47f, 0.08f, 0.11f, z - 0.06f, z + 0.06f, Shaper.ALL, null);
        }
        if (h > 0.35f) {
            Mat brick = tiled(m, "brick_red", 2f);
            float top = Math.min(1.1f, h);
            sh.color(0.85f, 0.6f, 0.52f).box(brick, -0.42f, 0.42f, 0.11f, top, -0.42f, 0.42f, Shaper.ALL & ~Shaper.BOTTOM, null);
        }
    }

    private static void flagPole(Shaper sh, Materials m) {
        Mat metal = tiled(m, "metal_galvanized", 2f);
        sh.color(0.85f, 0.85f, 0.86f).prism(metal, 0, 0, 0.05f, 0.035f, 0, 5.2f, 8, false, false);
        sh.color(0.85f, 0.75f, 0.3f).prism(metal, 0, 0, 0.07f, 0.07f, 5.2f, 5.3f, 8, true, true);
        sh.color(0.5f, 0.5f, 0.5f).box(tiled(m, "concrete_rough", 1.5f), -0.2f, 0.2f, 0, 0.15f, -0.2f, 0.2f);
        // the flag, flying to one side, both faces
        Mat flag = pic(m, "flag_usa");
        sh.color(1, 1, 1);
        sh.quad(flag, 0.04f, 4.35f, 0.01f, 1.24f, 4.35f, 0.01f, 1.24f, 5.1f, 0.01f, 0.04f, 5.1f, 0.01f);
        sh.quad(flag, 1.24f, 4.35f, -0.01f, 0.04f, 4.35f, -0.01f, 0.04f, 5.1f, -0.01f, 1.24f, 5.1f, -0.01f);
    }

    /** Upright arcade cabinet: tall body, sloped control panel, glowing screen and marquee. */
    private static void arcade(Shaper sh, Materials m, float[] t, boolean lit) {
        Mat body = tiled(m, "plastic_black", 2f);
        float[] c = luma(t) > 0.05f ? paint(t) : new float[]{0.2f, 0.2f, 0.5f};
        sh.color(c).box(body, -0.32f, 0.32f, 0, 1.8f, -0.4f, 0.12f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(0.15f, 0.15f, 0.16f).box(body, -0.3f, 0.3f, 0.85f, 0.95f, 0.12f, 0.32f, Shaper.ALL, null);
        sh.color(0.9f, 0.2f, 0.2f).prism(null, -0.12f, 0.24f, 0.025f, 0.025f, 0.95f, 1.0f, 8, true, false);
        sh.color(0.2f, 0.5f, 0.95f).prism(null, 0.1f, 0.24f, 0.025f, 0.025f, 0.95f, 1.0f, 8, true, false);
        sh.color(1, 1, 1).box(null, -0.26f, 0.26f, 1.05f, 1.5f, 0.12f, 0.125f, Shaper.FRONT, pic(m, "tv_screen"));
        sh.color(0.95f, 0.85f, 0.4f).box(null, -0.3f, 0.3f, 1.6f, 1.78f, 0.12f, 0.125f, Shaper.FRONT, null);
    }

    private static void pinball(Shaper sh, Materials m, float[] t) {
        Mat body = tiled(m, "plastic_black", 2f);
        float[] c = luma(t) > 0.05f ? paint(t) : new float[]{0.6f, 0.15f, 0.15f};
        sh.color(0.2f, 0.2f, 0.2f);
        for (float x : new float[]{-0.25f, 0.25f}) for (float z : new float[]{-0.4f, 0.4f}) legs(sh, tiled(m, "metal_brushed", 3f), x, z, 0.025f, 0.75f);
        sh.color(c).box(body, -0.28f, 0.28f, 0.75f, 0.95f, -0.45f, 0.45f, Shaper.ALL, null);
        sh.color(0.95f, 0.95f, 0.9f).quad(tiled(m, "glass_frosted", 2f), -0.26f, 0.96f, 0.43f, 0.26f, 0.96f, 0.43f, 0.26f, 1.0f, -0.43f, -0.26f, 1.0f, -0.43f);
        sh.color(c).box(body, -0.28f, 0.28f, 0.95f, 1.6f, -0.5f, -0.4f, Shaper.ALL, null);
        sh.color(1, 1, 1).box(null, -0.24f, 0.24f, 1.05f, 1.5f, -0.4f, -0.395f, Shaper.FRONT, pic(m, "tv_screen"));
    }

    private static void piano(Shaper sh, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_ebony", 1.5f);
        sh.color(luma(t) > 0.05f ? stain(t) : new float[]{0.4f, 0.28f, 0.2f});
        sh.box(wood, -0.48f, 0.48f, 0, 1.3f, -0.5f, -0.2f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.box(wood, -0.48f, 0.48f, 0.62f, 0.72f, -0.2f, 0.12f, Shaper.ALL, null);
        sh.color(0.95f, 0.95f, 0.92f).box(tiled(m, "plastic_white", 4f), -0.44f, 0.44f, 0.72f, 0.75f, -0.15f, 0.1f, Shaper.TOP | Shaper.FRONT, null);
        sh.color(0.08f, 0.08f, 0.08f);
        for (int i = 0; i < 20; i++) {
            if (i % 7 == 2 || i % 7 == 6) continue;
            float x = -0.42f + i * 0.043f;
            sh.box(null, x, x + 0.02f, 0.75f, 0.77f, -0.15f, -0.02f, Shaper.TOP | Shaper.FRONT | Shaper.LEFT | Shaper.RIGHT, null);
        }
        sh.color(luma(t) > 0.05f ? stain(t) : new float[]{0.4f, 0.28f, 0.2f});
        sh.box(wood, -0.48f, -0.42f, 0, 0.62f, -0.2f, 0.1f, Shaper.SIDES, null);
        sh.box(wood, 0.42f, 0.48f, 0, 0.62f, -0.2f, 0.1f, Shaper.SIDES, null);
    }

    private static void jukebox(Shaper sh, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_walnut", 1.5f);
        sh.color(0.85f, 0.6f, 0.35f).box(wood, -0.38f, 0.38f, 0, 1.15f, -0.35f, 0.2f, Shaper.ALL & ~Shaper.BOTTOM, null);
        // the arched top
        for (int i = 0; i < 6; i++) {
            double a0 = Math.PI * i / 6, a1 = Math.PI * (i + 1) / 6;
            float x0 = (float) Math.cos(a0) * 0.38f, y0 = (float) Math.sin(a0) * 0.3f, x1 = (float) Math.cos(a1) * 0.38f, y1 = (float) Math.sin(a1) * 0.3f;
            sh.box(wood, Math.min(x0, x1), Math.max(x0, x1), 1.15f, 1.15f + Math.max(y0, y1), -0.35f, 0.2f, Shaper.TOP | Shaper.FRONT | Shaper.BACK, null);
        }
        sh.color(0.95f, 0.75f, 0.35f).box(tiled(m, "glass_frosted", 2f), -0.3f, 0.3f, 0.7f, 1.2f, 0.2f, 0.21f, Shaper.FRONT, null);
        sh.color(0.9f, 0.3f, 0.5f).box(null, -0.33f, -0.28f, 0.1f, 1.15f, 0.2f, 0.215f, Shaper.FRONT, null);
        sh.color(0.9f, 0.3f, 0.5f).box(null, 0.28f, 0.33f, 0.1f, 1.15f, 0.2f, 0.215f, Shaper.FRONT, null);
        sh.color(0.2f, 0.15f, 0.12f).box(null, -0.25f, 0.25f, 0.15f, 0.55f, 0.2f, 0.21f, Shaper.FRONT, null);
    }

    private static void mannequin(Shaper sh, Materials m) {
        Mat pl = tiled(m, "plastic_white", 3f);
        sh.color(0.3f, 0.3f, 0.3f).prism(pl, 0, 0, 0.18f, 0.18f, 0, 0.03f, 12, true, false);
        sh.prism(pl, 0, 0, 0.02f, 0.02f, 0.03f, 0.9f, 6, false, false);
        sh.color(0.92f, 0.88f, 0.84f);
        sh.prism(pl, 0, 0, 0.13f, 0.16f, 0.9f, 1.45f, 10, true, true);          // torso
        sh.prism(pl, 0, 0, 0.05f, 0.05f, 1.45f, 1.55f, 8, false, false);        // neck
        sh.prism(pl, 0, 0, 0.09f, 0.08f, 1.55f, 1.78f, 10, true, true);         // head
        sh.prism(pl, -0.2f, 0, 0.04f, 0.035f, 0.95f, 1.4f, 6, true, true);      // arms
        sh.prism(pl, 0.2f, 0, 0.04f, 0.035f, 0.95f, 1.4f, 6, true, true);
    }

    /**
     * A flower bed: a low timber border on the open sides (joined beds share one), dark soil and
     * flowers as small crossed picture cards in the bed's own colour family.
     */
    private static void planter(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_weathered", 2f);
        float h = 0.22f, w = 0.06f;
        float x0 = p.left() ? -0.5f : -0.5f + w, x1 = p.right() ? 0.5f : 0.5f - w;
        float z0 = p.back() ? -0.5f : -0.5f + w, z1 = p.front() ? 0.5f : 0.5f - w;
        sh.color(0.62f, 0.48f, 0.34f);
        if (!p.left()) sh.box(wood, -0.5f, -0.5f + w, 0, h, -0.5f, 0.5f, Shaper.ALL & ~Shaper.BOTTOM, null);
        if (!p.right()) sh.box(wood, 0.5f - w, 0.5f, 0, h, -0.5f, 0.5f, Shaper.ALL & ~Shaper.BOTTOM, null);
        if (!p.back()) sh.box(wood, -0.5f, 0.5f, 0, h, -0.5f, -0.5f + w, Shaper.ALL & ~Shaper.BOTTOM, null);
        if (!p.front()) sh.box(wood, -0.5f, 0.5f, 0, h, 0.5f - w, 0.5f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(0.34f, 0.24f, 0.16f).box(tiled(m, "soil_compost", 2.5f), x0, x1, 0, h - 0.04f, z0, z1, Shaper.TOP, null);
        // flowers: pick the picture from the bed's colour
        String f = t[0] > t[1] * 1.15f && t[0] > t[2] ? "flowers_red" : t[2] > t[1] && t[2] > t[0] * 0.9f ? "flowers_purple"
                : t[0] > 0.45f && t[1] > 0.4f && t[2] < 0.35f ? "flowers_yellow" : "flowers_purple";
        Mat fl = pic(m, f);
        java.util.Random r = new java.util.Random((long) (p.cx() * 7919 + p.cz() * 104729));
        sh.color(1, 1, 1);
        for (int i = 0; i < 5; i++) {
            float cx = x0 + 0.1f + r.nextFloat() * (x1 - x0 - 0.2f), cz = z0 + 0.1f + r.nextFloat() * (z1 - z0 - 0.2f);
            float s = 0.16f + r.nextFloat() * 0.08f, top = h + 0.25f + r.nextFloat() * 0.2f;
            float a = r.nextFloat() * 3.14f, ca = (float) Math.cos(a) * s, sa = (float) Math.sin(a) * s;
            sh.card(fl, cx - ca, cz - sa, cx + ca, cz + sa, h - 0.05f, top);
            sh.card(fl, cx + sa, cz - ca, cx - sa, cz + ca, h - 0.05f, top);
        }
    }

    /** Split logs stacked in rows, ends showing. */
    private static void logStack(Shaper sh, Materials m, float h) {
        Mat bark = tiled(m, "wood_rough", 2f);
        int rows = h > 0.5f ? 3 : 2;
        float r = 0.09f;
        for (int row = 0; row < rows; row++) {
            int n = 4 - row;
            for (int i = 0; i < n; i++) {
                float x = -0.27f + i * 0.18f + row * 0.09f, y = r + row * r * 1.7f;
                sh.color(0.5f, 0.37f, 0.25f).box(bark, x - r, x + r, y - r, y + r, -0.4f, 0.4f, Shaper.TOP | Shaper.LEFT | Shaper.RIGHT, null);
                sh.color(0.82f, 0.66f, 0.45f).box(tiled(m, "wood_pine", 3f), x - r * 0.8f, x + r * 0.8f, y - r * 0.8f, y + r * 0.8f, 0.4f, 0.405f, Shaper.FRONT, null);
            }
        }
    }

    // ------------------------------------------------------------------ from the sprite exports

    /** A slatted picnic table with fixed benches; joined tiles make one long table along local x. */
    private static void picnicTable(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_weathered", 1.2f);
        float[] c = luma(t) > 0.05f ? stain(t) : new float[]{0.7f, 0.55f, 0.38f};
        float x0 = p.left() ? -0.5f : -0.46f, x1 = p.right() ? 0.5f : 0.46f;
        sh.color(c);
        for (int i = 0; i < 3; i++) {                                   // table top planks
            float z = -0.2f + i * 0.2f;
            sh.box(wood, x0, x1, 0.71f, 0.75f, z - 0.088f, z + 0.088f, Shaper.ALL, null);
        }
        for (float z : new float[]{-0.42f, 0.42f})                      // bench seats
            sh.box(wood, x0, x1, 0.42f, 0.46f, z - 0.075f, z + 0.075f, Shaper.ALL, null);
        float[] dark = {c[0] * 0.8f, c[1] * 0.8f, c[2] * 0.8f};
        sh.color(dark);
        for (float x : new float[]{-0.36f, 0.36f}) {
            if (x < 0 ? p.left() : p.right()) continue;
            // A-frame: two splayed legs (stepped boxes) and the bench cross bar
            for (int k = 0; k < 4; k++) {
                float y0 = k * 0.18f, y1 = y0 + 0.18f, off = 0.32f - k * 0.07f;
                sh.box(wood, x - 0.03f, x + 0.03f, y0, Math.min(0.71f, y1), -off - 0.035f, -off + 0.035f);
                sh.box(wood, x - 0.03f, x + 0.03f, y0, Math.min(0.71f, y1), off - 0.035f, off + 0.035f);
            }
            sh.box(wood, x - 0.03f, x + 0.03f, 0.38f, 0.42f, -0.5f, 0.5f, Shaper.ALL, null);
        }
    }

    /** A low wall of stacked sandbags. */
    private static void sandbags(Shaper sh, Materials m, float[] t, float h, float seed) {
        java.util.Random r = new java.util.Random((long) (seed * 977));
        Mat cloth = tiled(m, "fabric_beige", 3f);
        float bagH = 0.12f;
        int rows = Math.max(1, Math.min(5, Math.round(h / bagH)));
        for (int row = 0; row < rows; row++) {
            float y = row * bagH * 0.92f, shift = (row % 2) * 0.16f;
            for (int i = 0; i < 3; i++) {
                float x = -0.32f + i * 0.32f + shift - 0.08f;
                if (x > 0.42f) continue;
                float k = 0.82f + r.nextFloat() * 0.2f;
                sh.color(0.72f * k, 0.66f * k, 0.52f * k);
                sh.box(cloth, x - 0.14f, x + 0.14f, y, y + bagH * 0.75f, -0.19f, 0.19f, Shaper.ALL & ~Shaper.BOTTOM, null);
                sh.box(cloth, x - 0.12f, x + 0.12f, y + bagH * 0.75f, y + bagH, -0.16f, 0.16f, Shaper.ALL & ~Shaper.BOTTOM, null);
            }
        }
    }

    /** A few planks and beams lying on the ground. */
    private static void lumber(Shaper sh, Materials m, float[] t, float seed) {
        java.util.Random r = new java.util.Random((long) (seed * 613));
        Mat wood = tiled(m, "wood_rough", 1.5f);
        float[] c = luma(t) > 0.05f ? stain(t) : new float[]{0.55f, 0.42f, 0.3f};
        int n = 1 + r.nextInt(2);
        float y = 0;
        for (int i = 0; i < n; i++) {
            float z = -0.25f + i * 0.22f + (r.nextFloat() - 0.5f) * 0.06f;
            float th = 0.06f + r.nextFloat() * 0.04f, half = 0.36f + r.nextFloat() * 0.12f, w = 0.05f + r.nextFloat() * 0.03f;
            float k = 0.85f + r.nextFloat() * 0.25f;
            sh.color(c[0] * k, c[1] * k, c[2] * k);
            sh.box(wood, -half, half, y, y + th, z - w, z + w, Shaper.ALL & ~Shaper.BOTTOM, null);
            if (i == 1) y += 0.02f;
        }
    }

    /** Swivel office chair: five-point base, gas lift, padded seat and back. */
    private static void officeChair(Shaper sh, Materials m, float[] t) {
        Mat plastic = tiled(m, "plastic_black", 2f);
        sh.color(0.16f, 0.16f, 0.17f);
        for (int i = 0; i < 5; i++) {
            double a = Math.PI * 2 * i / 5;
            float x = (float) Math.cos(a) * 0.22f, z = (float) Math.sin(a) * 0.22f;
            sh.prism(plastic, x * 0.5f, z * 0.5f, 0.035f, 0.035f, 0.05f, 0.08f, 6, true, false);
            sh.prism(plastic, x, z, 0.03f, 0.03f, 0f, 0.06f, 8, true, false);    // casters
            sh.prism(plastic, x * 0.75f, z * 0.75f, 0.03f, 0.03f, 0.05f, 0.085f, 6, true, false);
        }
        sh.color(0.45f, 0.46f, 0.48f).prism(tiled(m, "metal_brushed", 2f), 0, 0, 0.025f, 0.025f, 0.08f, 0.42f, 8, false, false);
        float[] seat = luma(t) > 0.05f ? paint(t) : new float[]{0.22f, 0.22f, 0.24f};
        sh.color(seat).box(tiled(m, "fabric_grey", 2f), -0.23f, 0.23f, 0.42f, 0.5f, -0.22f, 0.22f, Shaper.ALL, null);
        sh.color(0.18f, 0.18f, 0.19f).box(plastic, -0.03f, 0.03f, 0.45f, 0.62f, -0.25f, -0.21f);
        sh.color(seat).box(tiled(m, "fabric_grey", 2f), -0.21f, 0.21f, 0.6f, 1.0f, -0.27f, -0.21f, Shaper.ALL, null);
    }

    /** Round pedestal dining table. */
    private static void roundTable(Shaper sh, Materials m, float[] t, float h) {
        Mat wood = tiled(m, woodFor(t), 1f);
        sh.color(stain(t));
        sh.prism(wood, 0, 0, 0.44f, 0.44f, h - 0.045f, h, 20, true, true);
        sh.prism(wood, 0, 0, 0.05f, 0.06f, 0.05f, h - 0.045f, 10, false, false);
        sh.prism(wood, 0, 0, 0.26f, 0.2f, 0f, 0.05f, 14, true, false);
    }

    /** A standing pipe with flanged joints. */
    private static void pipe(Shaper sh, Materials m, float[] t, float h) {
        Mat metal = tiled(m, "metal_galvanized", 1.5f);
        sh.color(0.62f, 0.63f, 0.64f).prism(metal, 0, 0, 0.075f, 0.075f, 0, h, 12, true, false);
        sh.color(0.5f, 0.5f, 0.52f);
        for (float y = 0.05f; y < h - 0.05f; y += 0.9f) sh.prism(metal, 0, 0, 0.095f, 0.095f, y, y + 0.06f, 12, true, true);
    }

    /**
     * Ceiling light at the top of the room ({@code ceiling} = height of the ceiling above the floor):
     * a glass bowl, or a fluorescent tube fitting.
     */
    private static void ceilingLight(Shaper sh, Materials m, boolean on, float ceiling, boolean tube, float[] light) {
        float top = ceiling - 0.02f;
        Mat metal = tiled(m, "metal_brushed", 2f);
        if (tube) {
            sh.color(0.85f, 0.85f, 0.86f).box(metal, -0.55f, 0.55f, top - 0.05f, top, -0.07f, 0.07f, Shaper.ALL, null);
            if (on) sh.light(GLOW);
            sh.color(0.96f, 0.97f, 1f).box(tiled(m, "glass_frosted", 2f), -0.5f, 0.5f, top - 0.08f, top - 0.05f, -0.05f, 0.05f, Shaper.ALL, null);
            if (on) bulb(sh, 0, top - 0.1f, 0, 3.5f, 0.85f, 0.9f, 1.0f);
        } else {
            sh.color(0.8f, 0.8f, 0.8f).prism(metal, 0, 0, 0.06f, 0.06f, top - 0.03f, top, 10, false, true);
            if (on) sh.light(GLOW);
            sh.color(0.95f, 0.93f, 0.88f).prism(tiled(m, "glass_frosted", 2f), 0, 0, 0.1f, 0.2f, top - 0.14f, top - 0.03f, 14, false, true);
            if (on) bulb(sh, 0, top - 0.16f, 0, 4f, 1.0f, 0.88f, 0.7f);
        }
        sh.light(light);
    }

    /** A window / wall air conditioner, its back against the tile's wall (local -z). */
    private static void wallAc(Shaper sh, Materials m) {
        Mat casing = tiled(m, "ac_casing", 2f);
        float y0 = 1.05f, y1 = 1.45f;
        sh.color(0.9f, 0.89f, 0.85f).box(casing, -0.3f, 0.3f, y0, y1, -0.5f, -0.05f, Shaper.ALL, null);
        sh.color(0.62f, 0.62f, 0.64f).box(tiled(m, "ac_grille", 4f), -0.27f, 0.27f, y0 + 0.04f, y1 - 0.04f, -0.05f, -0.045f, Shaper.FRONT, null);
        sh.color(0.4f, 0.4f, 0.42f).box(null, -0.2f, -0.14f, y0 - 0.08f, y0, -0.45f, -0.4f);
        sh.box(null, 0.14f, 0.2f, y0 - 0.08f, y0, -0.45f, -0.4f);
    }

    /** Plank shelves on a wall at the art's height (y0 is the shelf), with brackets. */
    private static void wallShelf(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, woodFor(t), 1.5f);
        sh.color(stain(t));
        float x0 = p.left() ? -0.5f : -0.46f, x1 = p.right() ? 0.5f : 0.46f;
        sh.box(wood, x0, x1, 0, 0.035f, -0.5f, -0.24f, Shaper.ALL, null);
        float[] c = stain(t);
        sh.color(c[0] * 0.7f, c[1] * 0.7f, c[2] * 0.7f);
        for (float x : new float[]{-0.32f, 0.32f}) sh.box(null, x - 0.015f, x + 0.015f, -0.14f, 0f, -0.5f, -0.3f);
    }

    /** Metal locker / steel cabinet in the sprite's paint colour. */
    private static void locker(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat metal = tiled(m, "metal_painted_grey", 1f);
        float[] c = luma(t) > 0.05f ? new float[]{Math.min(1, t[0] * 1.15f), Math.min(1, t[1] * 1.15f), Math.min(1, t[2] * 1.15f)} : new float[]{0.7f, 0.7f, 0.72f};
        float x0 = p.left() ? -0.5f : -0.45f, x1 = p.right() ? 0.5f : 0.45f;
        sh.color(c).box(metal, x0, x1, 0.02f, h, -0.42f, 0.25f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(c[0] * 0.75f, c[1] * 0.75f, c[2] * 0.75f);
        sh.box(null, -0.006f, 0.006f, 0.05f, h - 0.03f, 0.25f, 0.256f, Shaper.FRONT, null);          // door gap
        for (float x : new float[]{-0.24f, 0.24f}) {
            for (int i = 0; i < 4; i++) {                                                          // vents
                float y = h - 0.18f - i * 0.04f;
                sh.box(null, x - 0.08f, x + 0.08f, y, y + 0.015f, 0.25f, 0.256f, Shaper.FRONT, null);
            }
            sh.color(0.2f, 0.2f, 0.22f).box(null, x * 0.25f + (x > 0 ? 0.02f : -0.04f), x * 0.25f + (x > 0 ? 0.04f : -0.02f), h * 0.45f, h * 0.55f, 0.25f, 0.27f);
            sh.color(c[0] * 0.75f, c[1] * 0.75f, c[2] * 0.75f);
        }
        sh.color(0.15f, 0.15f, 0.16f).box(null, x0, x1, 0, 0.06f, -0.4f, 0.22f, Shaper.FRONT | Shaper.LEFT | Shaper.RIGHT, null);
    }

    /** Heights of the shelves in shop units; stock ({@link Kind#GOODS}) sits on the same levels. */
    private static final float[] SHOP_LEVELS = {0.12f, 0.52f, 0.92f, 1.32f, 1.72f};

    /** A shop gondola / wall unit: plinth, back panel, shelves sticking out to the front. */
    private static void shopShelf(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat panel = tiled(m, "plastic_white", 2f);
        float[] c = luma(t) > 0.35f ? new float[]{Math.min(1, t[0] * 1.1f), Math.min(1, t[1] * 1.1f), Math.min(1, t[2] * 1.1f)} : new float[]{0.86f, 0.84f, 0.78f};
        float x0 = p.left() ? -0.5f : -0.47f, x1 = p.right() ? 0.5f : 0.47f;
        sh.color(c);
        sh.box(panel, x0, x1, 0, h, -0.42f, -0.36f, Shaper.ALL & ~Shaper.BOTTOM, null);                 // back
        sh.color(c[0] * 0.85f, c[1] * 0.85f, c[2] * 0.85f).box(panel, x0, x1, 0, 0.1f, -0.36f, 0.3f);  // plinth
        sh.color(c);
        for (float y : SHOP_LEVELS) {
            if (y < 0.2f || y > h - 0.15f) continue;
            sh.box(panel, x0 + 0.01f, x1 - 0.01f, y - 0.025f, y, -0.36f, 0.26f, Shaper.ALL, null);
            sh.color(c[0] * 0.7f, c[1] * 0.7f, c[2] * 0.7f).box(null, x0 + 0.01f, x1 - 0.01f, y - 0.06f, y, 0.26f, 0.275f); // price rail
            sh.color(c);
        }
        if (!p.left()) sh.box(panel, x0, x0 + 0.03f, 0, h, -0.36f, 0.3f, Shaper.ALL & ~Shaper.BOTTOM, null);
        if (!p.right()) sh.box(panel, x1 - 0.03f, x1, 0, h, -0.36f, 0.3f, Shaper.ALL & ~Shaper.BOTTOM, null);
        if (h > 1.6f) sh.box(panel, x0, x1, h - 0.04f, h, -0.42f, 0.32f, Shaper.ALL, null);             // top
    }

    /** Shop stock: rows of boxes, cans and bottles on the shop shelf levels up to the art's height. */
    private static void goods(Shaper sh, Materials m, float h, float seed) {
        java.util.Random r = new java.util.Random((long) (seed * 101));
        float[][] cols = {{0.85f, 0.2f, 0.2f}, {0.95f, 0.75f, 0.15f}, {0.2f, 0.55f, 0.25f}, {0.2f, 0.35f, 0.75f}, {0.9f, 0.9f, 0.88f},
                {0.75f, 0.35f, 0.65f}, {0.95f, 0.5f, 0.15f}, {0.45f, 0.3f, 0.2f}};
        Mat card = tiled(m, "cardboard", 3f);
        boolean small = h < 0.45f;                       // a few items on a counter or shelf
        for (float lv : small ? new float[]{0f} : SHOP_LEVELS) {
            if (!small && lv > h - 0.1f) break;
            float x = -0.42f;
            while (x < 0.4f) {
                float w = 0.05f + r.nextFloat() * 0.07f, ih = 0.1f + r.nextFloat() * 0.18f, d = 0.06f + r.nextFloat() * 0.07f;
                if (small && r.nextFloat() < 0.4f) { x += w * 2 + 0.05f; continue; }
                sh.color(cols[r.nextInt(cols.length)]);
                if (r.nextFloat() < 0.35f) sh.prism(null, x + w, 0.1f, w * 0.8f, w * 0.8f, lv, lv + ih, 8, true, false);   // can / bottle
                else sh.box(r.nextFloat() < 0.5f ? card : null, x, x + w * 2, lv, lv + ih, 0.1f - d, 0.1f + d, Shaper.ALL & ~Shaper.BOTTOM, null);
                x += w * 2 + 0.012f;
            }
        }
    }

    /** Black steel shelving: four posts and grey shelves. */
    private static void metalShelf(Shaper sh, Piece p, Materials m, float h) {
        Mat steel = tiled(m, "metal_painted_grey", 2f);
        float x0 = p.left() ? -0.5f : -0.45f, x1 = p.right() ? 0.5f : 0.45f;
        sh.color(0.12f, 0.12f, 0.13f);
        for (float x : new float[]{x0 + 0.02f, x1 - 0.02f}) {
            if (x < 0 ? p.left() : p.right()) continue;
            for (float z : new float[]{-0.38f, 0.28f}) sh.box(steel, x - 0.02f, x + 0.02f, 0, h, z - 0.02f, z + 0.02f);
        }
        for (int i = 0; i < 4; i++) {
            float y = 0.08f + i * (h - 0.12f) / 3f;
            sh.color(0.5f, 0.51f, 0.53f).box(steel, x0, x1, y - 0.025f, y, -0.4f, 0.3f, Shaper.ALL, null);
        }
    }

    /** Railway track: wooden sleepers across the tile and (when {@code rail}) a steel rail along it. */
    private static void rails(Shaper sh, Piece p, Materials m, boolean rail) {
        sh.place(p.cx(), p.y0(), p.cz(), 0f);            // tracks follow the art, not a facing
        Mat wood = tiled(m, "wood_weathered", 1.5f);
        for (float z : new float[]{-0.25f, 0.25f}) sh.color(0.32f, 0.24f, 0.18f).box(wood, -0.5f, 0.5f, 0, 0.08f, z - 0.11f, z + 0.11f);
        if (rail) {
            Mat steel = tiled(m, "metal_brushed", 2f);
            sh.color(0.45f, 0.43f, 0.42f).box(steel, -0.04f, 0.04f, 0.08f, 0.1f, -0.5f, 0.5f, Shaper.ALL & ~Shaper.BOTTOM, null);
            sh.color(0.52f, 0.5f, 0.48f).box(steel, -0.015f, 0.015f, 0.1f, 0.2f, -0.5f, 0.5f, Shaper.ALL & ~Shaper.BOTTOM, null);
            sh.color(0.62f, 0.6f, 0.58f).box(steel, -0.035f, 0.035f, 0.2f, 0.24f, -0.5f, 0.5f, Shaper.ALL & ~Shaper.BOTTOM, null);
        }
    }

    /** A concrete jersey barrier along local x (joined tiles make one run). */
    private static void barrier(Shaper sh, Piece p, Materials m) {
        Mat conc = tiled(m, "concrete_rough", 1.5f);
        float x0 = p.left() ? -0.5f : -0.47f, x1 = p.right() ? 0.5f : 0.47f;
        sh.color(0.72f, 0.71f, 0.68f);
        sh.box(conc, x0, x1, 0, 0.18f, -0.3f, 0.3f);
        sh.quad(conc, x0, 0.18f, 0.3f, x1, 0.18f, 0.3f, x1, 0.32f, 0.12f, x0, 0.32f, 0.12f);
        sh.quad(conc, x1, 0.18f, -0.3f, x0, 0.18f, -0.3f, x0, 0.32f, -0.12f, x1, 0.32f, -0.12f);
        sh.box(conc, x0, x1, 0.32f, 0.8f, -0.1f, 0.1f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.quad(conc, x0, 0.32f, 0.12f, x1, 0.32f, 0.12f, x1, 0.32f, 0.1f, x0, 0.32f, 0.1f);
        if (!p.left()) sh.quad(conc, x0, 0, -0.3f, x0, 0, 0.3f, x0, 0.18f, 0.3f, x0, 0.18f, -0.3f);
        if (!p.right()) sh.quad(conc, x1, 0, 0.3f, x1, 0, -0.3f, x1, 0.18f, -0.3f, x1, 0.18f, 0.3f);
    }

    /** Two payphones on posts, blue hoods, silver phones facing local +z. */
    private static void payphone(Shaper sh, Materials m) {
        Mat steel = tiled(m, "metal_brushed", 2f), paint = tiled(m, "metal_painted_grey", 1f);
        for (float x : new float[]{-0.22f, 0.22f}) {
            sh.color(0.62f, 0.63f, 0.66f).box(steel, x - 0.05f, x + 0.05f, 0, 1.1f, -0.15f, -0.05f);              // post
            sh.color(0.66f, 0.68f, 0.72f).box(paint, x - 0.2f, x + 0.2f, 1.05f, 1.95f, -0.2f, 0.18f);               // hood
            sh.color(0.15f, 0.25f, 0.6f).box(paint, x - 0.205f, x - 0.17f, 1.08f, 1.92f, -0.18f, 0.2f);              // blue sides
            sh.box(paint, x + 0.17f, x + 0.205f, 1.08f, 1.92f, -0.18f, 0.2f);
            sh.color(0.8f, 0.8f, 0.82f).box(steel, x - 0.1f, x + 0.1f, 1.25f, 1.7f, 0.04f, 0.1f, Shaper.ALL, null); // phone
            sh.color(0.12f, 0.12f, 0.13f).box(null, x - 0.13f, x - 0.09f, 1.35f, 1.62f, 0.08f, 0.13f);             // handset
            sh.color(0.3f, 0.3f, 0.32f).box(null, x - 0.05f, x + 0.07f, 1.42f, 1.6f, 0.1f, 0.105f, Shaper.FRONT, null); // keypad
        }
    }

    private static final float LEVEL = 2.44949f, WIRE_Y = 1.6f;

    /**
     * A wooden utility pole through one level, as the game builds it: the bare pole on the ground
     * level, and ({@code top}) the piece on the level above with the crossarm and insulators.
     */
    private static void utilityPole(Shaper sh, Piece p, Materials m, boolean top) {
        sh.place(p.cx(), p.y0(), p.cz(), 0f);
        Mat wood = tiled(m, "wood_rough", 1.2f);
        sh.color(0.45f, 0.34f, 0.24f);
        sh.prism(wood, 0, 0, 0.1f, 0.095f, 0, top ? WIRE_Y + 0.25f : LEVEL, 10, top, false);
        if (!top) return;
        // crossarm across the line (the wires run along local z), braces and three insulators
        sh.color(0.42f, 0.32f, 0.22f).box(wood, -0.62f, 0.62f, WIRE_Y - 0.16f, WIRE_Y - 0.06f, -0.05f, 0.05f, Shaper.ALL, null);
        sh.box(wood, -0.32f, -0.28f, WIRE_Y - 0.5f, WIRE_Y - 0.16f, -0.02f, 0.02f);
        sh.box(wood, 0.28f, 0.32f, WIRE_Y - 0.5f, WIRE_Y - 0.16f, -0.02f, 0.02f);
        sh.color(0.88f, 0.88f, 0.84f);
        for (float x : new float[]{-0.5f, 0f, 0.5f}) sh.prism(null, x, 0, 0.035f, 0.025f, WIRE_Y - 0.06f, WIRE_Y + 0.02f, 6, true, false);
    }

    /** Wires crossing the tile in the air at the insulators' height, along local z. */
    private static void wires(Shaper sh, Piece p, Materials m, int count) {
        sh.place(p.cx(), p.y0(), p.cz(), 0f);
        sh.color(0.07f, 0.07f, 0.08f);
        float[] xs = count == 2 ? new float[]{-0.5f, 0f} : new float[]{0.5f};
        for (float x : xs) sh.box(null, x - 0.012f, x + 0.012f, WIRE_Y + 0.02f, WIRE_Y + 0.045f, -0.5f, 0.5f, Shaper.ALL, null);
    }

    /** A tyre lying flat. */
    private static void tyre(Shaper sh, Materials m) {
        Mat rubber = tiled(m, "plastic_black", 3f);
        sh.color(0.24f, 0.24f, 0.25f).prism(rubber, 0, 0, 0.33f, 0.33f, 0, 0.21f, 18, false, false);
        sh.color(0.09f, 0.09f, 0.09f).prism(rubber, 0, 0, 0.19f, 0.19f, 0, 0.2f, 14, false, false);
        // tread ring on top with the hole
        for (int i = 0; i < 18; i++) {
            double a0 = Math.PI * 2 * i / 18, a1 = Math.PI * 2 * (i + 1) / 18;
            sh.color(0.3f, 0.3f, 0.31f).quad(rubber,
                    (float) Math.cos(a0) * 0.19f, 0.21f, (float) Math.sin(a0) * 0.19f,
                    (float) Math.cos(a0) * 0.33f, 0.21f, (float) Math.sin(a0) * 0.33f,
                    (float) Math.cos(a1) * 0.33f, 0.21f, (float) Math.sin(a1) * 0.33f,
                    (float) Math.cos(a1) * 0.19f, 0.21f, (float) Math.sin(a1) * 0.19f);
        }
        sh.color(0.05f, 0.05f, 0.05f).prism(rubber, 0, 0, 0.19f, 0.19f, 0.01f, 0.02f, 14, true, false);
    }

    /** A wooden feed / water trough on short legs; joined tiles make one long trough. */
    private static void trough(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_weathered", 1.2f);
        float[] c = luma(t) > 0.05f ? stain(t) : new float[]{0.45f, 0.33f, 0.24f};
        float x0 = p.left() ? -0.5f : -0.44f, x1 = p.right() ? 0.5f : 0.44f;
        float yb = 0.18f, yt = 0.5f;
        sh.color(c);
        sh.box(wood, x0, x1, yb, yb + 0.04f, -0.24f, 0.24f, Shaper.ALL, null);          // floor
        sh.box(wood, x0, x1, yb, yt, -0.27f, -0.23f, Shaper.ALL, null);                  // sides
        sh.box(wood, x0, x1, yb, yt, 0.23f, 0.27f, Shaper.ALL, null);
        if (!p.left()) sh.box(wood, x0, x0 + 0.04f, yb, yt, -0.23f, 0.23f, Shaper.ALL, null);
        if (!p.right()) sh.box(wood, x1 - 0.04f, x1, yb, yt, -0.23f, 0.23f, Shaper.ALL, null);
        sh.color(0.32f, 0.42f, 0.4f).box(tiled(m, "rain_water", 1f), x0 + 0.02f, x1 - 0.02f, yt - 0.12f, yt - 0.11f, -0.22f, 0.22f, Shaper.TOP, null);
        sh.color(c[0] * 0.8f, c[1] * 0.8f, c[2] * 0.8f);
        for (float x : new float[]{-0.36f, 0.36f}) {
            if (x < 0 ? p.left() : p.right()) continue;
            sh.box(wood, x - 0.04f, x + 0.04f, 0, yb, -0.3f, -0.22f);
            sh.box(wood, x - 0.04f, x + 0.04f, 0, yb, 0.22f, 0.3f);
        }
    }

    /** A wooden outhouse: plank walls, a door with a vent, a sloping tin roof. */
    private static void outhouse(Shaper sh, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_weathered", 1f);
        float wallH = 2.0f, backH = 2.05f, frontH = 2.3f;
        sh.color(0.6f, 0.55f, 0.48f);
        sh.box(wood, -0.45f, 0.45f, 0, backH, -0.45f, -0.4f);                // back
        sh.box(wood, -0.45f, -0.4f, 0, wallH, -0.4f, 0.45f);                 // sides
        sh.box(wood, 0.4f, 0.45f, 0, wallH, -0.4f, 0.45f);
        sh.box(wood, -0.4f, -0.3f, 0, frontH, 0.4f, 0.45f);                  // front frame
        sh.box(wood, 0.3f, 0.4f, 0, frontH, 0.4f, 0.45f);
        sh.box(wood, -0.3f, 0.3f, 1.9f, frontH, 0.4f, 0.45f);
        sh.color(0.5f, 0.44f, 0.36f).box(wood, -0.3f, 0.3f, 0.02f, 1.9f, 0.43f, 0.46f, Shaper.ALL, null);   // door
        sh.color(0.12f, 0.1f, 0.08f).box(null, -0.05f, 0.05f, 1.6f, 1.7f, 0.46f, 0.462f, Shaper.FRONT, null); // vent hole
        sh.color(0.3f, 0.3f, 0.3f).box(null, 0.2f, 0.24f, 0.95f, 1.0f, 0.46f, 0.49f);                         // latch
        // sloping roof, higher at the front
        Mat tin = tiled(m, "metal_painted_grey", 1f);
        sh.color(0.55f, 0.18f, 0.16f);
        sh.quad(tin, -0.55f, backH + 0.05f, -0.55f, -0.55f, frontH + 0.05f, 0.58f, 0.55f, frontH + 0.05f, 0.58f, 0.55f, backH + 0.05f, -0.55f);
        sh.quad(tin, 0.55f, backH + 0.02f, -0.55f, 0.55f, frontH + 0.02f, 0.58f, -0.55f, frontH + 0.02f, 0.58f, -0.55f, backH + 0.02f, -0.55f);
        // the triangles above the side walls
        sh.color(0.6f, 0.55f, 0.48f);
        sh.quad(wood, -0.45f, wallH, -0.45f, -0.45f, wallH, 0.45f, -0.45f, frontH, 0.45f, -0.45f, backH, -0.45f);
        sh.quad(wood, 0.45f, backH, -0.45f, 0.45f, frontH, 0.45f, 0.45f, wallH, 0.45f, 0.45f, wallH, -0.45f);
    }

    /** A rectangular hay bale with two twine bands. */
    private static void hayBale(Shaper sh, Materials m) {
        Mat straw = tiled(m, "concrete_rough", 2.5f);
        sh.color(1.0f, 0.86f, 0.52f).box(straw, -0.45f, 0.45f, 0, 0.42f, -0.24f, 0.24f);
        sh.color(0.3f, 0.22f, 0.12f);
        for (float x : new float[]{-0.2f, 0.2f}) sh.box(null, x - 0.012f, x + 0.012f, 0, 0.425f, -0.245f, 0.245f, Shaper.ALL & ~Shaper.BOTTOM, null);
    }

    /** A stack or two of books (on a shelf, table or the floor). */
    private static void books(Shaper sh, Materials m, float[] t, float seed) {
        java.util.Random r = new java.util.Random((long) (seed * 431));
        Mat paper = tiled(m, "plastic_white", 4f);
        float[][] covers = {{0.55f, 0.12f, 0.1f}, {0.12f, 0.25f, 0.5f}, {0.16f, 0.38f, 0.2f}, {0.6f, 0.45f, 0.2f}, {0.35f, 0.2f, 0.4f}, {0.2f, 0.2f, 0.2f}};
        int stacks = 1 + r.nextInt(2);
        for (int s = 0; s < stacks; s++) {
            float cx = stacks == 1 ? 0 : (s == 0 ? -0.16f : 0.16f), cz = (r.nextFloat() - 0.5f) * 0.2f;
            float y = 0;
            int n = 2 + r.nextInt(4);
            for (int i = 0; i < n; i++) {
                float w = 0.1f + r.nextFloat() * 0.05f, d = 0.13f + r.nextFloat() * 0.05f, th = 0.025f + r.nextFloat() * 0.025f;
                float ox = (r.nextFloat() - 0.5f) * 0.03f;
                sh.color(covers[r.nextInt(covers.length)]).box(null, cx + ox - w, cx + ox + w, y, y + th, cz - d, cz + d, Shaper.ALL & ~Shaper.BOTTOM, null);
                sh.color(0.92f, 0.9f, 0.84f).box(paper, cx + ox + w, cx + ox + w + 0.002f, y + 0.004f, y + th - 0.004f, cz - d + 0.01f, cz + d - 0.01f, Shaper.RIGHT, null);
                y += th;
            }
        }
    }

    /** Fallen branches (or, {@code cables}, loose black cables) lying on the ground. */
    private static void branches(Shaper sh, Piece p, Materials m, boolean cables) {
        java.util.Random r = new java.util.Random((long) ((p.cx() * 31 + p.cz() * 17) * 997));
        Mat mat = cables ? tiled(m, "plastic_black", 4f) : tiled(m, "wood_rough", 3f);
        int n = cables ? 2 : 2 + r.nextInt(3);
        for (int i = 0; i < n; i++) {
            float yaw = r.nextFloat() * (float) Math.PI;
            float ox = (r.nextFloat() - 0.5f) * 0.4f, oz = (r.nextFloat() - 0.5f) * 0.4f;
            sh.place(p.cx() + ox, p.y0(), p.cz() + oz, yaw);
            float len = cables ? 0.45f : 0.2f + r.nextFloat() * 0.25f, rad = cables ? 0.02f : 0.018f + r.nextFloat() * 0.022f;
            if (cables) sh.color(0.08f, 0.08f, 0.09f);
            else { float k = 0.8f + r.nextFloat() * 0.3f; sh.color(0.42f * k, 0.32f * k, 0.22f * k); }
            sh.box(mat, -len, len, 0, rad * 2, -rad, rad, Shaper.ALL & ~Shaper.BOTTOM, null);
            if (!cables && r.nextBoolean()) {
                // a side twig
                sh.place(p.cx() + ox, p.y0(), p.cz() + oz, yaw + 0.6f);
                sh.box(mat, 0, len * 0.6f, 0, rad * 1.4f, -rad * 0.6f, rad * 0.6f, Shaper.ALL & ~Shaper.BOTTOM, null);
            }
        }
        sh.place(p.cx(), p.y0(), p.cz(), p.yaw());
    }

    private static void waterDispenser(Shaper sh, Materials m) {
        Mat pl = tiled(m, "plastic_white", 3f);
        sh.color(0.92f, 0.92f, 0.92f).box(pl, -0.17f, 0.17f, 0, 0.95f, -0.17f, 0.17f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(0.3f, 0.3f, 0.3f).box(null, -0.1f, 0.1f, 0.5f, 0.7f, 0.17f, 0.175f, Shaper.FRONT, null);
        sh.color(0.75f, 0.1f, 0.1f).prism(null, -0.05f, 0.18f, 0.015f, 0.015f, 0.68f, 0.72f, 6, true, false);
        sh.color(0.1f, 0.3f, 0.8f).prism(null, 0.05f, 0.18f, 0.015f, 0.015f, 0.68f, 0.72f, 6, true, false);
        sh.color(0.55f, 0.75f, 0.95f).prism(tiled(m, "glass_frosted", 2f), 0, 0, 0.14f, 0.14f, 0.95f, 1.4f, 12, true, false);
    }

    /** A playground slide: ladder at the back, platform, chute down to the front. */
    private static void slide(Shaper sh, Piece p, Materials m, float[] t) {
        Mat metal = tiled(m, "metal_painted_grey", 2f);
        float[] c = luma(t) > 0.05f ? paint(t) : new float[]{0.9f, 0.6f, 0.1f};
        sh.color(0.7f, 0.7f, 0.72f);
        legs(sh, metal, -0.22f, -0.45f, 0.025f, 1.3f);
        legs(sh, metal, 0.22f, -0.45f, 0.025f, 1.3f);
        for (int i = 0; i < 5; i++) sh.box(metal, -0.22f, 0.22f, 0.25f + i * 0.22f, 0.27f + i * 0.22f, -0.47f, -0.43f, Shaper.ALL, null);
        sh.color(c).box(metal, -0.25f, 0.25f, 1.2f, 1.25f, -0.45f, -0.2f, Shaper.ALL, null);
        sh.quad(metal, -0.2f, 1.22f, -0.2f, 0.2f, 1.22f, -0.2f, 0.2f, 0.05f, 0.5f, -0.2f, 0.05f, 0.5f);
        sh.quad(metal, -0.22f, 1.32f, -0.2f, -0.22f, 1.22f, -0.2f, -0.22f, 0.05f, 0.5f, -0.22f, 0.15f, 0.5f);
        sh.quad(metal, 0.22f, 1.22f, -0.2f, 0.22f, 1.32f, -0.2f, 0.22f, 0.15f, 0.5f, 0.22f, 0.05f, 0.5f);
    }

    /** A rooftop TV aerial: tall mast, a boom with rods across it. */
    private static void antenna(Shaper sh, Materials m) {
        Mat metal = tiled(m, "metal_galvanized", 2f);
        sh.color(0.75f, 0.76f, 0.78f);
        sh.prism(metal, 0, 0, 0.025f, 0.02f, 0, 3.2f, 6, true, false);
        sh.box(metal, -0.015f, 0.015f, 3.0f, 3.03f, -0.7f, 0.7f, Shaper.ALL, null);
        for (int i = 0; i < 7; i++) {
            float z = -0.6f + i * 0.2f, w = 0.45f - i * 0.04f;
            sh.box(metal, -w, w, 3.0f, 3.015f, z - 0.008f, z + 0.008f, Shaper.ALL, null);
        }
        sh.box(metal, -0.3f, 0.3f, 2.6f, 2.615f, -0.008f, 0.008f, Shaper.ALL, null);
    }

    /** A patio parasol: pole, eight-panel canopy in the sprite's colour, a finial on top. */
    private static void parasol(Shaper sh, Materials m, float[] t) {
        float[] c = luma(t) > 0.05f ? paint(t) : new float[]{0.95f, 0.45f, 0.25f};
        Mat cloth = tiled(m, "fabric_beige", 2f);
        sh.color(0.85f, 0.85f, 0.85f).prism(tiled(m, "metal_brushed", 3f), 0, 0, 0.025f, 0.025f, 0, 2.35f, 6, true, false);
        sh.color(c).prism(cloth, 0, 0, 1.15f, 0.06f, 1.9f, 2.32f, 8, true, true);
        sh.color(c[0] * 0.8f, c[1] * 0.8f, c[2] * 0.8f).prism(cloth, 0, 0, 1.15f, 1.15f, 1.84f, 1.9f, 8, false, false);
        sh.color(0.85f, 0.85f, 0.85f).prism(null, 0, 0, 0.04f, 0.0f, 2.32f, 2.42f, 6, false, true);
    }

    /** A clothesline post: a T with three line hooks; the lines are drawn between posts. */
    private static void clothesPost(Shaper sh, Materials m, boolean alongX) {
        Mat metal = tiled(m, "metal_galvanized", 2f);
        sh.color(0.7f, 0.71f, 0.72f);
        sh.box(metal, -0.03f, 0.03f, 0, 1.9f, -0.03f, 0.03f, Shaper.SIDES | Shaper.TOP, null);
        if (alongX) sh.box(metal, -0.02f, 0.02f, 1.82f, 1.87f, -0.45f, 0.45f, Shaper.ALL, null);
        else sh.box(metal, -0.45f, 0.45f, 1.82f, 1.87f, -0.02f, 0.02f, Shaper.ALL, null);
    }

    // ------------------------------------------------------------------ electronics, lights, machines

    private static void tv(Shaper sh, Materials m, float h) {
        // Knox County is 1993: every set is a CRT, a bezelled front and a deep tapered back
        Mat black = tiled(m, "plastic_black", 1f);
        float th = clamp(h, 0.36f, 0.75f), w = th * 0.68f;
        sh.color(0.17f, 0.17f, 0.18f);
        sh.box(black, -w, w, 0, th, -0.02f, 0.24f, Shaper.ALL & ~Shaper.BOTTOM, null);                 // front shell
        sh.color(0.14f, 0.14f, 0.15f);
        sh.box(black, -w * 0.72f, w * 0.72f, th * 0.08f, th * 0.86f, -0.3f, -0.02f, Shaper.ALL & ~Shaper.BOTTOM, null); // tube housing
        sh.box(black, -w * 0.45f, w * 0.45f, th * 0.2f, th * 0.7f, -0.38f, -0.3f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(WHITE).box(black, -w * 0.82f, w * 0.5f, th * 0.12f, th * 0.9f, 0.24f, 0.252f, Shaper.FRONT, pic(m, "tv_screen"));
        sh.color(0.32f, 0.32f, 0.34f);
        for (int i = 0; i < 3; i++) {
            float y = th * (0.7f - i * 0.17f);
            sh.box(null, w * 0.62f, w * 0.8f, y - 0.025f, y + 0.025f, 0.24f, 0.258f);              // knobs
        }
    }

    private static final float[] GLOW = {2.2f, 2.0f, 1.6f};

    /** Receives the bulb of every lit lamp built (world position, reach, linear colour). */
    public interface LampSink { void lamp(float x, float y, float z, float radius, float r, float g, float b); }

    /** Set by the scanner while it builds the world (main thread); null = nobody listening. */
    public static LampSink lamps;

    private static void bulb(Shaper sh, float lx, float ly, float lz, float radius, float r, float g, float b) {
        LampSink k = lamps;
        if (k != null) k.lamp(sh.worldX(lx, lz), sh.baseY() + ly, sh.worldZ(lx, lz), radius, r, g, b);
    }

    private static void lamp(Shaper sh, Materials m, float[] t, boolean on, float h, float[] light) {
        Mat metal = tiled(m, "metal_brushed", 2f);
        boolean floor = h > 1.1f;
        float top = floor ? clamp(h, 1.3f, 1.8f) : clamp(h, 0.35f, 0.75f);
        float shadeH = floor ? 0.32f : 0.2f, rb = floor ? 0.2f : 0.15f, rt = floor ? 0.12f : 0.09f;
        sh.color(0.3f, 0.29f, 0.28f);
        sh.prism(metal, 0, 0, floor ? 0.16f : 0.08f, floor ? 0.14f : 0.07f, 0, 0.03f, 12, true, false);
        sh.prism(metal, 0, 0, 0.015f, 0.015f, 0.03f, top - shadeH * 0.6f, 6, false, false);
        if (on) {
            sh.light(GLOW);
            bulb(sh, 0, top - shadeH * 0.45f, 0, floor ? 5.5f : 4.5f, 1.05f, 0.82f, 0.56f);
        }
        sh.color(paint(t)).prism(tiled(m, "fabric_beige", 3f), 0, 0, rb, rt, top - shadeH, top, 14, false, false);
        sh.light(light);
    }

    private static void streetLight(Shaper sh, Materials m, boolean on, float h, float[] light) {
        Mat pole = tiled(m, "metal_painted_grey", 1f);
        sh.color(0.42f, 0.43f, 0.44f);
        sh.prism(pole, 0, 0, 0.11f, 0.11f, 0, 0.3f, 10, true, false);
        sh.prism(pole, 0, 0, 0.065f, 0.045f, 0.3f, h, 10, true, false);
        // arm toward the front (the road) and the lamp head
        sh.box(pole, -0.035f, 0.035f, h - 0.08f, h - 0.02f, -0.03f, 1.0f);
        sh.box(pole, -0.12f, 0.12f, h - 0.14f, h - 0.02f, 0.8f, 1.3f, Shaper.ALL & ~Shaper.BOTTOM, null);
        if (on) {
            sh.light(GLOW);
            bulb(sh, 0, h - 0.3f, 1.05f, 11f, 1.25f, 1.0f, 0.68f);
        }
        sh.color(on ? new float[]{1f, 0.95f, 0.8f} : new float[]{0.6f, 0.6f, 0.58f})
                .box(tiled(m, "glass_frosted", 2f), -0.1f, 0.1f, h - 0.16f, h - 0.14f, 0.82f, 1.28f, Shaper.BOTTOM | Shaper.SIDES, null);
        sh.light(light);
    }

    private static void vending(Shaper sh, Materials m, float[] t, boolean on, float h, float[] light) {
        sh.color(paint(t)).box(tiled(m, "metal_painted_grey", 1f), -0.45f, 0.45f, 0, h, -0.42f, 0.38f);
        if (on) {
            sh.light(1.5f, 1.5f, 1.5f);
            bulb(sh, 0, h * 0.55f, 0.75f, 2.8f, 0.5f, 0.65f, 0.85f);
        }
        sh.color(0.85f, 0.9f, 0.95f).box(tiled(m, "glass_frosted", 1f), -0.4f, 0.12f, 0.45f, h - 0.12f, 0.38f, 0.395f, Shaper.FRONT, pic(m, "glass_frosted"));
        sh.light(light);
        sh.color(0.15f, 0.15f, 0.16f).box(tiled(m, "plastic_black", 1f), 0.17f, 0.4f, 0.6f, h - 0.3f, 0.38f, 0.395f, Shaper.FRONT, null);
    }

    // ------------------------------------------------------------------ small things

    private static void cone(Shaper sh, Materials m, float h) {
        Mat plastic = tiled(m, "plastic_white", 2f);
        sh.color(0.95f, 0.38f, 0.06f).box(plastic, -0.2f, 0.2f, 0, 0.03f, -0.2f, 0.2f, Shaper.ALL, null);
        float t1 = h * 0.45f, t2 = h * 0.62f, r0 = 0.15f, r1 = 0.025f;
        float ra = r0 + (r1 - r0) * (t1 / h), rb = r0 + (r1 - r0) * (t2 / h);
        sh.prism(plastic, 0, 0, r0, ra, 0.03f, t1, 14, false, false);
        sh.color(0.95f, 0.95f, 0.95f).prism(plastic, 0, 0, ra, rb, t1, t2, 14, false, false);
        sh.color(0.95f, 0.38f, 0.06f).prism(plastic, 0, 0, rb, r1, t2, h, 14, true, false);
    }

    private static void toaster(Shaper sh, Materials m, float[] t) {
        Mat steel = tiled(m, "metal_brushed", 3f);
        sh.color(paint(t)).box(steel, -0.14f, 0.14f, 0, 0.19f, -0.09f, 0.09f);
        sh.color(0.08f, 0.08f, 0.08f);
        sh.box(null, -0.1f, 0.1f, 0.19f, 0.192f, -0.045f, -0.02f, Shaper.TOP, null);
        sh.box(null, -0.1f, 0.1f, 0.19f, 0.192f, 0.02f, 0.045f, Shaper.TOP, null);
        sh.color(0.2f, 0.2f, 0.2f).box(tiled(m, "plastic_black", 2f), 0.1f, 0.13f, 0.1f, 0.13f, 0.09f, 0.11f);
    }

    private static void coffeeMaker(Shaper sh, Materials m, float[] t) {
        Mat black = tiled(m, "plastic_black", 2f);
        sh.color(0.15f, 0.15f, 0.16f).box(black, -0.12f, 0.12f, 0, 0.03f, -0.13f, 0.12f);
        sh.box(black, -0.12f, 0.12f, 0.03f, 0.36f, -0.13f, -0.04f);
        sh.box(black, -0.12f, 0.12f, 0.28f, 0.36f, -0.04f, 0.1f);
        sh.color(0.55f, 0.6f, 0.65f).prism(tiled(m, "glass_frosted", 2f), 0, 0.03f, 0.08f, 0.07f, 0.03f, 0.17f, 10, true, false);
        sh.color(0.25f, 0.13f, 0.05f).prism(null, 0, 0.03f, 0.07f, 0.07f, 0.03f, 0.1f, 10, true, false);
    }

    private static void radio(Shaper sh, Materials m, float[] t) {
        sh.color(paint(t)).box(tiled(m, "plastic_black", 2f), -0.17f, 0.17f, 0, 0.16f, -0.06f, 0.06f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(0.55f, 0.56f, 0.58f).box(tiled(m, "vent_louver", 6f), -0.15f, -0.01f, 0.025f, 0.135f, 0.06f, 0.065f, Shaper.FRONT, null);
        sh.color(0.85f, 0.85f, 0.8f).box(null, 0.02f, 0.14f, 0.09f, 0.125f, 0.06f, 0.064f, Shaper.FRONT, null);
        sh.color(0.6f, 0.6f, 0.62f).prism(tiled(m, "metal_brushed", 2f), 0.14f, -0.03f, 0.005f, 0.005f, 0.16f, 0.42f, 5, true, false);
    }

    private static void phone(Shaper sh, Materials m, float[] t) {
        Mat pl = tiled(m, "plastic_black", 3f);
        float[] c = luma(t) > 0.5f ? new float[]{0.85f, 0.83f, 0.78f} : new float[]{0.12f, 0.12f, 0.13f};
        sh.color(c).box(pl, -0.1f, 0.1f, 0, 0.05f, -0.09f, 0.08f);
        sh.box(pl, -0.08f, 0.08f, 0.05f, 0.07f, -0.08f, 0.02f);
        // handset resting across the top
        sh.box(pl, -0.12f, 0.12f, 0.07f, 0.095f, -0.07f, -0.03f);
        sh.box(pl, -0.12f, -0.07f, 0.06f, 0.1f, -0.08f, -0.02f);
        sh.box(pl, 0.07f, 0.12f, 0.06f, 0.1f, -0.08f, -0.02f);
        sh.color(0.8f, 0.8f, 0.8f).box(null, -0.06f, 0.06f, 0.05f, 0.052f, 0.0f, 0.07f, Shaper.TOP, null);
    }

    private static void computer(Shaper sh, Materials m, float[] t) {
        Mat pl = tiled(m, luma(t) > 0.45f ? "plastic_white" : "plastic_black", 2f);
        float[] c = luma(t) > 0.45f ? new float[]{0.86f, 0.84f, 0.78f} : new float[]{0.16f, 0.16f, 0.17f};
        // monitor on a foot, keyboard in front
        sh.color(c).box(pl, -0.06f, 0.06f, 0, 0.02f, -0.12f, 0.0f);
        sh.box(pl, -0.02f, 0.02f, 0.02f, 0.12f, -0.08f, -0.05f);
        sh.box(pl, -0.22f, 0.22f, 0.1f, 0.42f, -0.12f, -0.02f, Shaper.ALL, null);
        sh.color(1, 1, 1).box(pl, -0.19f, 0.19f, 0.13f, 0.39f, -0.02f, -0.015f, Shaper.FRONT, pic(m, "tv_screen"));
        sh.color(c).box(pl, -0.18f, 0.18f, 0, 0.02f, 0.06f, 0.18f);
    }

    private static void cashRegister(Shaper sh, Materials m, float[] t) {
        Mat pl = tiled(m, "plastic_black", 2f);
        sh.color(0.2f, 0.2f, 0.21f).box(pl, -0.2f, 0.2f, 0, 0.1f, -0.2f, 0.18f);
        sh.color(0.75f, 0.74f, 0.7f).box(tiled(m, "plastic_white", 2f), -0.18f, 0.18f, 0.1f, 0.16f, -0.05f, 0.16f);
        sh.color(0.2f, 0.2f, 0.21f).box(pl, -0.12f, 0.12f, 0.1f, 0.32f, -0.2f, -0.1f);
        sh.color(0.2f, 0.6f, 0.3f).box(null, -0.09f, 0.09f, 0.26f, 0.3f, -0.1f, -0.097f, Shaper.FRONT, null);
    }

    // ------------------------------------------------------------------ street furniture

    private static void mailbox(Shaper sh, Materials m, float[] t) {
        Mat post = tiled(m, "wood_weathered", 1.5f);
        sh.color(0.7f, 0.66f, 0.6f).box(post, -0.04f, 0.04f, 0, 1.0f, -0.04f, 0.04f);
        Mat box = tiled(m, "metal_galvanized", 2f);
        sh.color(paint(t));
        sh.box(box, -0.1f, 0.1f, 1.0f, 1.15f, -0.25f, 0.25f, Shaper.ALL, null);
        // rounded top approximated by a half prism along the box
        for (int i = 0; i < 6; i++) {
            double a0 = Math.PI * i / 6, a1 = Math.PI * (i + 1) / 6;
            float x0 = (float) Math.cos(a0) * 0.1f, y0 = (float) Math.sin(a0) * 0.1f, x1 = (float) Math.cos(a1) * 0.1f, y1 = (float) Math.sin(a1) * 0.1f;
            sh.box(box, Math.min(x0, x1), Math.max(x0, x1), 1.15f, 1.15f + Math.max(y0, y1), -0.25f, 0.25f, Shaper.TOP | Shaper.FRONT | Shaper.BACK, null);
        }
        // the red flag
        sh.color(0.8f, 0.1f, 0.08f).box(tiled(m, "metal_painted_grey", 2f), 0.1f, 0.115f, 1.08f, 1.3f, -0.1f, -0.06f);
    }

    private static void postbox(Shaper sh, Materials m, float h) {
        Mat blue = tiled(m, "mailbox_blue", 1f);
        sh.color(0.9f, 0.9f, 0.95f);
        legs(sh, blue, -0.2f, -0.17f, 0.03f, 0.18f);
        legs(sh, blue, 0.2f, -0.17f, 0.03f, 0.18f);
        legs(sh, blue, -0.2f, 0.17f, 0.03f, 0.18f);
        legs(sh, blue, 0.2f, 0.17f, 0.03f, 0.18f);
        sh.box(blue, -0.24f, 0.24f, 0.18f, h - 0.15f, -0.21f, 0.21f, Shaper.ALL, null);
        for (int i = 0; i < 6; i++) {
            double a0 = Math.PI * i / 6, a1 = Math.PI * (i + 1) / 6;
            float x0 = (float) Math.cos(a0) * 0.24f, y0 = (float) Math.sin(a0) * 0.15f, x1 = (float) Math.cos(a1) * 0.24f, y1 = (float) Math.sin(a1) * 0.15f;
            sh.box(blue, Math.min(x0, x1), Math.max(x0, x1), h - 0.15f, h - 0.15f + Math.max(y0, y1), -0.21f, 0.21f, Shaper.TOP | Shaper.FRONT | Shaper.BACK, null);
        }
        sh.color(0.15f, 0.15f, 0.18f).box(null, -0.15f, 0.15f, h - 0.4f, h - 0.32f, 0.21f, 0.215f, Shaper.FRONT, null);
    }

    private static void trashBin(Shaper sh, Materials m, float[] t, float h) {
        boolean metal = luma(t) > 0.42f && Math.max(t[0], Math.max(t[1], t[2])) - Math.min(t[0], Math.min(t[1], t[2])) < 0.08f;
        if (luma(t) < 0.16f) {
            // a small round plastic waste bin
            float hb = clamp(h, 0.45f, 0.75f);
            Mat pl = tiled(m, "plastic_black", 2f);
            sh.color(0.16f, 0.16f, 0.17f).prism(pl, 0, 0, 0.17f, 0.2f, 0, hb, 14, false, true);
            sh.color(0.08f, 0.08f, 0.09f).prism(pl, 0, 0, 0.185f, 0.185f, 0.05f, hb - 0.005f, 14, true, false);
            sh.color(0.2f, 0.2f, 0.21f).prism(pl, 0, 0, 0.21f, 0.21f, hb - 0.03f, hb, 14, false, false);
            return;
        }
        Mat mat = metal ? tiled(m, "metal_galvanized", 1.5f) : tiled(m, "plastic_bin_green", 1.5f);
        sh.color(metal ? new float[]{0.9f, 0.9f, 0.9f} : paint(t));
        if (metal) {
            sh.prism(mat, 0, 0, 0.22f, 0.25f, 0, h, 14, false, false);
            sh.prism(mat, 0, 0, 0.27f, 0.25f, h, h + 0.05f, 14, true, false);
            sh.box(mat, -0.05f, 0.05f, h + 0.05f, h + 0.09f, -0.015f, 0.015f);
        } else {
            // wheelie bin: body a little wider at the top, overhanging lid, handle and wheels at the back
            float hb = clamp(h, 0.85f, 1.05f);
            sh.quad(mat, -0.24f, 0.06f, 0.26f, 0.24f, 0.06f, 0.26f, 0.27f, hb, 0.29f, -0.27f, hb, 0.29f);
            sh.quad(mat, 0.24f, 0.06f, -0.26f, -0.24f, 0.06f, -0.26f, -0.27f, hb, -0.29f, 0.27f, hb, -0.29f);
            sh.quad(mat, -0.24f, 0.06f, -0.26f, -0.24f, 0.06f, 0.26f, -0.27f, hb, 0.29f, -0.27f, hb, -0.29f);
            sh.quad(mat, 0.24f, 0.06f, 0.26f, 0.24f, 0.06f, -0.26f, 0.27f, hb, -0.29f, 0.27f, hb, 0.29f);
            sh.box(mat, -0.29f, 0.29f, hb, hb + 0.05f, -0.33f, 0.32f, Shaper.ALL, null);
            float[] c = paint(t);
            sh.color(c[0] * 0.7f, c[1] * 0.7f, c[2] * 0.7f);
            sh.box(mat, -0.22f, 0.22f, hb - 0.08f, hb - 0.02f, -0.36f, -0.3f, Shaper.ALL, null);   // handle
            sh.color(0.1f, 0.1f, 0.1f);
            sh.prism(null, -0.25f, -0.25f, 0.08f, 0.08f, 0, 0.16f, 10, true, true);
            sh.prism(null, 0.25f, -0.25f, 0.08f, 0.08f, 0, 0.16f, 10, true, true);
        }
    }

    private static void dumpster(Shaper sh, Piece p, Materials m, float[] t, float h) {
        Mat green = tiled(m, "dumpster_green", 1f);
        float x0 = p.left() ? -0.5f : -0.46f, x1 = p.right() ? 0.5f : 0.46f;
        int ends = (p.left() ? 0 : Shaper.LEFT) | (p.right() ? 0 : Shaper.RIGHT);
        sh.color(0.95f, 1f, 0.95f).box(green, x0, x1, 0.12f, h - 0.1f, -0.42f, 0.38f, Shaper.FRONT | Shaper.BACK | ends | Shaper.BOTTOM, null);
        sh.color(0.15f, 0.15f, 0.16f).box(tiled(m, "plastic_black", 1f), x0, x1, h - 0.1f, h, -0.46f, 0.4f, Shaper.ALL, null);
        sh.color(0.2f, 0.2f, 0.2f);
        if (!p.left()) { legs(sh, green, -0.38f, -0.32f, 0.05f, 0.12f); legs(sh, green, -0.38f, 0.3f, 0.05f, 0.12f); }
        if (!p.right()) { legs(sh, green, 0.38f, -0.32f, 0.05f, 0.12f); legs(sh, green, 0.38f, 0.3f, 0.05f, 0.12f); }
    }

    private static void hydrant(Shaper sh, Materials m, float[] t) {
        Mat paint = tiled(m, "metal_painted_grey", 2f);
        float[] c = luma(t) > 0.05f ? paint(t) : new float[]{0.8f, 0.15f, 0.1f};
        sh.color(c);
        sh.prism(paint, 0, 0, 0.13f, 0.13f, 0, 0.05f, 12, true, false);
        sh.prism(paint, 0, 0, 0.09f, 0.085f, 0.05f, 0.55f, 12, false, false);
        sh.prism(paint, 0, 0, 0.11f, 0.11f, 0.5f, 0.56f, 12, true, false);
        sh.prism(paint, 0, 0, 0.08f, 0.02f, 0.56f, 0.68f, 12, true, false);
        sh.box(paint, -0.15f, 0.15f, 0.3f, 0.38f, -0.04f, 0.04f);
        sh.box(paint, -0.04f, 0.04f, 0.28f, 0.4f, 0.0f, 0.14f);
    }

    private static void barrel(Shaper sh, Materials m, float[] t, float h) {
        Mat drum = tiled(m, "metal_drum_rust", 1.2f);
        sh.color(stain(t));
        sh.prism(drum, 0, 0, 0.28f, 0.28f, 0, h, 16, true, false);
        sh.color(0.35f, 0.3f, 0.26f);
        sh.prism(drum, 0, 0, 0.29f, 0.29f, h * 0.33f, h * 0.36f, 16, false, false);
        sh.prism(drum, 0, 0, 0.29f, 0.29f, h * 0.66f, h * 0.69f, 16, false, false);
    }

    private static void crate(Shaper sh, Materials m, float[] t, float h) {
        boolean cardboard = luma(t) > 0.45f && t[0] > t[2] + 0.08f;
        Mat mat = tiled(m, cardboard ? "cardboard" : "wood_rough", 1.5f);
        float half = Math.min(0.45f, Math.max(0.2f, h * 0.6f));
        sh.color(cardboard ? new float[]{1, 1, 1} : stain(t)).box(mat, -half, half, 0, h, -half, half);
    }

    private static void plantPot(Shaper sh, Materials m, float[] t, float h) {
        float s = clamp(h / 1.0f, 0.35f, 1f);          // small flowers get a small pot
        float potH = Math.min(0.4f, h * 0.35f);
        sh.color(0.62f, 0.4f, 0.28f).prism(tiled(m, "terracotta", 2f), 0, 0, 0.14f * s, 0.19f * s, 0, potH, 12, false, false);
        sh.color(0.25f, 0.18f, 0.12f).prism(tiled(m, "soil_compost", 3f), 0, 0, 0.18f * s, 0.18f * s, potH - 0.03f, potH - 0.01f, 12, true, false);
        // leaves: three crossed cards
        TexInfo leaves = m.picture("plant_leaves");
        Mat lm = Mat.picture(leaves);
        sh.color(1, 1, 1);
        for (int i = 0; i < 3; i++) {
            float a = (float) Math.PI * i / 3;
            float dx = (float) Math.cos(a) * 0.3f * s, dz = (float) Math.sin(a) * 0.3f * s;
            sh.card(lm, -dx, -dz, dx, dz, potH - 0.02f, h);
        }
    }

    private static void acUnit(Shaper sh, Materials m, float h) {
        Mat casing = tiled(m, "ac_casing", 1f);
        sh.color(0.95f, 0.95f, 0.92f).box(casing, -0.38f, 0.38f, 0.05f, h, -0.38f, 0.38f, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.color(0.7f, 0.7f, 0.72f);
        Mat grille = tiled(m, "ac_grille", 3f);
        sh.box(grille, -0.385f, 0.385f, 0.1f, h - 0.08f, -0.385f, 0.385f, Shaper.FRONT | Shaper.LEFT | Shaper.RIGHT, null);
        sh.color(0.25f, 0.25f, 0.27f).prism(tiled(m, "plastic_black", 2f), 0, 0, 0.3f, 0.3f, h, h + 0.01f, 16, true, false);
        sh.color(0.3f, 0.3f, 0.3f).box(null, -0.4f, 0.4f, 0, 0.05f, -0.4f, 0.4f, Shaper.ALL, null);
    }

    private static void stopSign(Shaper sh, Materials m, float h) {
        Mat pole = tiled(m, "metal_galvanized", 2f);
        sh.color(0.8f, 0.8f, 0.8f).box(pole, -0.03f, 0.03f, 0, h - 0.3f, -0.03f, 0.03f);
        sh.color(1, 1, 1).box(pole, -0.3f, 0.3f, h - 0.6f, h, 0.03f, 0.045f, Shaper.FRONT | Shaper.BACK, pic(m, "stop_sign"));
    }

    private static void parkingMeter(Shaper sh, Materials m) {
        Mat metal = tiled(m, "metal_painted_grey", 2f);
        sh.color(0.35f, 0.36f, 0.38f).prism(metal, 0, 0, 0.035f, 0.035f, 0, 1.05f, 8, false, false);
        sh.color(0.45f, 0.46f, 0.48f).box(metal, -0.1f, 0.1f, 1.05f, 1.35f, -0.07f, 0.07f, Shaper.ALL, null);
        sh.color(0.85f, 0.9f, 0.95f).box(tiled(m, "glass_frosted", 2f), -0.07f, 0.07f, 1.18f, 1.3f, 0.07f, 0.075f, Shaper.FRONT, null);
    }

    private static void generator(Shaper sh, Materials m, float[] t) {
        Mat frame = tiled(m, "metal_painted_grey", 2f);
        sh.color(0.15f, 0.15f, 0.15f);
        sh.box(frame, -0.36f, -0.32f, 0, 0.55f, -0.26f, 0.26f);
        sh.box(frame, 0.32f, 0.36f, 0, 0.55f, -0.26f, 0.26f);
        sh.box(frame, -0.36f, 0.36f, 0.5f, 0.55f, -0.26f, -0.22f);
        sh.box(frame, -0.36f, 0.36f, 0.5f, 0.55f, 0.22f, 0.26f);
        sh.color(paint(t)).box(tiled(m, "metal_painted_green", 2f), -0.3f, 0.3f, 0.05f, 0.42f, -0.2f, 0.2f);
        sh.color(0.85f, 0.75f, 0.1f).box(tiled(m, "metal_painted_grey", 2f), -0.15f, 0.15f, 0.42f, 0.5f, -0.12f, 0.12f);
    }

    // ------------------------------------------------------------------ yards, parks and nature

    /** A lumpy rock: stacked, offset, tapering prisms; size from the art's height. */
    private static void rock(Shaper sh, Materials m, float[] t, float h, float seed) {
        java.util.Random r = new java.util.Random((long) (seed * 1000));
        float[] base = {0.6f, 0.59f, 0.56f};
        float[] c = new float[3];
        for (int i = 0; i < 3; i++) c[i] = Math.min(1f, (luma(t) > 0.05f ? t[i] * 0.5f + base[i] * 0.5f : base[i]) * 1.2f);
        Mat stone = tiled(m, "rock_granite", 1.6f);
        float w = Math.min(0.42f, 0.16f + h * 0.4f);
        int lumps = h < 0.35f ? 1 + r.nextInt(2) : 2 + r.nextInt(2);
        for (int i = 0; i < lumps; i++) {
            float k = i == 0 ? 1f : 0.45f + r.nextFloat() * 0.35f;
            float rw = w * k, rh = h * (i == 0 ? 1f : 0.5f + r.nextFloat() * 0.4f);
            float ox = i == 0 ? 0 : (r.nextFloat() - 0.5f) * w * 1.6f, oz = i == 0 ? 0 : (r.nextFloat() - 0.5f) * w * 1.6f;
            float shade = 0.85f + r.nextFloat() * 0.25f;
            sh.color(c[0] * shade, c[1] * shade, c[2] * shade);
            int sides = 7 + r.nextInt(3);
            // a rounded lump: flared base, bulging middle, domed top
            sh.prism(stone, ox, oz, rw * 0.92f, rw, 0, rh * 0.35f, sides, false, false);
            sh.prism(stone, ox, oz, rw, rw * 0.82f, rh * 0.35f, rh * 0.7f, sides, false, false);
            sh.prism(stone, ox, oz, rw * 0.82f, rw * 0.42f, rh * 0.7f, rh * 0.92f, sides, false, false);
            sh.prism(stone, ox, oz, rw * 0.42f, rw * 0.1f, rh * 0.92f, rh, sides, true, false);
        }
    }

    private static void stump(Shaper sh, Materials m, float[] t) {
        Mat bark = tiled(m, "wood_rough", 2f);
        sh.color(0.55f, 0.42f, 0.3f).prism(bark, 0, 0, 0.2f, 0.17f, 0, 0.32f, 10, false, false);
        sh.color(0.82f, 0.68f, 0.48f).prism(tiled(m, "wood_pine", 3f), 0, 0, 0.17f, 0.17f, 0.32f, 0.325f, 10, true, false);
        sh.color(0.5f, 0.38f, 0.27f);
        for (int i = 0; i < 4; i++) {
            float a = (float) (Math.PI / 2 * i + 0.4);
            float x = (float) Math.cos(a) * 0.2f, z = (float) Math.sin(a) * 0.2f;
            sh.prism(bark, x, z, 0.07f, 0.03f, 0, 0.1f, 6, false, false);
        }
    }

    /** A wooden kennel with a pitched roof and a dark doorway at the front. */
    private static void dogHouse(Shaper sh, Piece p, Materials m, float[] t) {
        Mat wood = tiled(m, "wood_weathered", 2f);
        float hw = 0.36f, hd = 0.42f, wall = 0.5f, ridge = 0.78f;
        sh.color(stain(t)).box(wood, -hw, hw, 0.05f, wall, -hd, hd, Shaper.ALL & ~Shaper.BOTTOM, null);
        // gable ends
        sh.quad(wood, -hw, wall, hd + 0.001f, hw, wall, hd + 0.001f, 0, ridge, hd + 0.001f, 0, ridge, hd + 0.001f);
        sh.quad(wood, hw, wall, -hd - 0.001f, -hw, wall, -hd - 0.001f, 0, ridge, -hd - 0.001f, 0, ridge, -hd - 0.001f);
        // roof
        Mat roof = tiled(m, "plastic_black", 2f);
        float o = 0.06f;
        sh.color(0.35f, 0.25f, 0.2f);
        sh.quad(roof, -hw - o, wall - o * 0.7f, -hd - o, 0, ridge + 0.02f, -hd - o, 0, ridge + 0.02f, hd + o, -hw - o, wall - o * 0.7f, hd + o);
        sh.quad(roof, hw + o, wall - o * 0.7f, hd + o, 0, ridge + 0.02f, hd + o, 0, ridge + 0.02f, -hd - o, hw + o, wall - o * 0.7f, -hd - o);
        // doorway
        sh.color(0.05f, 0.04f, 0.04f).box(null, -0.15f, 0.15f, 0.06f, 0.4f, hd, hd + 0.004f, Shaper.FRONT, null);
        sh.color(0.05f, 0.04f, 0.04f).prism(null, 0, hd + 0.002f, 0.15f, 0.15f, 0.4f, 0.4f, 8, false, false);
    }

    /** Swing set: a top bar, A-frame legs at the ends of the run, a seat on chains in each bay. */
    private static void swing(Shaper sh, Piece p, Materials m, float[] t) {
        Mat metal = tiled(m, "metal_painted_grey", 2f);
        float top = 2.1f, r = 0.035f;
        float[] c = luma(t) > 0.05f ? paint(t) : new float[]{0.3f, 0.45f, 0.75f};
        sh.color(c);
        float x0 = p.left() ? -0.5f : -0.45f, x1 = p.right() ? 0.5f : 0.45f;
        sh.box(metal, x0, x1, top - r, top + r, -r, r, Shaper.ALL, null);
        for (int e = 0; e < 2; e++) {
            boolean end = e == 0 ? !p.left() : !p.right();
            if (!end) continue;
            float x = e == 0 ? x0 : x1;
            // two splayed legs
            sh.quad(metal, x - r, 0, -0.7f, x + r, 0, -0.7f, x + r, top, r, x - r, top, r);
            sh.quad(metal, x + r, 0, -0.7f - 0.05f, x - r, 0, -0.7f - 0.05f, x - r, top, -r, x + r, top, -r);
            sh.quad(metal, x - r, 0, 0.7f, x + r, 0, 0.7f, x + r, top, -r, x - r, top, -r);
            sh.quad(metal, x + r, 0, 0.75f, x - r, 0, 0.75f, x - r, top, r, x + r, top, r);
        }
        // chains and seat
        sh.color(0.6f, 0.6f, 0.62f);
        float seatY = 0.45f;
        sh.box(metal, -0.2f, -0.19f, seatY, top, -0.01f, 0.01f, Shaper.SIDES, null);
        sh.box(metal, 0.19f, 0.2f, seatY, top, -0.01f, 0.01f, Shaper.SIDES, null);
        sh.color(0.12f, 0.12f, 0.12f).box(tiled(m, "plastic_black", 3f), -0.23f, 0.23f, seatY - 0.03f, seatY, -0.09f, 0.09f, Shaper.ALL, null);
    }

    private static void satDish(Shaper sh, Materials m) {
        Mat metal = tiled(m, "metal_painted_grey", 2f);
        sh.color(0.85f, 0.85f, 0.86f);
        sh.box(metal, -0.03f, 0.03f, 0, 0.55f, -0.03f, 0.03f, Shaper.SIDES, null);
        // the bowl, tipped toward the sky, and the arm holding the receiver
        sh.prism(metal, 0, 0.08f, 0.05f, 0.42f, 0.5f, 0.68f, 16, true, true);
        sh.box(metal, -0.012f, 0.012f, 0.6f, 0.95f, 0.07f, 0.09f, Shaper.SIDES, null);
        sh.color(0.3f, 0.3f, 0.3f).box(metal, -0.04f, 0.04f, 0.92f, 1.0f, 0.04f, 0.12f, Shaper.ALL, null);
    }

    private static void flamingo(Shaper sh, Materials m) {
        Mat pl = tiled(m, "plastic_white", 3f);
        float[] pink = {0.98f, 0.45f, 0.62f};
        sh.color(0.2f, 0.2f, 0.2f);
        sh.box(null, -0.045f, -0.035f, 0, 0.42f, -0.005f, 0.005f, Shaper.SIDES, null);
        sh.box(null, 0.035f, 0.045f, 0, 0.42f, -0.005f, 0.005f, Shaper.SIDES, null);
        sh.color(pink);
        sh.box(pl, -0.08f, 0.08f, 0.42f, 0.58f, -0.16f, 0.12f, Shaper.ALL, null);      // body
        sh.box(pl, -0.025f, 0.025f, 0.55f, 0.82f, 0.08f, 0.12f, Shaper.ALL, null);    // neck
        sh.box(pl, -0.04f, 0.04f, 0.8f, 0.87f, 0.06f, 0.16f, Shaper.ALL, null);      // head
        sh.color(0.08f, 0.08f, 0.08f).box(null, -0.02f, 0.02f, 0.78f, 0.83f, 0.16f, 0.22f, Shaper.ALL, null); // beak
    }

    private static void gnome(Shaper sh, Materials m) {
        Mat pl = tiled(m, "plastic_white", 3f);
        sh.color(0.15f, 0.3f, 0.65f).prism(pl, 0, 0, 0.11f, 0.08f, 0, 0.18f, 10, false, true);    // coat
        sh.color(0.95f, 0.95f, 0.95f).prism(pl, 0, 0.03f, 0.075f, 0.01f, 0.12f, 0.24f, 10, false, false); // beard
        sh.color(0.95f, 0.75f, 0.62f).prism(pl, 0, 0, 0.06f, 0.06f, 0.2f, 0.27f, 10, false, false);   // face
        sh.color(0.85f, 0.1f, 0.1f).prism(pl, 0, 0, 0.075f, 0f, 0.26f, 0.42f, 10, false, true);       // hat
    }

    // ------------------------------------------------------------------ on the wall

    private static void lightSwitch(Shaper sh, Materials m, float[] t, boolean on) {
        Mat pl = tiled(m, "plastic_white", 4f);
        sh.color(0.93f, 0.92f, 0.88f).box(pl, -0.045f, 0.045f, 1.12f, 1.26f, -0.5f, -0.485f, Shaper.ALL, null);
        sh.color(0.97f, 0.97f, 0.95f).box(pl, -0.012f, 0.012f, on ? 1.19f : 1.165f, on ? 1.215f : 1.19f, -0.485f, -0.47f, Shaper.ALL, null);
    }

    private static void wallPhone(Shaper sh, Materials m, float[] t) {
        Mat pl = tiled(m, "plastic_black", 3f);
        float[] c = luma(t) > 0.5f ? new float[]{0.86f, 0.84f, 0.78f} : new float[]{0.14f, 0.14f, 0.15f};
        sh.color(c).box(pl, -0.08f, 0.08f, 1.2f, 1.45f, -0.5f, -0.44f, Shaper.ALL, null);
        sh.box(pl, -0.035f, 0.035f, 1.22f, 1.47f, -0.44f, -0.39f, Shaper.ALL, null);
        sh.color(0.85f, 0.85f, 0.85f).box(null, -0.05f, 0.05f, 1.26f, 1.36f, -0.44f, -0.438f, Shaper.FRONT, null);
    }

    private static void wallLamp(Shaper sh, Materials m, float[] t, boolean on, float[] light) {
        Mat metal = tiled(m, "metal_brushed", 2f);
        sh.color(0.35f, 0.33f, 0.3f).box(metal, -0.06f, 0.06f, 1.6f, 1.75f, -0.5f, -0.48f, Shaper.ALL, null);
        sh.box(metal, -0.015f, 0.015f, 1.66f, 1.69f, -0.48f, -0.38f);
        if (on) {
            sh.light(GLOW);
            bulb(sh, 0, 1.68f, -0.3f, 4.5f, 1.0f, 0.8f, 0.55f);
        }
        sh.color(paint(t)).prism(tiled(m, "fabric_beige", 3f), 0, -0.36f, 0.1f, 0.06f, 1.62f, 1.78f, 12, false, false);
        sh.light(light);
    }

    // ------------------------------------------------------------------ window and door frames

    /**
     * A painted wooden frame around a window opening on a wall edge: jambs, head and a sill,
     * standing proud of both faces of the wall. The shaper is placed at the middle of the edge with
     * local z across the wall. Fractions of the floor height follow the game's window art.
     */
    public static void windowFrame(Shaper sh, Materials m, float levelHeight, float[] light) {
        Mat wood = tiled(m, "frame_white", 3f);
        float sill = 0.33f * levelHeight, head = 0.8f * levelHeight, half = 0.38f, w = 0.05f, d = 0.075f;
        sh.light(light).color(0.93f, 0.92f, 0.9f);
        sh.box(wood, -half - w, -half, sill, head + w, -d, d, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.box(wood, half, half + w, sill, head + w, -d, d, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.box(wood, -half - w, half + w, head, head + w, -d, d, Shaper.ALL, null);
        // the sill sticks out further on both sides
        sh.box(wood, -half - w * 1.6f, half + w * 1.6f, sill - 0.04f, sill, -d - 0.05f, d + 0.05f, Shaper.ALL, null);
        // a mullion and a transom (the window's own glazing bars)
        sh.color(0.9f, 0.9f, 0.88f);
        sh.box(wood, -0.015f, 0.015f, sill, head, -0.02f, 0.02f, Shaper.FRONT | Shaper.BACK | Shaper.LEFT | Shaper.RIGHT, null);
        sh.box(wood, -half, half, (sill + head) * 0.5f - 0.015f, (sill + head) * 0.5f + 0.015f, -0.02f, 0.02f, Shaper.ALL, null);
        if (buildingDetail) {
            // a drip cap over the head and an apron under the sill, on both faces of the wall
            sh.color(0.86f, 0.85f, 0.82f);
            sh.box(wood, -half - w * 2f, half + w * 2f, head + w, head + w + 0.035f, -d - 0.04f, d + 0.04f, Shaper.ALL, null);
            sh.box(wood, -half, half, sill - 0.12f, sill - 0.04f, -d - 0.012f, d + 0.012f, Shaper.ALL, null);
        }
    }

    /** A door frame: two jambs and a head, proud of both faces of the wall. */
    public static void doorFrame(Shaper sh, Materials m, float levelHeight, float[] light) {
        Mat wood = tiled(m, "frame_white", 3f);
        float head = 0.84f * levelHeight, half = 0.4f, w = 0.06f, d = 0.07f;
        sh.light(light).color(0.92f, 0.9f, 0.86f);
        sh.box(wood, -half - w, -half, 0, head + w, -d, d, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.box(wood, half, half + w, 0, head + w, -d, d, Shaper.ALL & ~Shaper.BOTTOM, null);
        sh.box(wood, -half - w, half + w, head, head + w, -d, d, Shaper.ALL, null);
        if (buildingDetail) {
            // a cap over the head, plinth blocks at the foot of the jambs, and a worn threshold
            sh.color(0.84f, 0.82f, 0.78f);
            sh.box(wood, -half - w * 1.8f, half + w * 1.8f, head + w, head + w + 0.04f, -d - 0.035f, d + 0.035f, Shaper.ALL, null);
            sh.box(wood, -half - w - 0.012f, -half + 0.012f, 0, 0.16f, -d - 0.012f, d + 0.012f, Shaper.ALL & ~Shaper.BOTTOM, null);
            sh.box(wood, half - 0.012f, half + w + 0.012f, 0, 0.16f, -d - 0.012f, d + 0.012f, Shaper.ALL & ~Shaper.BOTTOM, null);
            sh.color(0.46f, 0.42f, 0.37f);
            sh.box(wood, -half, half, 0, 0.022f, -d - 0.06f, d + 0.06f, Shaper.ALL & ~Shaper.BOTTOM, null);
        }
    }

    /** Fuller window and door surrounds (setting "buildingDetail"). */
    public static volatile boolean buildingDetail = true;
}
