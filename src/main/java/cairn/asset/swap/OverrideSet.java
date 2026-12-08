/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetKey;

import java.util.Arrays;

/**
 * The resolved material for every slot of one model: what an entity's Renderable points at.
 * Hash-consed, so all unswapped sofas share a single set and swapping 10,000 of them to the
 * same texture creates exactly one new set.
 */
public final class OverrideSet {

    public final AssetKey model;
    final MaterialInstance[] slots;
    private final int hash;

    int id = -1;
    int refs;

    OverrideSet(AssetKey model, MaterialInstance[] slots) {
        this.model = model;
        this.slots = slots;
        this.hash = 31 * model.hashCode() + Arrays.hashCode(slots);
    }

    public int id() { return id; }
    public int slotCount() { return slots.length; }

    /** Resolved material for a model slot index (see {@link cairn.asset.def.ModelDef#slots()}). */
    public MaterialInstance slot(int i) { return slots[i]; }

    @Override public int hashCode() { return hash; }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof OverrideSet s)) return false;
        if (hash != s.hash || model != s.model || slots.length != s.slots.length) return false;
        for (int i = 0; i < slots.length; i++) if (slots[i] != s.slots[i]) return false; // instances are canonical
        return true;
    }

    @Override public String toString() {
        return "OverrideSet#" + id + "{" + model + " " + Arrays.toString(Arrays.stream(slots).mapToInt(MaterialInstance::id).toArray()) + "}";
    }
}
