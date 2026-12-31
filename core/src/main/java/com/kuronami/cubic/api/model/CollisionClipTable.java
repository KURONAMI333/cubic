package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.collision.BlockSliceCollider;
import com.kuronami.cubic.api.collision.TranslatingCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.internal.RigRasterizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Pre-baked, {@code geometryHash}-deduplicated collision table for a {@link BlockbenchAnimation}.
 *
 * <p>Provides O(1) zero-allocation lookup via {@link #colliderAt(double)}, the union of all
 * relative block coordinates occupied across the entire clip via {@link #sweptBlocks()} (for
 * automatic {@code PROXY_VOLUME} placement), and automatic detection/bridging to
 * {@link TranslatingCollider} for pure-translation clips.
 */
public final class CollisionClipTable {
    public static final int DEFAULT_SAMPLE_HZ = 20;
    public static final int MAX_SAMPLE_HZ = 240;
    private static final int MAX_SAMPLES = 12_000;

    /**
     * Immutable relative integer block coordinate occupied by at least one frame of the clip.
     */
    public record BlockCoord(int x, int y, int z) implements Comparable<BlockCoord> {
        @Override
        public int compareTo(BlockCoord o) {
            int c = Integer.compare(this.x, o.x);
            if (c != 0) return c;
            c = Integer.compare(this.y, o.y);
            if (c != 0) return c;
            return Integer.compare(this.z, o.z);
        }
    }

    private final BlockbenchAnimation animation;
    private final VoxelRigDef rigDef;
    private final GridSpec spec;
    private final ModelPlacement placement;
    private final MolangContext baseContext;
    private final int sampleHz;
    private final VoxelCollider[] frameColliders;
    private final List<VoxelCollider> uniqueColliders;
    private final List<BlockCoord> sweptBlocks;
    private final boolean pureTranslation;
    private final double[] translationLinearMat;
    private final long estimatedMemoryBytes;

    private CollisionClipTable(
            BlockbenchAnimation animation,
            VoxelRigDef rigDef,
            GridSpec spec,
            ModelPlacement placement,
            MolangContext baseContext,
            int sampleHz,
            VoxelCollider[] frameColliders,
            List<VoxelCollider> uniqueColliders,
            List<BlockCoord> sweptBlocks,
            boolean pureTranslation,
            double[] translationLinearMat) {
        this.animation = animation;
        this.rigDef = rigDef;
        this.spec = spec;
        this.placement = placement;
        this.baseContext = baseContext;
        this.sampleHz = sampleHz;
        this.frameColliders = frameColliders;
        this.uniqueColliders = uniqueColliders;
        this.sweptBlocks = sweptBlocks;
        this.pureTranslation = pureTranslation;
        this.translationLinearMat = translationLinearMat;

        long mem = 128L + (long) frameColliders.length * 8L + (long) sweptBlocks.size() * 24L;
        for (VoxelCollider c : uniqueColliders) {
            mem += c.estimatedMemoryBytes();
        }
        this.estimatedMemoryBytes = mem;
    }

    public static CollisionClipTable bake(
            BlockbenchGeometry geometry,
            BlockbenchAnimation animation,
            GridSpec spec,
            ModelPlacement placement,
            GridBaker baker) {
        return bake(geometry, animation, spec, placement, DEFAULT_SAMPLE_HZ, false, null, baker);
    }

    public static CollisionClipTable bake(
            BlockbenchGeometry geometry,
            BlockbenchAnimation animation,
            GridSpec spec,
            ModelPlacement placement,
            int sampleHz,
            GridBaker baker) {
        return bake(geometry, animation, spec, placement, sampleHz, false, null, baker);
    }

    public static CollisionClipTable bake(
            BlockbenchGeometry geometry,
            BlockbenchAnimation animation,
            GridSpec spec,
            ModelPlacement placement,
            int sampleHz,
            boolean includeZeroThicknessPlates,
            MolangContext baseContext,
            GridBaker baker) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(animation, "animation");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(baker, "baker");
        VoxelRigDef rigDef = geometry.toCollisionRigDef(placement, includeZeroThicknessPlates);
        return bakeRig(rigDef, animation, spec, placement, sampleHz, baseContext, baker);
    }

    public static CollisionClipTable bakeRig(
            VoxelRigDef rigDef,
            BlockbenchAnimation animation,
            GridSpec spec,
            ModelPlacement placement,
            int sampleHz,
            MolangContext baseContext,
            GridBaker baker) {
        Objects.requireNonNull(rigDef, "rigDef");
        Objects.requireNonNull(animation, "animation");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(baker, "baker");
        if (sampleHz < 1 || sampleHz > MAX_SAMPLE_HZ) {
            throw new IllegalArgumentException(
                    "sampleHz must be in [1, " + MAX_SAMPLE_HZ + "], got: " + sampleHz);
        }

        double length = animation.lengthSec();
        int sampleCount;
        int intervals;
        if (length <= 0.0) {
            intervals = 1;
            sampleCount = 1;
        } else {
            double scaled = length * sampleHz;
            boolean isLoop = animation.loopMode() == LoopMode.LOOP;
            int maxIntervals = isLoop ? MAX_SAMPLES : (MAX_SAMPLES - 1);
            if (!Double.isFinite(scaled) || scaled > maxIntervals) {
                throw new IllegalArgumentException(
                        "Clip '" + animation.name() + "' (length=" + length + "s at " + sampleHz
                                + " Hz) exceeds maximum sample limit " + MAX_SAMPLES);
            }
            intervals = Math.max(1, (int) StrictMath.ceil(scaled));
            sampleCount = isLoop ? intervals : (intervals + 1);
        }

        VoxelCollider[] frames = new VoxelCollider[sampleCount];
        Map<Long, List<VoxelCollider>> dedupBuckets = new HashMap<>();
        List<VoxelCollider> uniques = new ArrayList<>();
        TreeSet<BlockCoord> swept = new TreeSet<>();
        VoxelCollider prev = null;

        for (int i = 0; i < sampleCount; i++) {
            double t = length <= 0.0 ? 0.0 : (i * length) / intervals;
            MolangContext ctx = baseContext != null
                    ? baseContext.withAnimTime(t)
                    : MolangContext.ofAnimTime(t);
            RigPose pose = BlockbenchAnimator.evaluate(animation, t, ctx);
            VoxelCollider baked = baker.bakeCollider(rigDef, pose, spec, prev);
            prev = baked;

            VoxelCollider canonical = deduplicate(baked, dedupBuckets, uniques, swept);
            frames[i] = canonical;
        }

        boolean rigPureTranslation = false;
        double[] transLinear = null;
        if (animation.isPureTranslation()) {
            String movingBone = animation.pureTranslationBone();
            if (movingBone == null) {
                rigPureTranslation = true;
                transLinear = new double[] {1, 0, 0, 0, 1, 0, 0, 0, 1};
            } else {
                int movingIdx = rigDef.partIndex(movingBone);
                if (movingIdx >= 0 && allBoxesUnderSubtree(rigDef, movingIdx)) {
                    rigPureTranslation = true;
                    transLinear = computeParentWorldLinearMat(rigDef, movingIdx);
                }
            }
        }

        return new CollisionClipTable(
                animation,
                rigDef,
                spec,
                placement,
                baseContext,
                sampleHz,
                frames,
                Collections.unmodifiableList(uniques),
                Collections.unmodifiableList(new ArrayList<>(swept)),
                rigPureTranslation,
                transLinear);
    }

    /**
     * O(1), zero-allocation lookup returning the pre-baked {@link VoxelCollider} closest to
     * {@code timeSec} under the clip's {@link LoopMode}.
     */
    public VoxelCollider colliderAt(double timeSec) {
        int n = frameColliders.length;
        if (n == 1) {
            return frameColliders[0];
        }
        double length = animation.lengthSec();
        if (length <= 0.0) {
            return frameColliders[0];
        }
        double eff = animation.effectiveTimeSec(timeSec);
        int idx;
        if (animation.loopMode() == LoopMode.LOOP) {
            idx = (int) StrictMath.floor((eff / length) * n + 0.5) % n;
            if (idx < 0) {
                idx += n;
            }
        } else {
            idx = (int) StrictMath.floor((eff / length) * (n - 1) + 0.5);
            if (idx < 0) {
                idx = 0;
            } else if (idx >= n) {
                idx = n - 1;
            }
        }
        return frameColliders[idx];
    }

    public int sampleCount() {
        return frameColliders.length;
    }

    public int uniqueColliderCount() {
        return uniqueColliders.size();
    }

    public List<VoxelCollider> uniqueColliders() {
        return uniqueColliders;
    }

    public int sampleHz() {
        return sampleHz;
    }

    public double lengthSec() {
        return animation.lengthSec();
    }

    public LoopMode loopMode() {
        return animation.loopMode();
    }

    public GridSpec spec() {
        return spec;
    }

    public ModelPlacement placement() {
        return placement;
    }

    public BlockbenchAnimation animation() {
        return animation;
    }

    /**
     * Deterministic sorted union of every relative integer block coordinate occupied by any frame
     * of this clip (used for automatic {@code PROXY_VOLUME} placement).
     */
    public List<BlockCoord> sweptBlocks() {
        return sweptBlocks;
    }

    /**
     * Returns {@code true} if every solid box in the rig moves rigidly under a single
     * pure-translation bone track, enabling zero-rebake {@link TranslatingCollider} carry.
     */
    public boolean isPureTranslation() {
        return pureTranslation;
    }

    /**
     * Writes the continuous world-space block translation offset {@code (dx, dy, dz)} at
     * {@code timeSec} into {@code out3[0..2]} with zero allocation.
     *
     * @throws IllegalStateException if {@link #isPureTranslation()} is {@code false}
     */
    public void translationAt(double timeSec, double[] out3) {
        Objects.requireNonNull(out3, "out3");
        if (out3.length < 3) {
            throw new IllegalArgumentException("out3 must have length >= 3");
        }
        if (!pureTranslation) {
            throw new IllegalStateException(
                    "Clip '" + animation.name() + "' is not a pure-translation clip on this rig");
        }
        double eff = animation.effectiveTimeSec(timeSec);
        MolangContext ctx = baseContext != null
                ? baseContext.withAnimTime(eff)
                : MolangContext.ofAnimTime(eff);
        BlockbenchAnimator.extractPureTranslationLocal(animation, eff, ctx, out3);
        double lx = out3[0], ly = out3[1], lz = out3[2];
        double[] m = translationLinearMat;
        out3[0] = m[0] * lx + m[1] * ly + m[2] * lz;
        out3[1] = m[3] * lx + m[4] * ly + m[5] * lz;
        out3[2] = m[6] * lx + m[7] * ly + m[8] * lz;
    }

    /**
     * Creates a {@link TranslatingCollider} initialized from this rig's rest-pose base collider
     * and the clip's {@code t = 0} translation offset.
     *
     * @throws IllegalStateException if {@link #isPureTranslation()} is {@code false}
     */
    public TranslatingCollider createTranslatingCollider(GridBaker baker) {
        Objects.requireNonNull(baker, "baker");
        if (!pureTranslation) {
            throw new IllegalStateException(
                    "Clip '" + animation.name() + "' is not a pure-translation clip on this rig");
        }
        VoxelCollider base = baker.bakeCollider(rigDef, RigPose.IDENTITY, spec, null);
        double[] initial = new double[3];
        translationAt(0.0, initial);
        return new TranslatingCollider(base, initial[0], initial[1], initial[2]);
    }

    /**
     * Convenience helper that advances a {@link TranslatingCollider} to the continuous translation
     * offset at {@code timeSec}.
     */
    public void updateTranslatingCollider(TranslatingCollider collider, double timeSec) {
        Objects.requireNonNull(collider, "collider");
        double[] offset = new double[3];
        translationAt(timeSec, offset);
        collider.setOffset(offset[0], offset[1], offset[2]);
    }

    public long estimatedMemoryBytes() {
        return estimatedMemoryBytes;
    }

    private static VoxelCollider deduplicate(
            VoxelCollider candidate,
            Map<Long, List<VoxelCollider>> buckets,
            List<VoxelCollider> uniques,
            TreeSet<BlockCoord> swept) {
        long hash = candidate.geometryHash();
        List<VoxelCollider> bucket = buckets.computeIfAbsent(hash, k -> new ArrayList<>(1));
        for (VoxelCollider existing : bucket) {
            if (sameOccupancy(existing, candidate)) {
                return existing;
            }
        }
        bucket.add(candidate);
        uniques.add(candidate);
        int sliceCount = candidate.blockSliceCount();
        for (int s = 0; s < sliceCount; s++) {
            BlockSliceCollider slice = candidate.blockSlice(s);
            if (!slice.isEmpty()) {
                swept.add(new BlockCoord(slice.blockX(), slice.blockY(), slice.blockZ()));
            }
        }
        return candidate;
    }

    private static boolean sameOccupancy(VoxelCollider a, VoxelCollider b) {
        if (a == b) return true;
        if (a.geometryHash() != b.geometryHash()
                || a.occupiedVoxelCount() != b.occupiedVoxelCount()
                || a.blockSliceCount() != b.blockSliceCount()
                || !a.bounds().equals(b.bounds())) {
            return false;
        }
        for (int i = 0; i < a.blockSliceCount(); i++) {
            BlockSliceCollider sa = a.blockSlice(i);
            BlockSliceCollider sb = b.blockSlice(sa.blockX(), sa.blockY(), sa.blockZ());
            if (sb == null || sa.occupiedCount() != sb.occupiedCount()) {
                return false;
            }
            for (int w = 0; w < sa.bitWordCount(); w++) {
                if (sa.bitWord(w) != sb.bitWord(w)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean allBoxesUnderSubtree(VoxelRigDef rig, int rootPartIdx) {
        int n = rig.partCount();
        boolean[] inSubtree = new boolean[n];
        inSubtree[rootPartIdx] = true;
        for (int i = rootPartIdx + 1; i < n; i++) {
            int p = rig.parentIndex(i);
            if (p >= 0 && inSubtree[p]) {
                inSubtree[i] = true;
            }
        }
        for (int i = 0; i < n; i++) {
            if (!inSubtree[i] && rig.boxCount(i) > 0) {
                return false;
            }
        }
        return true;
    }

    private static double[] computeParentWorldLinearMat(VoxelRigDef rig, int partIdx) {
        // Walk ancestors from root down to parent(partIdx), composing rootPlacement and restEulers.
        List<Integer> chain = new ArrayList<>();
        int cur = rig.parentIndex(partIdx);
        while (cur >= 0) {
            chain.add(cur);
            cur = rig.parentIndex(cur);
        }
        Collections.reverse(chain);

        double[] mat = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        if (rig.hasRootPlacement()) {
            RigRasterizer.eulerZYXToMat3(rig.rootRotX(), rig.rootRotY(), rig.rootRotZ(), mat);
            double sw = rig.rootScaleW();
            double sh = rig.rootScaleH();
            mat[0] *= sw; mat[1] *= sw; mat[2] *= sw;
            mat[3] *= sh; mat[4] *= sh; mat[5] *= sh;
            mat[6] *= sw; mat[7] *= sw; mat[8] *= sw;
        }
        double[] step = new double[9];
        double[] next = new double[9];
        for (int idx : chain) {
            double rx = rig.restEulerX(idx);
            double ry = rig.restEulerY(idx);
            double rz = rig.restEulerZ(idx);
            if (rx != 0.0 || ry != 0.0 || rz != 0.0) {
                RigRasterizer.eulerZYXToMat3(rx, ry, rz, step);
                mulMat3(mat, step, next);
                System.arraycopy(next, 0, mat, 0, 9);
            }
        }
        return mat;
    }

    private static void mulMat3(double[] a, double[] b, double[] out) {
        for (int r = 0; r < 3; r++) {
            int r3 = r * 3;
            for (int c = 0; c < 3; c++) {
                out[r3 + c] = a[r3] * b[c] + a[r3 + 1] * b[3 + c] + a[r3 + 2] * b[6 + c];
            }
        }
    }

    @Override
    public String toString() {
        return "CollisionClipTable[clip=" + animation.name()
                + ", samples=" + frameColliders.length
                + ", unique=" + uniqueColliders.size()
                + ", sweptBlocks=" + sweptBlocks.size()
                + ", pureTranslation=" + pureTranslation + "]";
    }
}
