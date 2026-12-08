/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.def;

import cairn.asset.AssetKey;

import java.nio.file.Path;
import java.util.List;

/**
 * A glTF file used as a mesh source. Slot names are the glTF material names, discovered
 * from the file header at pack load (no geometry is read until the mesh is requested).
 */
public record MeshDef(AssetKey key, Path file, List<String> slotNames) {
    public MeshDef {
        slotNames = List.copyOf(slotNames);
    }
}
