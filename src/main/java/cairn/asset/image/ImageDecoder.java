/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.image;

import cairn.asset.CairnAssetException;
import cairn.asset.data.TextureData;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Decodes PNG / JPEG / BMP / GIF via ImageIO into tightly packed RGBA8. */
public final class ImageDecoder {

    /** Hard cap so a broken or malicious pack can't allocate gigabytes. */
    public static final int MAX_DIMENSION = 8192;

    private ImageDecoder() {}

    public static TextureData decodeFile(Path path) {
        try {
            return decode(Files.readAllBytes(path), path.toString());
        } catch (IOException e) {
            throw new CairnAssetException("Cannot read texture " + path + ": " + e.getMessage(), e);
        }
    }

    public static TextureData decode(byte[] bytes, String label) {
        BufferedImage img;
        try {
            img = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new CairnAssetException("Cannot decode image " + label + ": " + e.getMessage(), e);
        }
        if (img == null) throw new CairnAssetException("Unsupported image format: " + label);
        int w = img.getWidth(), h = img.getHeight();
        if (w > MAX_DIMENSION || h > MAX_DIMENSION) {
            throw new CairnAssetException("Image too large (" + w + "x" + h + ", max " + MAX_DIMENSION + "): " + label);
        }
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        for (int p : argb) {
            buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
        }
        buf.flip();
        return new TextureData(w, h, buf);
    }
}
