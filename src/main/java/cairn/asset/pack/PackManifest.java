/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.pack;

import cairn.asset.AssetKey;
import cairn.asset.def.MaterialDef;
import cairn.asset.def.MeshDef;
import cairn.asset.def.ModelDef;
import cairn.asset.def.TextureDef;
import cairn.asset.swap.SwapRule;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** A parsed, self-consistent model pack. Cross-pack references are checked later by the registry. */
public record PackManifest(
        String id,
        String name,
        String version,
        int priority,
        List<String> requires,
        Path dir,
        Map<AssetKey, TextureDef> textures,
        Map<AssetKey, MaterialDef> materials,
        Map<AssetKey, MeshDef> meshes,
        Map<AssetKey, ModelDef> models,
        List<LayerDecl> swapLayers,
        List<String> warnings
) {
    public static final String FILE_NAME = "cairn-pack.json";
    public static final int SCHEMA_VERSION = 1;

    /** A swap layer declared in JSON. {@code id} is qualified: "packId:layerName". */
    public record LayerDecl(String id, int priority, boolean enabled, List<SwapRule> rules) {}
}
