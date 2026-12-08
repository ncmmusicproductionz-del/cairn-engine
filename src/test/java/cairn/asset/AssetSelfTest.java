/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

import cairn.asset.def.MaterialDef;
import cairn.asset.def.MeshDef;
import cairn.asset.def.ModelDef;
import cairn.asset.def.TextureChannel;
import cairn.asset.def.TextureDef;
import cairn.asset.pack.PackDiscovery;
import cairn.asset.pack.PackParser;
import cairn.asset.stream.ResourceStreamer;
import cairn.asset.swap.MaterialInstance;
import cairn.asset.swap.MaterialOverride;
import cairn.asset.swap.OverrideSet;
import cairn.asset.swap.Selector;
import cairn.asset.swap.SwapLayer;
import cairn.asset.swap.SwapRule;
import cairn.asset.swap.SwapService;
import cairn.asset.swap.SwapTarget;
import cairn.asset.swap.Tags;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Dependency-free self-test: java cairn.asset.AssetSelfTest */
public final class AssetSelfTest {

    private static int passed, failed;

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("cairn-test");
        Path mod = SamplePacks.write(tmp.resolve("DemoMod"));
        Path badMod = tmp.resolve("BadMod");
        SamplePacks.writeBroken(badMod);

        // ---------------------------------------------------------------- discovery
        PackDiscovery.Result found = PackDiscovery.discover(List.of(mod, badMod));
        check("two good packs discovered", found.packs().size() == 2, found.packs().size());
        check("dependency order", found.packs().get(0).id().equals("demo-furniture")
                && found.packs().get(1).id().equals("demo-seasonal"), found.packs());
        check("broken pack reported with JSON path",
                found.errors().size() == 1 && found.errors().get(0).contains("$.materials.bad.albedo")
                        && found.errors().get(0).contains("file not found"), found.errors());

        // ---------------------------------------------------------------- install
        AssetRegistry reg = new AssetRegistry(GpuBackend.NULL, new AssetConfig(0, 64L << 20, 1L << 30, 0));
        List<String> log = new ArrayList<>();
        reg.streamer().setErrorSink(log::add);
        AssetRegistry.InstallReport rep = reg.install(found.packs());
        check("install has no errors", rep.errors().isEmpty(), rep.errors());
        check("install has no warnings", rep.warnings().isEmpty(), rep.warnings());
        check("two swap layers declared", rep.swapLayers().size() == 2, rep.swapLayers());

        AssetKey sofa = AssetKey.parse("demo-furniture:sofa");
        AssetKey crate = AssetKey.parse("demo-furniture:crate");
        ModelDef sofaDef = reg.modelDef(sofa);
        check("slots from glTF material names", sofaDef.slots().equals(List.of("Fabric", "Wood")), sofaDef.slots());
        check("Fabric default from JSON", sofaDef.defaultMaterial(0) == AssetKey.parse("demo-furniture:fabric_red"),
                sofaDef.defaultMaterial(0));
        check("Wood default from glTF", sofaDef.defaultMaterial(1) == AssetKey.parse("demo-furniture:models/sofa.glb#Wood"),
                sofaDef.defaultMaterial(1));
        check("LOD1 slot remap", sofaDef.lods().get(1).modelSlot(0) == 0, sofaDef.lods().get(1));
        MaterialDef wood = reg.materialDef(sofaDef.defaultMaterial(1));
        check("glTF baseColorFactor imported", Math.abs(wood.baseColor()[0] - 0.4f) < 1e-6, wood);
        MaterialDef fabricGltf = reg.materialDef(AssetKey.parse("demo-furniture:models/sofa.glb#Fabric"));
        check("glTF embedded image declared", fabricGltf.texture(TextureChannel.ALBEDO) != null
                && reg.texture(fabricGltf.texture(TextureChannel.ALBEDO)) != null, fabricGltf);
        MaterialDef oak = reg.materialDef(AssetKey.parse("demo-furniture:oak"));
        check("orm alias fills both channels", oak.texture(TextureChannel.METAL_ROUGH) != null
                && oak.texture(TextureChannel.METAL_ROUGH) == oak.texture(TextureChannel.OCCLUSION), oak);
        TextureDef ormTex = (TextureDef) reg.streamer().def(reg.texture(oak.texture(TextureChannel.METAL_ROUGH)));
        check("inline orm texture is linear", ormTex.colorSpace() == cairn.asset.def.ColorSpace.LINEAR, ormTex);

        // ---------------------------------------------------------------- sprite binding
        check("exact binding wins", reg.modelForSprite("furniture_seating_indoor_01_7") == sofa,
                reg.modelForSprite("furniture_seating_indoor_01_7"));
        check("specific glob beats lower-priority glob", reg.modelForSprite("furniture_seating_indoor_01_2") == sofa,
                reg.modelForSprite("furniture_seating_indoor_01_2"));
        check("fallback glob", reg.modelForSprite("furniture_storage_01_0") == crate, reg.modelForSprite("furniture_storage_01_0"));
        check("per-sprite yaw", reg.spriteModel("furniture_seating_indoor_01_7").yaw() == 90f
                && reg.spriteModel("furniture_seating_indoor_01_2").yaw() == 0f, reg.spriteModel("furniture_seating_indoor_01_7"));
        check("unbound sprite stays 2D", reg.modelForSprite("walls_exterior_01_0") == null, null);

        // ---------------------------------------------------------------- mesh streaming
        Handle<MeshDef> lod0 = reg.mesh(sofaDef.lods().get(0).mesh());
        reg.acquireMesh(lod0, 0);
        check("mesh queued", reg.state(lod0) == LoadState.QUEUED, reg.state(lod0));
        reg.update();
        check("mesh ready after one frame (sync mode)", reg.state(lod0) == LoadState.READY, reg.streamer().error(lod0));
        ResourceStreamer.MeshInfo info = reg.meshInfo(lod0);
        check("two submeshes (one per slot)", info.subMeshes().size() == 2, info.subMeshes());
        check("submesh index counts", info.subMeshes().get(0).indexCount() == 6 && info.subMeshes().get(1).indexCount() == 30,
                info.subMeshes());
        check("node TRS applied to bounds", approx(info.boundsMin()[0], -1) && approx(info.boundsMax()[0], 1)
                && approx(info.boundsMin()[1], 0) && approx(info.boundsMax()[1], 1),
                java.util.Arrays.toString(info.boundsMin()) + " " + java.util.Arrays.toString(info.boundsMax()));
        Handle<MeshDef> lod1 = reg.mesh(sofaDef.lods().get(1).mesh());
        reg.acquireMesh(lod1, 0);
        reg.update();
        check("data-URI .gltf mesh loads", reg.state(lod1) == LoadState.READY, reg.streamer().error(lod1));

        // ---------------------------------------------------------------- swaps
        SwapService swaps = new SwapService(reg);
        swaps.installPackLayers(rep.swapLayers());
        AtomicInteger changes = new AtomicInteger();
        swaps.setListener((e, o, n) -> changes.incrementAndGet());
        swaps.flush();

        // 1000 sofas across sprites _0.._9 (sprite _4 has a blue variant in the pack layer)
        int[] setOf = new int[1000];
        for (int e = 0; e < 1000; e++) {
            setOf[e] = swaps.track(e, new SwapTarget(sofa, "furniture_seating_indoor_01_" + (e % 10), new int[0], 10_000 + e));
        }
        check("1000 sofas resolve to 2 looks", swaps.liveSetCount() == 2, swaps.liveSetCount());
        OverrideSet plain = swaps.set(setOf[0]);
        OverrideSet blue = swaps.set(setOf[4]);
        check("pack variant rule: sprite _4 has blue fabric",
                blue.slot(0).textureKey(TextureChannel.ALBEDO) == AssetKey.parse("demo-furniture:sofa_blue"), blue.slot(0));
        check("Wood slot shared between looks", plain.slot(1) == blue.slot(1), plain.slot(1) + " vs " + blue.slot(1));
        check("Fabric red by default",
                plain.slot(0).textureKey(TextureChannel.ALBEDO) == AssetKey.parse("demo-furniture:sofa_red"), plain.slot(0));

        // Textures used by live materials are streaming.
        Handle<TextureDef> red = reg.texture(AssetKey.parse("demo-furniture:sofa_red"));
        check("material textures acquired on intern", reg.streamer().refs(red) == 1, reg.streamer().refs(red));
        Object before = reg.textureBinding(red, TextureChannel.ALBEDO);
        reg.update();
        Object after = reg.textureBinding(red, TextureChannel.ALBEDO);
        check("fallback while streaming, real texture after", before != after && reg.state(red) == LoadState.READY, before + " -> " + after);
        Handle<TextureDef> embedded = reg.texture(fabricGltf.texture(TextureChannel.ALBEDO));
        reg.acquireTexture(embedded, 0);
        reg.update();
        check("glb-embedded image decodes", reg.state(embedded) == LoadState.READY, reg.streamer().error(embedded));
        reg.releaseTexture(embedded);

        // Runtime swap from "another mod": one specific instance gets a custom texture.
        SwapLayer modLayer = swaps.createLayer("othermod:custom", "othermod", 200);
        long r1 = modLayer.add(new SwapRule(Selector.instance(10_042), "Fabric",
                MaterialOverride.builder().texture(TextureChannel.ALBEDO, AssetKey.parse("demo-furniture:sofa_blue")).roughness(0.3f).build()));
        changes.set(0);
        swaps.flush();
        check("single-instance rule touches one entity", changes.get() == 1, changes.get());
        MaterialInstance m42 = swaps.set(swaps.setOf(42)).slot(0);
        check("instance swap applied", m42.textureKey(TextureChannel.ALBEDO) == AssetKey.parse("demo-furniture:sofa_blue")
                && approx(m42.roughness, 0.3f), m42);

        // Glob rule: every sofa on a furniture_seating_indoor_01_<digit> sprite gets a green tint.
        long r2 = modLayer.add(new SwapRule(Selector.sprite("furniture_seating_indoor_01_?").andModel(sofa),
                "Fabric", MaterialOverride.builder().baseColor(0.5f, 1f, 0.5f, 1f).build()));
        changes.set(0);
        swaps.flush();
        check("glob+model rule re-resolves every matching sofa", changes.get() == 1000, changes.get());

        // Enable the seasonal layer (priority 500): material replacement wins over everything below.
        changes.set(0);
        swaps.layer("demo-seasonal:christmas").setEnabled(true);
        swaps.flush();
        OverrideSet xmas = swaps.set(swaps.setOf(42));
        check("higher layer material replace wins and clears lower overrides",
                xmas.slot(0).baseMaterial == AssetKey.parse("demo-seasonal:plaid")
                        && xmas.slot(0).textureKey(TextureChannel.ALBEDO) == AssetKey.parse("demo-seasonal:textures/xmas_plaid.png")
                        && approx(xmas.slot(0).roughness, 0.7f), xmas.slot(0));
        check("tag rule reached every sofa", changes.get() == 1000, changes.get());
        check("all sofas now share one look", swaps.liveSetCount() == 1, swaps.liveSetCount());
        check("plaid on every slot", xmas.slot(1) == xmas.slot(0), xmas);

        // Disable it again: previous looks come back, unused textures are released.
        swaps.layer("demo-seasonal:christmas").setEnabled(false);
        swaps.flush();
        Handle<TextureDef> plaid = reg.texture(AssetKey.parse("demo-seasonal:textures/xmas_plaid.png"));
        check("disabling layer restores looks", swaps.liveSetCount() > 1 && swaps.set(swaps.setOf(42)).slot(0).textureKey(TextureChannel.ALBEDO)
                == AssetKey.parse("demo-furniture:sofa_blue"), swaps.liveSetCount());
        check("plaid texture released", reg.streamer().refs(plaid) == 0, reg.streamer().refs(plaid));

        modLayer.remove(r1);
        modLayer.remove(r2);
        swaps.flush();
        check("removing rules returns to 2 looks", swaps.liveSetCount() == 2, swaps.liveSetCount());

        // Bad references fail fast at the call site.
        boolean threw = false;
        try {
            modLayer.add(new SwapRule(Selector.model(sofa), "Cushion", MaterialOverride.material(AssetKey.parse("demo-furniture:oak"))));
        } catch (IllegalArgumentException e) { threw = e.getMessage().contains("no slot \"Cushion\""); }
        check("unknown slot rejected with a helpful message", threw, null);

        // Retarget: sprite change moves an entity between looks.
        swaps.retarget(0, new SwapTarget(sofa, "furniture_seating_indoor_01_4", new int[0], 10_000));
        check("retarget picks up sprite rule", swaps.setOf(0) == swaps.setOf(4), swaps.setOf(0));

        // Tag on the entity itself (not the model).
        SwapLayer tagLayer = swaps.createLayer("othermod:burnt", "othermod", 50);
        tagLayer.add(new SwapRule(Selector.tag("burnt"), SwapRule.ALL_SLOTS, MaterialOverride.builder().baseColor(0.1f, 0.1f, 0.1f, 1).build()));
        swaps.flush();
        swaps.retarget(7, new SwapTarget(sofa, "furniture_seating_indoor_01_7", new int[]{Tags.id("burnt")}, 10_007));
        check("entity tag rule applies", swaps.set(swaps.setOf(7)).slot(1).baseColor()[0] == 0.1f, swaps.set(swaps.setOf(7)).slot(1));

        // Untrack everything: sets and textures are freed.
        for (int e = 0; e < 1000; e++) swaps.untrack(e);
        check("no sets left after untrack", swaps.liveSetCount() == 0, swaps.liveSetCount());
        check("no material instances left", swaps.instances().liveCount() == 0, swaps.instances().liveCount());
        check("texture refs back to zero", reg.streamer().refs(red) == 0, reg.streamer().refs(red));

        // ---------------------------------------------------------------- eviction
        AssetRegistry small = new AssetRegistry(GpuBackend.NULL, new AssetConfig(0, 64L << 20, 1, 2));
        small.install(PackDiscovery.discover(List.of(mod)).packs());
        Handle<TextureDef> t = small.texture(AssetKey.parse("demo-furniture:sofa_red"));
        small.acquireTexture(t, 0);
        small.update();
        small.releaseTexture(t);
        small.update();
        check("kept alive for keepAliveFrames", small.state(t) == LoadState.READY, small.state(t));
        small.update(); small.update();
        check("evicted when over budget", small.state(t) == LoadState.DECLARED, small.state(t));
        small.acquireTexture(t, 0);
        small.update();
        check("reloads after eviction", small.state(t) == LoadState.READY, small.state(t));
        small.close();

        // ---------------------------------------------------------------- threaded streaming
        AssetRegistry mt = new AssetRegistry(GpuBackend.NULL, new AssetConfig(2, 64L << 20, 1L << 30, 60));
        mt.install(PackDiscovery.discover(List.of(mod)).packs());
        Handle<MeshDef> m = mt.mesh(AssetKey.parse("demo-furniture:models/sofa.glb"));
        Handle<TextureDef> b = mt.texture(AssetKey.parse("demo-furniture:sofa_blue"));
        mt.acquireMesh(m, 0);
        mt.acquireTexture(b, 0);
        long deadline = System.currentTimeMillis() + 5000;
        while ((mt.state(m) != LoadState.READY || mt.state(b) != LoadState.READY) && System.currentTimeMillis() < deadline) {
            mt.update();
            Thread.sleep(5);
        }
        check("worker threads decode, render thread uploads", mt.state(m) == LoadState.READY && mt.state(b) == LoadState.READY,
                mt.state(m) + " " + mt.state(b));
        mt.close();

        // ---------------------------------------------------------------- schema errors
        Path typo = tmp.resolve("Typo/media/cairn/p");
        Files.createDirectories(typo);
        Files.writeString(typo.resolve("cairn-pack.json"), "{ \"cairnPack\": 1, \"id\": \"typo\", \"models\": { \"x\": { \"mesh\": \"a.fbx\" } } }");
        String msg = "";
        try { PackParser.parse(typo); } catch (RuntimeException e) { msg = e.getMessage(); }
        check("wrong mesh format names the field", msg.contains("$.models.x.mesh") && msg.contains("gltf"), msg);
        Files.writeString(typo.resolve("cairn-pack.json"), "{ \"cairnPack\": 1, \"id\": \"typo\",\n  \"textures\": { \"a\": \"x.png\", } }");
        try { PackParser.parse(typo); } catch (RuntimeException e) { msg = e.getMessage(); }
        check("JSON syntax error has line number", msg.contains("line 2"), msg);

        check("no streaming errors logged", log.isEmpty(), log);
        reg.close();

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static boolean approx(float a, float b) { return Math.abs(a - b) < 1e-4f; }

    private static void check(String name, boolean ok, Object detail) {
        if (ok) { passed++; System.out.println("  ok   " + name); }
        else { failed++; System.out.println("  FAIL " + name + "  -> " + detail); }
    }
}
