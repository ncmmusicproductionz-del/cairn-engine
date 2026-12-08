/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.gltf;

import cairn.asset.CairnAssetException;
import cairn.asset.data.MeshData;
import cairn.asset.data.TextureData;
import cairn.asset.def.AlphaMode;
import cairn.asset.def.TextureDef;
import cairn.asset.image.ImageDecoder;
import cairn.asset.json.Json;
import cairn.asset.json.JsonView;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * glTF 2.0 reader (.gltf + external/data-URI buffers, and binary .glb).
 *
 * Two entry points:
 *  - {@link #readHeader(Path)}: JSON only, cheap. Used at pack load to discover material
 *    slots and embedded materials/images without touching geometry.
 *  - {@link #loadMesh(Path)} / {@link #loadImage(Path, int)}: full decode on a worker thread.
 *
 * The default scene's node hierarchy is flattened into one mesh in model space, grouped
 * into one {@link MeshData.SubMesh} per material slot. Missing normals/tangents are generated.
 */
public final class GltfLoader {

    private static final int GLB_MAGIC = 0x46546C67;   // "glTF"
    private static final int CHUNK_JSON = 0x4E4F534A;  // "JSON"
    private static final int CHUNK_BIN = 0x004E4942;   // "BIN\0"
    public static final String DEFAULT_SLOT = "default";

    private GltfLoader() {}

    // ------------------------------------------------------------------ header

    /** Material info extracted from the glTF header (no pixels). Texture fields are image indices or -1. */
    public record GltfMaterial(
            String slotName,
            float[] baseColor, float metallic, float roughness,
            float[] emissive, float emissiveStrength,
            float normalScale, float occlusionStrength,
            AlphaMode alphaMode, float alphaCutoff, boolean doubleSided,
            int albedoImage, int metalRoughImage, int normalImage, int occlusionImage, int emissiveImage,
            TextureDef.Wrap wrap, TextureDef.Filter filter
    ) {}

    public record GltfHeader(Path path, List<String> slots, List<GltfMaterial> slotMaterials, int imageCount) {}

    public static GltfHeader readHeader(Path path) {
        JsonView root = readJson(path);
        List<Integer> slotMatIndices = collectSlotMaterialIndices(root);
        List<String> slots = new ArrayList<>();
        List<GltfMaterial> mats = new ArrayList<>();
        JsonView materials = root.opt("materials");
        JsonView textures = root.opt("textures");
        JsonView samplers = root.opt("samplers");
        java.util.Set<String> used = new java.util.HashSet<>();
        for (int mi : slotMatIndices) {
            if (mi < 0) {
                slots.add(DEFAULT_SLOT);
                mats.add(defaultGltfMaterial());
                continue;
            }
            JsonView m = materials.at(mi);
            String name = m.optString("name", "material_" + mi);
            String unique = name;
            for (int n = 2; used.contains(unique); n++) unique = name + "_" + n;
            used.add(unique);
            slots.add(unique);
            mats.add(parseMaterial(unique, m, textures, samplers));
        }
        int images = root.opt("images") == null ? 0 : root.get("images").size();
        return new GltfHeader(path, slots, mats, images);
    }

    private static GltfMaterial defaultGltfMaterial() {
        return new GltfMaterial(DEFAULT_SLOT, new float[]{1, 1, 1, 1}, 1f, 1f, new float[]{0, 0, 0}, 1f, 1f, 1f,
                AlphaMode.OPAQUE, 0.5f, false, -1, -1, -1, -1, -1, TextureDef.Wrap.REPEAT, TextureDef.Filter.LINEAR);
    }

    private static GltfMaterial parseMaterial(String slot, JsonView m, JsonView textures, JsonView samplers) {
        JsonView pbr = m.opt("pbrMetallicRoughness");
        float[] base = pbr == null ? new float[]{1, 1, 1, 1} : pbr.optFloats("baseColorFactor", new float[]{1, 1, 1, 1});
        float metallic = pbr == null ? 1f : pbr.optFloat("metallicFactor", 1f);
        float roughness = pbr == null ? 1f : pbr.optFloat("roughnessFactor", 1f);
        int albedo = pbr == null ? -1 : imageOf(pbr.opt("baseColorTexture"), textures);
        int mr = pbr == null ? -1 : imageOf(pbr.opt("metallicRoughnessTexture"), textures);
        JsonView nt = m.opt("normalTexture");
        JsonView ot = m.opt("occlusionTexture");
        float emStrength = 1f;
        JsonView ext = m.opt("extensions");
        if (ext != null && ext.has("KHR_materials_emissive_strength")) {
            emStrength = ext.get("KHR_materials_emissive_strength").optFloat("emissiveStrength", 1f);
        }
        TextureDef.Wrap wrap = TextureDef.Wrap.REPEAT;
        TextureDef.Filter filter = TextureDef.Filter.LINEAR;
        JsonView firstTex = pbr == null ? null : pbr.opt("baseColorTexture");
        if (firstTex != null && textures != null) {
            JsonView t = textures.at(firstTex.get("index").asInt());
            if (t.has("sampler") && samplers != null) {
                JsonView s = samplers.at(t.get("sampler").asInt());
                int ws = s.optInt("wrapS", 10497);
                wrap = ws == 33071 ? TextureDef.Wrap.CLAMP : ws == 33648 ? TextureDef.Wrap.MIRROR : TextureDef.Wrap.REPEAT;
                int mag = s.optInt("magFilter", 9729);
                filter = mag == 9728 ? TextureDef.Filter.NEAREST : TextureDef.Filter.LINEAR;
            }
        }
        return new GltfMaterial(slot, base, metallic, roughness,
                m.optFloats("emissiveFactor", new float[]{0, 0, 0}), emStrength,
                nt == null ? 1f : nt.optFloat("scale", 1f),
                ot == null ? 1f : ot.optFloat("strength", 1f),
                m.optEnum("alphaMode", AlphaMode.class, AlphaMode.OPAQUE),
                m.optFloat("alphaCutoff", 0.5f),
                m.optBool("doubleSided", false),
                albedo, mr, imageOf(nt, textures), imageOf(ot, textures), imageOf(m.opt("emissiveTexture"), textures),
                wrap, filter);
    }

    private static int imageOf(JsonView texInfo, JsonView textures) {
        if (texInfo == null || textures == null) return -1;
        JsonView t = textures.at(texInfo.get("index").asInt());
        JsonView src = t.opt("source");
        return src == null ? -1 : src.asInt();
    }

    /** Material indices actually used by triangle primitives in the scene, in first-seen order; -1 = no material. */
    private static List<Integer> collectSlotMaterialIndices(JsonView root) {
        List<Integer> out = new ArrayList<>();
        JsonView meshes = root.opt("meshes");
        if (meshes == null) return out;
        for (int meshIdx : sceneMeshIndices(root)) {
            for (JsonView prim : meshes.at(meshIdx).get("primitives").items()) {
                if (prim.optInt("mode", 4) != 4) continue;
                int mi = prim.optInt("material", -1);
                if (!out.contains(mi)) out.add(mi);
            }
        }
        // Keep material order stable (by glTF index), "default" last.
        out.sort((a, b) -> a < 0 ? 1 : b < 0 ? -1 : Integer.compare(a, b));
        return out;
    }

    private static List<Integer> sceneMeshIndices(JsonView root) {
        List<Integer> out = new ArrayList<>();
        walkScene(root, (meshIdx, matrix) -> out.add(meshIdx));
        return out;
    }

    // ------------------------------------------------------------------ mesh

    public static MeshData loadMesh(Path path) {
        Document doc = Document.load(path);
        JsonView root = doc.json;
        GltfHeader header = readHeaderFrom(path, root);
        Map<Integer, Integer> matToSlot = new LinkedHashMap<>();
        List<Integer> slotMats = collectSlotMaterialIndices(root);
        for (int i = 0; i < slotMats.size(); i++) matToSlot.put(slotMats.get(i), i);

        int slotCount = header.slots().size();
        List<FloatList> slotVerts = new ArrayList<>();
        List<IntList> slotIdx = new ArrayList<>();
        for (int i = 0; i < slotCount; i++) { slotVerts.add(new FloatList()); slotIdx.add(new IntList()); }

        JsonView meshes = root.opt("meshes");
        if (meshes == null) throw new CairnAssetException(path + ": glTF contains no meshes");

        walkScene(root, (meshIdx, world) -> {
            float[] nrmMat = Mat.normalMatrix(world);
            for (JsonView prim : meshes.at(meshIdx).get("primitives").items()) {
                if (prim.optInt("mode", 4) != 4) continue; // only triangles
                int slot = matToSlot.get(prim.optInt("material", -1));
                appendPrimitive(doc, prim, world, nrmMat, slotVerts.get(slot), slotIdx.get(slot));
            }
        });

        // Concatenate per-slot ranges into one VB/IB.
        FloatList allV = new FloatList();
        IntList allI = new IntList();
        List<MeshData.SubMesh> subs = new ArrayList<>();
        for (int s = 0; s < slotCount; s++) {
            int base = allV.size / MeshData.STRIDE;
            int first = allI.size;
            allV.addAll(slotVerts.get(s));
            IntList il = slotIdx.get(s);
            for (int i = 0; i < il.size; i++) allI.add(il.data[i] + base);
            if (il.size > 0) subs.add(new MeshData.SubMesh(s, first, il.size));
        }
        if (allI.size == 0) throw new CairnAssetException(path + ": no triangle geometry in default scene");

        float[] v = allV.toArray();
        float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int i = 0; i < v.length; i += MeshData.STRIDE) {
            for (int a = 0; a < 3; a++) {
                min[a] = Math.min(min[a], v[i + a]);
                max[a] = Math.max(max[a], v[i + a]);
            }
        }
        return new MeshData(v, allI.toArray(), subs, min, max);
    }

    private static GltfHeader readHeaderFrom(Path path, JsonView root) {
        // Same logic as readHeader, but reusing an already parsed document.
        List<Integer> mats = collectSlotMaterialIndices(root);
        List<String> slots = new ArrayList<>();
        JsonView materials = root.opt("materials");
        java.util.Set<String> used = new java.util.HashSet<>();
        for (int mi : mats) {
            if (mi < 0) { slots.add(DEFAULT_SLOT); continue; }
            String name = materials.at(mi).optString("name", "material_" + mi);
            String unique = name;
            for (int n = 2; used.contains(unique); n++) unique = name + "_" + n;
            used.add(unique);
            slots.add(unique);
        }
        return new GltfHeader(path, slots, List.of(), 0);
    }

    private static void appendPrimitive(Document doc, JsonView prim, float[] world, float[] nrmMat,
                                        FloatList outV, IntList outI) {
        JsonView attrs = prim.get("attributes");
        if (!attrs.has("POSITION")) throw attrs.fail("primitive has no POSITION attribute");
        float[] pos = doc.readFloats(attrs.get("POSITION").asInt(), 3);
        int n = pos.length / 3;
        float[] nrm = attrs.has("NORMAL") ? doc.readFloats(attrs.get("NORMAL").asInt(), 3) : null;
        float[] uv = attrs.has("TEXCOORD_0") ? doc.readFloats(attrs.get("TEXCOORD_0").asInt(), 2) : new float[n * 2];
        float[] tan = attrs.has("TANGENT") ? doc.readFloats(attrs.get("TANGENT").asInt(), 4) : null;
        int[] idx;
        if (prim.has("indices")) idx = doc.readIndices(prim.get("indices").asInt());
        else { idx = new int[n]; for (int i = 0; i < n; i++) idx[i] = i; }
        if (idx.length % 3 != 0) throw prim.fail("index count is not a multiple of 3");

        if (nrm == null) nrm = MeshMath.generateNormals(pos, idx);
        if (tan == null) tan = MeshMath.generateTangents(pos, nrm, uv, idx);

        int base = outV.size / MeshData.STRIDE;
        float[] tmp = new float[3];
        for (int i = 0; i < n; i++) {
            Mat.transformPoint(world, pos[i * 3], pos[i * 3 + 1], pos[i * 3 + 2], tmp);
            outV.add(tmp[0]); outV.add(tmp[1]); outV.add(tmp[2]);
            Mat.transformDir3(nrmMat, nrm[i * 3], nrm[i * 3 + 1], nrm[i * 3 + 2], tmp);
            MeshMath.normalize(tmp);
            outV.add(tmp[0]); outV.add(tmp[1]); outV.add(tmp[2]);
            outV.add(uv[i * 2]); outV.add(uv[i * 2 + 1]);
            Mat.transformDirAffine(world, tan[i * 4], tan[i * 4 + 1], tan[i * 4 + 2], tmp);
            MeshMath.normalize(tmp);
            float w = tan[i * 4 + 3];
            if (Mat.det3(world) < 0) w = -w; // mirrored node flips handedness
            outV.add(tmp[0]); outV.add(tmp[1]); outV.add(tmp[2]); outV.add(w);
        }
        boolean flipWinding = Mat.det3(world) < 0;
        for (int t = 0; t < idx.length; t += 3) {
            if (flipWinding) {
                outI.add(base + idx[t]); outI.add(base + idx[t + 2]); outI.add(base + idx[t + 1]);
            } else {
                outI.add(base + idx[t]); outI.add(base + idx[t + 1]); outI.add(base + idx[t + 2]);
            }
        }
    }

    // ------------------------------------------------------------------ images

    public static TextureData loadImage(Path path, int imageIndex) {
        Document doc = Document.load(path);
        JsonView images = doc.json.opt("images");
        if (images == null || imageIndex < 0 || imageIndex >= images.size()) {
            throw new CairnAssetException(path + ": image index " + imageIndex + " out of range");
        }
        JsonView img = images.at(imageIndex);
        byte[] bytes;
        if (img.has("uri")) bytes = doc.readUri(img.get("uri").asString());
        else if (img.has("bufferView")) bytes = doc.bufferViewBytes(img.get("bufferView").asInt());
        else throw img.fail("image has neither uri nor bufferView");
        return ImageDecoder.decode(bytes, path + "#image" + imageIndex);
    }

    // ------------------------------------------------------------------ scene walk

    interface MeshVisitor { void visit(int meshIndex, float[] worldMatrix); }

    private static void walkScene(JsonView root, MeshVisitor v) {
        JsonView nodes = root.opt("nodes");
        JsonView scenes = root.opt("scenes");
        if (nodes == null || scenes == null || scenes.size() == 0) {
            // No scene graph: treat every mesh as placed at the origin.
            JsonView meshes = root.opt("meshes");
            if (meshes != null) for (int i = 0; i < meshes.size(); i++) v.visit(i, Mat.identity());
            return;
        }
        int sceneIdx = root.optInt("scene", 0);
        JsonView scene = scenes.at(sceneIdx);
        JsonView sceneNodes = scene.opt("nodes");
        if (sceneNodes == null) return;
        for (JsonView n : sceneNodes.items()) walkNode(nodes, n.asInt(), Mat.identity(), v, 0);
    }

    private static void walkNode(JsonView nodes, int idx, float[] parent, MeshVisitor v, int depth) {
        if (depth > 64) throw new CairnAssetException("glTF node hierarchy too deep (cycle?)");
        JsonView node = nodes.at(idx);
        float[] world = Mat.mul(parent, localMatrix(node));
        if (node.has("mesh")) v.visit(node.get("mesh").asInt(), world);
        JsonView children = node.opt("children");
        if (children != null) for (JsonView c : children.items()) walkNode(nodes, c.asInt(), world, v, depth + 1);
    }

    private static float[] localMatrix(JsonView node) {
        if (node.has("matrix")) return node.get("matrix").asFloats(16);
        float[] t = node.optFloats("translation", new float[]{0, 0, 0});
        float[] r = node.optFloats("rotation", new float[]{0, 0, 0, 1});
        float[] s = node.optFloats("scale", new float[]{1, 1, 1});
        return Mat.trs(t, r, s);
    }

    // ------------------------------------------------------------------ IO

    private static JsonView readJson(Path path) {
        try {
            if (isGlb(path)) {
                try (InputStream in = Files.newInputStream(path)) {
                    ByteBuffer hdr = ByteBuffer.wrap(in.readNBytes(20)).order(ByteOrder.LITTLE_ENDIAN);
                    if (hdr.remaining() < 20 || hdr.getInt(0) != GLB_MAGIC) throw new CairnAssetException(path + ": not a GLB file");
                    if (hdr.getInt(4) != 2) throw new CairnAssetException(path + ": only glTF 2.0 is supported");
                    int jsonLen = hdr.getInt(12);
                    if (hdr.getInt(16) != CHUNK_JSON) throw new CairnAssetException(path + ": first GLB chunk is not JSON");
                    byte[] json = in.readNBytes(jsonLen);
                    return Json.parseView(new String(json, StandardCharsets.UTF_8).trim(), path.getFileName().toString());
                }
            }
            return Json.parseView(Files.readString(path), path.getFileName().toString());
        } catch (IOException e) {
            throw new CairnAssetException("Cannot read " + path + ": " + e.getMessage(), e);
        }
    }

    static boolean isGlb(Path p) {
        return p.getFileName().toString().toLowerCase().endsWith(".glb");
    }

    /** Parsed glTF document with resolved buffers. */
    static final class Document {
        final Path path;
        final JsonView json;
        final ByteBuffer[] buffers;

        private Document(Path path, JsonView json, ByteBuffer[] buffers) {
            this.path = path;
            this.json = json;
            this.buffers = buffers;
        }

        // Small cache so several textures from one .glb don't re-read the file.
        private static final Map<Path, Object[]> CACHE = new LinkedHashMap<>(8, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Path, Object[]> e) { return size() > 4; }
        };

        static Document load(Path path) {
            long mtime;
            try { mtime = Files.getLastModifiedTime(path).toMillis(); }
            catch (IOException e) { throw new CairnAssetException("Cannot read " + path + ": " + e.getMessage(), e); }
            synchronized (CACHE) {
                Object[] hit = CACHE.get(path);
                if (hit != null && (Long) hit[0] == mtime) return (Document) hit[1];
            }
            Document d = loadUncached(path);
            synchronized (CACHE) { CACHE.put(path, new Object[]{mtime, d}); }
            return d;
        }

        private static Document loadUncached(Path path) {
            try {
                JsonView json;
                ByteBuffer glbBin = null;
                if (isGlb(path)) {
                    ByteBuffer all = ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
                    if (all.getInt(0) != GLB_MAGIC) throw new CairnAssetException(path + ": not a GLB file");
                    int total = all.getInt(8);
                    int off = 12;
                    String jsonText = null;
                    while (off + 8 <= total) {
                        int len = all.getInt(off);
                        int type = all.getInt(off + 4);
                        if (type == CHUNK_JSON) {
                            byte[] b = new byte[len];
                            all.get(off + 8, b);
                            jsonText = new String(b, StandardCharsets.UTF_8).trim();
                        } else if (type == CHUNK_BIN) {
                            glbBin = all.slice(off + 8, len).order(ByteOrder.LITTLE_ENDIAN);
                        }
                        off += 8 + len;
                    }
                    if (jsonText == null) throw new CairnAssetException(path + ": GLB has no JSON chunk");
                    json = Json.parseView(jsonText, path.getFileName().toString());
                } else {
                    json = Json.parseView(Files.readString(path), path.getFileName().toString());
                }
                JsonView bufs = json.opt("buffers");
                int count = bufs == null ? 0 : bufs.size();
                ByteBuffer[] buffers = new ByteBuffer[count];
                Document tmp = new Document(path, json, buffers);
                for (int i = 0; i < count; i++) {
                    JsonView b = bufs.at(i);
                    if (b.has("uri")) buffers[i] = ByteBuffer.wrap(tmp.readUri(b.get("uri").asString())).order(ByteOrder.LITTLE_ENDIAN);
                    else if (glbBin != null && i == 0) buffers[i] = glbBin;
                    else throw b.fail("buffer has no uri and no GLB BIN chunk");
                }
                return tmp;
            } catch (IOException e) {
                throw new CairnAssetException("Cannot read " + path + ": " + e.getMessage(), e);
            }
        }

        byte[] readUri(String uri) {
            if (uri.startsWith("data:")) {
                int comma = uri.indexOf(',');
                if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")) {
                    throw new CairnAssetException(path + ": only base64 data URIs are supported");
                }
                return Base64.getDecoder().decode(uri.substring(comma + 1));
            }
            String decoded = java.net.URLDecoder.decode(uri, StandardCharsets.UTF_8);
            Path p = path.getParent().resolve(decoded).normalize();
            // Never let a pack file reach outside its own folder.
            if (!p.startsWith(path.getParent().normalize())) {
                throw new CairnAssetException(path + ": uri escapes the model folder: " + uri);
            }
            try { return Files.readAllBytes(p); }
            catch (IOException e) { throw new CairnAssetException(path + ": cannot read " + uri, e); }
        }

        byte[] bufferViewBytes(int viewIdx) {
            JsonView bv = json.get("bufferViews").at(viewIdx);
            ByteBuffer buf = buffers[bv.get("buffer").asInt()];
            int off = bv.optInt("byteOffset", 0);
            int len = bv.get("byteLength").asInt();
            byte[] out = new byte[len];
            buf.get(off, out);
            return out;
        }

        float[] readFloats(int accIdx, int comps) {
            JsonView acc = json.get("accessors").at(accIdx);
            if (acc.has("sparse")) throw acc.fail("sparse accessors are not supported");
            int count = acc.get("count").asInt();
            int ac = componentsOf(acc.get("type").asString());
            if (ac != comps) throw acc.fail("expected " + comps + " components, got " + ac);
            int ct = acc.get("componentType").asInt();
            boolean norm = acc.optBool("normalized", false);
            float[] out = new float[count * comps];
            if (!acc.has("bufferView")) return out; // all zeros per spec
            View view = view(acc, comps, ct);
            for (int i = 0; i < count; i++) {
                int p = view.offset + i * view.stride;
                for (int c = 0; c < comps; c++) {
                    out[i * comps + c] = switch (ct) {
                        case 5126 -> view.buf.getFloat(p + c * 4);
                        case 5121 -> norm ? (view.buf.get(p + c) & 0xFF) / 255f : (view.buf.get(p + c) & 0xFF);
                        case 5120 -> norm ? Math.max(view.buf.get(p + c) / 127f, -1f) : view.buf.get(p + c);
                        case 5123 -> norm ? (view.buf.getShort(p + c * 2) & 0xFFFF) / 65535f : (view.buf.getShort(p + c * 2) & 0xFFFF);
                        case 5122 -> norm ? Math.max(view.buf.getShort(p + c * 2) / 32767f, -1f) : view.buf.getShort(p + c * 2);
                        default -> throw acc.fail("unsupported componentType " + ct);
                    };
                }
            }
            return out;
        }

        int[] readIndices(int accIdx) {
            JsonView acc = json.get("accessors").at(accIdx);
            int count = acc.get("count").asInt();
            int ct = acc.get("componentType").asInt();
            View view = view(acc, 1, ct);
            int[] out = new int[count];
            for (int i = 0; i < count; i++) {
                int p = view.offset + i * view.stride;
                out[i] = switch (ct) {
                    case 5121 -> view.buf.get(p) & 0xFF;
                    case 5123 -> view.buf.getShort(p) & 0xFFFF;
                    case 5125 -> view.buf.getInt(p);
                    default -> throw acc.fail("unsupported index componentType " + ct);
                };
            }
            return out;
        }

        private record View(ByteBuffer buf, int offset, int stride) {}

        private View view(JsonView acc, int comps, int ct) {
            JsonView bv = json.get("bufferViews").at(acc.get("bufferView").asInt());
            ByteBuffer buf = buffers[bv.get("buffer").asInt()];
            int elem = comps * componentSize(ct);
            int stride = bv.optInt("byteStride", 0);
            if (stride == 0) stride = elem;
            int offset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0);
            int count = acc.get("count").asInt();
            long end = (long) offset + (long) (count - 1) * stride + elem;
            if (count > 0 && end > buf.limit()) throw acc.fail("accessor reads past end of buffer");
            return new View(buf, offset, stride);
        }

        private static int componentSize(int ct) {
            return switch (ct) {
                case 5120, 5121 -> 1;
                case 5122, 5123 -> 2;
                case 5125, 5126 -> 4;
                default -> throw new CairnAssetException("bad componentType " + ct);
            };
        }

        private static int componentsOf(String type) {
            return switch (type) {
                case "SCALAR" -> 1;
                case "VEC2" -> 2;
                case "VEC3" -> 3;
                case "VEC4" -> 4;
                case "MAT4" -> 16;
                default -> throw new CairnAssetException("unsupported accessor type " + type);
            };
        }
    }

    // ------------------------------------------------------------------ small growable arrays

    static final class FloatList {
        float[] data = new float[1024];
        int size;
        void add(float f) { if (size == data.length) data = java.util.Arrays.copyOf(data, size * 2); data[size++] = f; }
        void addAll(FloatList o) {
            if (size + o.size > data.length) data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, size + o.size));
            System.arraycopy(o.data, 0, data, size, o.size);
            size += o.size;
        }
        float[] toArray() { return java.util.Arrays.copyOf(data, size); }
    }

    static final class IntList {
        int[] data = new int[1024];
        int size;
        void add(int v) { if (size == data.length) data = java.util.Arrays.copyOf(data, size * 2); data[size++] = v; }
        int[] toArray() { return java.util.Arrays.copyOf(data, size); }
    }
}
