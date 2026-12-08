/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.def;

import cairn.asset.data.TextureData;

import java.nio.file.Path;
import java.util.function.Supplier;

/** Where a texture's pixels come from. */
public sealed interface TextureSource {

    /** A standalone image file (PNG, JPG, TGA, BMP). */
    record File(Path path) implements TextureSource {}

    /** An image embedded in or referenced by a glTF file, by image index. */
    record GltfImage(Path gltfPath, int imageIndex) implements TextureSource {}

    /** Pixels generated in code (fallbacks, procedural textures registered via the API). */
    record Generated(String label, Supplier<TextureData> generator) implements TextureSource {}
}
