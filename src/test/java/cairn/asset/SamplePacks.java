/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Writes example packs to disk for the self-test (and as a reference for pack authors).
 *
 *   <mod>/media/cairn/furniture/cairn-pack.json   pack "demo-furniture"
 *   <mod>/media/cairn/seasonal/cairn-pack.json    pack "demo-seasonal" (requires demo-furniture)
 */
final class SamplePacks {

    static Path write(Path modRoot) throws IOException {
        Path furn = modRoot.resolve("media/cairn/furniture");
        Path seas = modRoot.resolve("media/cairn/seasonal");
        Files.createDirectories(furn.resolve("models"));
        Files.createDirectories(furn.resolve("textures"));
        Files.createDirectories(seas.resolve("textures"));

        Files.write(furn.resolve("textures/sofa_red.png"), png(64, 64, 0xFFCC2222));
        Files.write(furn.resolve("textures/sofa_blue.png"), png(64, 64, 0xFF2244CC));
        Files.write(furn.resolve("textures/oak_orm.png"), png(32, 32, 0xFFFFB000));
        Files.write(seas.resolve("textures/xmas_plaid.png"), png(128, 128, 0xFF116622));

        // LOD0: binary .glb, two materials (Fabric with an embedded texture, Wood without)
        Files.write(furn.resolve("models/sofa.glb"), sofaGlb(png(16, 16, 0xFFEEEEEE)));
        // LOD1: .gltf with a data-URI buffer, Fabric only
        Files.writeString(furn.resolve("models/sofa_lod1.gltf"), sofaLod1Gltf());

        Files.writeString(furn.resolve("cairn-pack.json"), """
                {
                  "cairnPack": 1,
                  "id": "demo-furniture",
                  "name": "Demo Furniture",
                  "version": "1.0.0",
                  "priority": 10,

                  "textures": {
                    "sofa_red":  "textures/sofa_red.png",
                    "sofa_blue": { "file": "textures/sofa_blue.png", "colorSpace": "srgb", "mipmaps": true }
                  },

                  "materials": {
                    "fabric_red": { "albedo": "sofa_red", "roughness": 0.9, "metallic": 0.0 },
                    "oak":        { "baseColor": [0.55, 0.38, 0.22, 1.0], "orm": "textures/oak_orm.png" }
                  },

                  "models": {
                    "sofa": {
                      "lods": [
                        { "mesh": "models/sofa.glb",       "maxDistance": 25 },
                        { "mesh": "models/sofa_lod1.gltf", "maxDistance": 80 }
                      ],
                      "materials": { "Fabric": "fabric_red" },
                      "tags": ["seating", "indoor"],
                      "bind": { "sprites": ["furniture_seating_indoor_01_*", { "sprite": "furniture_seating_indoor_01_7", "yaw": 90 }], "priority": 0 }
                    },
                    "crate": {
                      "mesh": "models/sofa.glb",
                      "materials": { "*": "oak" },
                      "tags": ["storage"],
                      "bind": { "sprites": ["furniture_*"], "priority": -10 }
                    }
                  },

                  "swapLayers": {
                    "variants": {
                      "priority": 100,
                      "rules": [
                        { "select": { "sprite": "furniture_seating_indoor_01_4" }, "slot": "Fabric",
                          "textures": { "albedo": "sofa_blue" } }
                      ]
                    }
                  }
                }
                """);

        Files.writeString(seas.resolve("cairn-pack.json"), """
                {
                  "cairnPack": 1,
                  "id": "demo-seasonal",
                  "requires": ["demo-furniture"],
                  "priority": 20,
                  "materials": {
                    "plaid": { "albedo": "textures/xmas_plaid.png", "roughness": 0.7 }
                  },
                  "swapLayers": {
                    "christmas": {
                      "priority": 500,
                      "enabled": false,
                      "rules": [
                        { "select": { "tag": "seating" }, "slot": "*", "material": "plaid" }
                      ]
                    }
                  }
                }
                """);
        return modRoot;
    }

    static Path writeBroken(Path modRoot) throws IOException {
        Path dir = modRoot.resolve("media/cairn/broken");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("cairn-pack.json"), """
                {
                  "cairnPack": 1,
                  "id": "broken-pack",
                  "materials": { "bad": { "albedo": "textures/does_not_exist.png" } }
                }
                """);
        return dir;
    }

    // ------------------------------------------------------------------ helpers

    static byte[] png(int w, int h, int argb) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setRGB(x, y, argb);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** Unit cube: top face uses material 0 (Fabric), the other 5 faces material 1 (Wood). No normals (generated). */
    private static float[] cubePositions() {
        float[][] faces = {
                {-.5f, .5f, -.5f, -.5f, .5f, .5f, .5f, .5f, .5f, .5f, .5f, -.5f},     // +Y (top)
                {-.5f, -.5f, .5f, -.5f, -.5f, -.5f, .5f, -.5f, -.5f, .5f, -.5f, .5f}, // -Y
                {.5f, -.5f, -.5f, .5f, .5f, -.5f, .5f, .5f, .5f, .5f, -.5f, .5f},     // +X
                {-.5f, -.5f, .5f, -.5f, .5f, .5f, -.5f, .5f, -.5f, -.5f, -.5f, -.5f}, // -X
                {.5f, -.5f, .5f, .5f, .5f, .5f, -.5f, .5f, .5f, -.5f, -.5f, .5f},     // +Z
                {-.5f, -.5f, -.5f, -.5f, .5f, -.5f, .5f, .5f, -.5f, .5f, -.5f, -.5f}  // -Z
        };
        float[] out = new float[6 * 12];
        for (int f = 0; f < 6; f++) System.arraycopy(faces[f], 0, out, f * 12, 12);
        return out;
    }

    private static byte[] sofaGlb(byte[] embeddedPng) {
        float[] pos = cubePositions(); // 24 verts
        float[] uv = new float[24 * 2];
        for (int v = 0; v < 24; v++) { uv[v * 2] = (v % 4 == 2 || v % 4 == 3) ? 1 : 0; uv[v * 2 + 1] = (v % 4 == 1 || v % 4 == 2) ? 1 : 0; }
        short[] topIdx = {0, 1, 2, 0, 2, 3};
        short[] restIdx = new short[30];
        for (int f = 1; f < 6; f++) {
            int b = f * 4, o = (f - 1) * 6;
            restIdx[o] = (short) b; restIdx[o + 1] = (short) (b + 1); restIdx[o + 2] = (short) (b + 2);
            restIdx[o + 3] = (short) b; restIdx[o + 4] = (short) (b + 2); restIdx[o + 5] = (short) (b + 3);
        }
        ByteBuffer bin = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        int posOff = 0; for (float f : pos) bin.putFloat(f);
        int uvOff = bin.position(); for (float f : uv) bin.putFloat(f);
        int topOff = bin.position(); for (short s : topIdx) bin.putShort(s);
        int restOff = bin.position(); for (short s : restIdx) bin.putShort(s);
        while (bin.position() % 4 != 0) bin.put((byte) 0);
        int imgOff = bin.position(); bin.put(embeddedPng);
        while (bin.position() % 4 != 0) bin.put((byte) 0);
        int binLen = bin.position();

        String json = """
                {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
                 "nodes":[{"mesh":0,"translation":[0,0.5,0],"scale":[2,1,1]}],
                 "meshes":[{"primitives":[
                   {"attributes":{"POSITION":0,"TEXCOORD_0":1},"indices":2,"material":0},
                   {"attributes":{"POSITION":0,"TEXCOORD_0":1},"indices":3,"material":1}]}],
                 "materials":[
                   {"name":"Fabric","pbrMetallicRoughness":{"baseColorTexture":{"index":0},"metallicFactor":0,"roughnessFactor":0.8}},
                   {"name":"Wood","pbrMetallicRoughness":{"baseColorFactor":[0.4,0.25,0.1,1],"metallicFactor":0,"roughnessFactor":0.6}}],
                 "textures":[{"source":0,"sampler":0}],
                 "samplers":[{"magFilter":9729,"wrapS":10497}],
                 "images":[{"bufferView":4,"mimeType":"image/png"}],
                 "buffers":[{"byteLength":%d}],
                 "bufferViews":[
                   {"buffer":0,"byteOffset":%d,"byteLength":288},
                   {"buffer":0,"byteOffset":%d,"byteLength":192},
                   {"buffer":0,"byteOffset":%d,"byteLength":12},
                   {"buffer":0,"byteOffset":%d,"byteLength":60},
                   {"buffer":0,"byteOffset":%d,"byteLength":%d}],
                 "accessors":[
                   {"bufferView":0,"componentType":5126,"count":24,"type":"VEC3","min":[-0.5,-0.5,-0.5],"max":[0.5,0.5,0.5]},
                   {"bufferView":1,"componentType":5126,"count":24,"type":"VEC2"},
                   {"bufferView":2,"componentType":5123,"count":6,"type":"SCALAR"},
                   {"bufferView":3,"componentType":5123,"count":30,"type":"SCALAR"}]}
                """.formatted(binLen, posOff, uvOff, topOff, restOff, imgOff, embeddedPng.length);
        byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
        int jsonPadded = (jsonBytes.length + 3) & ~3;
        int total = 12 + 8 + jsonPadded + 8 + binLen;
        ByteBuffer glb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        glb.putInt(0x46546C67).putInt(2).putInt(total);
        glb.putInt(jsonPadded).putInt(0x4E4F534A).put(jsonBytes);
        for (int i = jsonBytes.length; i < jsonPadded; i++) glb.put((byte) ' ');
        glb.putInt(binLen).putInt(0x004E4942).put(bin.array(), 0, binLen);
        return glb.array();
    }

    private static String sofaLod1Gltf() {
        // A single quad, Fabric material, buffer as a data URI.
        ByteBuffer b = ByteBuffer.allocate(4 * 3 * 4 + 6 * 2 + 2).order(ByteOrder.LITTLE_ENDIAN);
        float[] p = {-1, 1, -.5f, -1, 1, .5f, 1, 1, .5f, 1, 1, -.5f};
        for (float f : p) b.putFloat(f);
        for (short s : new short[]{0, 1, 2, 0, 2, 3}) b.putShort(s);
        b.putShort((short) 0);
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(b.array());
        return """
                {"asset":{"version":"2.0"},"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],
                 "materials":[{"name":"Fabric"}],
                 "buffers":[{"byteLength":62,"uri":"%s"}],
                 "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":48},{"buffer":0,"byteOffset":48,"byteLength":12}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3"},
                              {"bufferView":1,"componentType":5123,"count":6,"type":"SCALAR"}]}
                """.formatted(uri);
    }
}
