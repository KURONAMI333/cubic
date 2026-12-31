package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleFunction;

/**
 * Lazy angle-quantized LRU cache for periodic rig animations (such as windmills, waterwheels,
 * and gears), supporting rotational symmetry folding via {@code symmetryPeriodRad}.
 *
 * <p>On a cache hit, CPU re-baking cost is 0.00 ms; note that vertex emission in the renderer
 * still scales with visible quad count. Multiple instances sharing the same rig and resolution
 * can share a single {@code FrameCache} on the owning thread.
 */
public final class FrameCache {
    public static final double FULL_CIRCLE_RAD = 2.0 * Math.PI;

    private final VoxelRigDef rig;
    private final GridSpec spec;
    private final int slotCount;
    private final double symmetryPeriodRad;
    private final int maxCachedFrames;
    private final boolean buildShadow;
    private final boolean buildCollider;
    private final CollisionSource collisionSource;
    private final DoubleFunction<RigPose> poseSupplier;

    private final LinkedHashMap<Integer, BakedRigSnapshot> cache;
    private long estimatedMemoryBytes;
    private long hitCount;
    private long missCount;

    private FrameCache(Builder builder) {
        this.rig = builder.rig;
        this.spec = builder.spec;
        this.slotCount = builder.slotCount;
        this.symmetryPeriodRad = builder.symmetryPeriodRad;
        this.maxCachedFrames = builder.maxCachedFrames;
        this.buildShadow = builder.buildShadow;
        this.buildCollider = builder.buildCollider;
        this.collisionSource = builder.collisionSource;
        this.poseSupplier = builder.poseSupplier;
        this.cache = new LinkedHashMap<>(Math.min(maxCachedFrames, 256), 0.75f, true);
    }

    public static Builder builder(VoxelRigDef rig, GridSpec spec, DoubleFunction<RigPose> poseSupplier) {
        return new Builder(rig, spec, poseSupplier);
    }

    /**
     * Maps {@code angleRad} into {@code [0, symmetryPeriodRad)} and quantizes to the nearest
     * discrete slot in {@code [0, slotCount)}.
     */
    public int slotForAngle(double angleRad) {
        if (!Double.isFinite(angleRad)) {
            return 0;
        }
        double wrapped = angleRad - StrictMath.floor(angleRad / symmetryPeriodRad) * symmetryPeriodRad;
        double scaled = (wrapped / symmetryPeriodRad) * slotCount;
        int slot = (int) StrictMath.floor(scaled + 0.5);
        if (slot < 0) {
            slot = ((slot % slotCount) + slotCount) % slotCount;
        } else if (slot >= slotCount) {
            slot %= slotCount;
        }
        return slot;
    }

    public double quantizedAngleForSlot(int slot) {
        if (slot < 0 || slot >= slotCount) {
            throw new IllegalArgumentException("slot out of range [0, " + slotCount + "): " + slot);
        }
        return (slot * symmetryPeriodRad) / slotCount;
    }

    /**
     * Returns the cached {@link BakedRigSnapshot} for the quantized angle slot, lazily baking
     * with {@code baker} on a cache miss and enforcing {@link #maxCachedFrames()} via LRU eviction.
     */
    public BakedRigSnapshot getOrBake(double angleRad, GridBaker baker) {
        Objects.requireNonNull(baker, "baker");
        int slot = slotForAngle(angleRad);
        BakedRigSnapshot existing = cache.get(slot);
        if (existing != null) {
            hitCount++;
            return existing;
        }
        missCount++;

        double qAngle = quantizedAngleForSlot(slot);
        RigPose pose = poseSupplier.apply(qAngle);
        BakedRigSnapshot snapshot;
        if (buildCollider) {
            snapshot = baker.bakeWithCollider(rig, pose, spec, null, buildShadow, collisionSource);
        } else {
            VoxelFrame frame = baker.bake(rig, pose, spec, null, buildShadow);
            snapshot = new BakedRigSnapshot(frame, null);
        }

        cache.put(slot, snapshot);
        estimatedMemoryBytes += snapshot.estimatedMemoryBytes();

        while (cache.size() > maxCachedFrames) {
            Iterator<Map.Entry<Integer, BakedRigSnapshot>> it = cache.entrySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            Map.Entry<Integer, BakedRigSnapshot> eldest = it.next();
            estimatedMemoryBytes -= eldest.getValue().estimatedMemoryBytes();
            it.remove();
        }
        if (estimatedMemoryBytes < 0L) {
            estimatedMemoryBytes = 0L;
        }
        return snapshot;
    }

    public VoxelRigDef rig() {
        return rig;
    }

    public GridSpec spec() {
        return spec;
    }

    public int slotCount() {
        return slotCount;
    }

    public double symmetryPeriodRad() {
        return symmetryPeriodRad;
    }

    public int maxCachedFrames() {
        return maxCachedFrames;
    }

    public boolean buildShadow() {
        return buildShadow;
    }

    public boolean buildCollider() {
        return buildCollider;
    }

    public int cachedCount() {
        return cache.size();
    }

    public long estimatedMemoryBytes() {
        return estimatedMemoryBytes;
    }

    public long hitCount() {
        return hitCount;
    }

    public long missCount() {
        return missCount;
    }

    public void clear() {
        cache.clear();
        estimatedMemoryBytes = 0L;
        hitCount = 0L;
        missCount = 0L;
    }

    public static final class Builder {
        private final VoxelRigDef rig;
        private final GridSpec spec;
        private final DoubleFunction<RigPose> poseSupplier;
        private int slotCount = 64;
        private double symmetryPeriodRad = FULL_CIRCLE_RAD;
        private int maxCachedFrames = 64;
        private boolean maxExplicitlySet;
        private boolean buildShadow = true;
        private boolean buildCollider = false;
        private CollisionSource collisionSource = CollisionSource.GEOMETRY_ONLY;

        private Builder(VoxelRigDef rig, GridSpec spec, DoubleFunction<RigPose> poseSupplier) {
            this.rig = Objects.requireNonNull(rig, "rig");
            this.spec = Objects.requireNonNull(spec, "spec");
            this.poseSupplier = Objects.requireNonNull(poseSupplier, "poseSupplier");
        }

        public Builder slotCount(int slotCount) {
            if (slotCount < 1 || slotCount > 4096) {
                throw new IllegalArgumentException("slotCount must be in [1, 4096], got: " + slotCount);
            }
            this.slotCount = slotCount;
            if (!maxExplicitlySet) {
                this.maxCachedFrames = slotCount;
            }
            return this;
        }

        public Builder symmetryPeriodRad(double symmetryPeriodRad) {
            if (!Double.isFinite(symmetryPeriodRad) || symmetryPeriodRad <= 0.0) {
                throw new IllegalArgumentException("symmetryPeriodRad must be finite and > 0: " + symmetryPeriodRad);
            }
            this.symmetryPeriodRad = symmetryPeriodRad;
            return this;
        }

        /**
         * Convenience helper for {@code fold}-way rotational symmetry (sets
         * {@code symmetryPeriodRad = 2 * PI / fold}).
         */
        public Builder rotationalSymmetry(int fold) {
            if (fold < 1) {
                throw new IllegalArgumentException("fold must be >= 1: " + fold);
            }
            return symmetryPeriodRad(FULL_CIRCLE_RAD / fold);
        }

        public Builder maxCachedFrames(int maxCachedFrames) {
            if (maxCachedFrames < 1) {
                throw new IllegalArgumentException("maxCachedFrames must be >= 1: " + maxCachedFrames);
            }
            this.maxCachedFrames = maxCachedFrames;
            this.maxExplicitlySet = true;
            return this;
        }

        public Builder buildShadow(boolean buildShadow) {
            this.buildShadow = buildShadow;
            return this;
        }

        public Builder buildCollider(boolean buildCollider) {
            this.buildCollider = buildCollider;
            return this;
        }

        public Builder collisionSource(CollisionSource collisionSource) {
            this.collisionSource = Objects.requireNonNull(collisionSource, "collisionSource");
            return this;
        }

        public FrameCache build() {
            return new FrameCache(this);
        }
    }
}
