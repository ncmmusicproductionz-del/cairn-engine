/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * An ordered group of swap rules owned by one mod or pack. Layers apply lowest priority
 * first, so a higher-priority layer wins where two layers touch the same slot.
 *
 * All methods are safe from any thread (game/Lua or render). Changes are queued and take
 * effect at the next {@link SwapService#flush()}, at most one frame later.
 */
public final class SwapLayer {

    private final SwapService service;
    private final String id;
    private final String owner;
    final long creationOrder;
    private volatile int priority;
    private volatile boolean enabled;

    // Render-thread state, mutated only inside SwapService.flush().
    final Map<Long, SwapService.RuleEntry> rules = new LinkedHashMap<>();

    SwapLayer(SwapService service, String id, String owner, int priority, boolean enabled, long creationOrder) {
        this.service = service;
        this.id = id;
        this.owner = owner;
        this.priority = priority;
        this.enabled = enabled;
        this.creationOrder = creationOrder;
    }

    public String id() { return id; }
    public String owner() { return owner; }
    public int priority() { return priority; }
    public boolean enabled() { return enabled; }

    /**
     * Adds a rule. Asset references are checked immediately, so a typo in a texture name
     * throws here instead of silently doing nothing.
     *
     * @return rule id, for {@link #remove(long)}
     */
    public long add(SwapRule rule) {
        service.validate(rule);
        long rid = service.nextRuleId();
        service.enqueue(() -> service.applyAdd(this, rid, rule));
        return rid;
    }

    public void remove(long ruleId) {
        service.enqueue(() -> service.applyRemove(this, ruleId));
    }

    public void clear() {
        service.enqueue(() -> service.applyClear(this));
    }

    public void setEnabled(boolean on) {
        service.enqueue(() -> {
            if (enabled == on) return;
            enabled = on;
            service.markLayerDirty(this);
        });
    }

    public void setPriority(int p) {
        service.enqueue(() -> {
            if (priority == p) return;
            priority = p;
            service.markLayerDirty(this);
        });
    }

    /** Rules currently applied (render-thread view; excludes changes still queued). */
    public int ruleCount() { return rules.size(); }

    @Override public String toString() {
        return "SwapLayer{" + id + " prio=" + priority + (enabled ? "" : " disabled") + " rules=" + rules.size() + "}";
    }
}
