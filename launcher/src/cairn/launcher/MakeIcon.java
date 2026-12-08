package cairn.launcher;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/** Writes the Cairn360 mark as a Windows .ico (PNG images inside, 16 to 256 pixels): the exes' icon. */
public final class MakeIcon {
    public static void main(String[] args) throws Exception {
        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        List<byte[]> pngs = new ArrayList<>();
        for (int s : sizes) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            ImageIO.write(Look.icon(s), "png", b);
            pngs.add(b.toByteArray());
        }
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(args[0]))) {
            ByteBuffer h = ByteBuffer.allocate(6 + 16 * sizes.length).order(ByteOrder.LITTLE_ENDIAN);
            h.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
            int offset = 6 + 16 * sizes.length;
            for (int i = 0; i < sizes.length; i++) {
                int s = sizes[i];
                h.put((byte) (s >= 256 ? 0 : s)).put((byte) (s >= 256 ? 0 : s)).put((byte) 0).put((byte) 0);
                h.putShort((short) 1).putShort((short) 32).putInt(pngs.get(i).length).putInt(offset);
                offset += pngs.get(i).length;
            }
            out.write(h.array());
            for (byte[] p : pngs) out.write(p);
        }
        // and a picture of each window, for checking the look without opening them
        if (args.length > 1) ImageIO.write(Look.icon(256), "png", new java.io.File(args[1]));
    }
}
