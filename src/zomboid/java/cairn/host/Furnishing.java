/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.FurnitureShapes;
import cairn.frame.FurnitureShapes.Kind;
import cairn.frame.FurnitureShapes.Piece;
import cairn.frame.GeometryBuilder;
import cairn.frame.Shaper;
import cairn.frame.TexInfo;
import cairn.view.CameraRig;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoLightSwitch;
import zombie.iso.sprite.IsoSprite;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns the game's furniture sprites into Cairn's 3D furniture (main thread).
 *
 * Which model: the object's own names (GroupName + CustomName, e.g. "Modern Counter", "Red
 * Couch", and the sprite name such as appliances_cooking_01_12). Which way it faces: the
 * sprite's Facing property, else away from the nearest wall. How tall: the game art. Colour:
 * the sprite's real average colour. Multi-tile furniture joins with neighbouring tiles of the
 * same kind.
 */
final class Furnishing {

    private static final float H = CameraRig.LEVEL_HEIGHT;
    private final Shaper shaper;
    private final LooseTextures loose;
    private final SpriteTints tints;
    private final Map<String, Kind> kinds = new HashMap<>();
    private static final Kind NONE_KIND = null;
    private final Map<String, Boolean> none = new HashMap<>();

    private final FurnitureShapes.Materials materials = new FurnitureShapes.Materials() {
        @Override public TexInfo tiling(String name) { return loose.tiling(name); }
        @Override public TexInfo picture(String name) { return loose.material(name); }
    };

    Furnishing(GeometryBuilder geo, LooseTextures loose, SpriteTints tints) {
        this.shaper = new Shaper(geo);
        this.loose = loose;
        this.tints = tints;
    }

    // ------------------------------------------------------------------ classification

    /** The furniture kind for an object, or null when Cairn has no model for it. */
    Kind kindOf(IsoObject o) {
        IsoSprite spr = o.getSprite();
        String name = spr == null ? null : spr.getName();
        if (name == null) return null;
        SpriteModels.Entry e = SpriteModels.of(name);
        if (e != null) return e.type() == SpriteModels.Type.KIND ? e.kind() : null;   // the exact table wins
        Kind k = kinds.get(name);
        if (k != null) return k;
        if (none.containsKey(name)) return null;
        PropertyContainer pc = o.getProperties();
        String group = pc != null && pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc != null && pc.has("CustomName") ? pc.get("CustomName") : "";
        k = classify((group + " " + custom).toLowerCase(Locale.ROOT), name.toLowerCase(Locale.ROOT));
        if (k == null) none.put(name, true); else kinds.put(name, k);
        return k;
    }

    static Kind classify(String label, String sprite) {
        String s = " " + label + " " + sprite.replace('_', ' ') + " ";
        // small things and street furniture first (their names often also say "table" or "counter")
        if (has(s, "traffic cone", " cone ", " cones ")) return Kind.CONE;
        if (has(s, "flower bed", "flowerbed", "garden bed", "raised bed", "plant bed", "planter box", "flower box")) return Kind.PLANTER;
        if (has(s, "log stack", "logstack", "log pile", "firewood")) return Kind.LOG_STACK;
        if (has(s, "water dispenser", "water cooler")) return Kind.WATER_DISPENSER;
        if (has(s, "playground slide", " slide ")) return Kind.SLIDE;
        if (has(s, "soda machine", "shop dispenser", "large machine", "snack machine")) return Kind.VENDING;
        if (has(s, "magazine stand", "clothes stand", "candy stand", " display ", "clothes rack")) return Kind.SHELF;
        if (has(s, "antenna", "aerial")) return Kind.ANTENNA;
        if (has(s, "canopy", "parasol", "umbrella")) return Kind.PARASOL;
        if (has(s, "flamingo")) return Kind.FLAMINGO;
        if (has(s, "extractor", "range hood", "cooker hood")) return Kind.HOOD;
        if (has(s, "pallet")) return Kind.PALLET;
        if (has(s, "flag pole", "flagpole")) return Kind.FLAG_POLE;
        if (has(s, "arcade")) return Kind.ARCADE;
        if (has(s, "pinball")) return Kind.PINBALL;
        if (has(s, "piano")) return Kind.PIANO;
        if (has(s, "jukebox")) return Kind.JUKEBOX;
        if (has(s, "mannequin")) return Kind.MANNEQUIN;
        if (has(s, "brazier")) return Kind.BARREL;
        if (sprite.startsWith("rooftop_furniture")) return Kind.AC_UNIT;
        if (has(s, "gnome")) return Kind.GNOME;
        if (has(s, "dog house", "doghouse", "kennel")) return Kind.DOG_HOUSE;
        if (has(s, "swingset", "swing set", " swing ")) return Kind.SWING;
        if (has(s, "satellite")) return Kind.SAT_DISH;
        if (has(s, "stump")) return Kind.STUMP;
        if (has(s, "boulder", "largestone", "large stone", " rock ", " rocks ", "flintboulder")) return Kind.ROCK;
        if (has(s, "standpipe")) return Kind.HYDRANT;
        if (has(s, "composter", "cartbox", " chest ")) return Kind.CRATE;
        if (has(s, "vegetation indoor", "ficus", "fly trap", "flytrap", "evergreen", "fern pot")) return Kind.PLANT_POT;
        if (sprite.matches("appliances_laundry_01_(2[89]|3[01])") || has(s, "clothesline", "clothes line", "washing line")) return Kind.CLOTHESLINE;
        if (has(s, "appliances laundry")) return Kind.WASHER;
        if (has(s, "toaster")) return Kind.TOASTER;
        if (has(s, "coffee maker", "coffeemaker", "coffee machine", "espresso")) return Kind.COFFEE_MAKER;
        if (has(s, "telephone", " phone ")) return Kind.PHONE;
        if (has(s, "computer", " pc ", "monitor")) return Kind.COMPUTER;
        if (has(s, "cash register", " register ", " till ")) return Kind.CASH_REGISTER;
        if (has(s, "radio")) return Kind.RADIO;
        if (has(s, "post box", "postbox", "collection box", "mail drop", "drop box")) return Kind.POSTBOX;
        if (has(s, "mailbox", "mail box", "letterbox")) return Kind.MAILBOX;
        if (has(s, "dumpster")) return Kind.DUMPSTER;
        if (has(s, "hydrant")) return Kind.HYDRANT;
        if (has(s, "trash", "garbage", "trashcan", "rubbish", "waste bin", " bin ", "wheelie")) return Kind.TRASH_BIN;
        if (has(s, "barrel", " drum ")) return Kind.BARREL;
        if (has(s, " crate", "cardboard box", " boxes ")) return Kind.CRATE;
        if (has(s, "plant pot", "potted", "planter", "houseplant", "house plant", " plant ")) return Kind.PLANT_POT;
        if (has(s, "air condition", " a/c ", " hvac", "condenser")) return Kind.AC_UNIT;
        if (has(s, "stop sign")) return Kind.STOP_SIGN;
        if (has(s, "parking meter")) return Kind.PARKING_METER;
        if (has(s, "generator")) return Kind.GENERATOR;
        if (has(s, "lighting outdoor") || has(s, "street light", "streetlight", "lamp post", "lamppost", "street lamp")) return Kind.STREET_LIGHT;
        if (has(s, "vending")) return Kind.VENDING;
        if (has(s, "fridge", "refrigerator", "freezer")) return Kind.FRIDGE;
        if (has(s, "microwave")) return Kind.MICROWAVE;
        if (has(s, "dishwasher")) return Kind.DISHWASHER;
        if (has(s, "washing machine", "washer")) return Kind.WASHER;
        if (has(s, "dryer")) return Kind.DRYER;
        if (has(s, " stove", " oven", "cooker", " range ", "appliances cooking")) return Kind.STOVE;
        if (has(s, "television", " tv ", "appliances television")) return Kind.TV;
        if (has(s, "shower") || sprite.matches("fixtures_bathroom_01_3[2-6]")) return Kind.SHOWER;
        if (has(s, "toilet")) return Kind.TOILET;
        if (has(s, "bathtub", " bath ", " tub ")) return Kind.BATH;
        if (has(s, "sink")) return has(s, "kitchen", "counter") ? Kind.SINK_COUNTER : Kind.SINK;
        if (has(s, "counter")) return Kind.COUNTER;
        if (has(s, "bookcase", "bookshelf", "book case", "book shelf")) return Kind.BOOKCASE;
        if (has(s, "wardrobe", "closet", "locker", "armoire")) return Kind.WARDROBE;
        if (has(s, "dresser", "drawers", "nightstand", "night stand", "bedside", "filing cabinet", "file cabinet", "cabinet")) return Kind.DRESSER;
        if (has(s, "shelf", "shelves", "shelving", " rack")) return Kind.SHELF;
        if (has(s, "armchair", "recliner", "lounge chair")) return Kind.ARMCHAIR;
        if (has(s, "sofa", "couch", "loveseat")) return Kind.SOFA;
        if (has(s, " bed ", "bed ") && has(s, "flower", "garden", "vegetation", "seed", "soil", "plant")) return Kind.PLANTER;
        if (has(s, " bed ", "bed ", "furniture bedding", "mattress")) return Kind.BED;
        if (has(s, "desk")) return Kind.DESK;
        if (has(s, "table")) return Kind.TABLE;
        if (has(s, "stool")) return Kind.STOOL;
        if (has(s, "bench")) return Kind.BENCH;
        if (has(s, "chair", "seat")) return Kind.CHAIR;
        if (has(s, "lighting indoor") || has(s, " lamp", "lamp ")) return Kind.LAMP;
        return null;
    }

    private static boolean has(String s, String... words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    // ------------------------------------------------------------------ on walls, frames

    /**
     * Things fixed to a wall (light switches, wall phones, wall lamps). False = not one Cairn
     * models; the caller keeps the flat picture on the wall.
     */
    boolean buildWall(IsoObject o, PropertyContainer pc, TexInfo t, int x, int y, int z, float base, float[] light) {
        if (pc == null || o.getSprite() == null || o.getSprite().getName() == null) return false;
        float yaw;
        if (pc.has(IsoFlagType.attachedN)) yaw = 0f;
        else if (pc.has(IsoFlagType.attachedW)) yaw = (float) (Math.PI / 2);
        else if (pc.has(IsoFlagType.attachedS)) yaw = (float) Math.PI;
        else if (pc.has(IsoFlagType.attachedE)) yaw = (float) (-Math.PI / 2);
        else return false;
        String group = pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc.has("CustomName") ? pc.get("CustomName") : "";
        String s = (" " + group + " " + custom + " " + o.getSprite().getName().replace('_', ' ') + " ").toLowerCase(Locale.ROOT);
        Kind kind;
        if (has(s, "switch")) kind = Kind.LIGHT_SWITCH;
        else if (has(s, "telephone", " phone ")) kind = Kind.WALL_PHONE;
        else if (o instanceof IsoLightSwitch) {
            // the game uses one class for switches and wall lights: small art is a switch
            boolean small = t != null && t.h() < t.tilePx() * 0.35f && t.w() < t.tilePx() * 0.35f;
            kind = small || !has(s, "lamp", "light", "sconce") ? Kind.LIGHT_SWITCH : Kind.WALL_LAMP;
        } else if (has(s, "wall lamp", "sconce")) kind = Kind.WALL_LAMP;
        else {
            // standing furniture the map marks as fixed to the wall (toilets, standing sinks, AC units)
            Kind k = kindOf(o);
            if (k != Kind.TOILET && k != Kind.SINK && k != Kind.AC_UNIT && k != Kind.BATH && k != Kind.WALL_AC) return false;
            float[] tint = tints.of(o.getSprite().getName());
            float h = t == null ? 0.9f : t.contentHeight(H);
            FurnitureShapes.build(shaper, new Piece(k, x + 0.5f, y + 0.5f, base, yaw, h, tint, false,
                    false, false, false, false), materials, light);
            return true;
        }
        boolean lit = o instanceof IsoLightSwitch ls && ls.isActivated();
        float[] tint = tints.of(o.getSprite().getName());
        FurnitureShapes.build(shaper, new Piece(kind, x + 0.5f, y + 0.5f, base, yaw, 0.3f, tint, lit,
                false, false, false, false), materials, light);
        return true;
    }

    /** A 3D frame around a window or door opening on a tile's north or west edge. */
    void frame(boolean window, boolean north, int x, int y, float base, float[] light) {
        FurnitureShapes.buildingDetail = CairnSettings.flag("buildingDetail", true);
        if (north) shaper.place(x + 0.5f, base, y, 0f);
        else shaper.place(x, base, y + 0.5f, (float) (Math.PI / 2));
        if (window) FurnitureShapes.windowFrame(shaper, materials, H, light);
        else FurnitureShapes.doorFrame(shaper, materials, H, light);
        shaper.geo().untextured().color(1, 1, 1);
    }

    // ------------------------------------------------------------------ building

    /**
     * Builds the object as Cairn furniture. False when it isn't furniture Cairn models (the caller
     * then draws the sprite as before).
     */
    boolean build(IsoCell cell, IsoGridSquare sq, IsoObject o, TexInfo t, int x, int y, int z, float base, float elev, float[] light) {
        Kind kind = kindOf(o);
        if (kind == null || t == null) return false;
        float top = t.contentHeight(H);
        float bottom = artBottom(t);
        float lift = 0f;
        SpriteModels.Entry fixed = SpriteModels.of(o.getSprite().getName());
        boolean fixedH = fixed != null && fixed.type() == SpriteModels.Type.KIND && !Float.isNaN(fixed.height());
        if (fixedH) top = fixed.height();
        if (kind == Kind.CEILING_LIGHT || kind == Kind.TUBE_LIGHT) {
            // hangs from the ceiling of this floor, whatever height the art is drawn at
            boolean lit = o instanceof IsoLightSwitch ls && ls.isActivated();
            FurnitureShapes.build(shaper, new Piece(kind, x + 0.5f, y + 0.5f, base, yawOf(o.getFacing(), cell, sq, x, y, z), H,
                    tints.of(o.getSprite().getName()), lit, false, false, false, false), materials, light);
            return true;
        }
        if (kind == Kind.WALL_AC || kind == Kind.UTILITY_POLE || kind == Kind.POLE_TOP || kind == Kind.WIRES) {
            lift = 0f;                                       // the model sets its own mounting height
        } else if (bottom > 0.6f && (fixedH || kind == Kind.WALL_SHELF)) {
            // the table gives the size: sit it where the art is (a desk lamp on a table, a shelf on a wall)
            lift = bottom;
            if (!fixedH) top = Math.max(0.1f, top - bottom);
        } else if (bottom > 0.6f && (kind == Kind.BOOKS || kind == Kind.GOODS)) {
            // books on a shelf or a table: sit them where the art is
            lift = bottom;
            top = Math.max(0.1f, top - bottom);
        } else if (bottom > 0.6f) {
            // mounted on a wall or hanging
            if (kind == Kind.COUNTER || kind == Kind.SINK_COUNTER || kind == Kind.DRESSER || kind == Kind.SHELF
                    || kind == Kind.WARDROBE || kind == Kind.BOOKCASE) {
                kind = Kind.WALL_CABINET;                 // upper kitchen / bathroom cabinets
                lift = bottom;
                top = top - bottom;
            } else if (kind == Kind.HOOD) {
                lift = bottom;
                top = top - bottom;
            } else {
                if (kind == Kind.LAMP || kind == Kind.STREET_LIGHT) return false;
                if (kind != Kind.MICROWAVE && kind != Kind.TV) return false;
            }
        }
        if (kind == Kind.HOOD && lift == 0f) lift = Math.max(0f, top - 0.6f);   // art drawn from the floor: hood at its top
        if (kind == Kind.STREET_LIGHT && duplicateLight(cell, o, x, y, z)) return true;
        if (kind == Kind.CLOTHESLINE) {
            int[] mate = linePartner(cell, o, x, y, z);
            boolean alongX = mate != null && mate[1] == y;
            float[] tint = tints.of(o.getSprite().getName());
            FurnitureShapes.build(shaper, new Piece(kind, x + 0.5f, y + 0.5f, base + elev, 0f, 1.9f, tint, false,
                    alongX, false, false, false), materials, light);
            if (mate != null && (mate[0] > x || mate[1] > y)) clothesLine(x, y, mate[0], mate[1], base + elev, alongX, light);
            return true;
        }
        float height = Math.max(0.1f, top);
        float yaw = yawOf(o.getFacing(), cell, sq, x, y, z);

        boolean[] nb = neighbours(cell, kind, o, x, y, z, yaw);
        if (kind == Kind.BED && !nb[2] && !nb[3] && (nb[0] || nb[1])) {
            // the bed continues sideways: its length runs along local x, so turn it a quarter
            yaw += (float) (Math.PI / 2);
            nb = neighbours(cell, kind, o, x, y, z, yaw);
        }
        boolean lit = o instanceof IsoLightSwitch ls && ls.isActivated();
        float[] tint = tints.of(o.getSprite().getName());
        Piece p = new Piece(kind, x + 0.5f, y + 0.5f, base + elev + lift, yaw, height, tint, lit, nb[0], nb[1], nb[2], nb[3]);
        FurnitureShapes.build(shaper, p, materials, light);
        return true;
    }

    /**
     * A street light the game draws from two pieces (the pole and the lamp head on the next tile,
     * or the floor above) would get two Cairn lamps: keep only the first piece of each cluster.
     */
    private boolean duplicateLight(IsoCell cell, IsoObject self, int x, int y, int z) {
        if (hasKind(cell, self, x, y, z - 1, Kind.STREET_LIGHT)) return true;
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dy == 0) continue;
            boolean earlier = dy < 0 || (dy == 0 && dx < 0);
            if (earlier && hasKind(cell, self, x + dx, y + dy, z, Kind.STREET_LIGHT)) return true;
        }
        return false;
    }

    private boolean hasKind(IsoCell cell, IsoObject self, int x, int y, int z, Kind kind) {
        IsoGridSquare sq = cell.getGridSquare(x, y, z);
        if (sq == null) return false;
        List<IsoObject> objs = sq.getObjects();
        for (int i = 0, n = objs.size(); i < n; i++) {
            IsoObject o = objs.get(i);
            if (o != null && o != self && kindOf(o) == kind) return true;
        }
        return false;
    }

    /** The nearest other clothesline post straight along x or y (within 10 tiles), or null. */
    private int[] linePartner(IsoCell cell, IsoObject self, int x, int y, int z) {
        for (int d = 1; d <= 10; d++) {
            int[][] cand = {{x + d, y}, {x - d, y}, {x, y + d}, {x, y - d}};
            for (int[] c : cand) if (hasKind(cell, self, c[0], c[1], z, Kind.CLOTHESLINE)) return c;
        }
        return null;
    }

    /** Three sagging lines between two posts (drawn once, from the post with the smaller coordinate). */
    private void clothesLine(int x0, int y0, int x1, int y1, float base, boolean alongX, float[] light) {
        var g = shaper.geo();
        g.untextured().color(0.85f, 0.85f, 0.82f).light(light[0], light[1], light[2]);
        float top = base + 1.84f, r = 0.006f;
        int steps = 8;
        for (float off : new float[]{-0.4f, 0f, 0.4f}) {
            for (int i = 0; i < steps; i++) {
                float t0 = (float) i / steps, t1 = (float) (i + 1) / steps;
                float s0 = 0.25f * 4 * t0 * (1 - t0), s1 = 0.25f * 4 * t1 * (1 - t1);
                float ax = x0 + 0.5f + (x1 - x0) * t0, az = y0 + 0.5f + (y1 - y0) * t0;
                float bx = x0 + 0.5f + (x1 - x0) * t1, bz = y0 + 0.5f + (y1 - y0) * t1;
                if (alongX) { az += off; bz += off; g.quad(ax, top - s0 - r, az, bx, top - s1 - r, bz, bx, top - s1 + r, bz, ax, top - s0 + r, az, 0, 0, 1); }
                else { ax += off; bx += off; g.quad(ax, top - s0 - r, az, bx, top - s1 - r, bz, bx, top - s1 + r, bz, ax, top - s0 + r, az, 1, 0, 0); }
            }
        }
        g.untextured().color(1, 1, 1);
    }

    /** A parasol on its pole at a tile corner (the game hangs the canopy on a wall-type pole). */
    void parasol(IsoObject o, float px, float pz, float base, float[] light) {
        float[] tint = tints.of(o.getSprite().getName());
        FurnitureShapes.build(shaper, new Piece(Kind.PARASOL, px, pz, base, 0f, 2.4f, tint, false,
                false, false, false, false), materials, light);
    }

    /** Height of the lowest opaque art row above the tile's floor, measured at its north corner. */
    private static float artBottom(TexInfo t) {
        float northCornerPy = t.hOrig() - t.tilePx() * 0.5f;
        return (northCornerPy - t.contentBottom()) / t.pxPerHeight(H);
    }

    private static float yawOf(IsoDirections f, IsoCell cell, IsoGridSquare sq, int x, int y, int z) {
        if (f == IsoDirections.S) return 0f;
        if (f == IsoDirections.N) return (float) Math.PI;
        if (f == IsoDirections.E) return (float) (Math.PI / 2);
        if (f == IsoDirections.W) return (float) (-Math.PI / 2);
        // no Facing property: turn away from the wall it stands against
        if (wall(sq, true)) return 0f;
        if (wall(cell.getGridSquare(x, y + 1, z), true)) return (float) Math.PI;
        if (wall(sq, false)) return (float) (Math.PI / 2);
        if (wall(cell.getGridSquare(x + 1, y, z), false)) return (float) (-Math.PI / 2);
        return 0f;
    }

    private static boolean wall(IsoGridSquare sq, boolean north) {
        if (sq == null) return false;
        if (sq.has(IsoFlagType.WallNW)) return true;
        return north ? sq.has(IsoFlagType.WallN) : sq.has(IsoFlagType.WallW);
    }

    /** {left, right, back, front}: the neighbouring tile on that local side holds the same kind of furniture. */
    private boolean[] neighbours(IsoCell cell, Kind kind, IsoObject self, int x, int y, int z, float yaw) {
        int rx = Math.round((float) Math.cos(yaw)), ry = Math.round((float) -Math.sin(yaw));   // local +x in tiles
        int fx = Math.round((float) Math.sin(yaw)), fy = Math.round((float) Math.cos(yaw));    // local +z (front)
        return new boolean[]{
                same(cell, kind, self, x - rx, y - ry, z),
                same(cell, kind, self, x + rx, y + ry, z),
                same(cell, kind, self, x - fx, y - fy, z),
                same(cell, kind, self, x + fx, y + fy, z)};
    }

    private boolean same(IsoCell cell, Kind kind, IsoObject self, int x, int y, int z) {
        IsoGridSquare sq = cell.getGridSquare(x, y, z);
        if (sq == null) return false;
        List<IsoObject> objs = sq.getObjects();
        for (int i = 0, n = objs.size(); i < n; i++) {
            IsoObject o = objs.get(i);
            if (o == null || o == self) continue;
            Kind k = kindOf(o);
            if (k == null) continue;
            if (family(k) != family(kind)) continue;
            if (kind == Kind.BED || kind == Kind.TABLE || kind == Kind.BATH || kind == Kind.PLANTER) return true;
            return o.getFacing() == self.getFacing();
        }
        return false;
    }

    /** Kinds that join into one run (a kitchen counter with its sink and dishwasher). */
    private static Kind family(Kind k) {
        return switch (k) {
            case SINK_COUNTER, DISHWASHER -> Kind.COUNTER;
            case ARMCHAIR -> Kind.SOFA;
            default -> k;
        };
    }
}
