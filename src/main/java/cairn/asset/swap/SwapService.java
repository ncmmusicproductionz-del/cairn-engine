/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import cairn.asset.AssetKey;
import cairn.asset.AssetRegistry;
import cairn.asset.def.MaterialDef;
import cairn.asset.def.ModelDef;
import cairn.asset.def.TextureChannel;
import cairn.asset.pack.PackManifest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Runtime texture / material swapping for world objects.
 *
 * <h2>Model</h2>
 * Each tracked entity has a {@link SwapTarget} (model, sprite, tags, host id). Swap rules in
 * {@link SwapLayer}s select entities and override material slots. The service resolves every
 * entity to a hash-consed {@link OverrideSet}; the scene stores only the set's int id.
 *
 * <h2>Cost</h2>
 * Adding or removing a rule recomputes only the entities its selector can reach (via reverse
 * indexes on model, sprite, tag and host id). Entities that resolve to the same look share
 * one OverrideSet and one {@link MaterialInstance} per slot.
 *
 * <h2>Threading</h2>
 *  - Layer and rule changes: any thread, queued, applied in {@link #flush()}.
 *  - Entity tracking and {@link #flush()}: render thread only.
 */
public final class SwapService {

    /** Notified from {@link #flush()} when an entity's resolved set changes. */
    public interface Listener {
        void overrideChanged(int entity, int oldSetId, int newSetId);
    }

    record RuleEntry(SwapLayer layer, long id, SwapRule rule) {}

    private static final class EntityState {
        final int entity;
        SwapTarget target;
        int[] effectiveTags;
        OverrideSet set;
        EntityState(int entity) { this.entity = entity; }
    }

    private final AssetRegistry registry;
    private final MaterialInstanceTable instances;
    private final Map<String, SwapLayer> layers = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Runnable> commands = new ConcurrentLinkedQueue<>();
    private final AtomicLong ruleIds = new AtomicLong();
    private final AtomicLong layerOrder = new AtomicLong();

    // Override sets (hash-consed).
    private final Map<OverrideSet, OverrideSet> setIntern = new HashMap<>();
    private final List<OverrideSet> setsById = new ArrayList<>();
    private final ArrayList<Integer> freeSetIds = new ArrayList<>();

    // Entity index.
    private final Map<Integer, EntityState> entities = new HashMap<>();
    private final Map<AssetKey, Set<Integer>> entitiesByModel = new HashMap<>();
    private final Map<String, Set<Integer>> entitiesBySprite = new HashMap<>();
    private final Map<Integer, Set<Integer>> entitiesByTag = new HashMap<>();
    private final Map<Long, Integer> entityByHost = new HashMap<>();

    // Rule index: each rule lives in exactly one bucket, chosen by its most selective criterion.
    private final Map<Long, List<RuleEntry>> rulesByHost = new HashMap<>();
    private final Map<AssetKey, List<RuleEntry>> rulesByModel = new HashMap<>();
    private final Map<String, List<RuleEntry>> rulesBySprite = new HashMap<>();
    private final Map<Integer, List<RuleEntry>> rulesByTag = new HashMap<>();
    private final List<RuleEntry> rulesScan = new ArrayList<>();

    private final Map<AssetKey, int[]> modelTagCache = new HashMap<>();
    private final Set<Integer> dirty = new LinkedHashSet<>();
    private Listener listener = (e, o, n) -> {};
    private Consumer<String> errorSink = System.err::println;

    public SwapService(AssetRegistry registry) {
        this.registry = registry;
        this.instances = new MaterialInstanceTable(registry);
    }

    public void setListener(Listener l) { this.listener = l == null ? (e, o, n) -> {} : l; }
    public void setErrorSink(Consumer<String> sink) { this.errorSink = sink; }

    public MaterialInstanceTable instances() { return instances; }

    // ================================================================== layers (any thread)

    /** Creates a layer. Ids are conventionally "modid:name". */
    public SwapLayer createLayer(String id, String owner, int priority) {
        SwapLayer l = new SwapLayer(this, id, owner, priority, true, layerOrder.incrementAndGet());
        if (layers.putIfAbsent(id, l) != null) throw new IllegalArgumentException("Swap layer already exists: " + id);
        return l;
    }

    public SwapLayer layer(String id) { return layers.get(id); }

    public Collection<SwapLayer> layers() { return Collections.unmodifiableCollection(layers.values()); }

    /** Removes a layer and all its rules (queued). */
    public void removeLayer(String id) {
        SwapLayer l = layers.remove(id);
        if (l != null) enqueue(() -> applyClear(l));
    }

    /** Creates layers declared by packs, replacing any previous layer with the same id. */
    public void installPackLayers(List<PackManifest.LayerDecl> decls) {
        for (PackManifest.LayerDecl d : decls) {
            removeLayer(d.id());
            SwapLayer l = createLayer(d.id(), d.id().substring(0, d.id().indexOf(':')), d.priority());
            if (!d.enabled()) l.setEnabled(false);
            for (SwapRule r : d.rules()) l.add(r);
        }
    }

    // ================================================================== entities (render thread)

    /**
     * Starts tracking an entity and resolves its material set immediately.
     * @return the OverrideSet id to store on the entity's Renderable
     */
    public int track(int entity, SwapTarget target) {
        if (entities.containsKey(entity)) return retarget(entity, target);
        ModelDef md = requireModel(target.model());
        EntityState es = new EntityState(entity);
        es.target = target;
        es.effectiveTags = Tags.union(target.tagsUnsafe(), modelTags(md));
        entities.put(entity, es);
        index(es);
        es.set = acquireSet(resolve(es, md));
        dirty.remove(entity);
        return es.set.id;
    }

    /** Updates an entity's target (sprite changed, re-tagged, model swapped). */
    public int retarget(int entity, SwapTarget target) {
        EntityState es = entities.get(entity);
        if (es == null) return track(entity, target);
        ModelDef md = requireModel(target.model());
        unindex(es);
        es.target = target;
        es.effectiveTags = Tags.union(target.tagsUnsafe(), modelTags(md));
        index(es);
        OverrideSet old = es.set;
        es.set = acquireSet(resolve(es, md));
        releaseSet(old);
        dirty.remove(entity);
        return es.set.id;
    }

    public void untrack(int entity) {
        EntityState es = entities.remove(entity);
        if (es == null) return;
        unindex(es);
        releaseSet(es.set);
        dirty.remove(entity);
    }

    /** Current OverrideSet id for an entity, or -1 if untracked. */
    public int setOf(int entity) {
        EntityState es = entities.get(entity);
        return es == null ? -1 : es.set.id;
    }

    public OverrideSet set(int id) {
        return id >= 0 && id < setsById.size() ? setsById.get(id) : null;
    }

    public int trackedCount() { return entities.size(); }
    public int liveSetCount() { return setIntern.size(); }

    // ================================================================== per frame (render thread)

    /** Applies queued layer/rule changes and re-resolves affected entities. Call once per frame. */
    public void flush() {
        Runnable c;
        while ((c = commands.poll()) != null) {
            try { c.run(); }
            catch (RuntimeException e) { errorSink.accept("[cairn] swap command failed: " + e); }
        }
        if (dirty.isEmpty()) return;
        List<Integer> work = new ArrayList<>(dirty);
        dirty.clear();
        for (int entity : work) {
            EntityState es = entities.get(entity);
            if (es == null) continue;
            ModelDef md = registry.modelDef(es.target.model());
            if (md == null) continue; // model vanished (packs uninstalled); scene will untrack
            OverrideSet old = es.set;
            OverrideSet now = acquireSet(resolve(es, md));
            if (now == old) { releaseSet(now); continue; } // same look: undo the extra ref
            es.set = now;
            listener.overrideChanged(entity, old.id, now.id);
            releaseSet(old);
        }
    }

    /** Drops all entities, rules and layers (pack reload / world unload). */
    public void reset() {
        commands.clear();
        for (EntityState es : List.copyOf(entities.values())) untrack(es.entity);
        layers.clear();
        rulesByHost.clear(); rulesByModel.clear(); rulesBySprite.clear(); rulesByTag.clear(); rulesScan.clear();
        modelTagCache.clear();
        dirty.clear();
    }

    // ================================================================== resolution

    private static final class SlotWork {
        AssetKey base;
        final AssetKey[] tex = new AssetKey[TextureChannel.COUNT];
        float[] baseColor, emissive;
        float metallic = Float.NaN, roughness = Float.NaN, emissiveStrength = Float.NaN;

        void reset(AssetKey newBase) {
            base = newBase;
            java.util.Arrays.fill(tex, null);
            baseColor = null; emissive = null;
            metallic = roughness = emissiveStrength = Float.NaN;
        }

        void apply(MaterialOverride o) {
            if (o.material != null) reset(o.material);
            for (int c = 0; c < TextureChannel.COUNT; c++) if (o.textures[c] != null) tex[c] = o.textures[c];
            if (o.baseColor != null) baseColor = o.baseColor;
            if (o.emissive != null) emissive = o.emissive;
            if (!Float.isNaN(o.metallic)) metallic = o.metallic;
            if (!Float.isNaN(o.roughness)) roughness = o.roughness;
            if (!Float.isNaN(o.emissiveStrength)) emissiveStrength = o.emissiveStrength;
        }
    }

    /** Builds a candidate set (not yet interned) for an entity. */
    private OverrideSet resolve(EntityState es, ModelDef md) {
        int n = md.slots().size();
        SlotWork[] work = new SlotWork[n];
        for (int i = 0; i < n; i++) { work[i] = new SlotWork(); work[i].base = md.defaultMaterial(i); }

        for (RuleEntry re : matchingRules(es)) {
            SwapRule r = re.rule();
            if (r.allSlots()) {
                for (SlotWork w : work) w.apply(r.override());
            } else {
                int idx = md.slotIndex(r.slot());
                if (idx >= 0) work[idx].apply(r.override());
            }
        }

        MaterialInstance[] slots = new MaterialInstance[n];
        for (int i = 0; i < n; i++) slots[i] = finish(work[i]);
        return new OverrideSet(md.key(), slots);
    }

    private MaterialInstance finish(SlotWork w) {
        MaterialDef base = registry.materialDef(w.base);
        if (base == null) base = registry.materialDef(AssetRegistry.MISSING_MATERIAL);
        AssetKey[] tex = base.textures();
        for (int c = 0; c < TextureChannel.COUNT; c++) if (w.tex[c] != null) tex[c] = w.tex[c];
        return new MaterialInstance(base, tex,
                w.baseColor != null ? w.baseColor : base.baseColor(),
                Float.isNaN(w.metallic) ? base.metallic() : w.metallic,
                Float.isNaN(w.roughness) ? base.roughness() : w.roughness,
                w.emissive != null ? w.emissive : base.emissive(),
                Float.isNaN(w.emissiveStrength) ? base.emissiveStrength() : w.emissiveStrength);
    }

    /** Enabled rules matching the entity, ordered lowest layer priority first. */
    private List<RuleEntry> matchingRules(EntityState es) {
        List<RuleEntry> out = new ArrayList<>();
        SwapTarget t = es.target;
        collect(rulesByHost.get(t.hostId()), es, out);
        collect(rulesByModel.get(t.model()), es, out);
        if (t.sprite() != null) collect(rulesBySprite.get(t.sprite()), es, out);
        for (int tag : es.effectiveTags) collect(rulesByTag.get(tag), es, out);
        collect(rulesScan, es, out);
        out.sort((a, b) -> {
            if (a.layer().priority() != b.layer().priority()) return Integer.compare(a.layer().priority(), b.layer().priority());
            if (a.layer().creationOrder != b.layer().creationOrder) return Long.compare(a.layer().creationOrder, b.layer().creationOrder);
            return Long.compare(a.id(), b.id());
        });
        return out;
    }

    private static void collect(List<RuleEntry> bucket, EntityState es, List<RuleEntry> out) {
        if (bucket == null) return;
        for (RuleEntry re : bucket) {
            if (re.layer().enabled() && re.rule().selector().matches(es.target, es.effectiveTags)) out.add(re);
        }
    }

    // ================================================================== interning

    private OverrideSet acquireSet(OverrideSet candidate) {
        OverrideSet s = setIntern.get(candidateCanonical(candidate));
        if (s == null) {
            // Intern the slot instances first so the set holds canonical instances.
            MaterialInstance[] canon = new MaterialInstance[candidate.slots.length];
            for (int i = 0; i < canon.length; i++) canon[i] = instances.acquire(candidate.slots[i]);
            s = new OverrideSet(candidate.model, canon);
            s.id = freeSetIds.isEmpty() ? setsById.size() : freeSetIds.remove(freeSetIds.size() - 1);
            if (s.id == setsById.size()) setsById.add(s); else setsById.set(s.id, s);
            setIntern.put(s, s);
        }
        s.refs++;
        return s;
    }

    /**
     * Looks up an existing canonical set equal to the candidate without acquiring anything.
     * Candidate slots are fresh (non-canonical) instances, so match them by value.
     */
    private OverrideSet candidateCanonical(OverrideSet c) {
        MaterialInstance[] probe = new MaterialInstance[c.slots.length];
        for (int i = 0; i < probe.length; i++) {
            MaterialInstance existing = instances.find(c.slots[i]);
            if (existing == null) return c; // some slot look is new, so the set is new too
            probe[i] = existing;
        }
        return new OverrideSet(c.model, probe);
    }

    private void releaseSet(OverrideSet s) {
        if (s == null || --s.refs > 0) return;
        setIntern.remove(s);
        setsById.set(s.id, null);
        freeSetIds.add(s.id);
        for (MaterialInstance m : s.slots) instances.release(m);
    }

    // ================================================================== rule changes (inside flush)

    void validate(SwapRule rule) {
        AssetKey model = rule.selector().model();
        if (model != null) {
            ModelDef md = registry.modelDef(model);
            if (md == null) throw new IllegalArgumentException("Unknown model " + model);
            if (!rule.allSlots() && md.slotIndex(rule.slot()) < 0) {
                throw new IllegalArgumentException("Model " + model + " has no slot \"" + rule.slot() + "\". Slots: " + md.slots());
            }
        }
        MaterialOverride o = rule.override();
        if (o.material != null && registry.materialDef(o.material) == null) throw new IllegalArgumentException("Unknown material " + o.material);
        for (TextureChannel c : TextureChannel.values()) {
            AssetKey t = o.textures[c.ordinal()];
            if (t != null && registry.texture(t) == null) throw new IllegalArgumentException("Unknown texture " + t);
        }
    }

    long nextRuleId() { return ruleIds.incrementAndGet(); }

    void enqueue(Runnable r) { commands.add(r); }

    void applyAdd(SwapLayer layer, long id, SwapRule rule) {
        if (layers.get(layer.id()) != layer) return; // layer was removed before this ran
        RuleEntry re = new RuleEntry(layer, id, rule);
        layer.rules.put(id, re);
        bucketFor(rule.selector()).add(re);
        markSelectorDirty(rule.selector());
    }

    void applyRemove(SwapLayer layer, long id) {
        RuleEntry re = layer.rules.remove(id);
        if (re == null) return;
        bucketFor(re.rule().selector()).remove(re);
        markSelectorDirty(re.rule().selector());
    }

    void applyClear(SwapLayer layer) {
        for (RuleEntry re : List.copyOf(layer.rules.values())) applyRemove(layer, re.id());
    }

    void markLayerDirty(SwapLayer layer) {
        for (RuleEntry re : layer.rules.values()) markSelectorDirty(re.rule().selector());
    }

    private List<RuleEntry> bucketFor(Selector s) {
        if (s.hostId() != 0L) return rulesByHost.computeIfAbsent(s.hostId(), k -> new ArrayList<>());
        if (s.model() != null) return rulesByModel.computeIfAbsent(s.model(), k -> new ArrayList<>());
        if (s.sprite() != null && s.sprite().isExact()) return rulesBySprite.computeIfAbsent(s.sprite().pattern(), k -> new ArrayList<>());
        if (s.tag() >= 0) return rulesByTag.computeIfAbsent(s.tag(), k -> new ArrayList<>());
        return rulesScan;
    }

    /** Marks every tracked entity the selector could affect, using the most selective index. */
    private void markSelectorDirty(Selector s) {
        if (s.hostId() != 0L) {
            Integer e = entityByHost.get(s.hostId());
            if (e != null) dirty.add(e);
        } else if (s.model() != null) {
            addAll(entitiesByModel.get(s.model()));
        } else if (s.sprite() != null && s.sprite().isExact()) {
            addAll(entitiesBySprite.get(s.sprite().pattern()));
        } else if (s.tag() >= 0) {
            addAll(entitiesByTag.get(s.tag()));
        } else if (s.sprite() != null) {
            for (Map.Entry<String, Set<Integer>> e : entitiesBySprite.entrySet()) {
                if (s.sprite().matches(e.getKey())) dirty.addAll(e.getValue());
            }
        } else {
            dirty.addAll(entities.keySet());
        }
    }

    private void addAll(Set<Integer> s) { if (s != null) dirty.addAll(s); }

    // ================================================================== entity index

    private void index(EntityState es) {
        SwapTarget t = es.target;
        entitiesByModel.computeIfAbsent(t.model(), k -> new HashSet<>()).add(es.entity);
        if (t.sprite() != null) entitiesBySprite.computeIfAbsent(t.sprite(), k -> new HashSet<>()).add(es.entity);
        for (int tag : es.effectiveTags) entitiesByTag.computeIfAbsent(tag, k -> new HashSet<>()).add(es.entity);
        if (t.hostId() != 0L) entityByHost.put(t.hostId(), es.entity);
    }

    private void unindex(EntityState es) {
        SwapTarget t = es.target;
        removeFrom(entitiesByModel, t.model(), es.entity);
        if (t.sprite() != null) removeFrom(entitiesBySprite, t.sprite(), es.entity);
        for (int tag : es.effectiveTags) removeFrom(entitiesByTag, tag, es.entity);
        if (t.hostId() != 0L) entityByHost.remove(t.hostId(), es.entity);
    }

    private static <K> void removeFrom(Map<K, Set<Integer>> map, K key, int entity) {
        Set<Integer> s = map.get(key);
        if (s == null) return;
        s.remove(entity);
        if (s.isEmpty()) map.remove(key);
    }

    private ModelDef requireModel(AssetKey key) {
        ModelDef md = registry.modelDef(key);
        if (md == null) throw new IllegalArgumentException("Unknown model " + key);
        return md;
    }

    private int[] modelTags(ModelDef md) {
        return modelTagCache.computeIfAbsent(md.key(), k -> Tags.set(md.tags()));
    }
}
