/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

/**
 * One swap: for entities matching {@code selector}, apply {@code override} to material slot
 * {@code slot}. Slot {@link #ALL_SLOTS} ("*") targets every slot of the model.
 * Rules naming a slot the entity's model doesn't have are ignored for that entity.
 */
public record SwapRule(Selector selector, String slot, MaterialOverride override) {

    public static final String ALL_SLOTS = "*";

    public SwapRule {
        if (selector == null) throw new IllegalArgumentException("selector required");
        if (slot == null || slot.isEmpty()) throw new IllegalArgumentException("slot required (use \"*\" for all)");
        if (override == null || override.isEmpty()) throw new IllegalArgumentException("override is empty");
    }

    public boolean allSlots() { return ALL_SLOTS.equals(slot); }
}
