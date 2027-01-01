package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.collision.PartTaggedCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelWriter;
import com.kuronami.cubic.internal.GridVoxelWriter;
import com.kuronami.cubic.internal.RigRasterizer;
import com.kuronami.cubic.internal.SparseTiledGrid;
import com.kuronami.cubic.internal.TilePool;
import com.kuronami.cubic.internal.TiledVoxelMesher;
import com.kuronami.cubic.internal.collision.VoxelColliderBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Caller-owned baker that rasterizes rigs or custom voxel geometry into immutable {@link VoxelFrame}
 * and/or {@link VoxelCollider} instances using a private sparse 32x32x32 tiled grid and greedy
 * mesher/collider builder.
 *
 * <p><strong>Recommended usage:</strong> Share <strong>one {@code GridBaker} per thread</strong>
 * (for example, one on the Minecraft client main thread and one on the server thread). Because
 * {@code GridBaker} clears its scratch grid between bakes and returns immutable snapshots, sharing
 * one baker across {@code N} rigs keeps scratch-tile memory bounded to a single rig. Call
 * {@link #trimPool()} or {@link #trimPool(int)} on level unload or idle periods to release pooled
 * scratch tiles.
 *
 * <p><strong>Thread-safety &amp; reentrancy:</strong> {@code GridBaker} is <strong>NOT thread-safe</strong>,
 * holds zero static or globally shared mutable state, and rejects reentrant invocations with
 * {@link IllegalStateException}. Produced {@link VoxelFrame}, {@link VoxelCollider}, and
 * {@link BakedRigSnapshot} instances are completely immutable and safe to share across threads.
 */
public final class GridBaker {
    private final TilePool tilePool = new TilePool();
    private final SparseTiledGrid grid = new SparseTiledGrid(tilePool);
    private final TiledVoxelMesher mesher = new TiledVoxelMesher();
    private final VoxelColliderBuilder colliderBuilder = new VoxelColliderBuilder();
    private final RigRasterizer rasterizer = new RigRasterizer();

    private boolean baking;
    private long lastRasterNanos;
    private long lastMeshNanos;
    private long lastColliderNanos;
    private int lastTileCount;
    private long lastGridMemoryBytes;

    public VoxelFrame bake(VoxelRigDef def, RigPose pose, GridSpec spec, VoxelFrame previous) {
        return bake(def, pose, spec, previous, true);
    }

    public VoxelFrame bake(VoxelRigDef def, RigPose pose, GridSpec spec, VoxelFrame previous, boolean buildShadow) {
        return bake(def, pose, spec, previous, buildShadow, PartMask.ALL);
    }

    /**
     * Bakes only the owner parts selected by {@code mask}.
     */
    public VoxelFrame bake(
            VoxelRigDef def,
            RigPose pose,
            GridSpec spec,
            VoxelFrame previous,
            boolean buildShadow,
            PartMask mask) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(spec, "spec");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        PartMask effectiveMask = mask != null ? mask : PartMask.ALL;

        baking = true;
        grid.clear();
        try {
            long rasterStart = System.nanoTime();
            rasterizer.rasterize(def, effectivePose, spec, grid, effectiveMask);
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;
            lastColliderNanos = 0L;
            return finishBakeFrame(spec, previous, buildShadow);
        } finally {
            grid.clear();
            baking = false;
        }
    }

    public VoxelFrame bakeCustom(GridSpec spec, VoxelFrame previous, Consumer<VoxelWriter> painter) {
        return bakeCustom(spec, previous, true, painter);
    }

    public VoxelFrame bakeCustom(
            GridSpec spec, VoxelFrame previous, boolean buildShadow, Consumer<VoxelWriter> painter) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(painter, "painter");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }

        baking = true;
        grid.clear();
        GridVoxelWriter writer = new GridVoxelWriter(grid, spec);
        try {
            long rasterStart = System.nanoTime();
            try {
                painter.accept(writer);
            } finally {
                writer.deactivate();
            }
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;
            lastColliderNanos = 0L;
            return finishBakeFrame(spec, previous, buildShadow);
        } finally {
            grid.clear();
            baking = false;
        }
    }

    /**
     * Server-friendly fast path: bakes only a {@link VoxelCollider} using
     * {@link CollisionSource#GEOMETRY_ONLY} with zero mesh generation.
     */
    public VoxelCollider bakeCollider(VoxelRigDef def, RigPose pose, GridSpec spec, VoxelCollider previous) {
        return bakeCollider(def, pose, spec, previous, CollisionSource.GEOMETRY_ONLY);
    }

    /**
     * Server-friendly fast path: bakes only a {@link VoxelCollider} with zero mesh generation.
     */
    public VoxelCollider bakeCollider(
            VoxelRigDef def, RigPose pose, GridSpec spec, VoxelCollider previous, CollisionSource source) {
        return bakeCollider(def, pose, spec, previous, source, PartMask.ALL);
    }

    /**
     * Bakes only a {@link VoxelCollider} for the owner parts selected by {@code mask}.
     */
    public VoxelCollider bakeCollider(
            VoxelRigDef def,
            RigPose pose,
            GridSpec spec,
            VoxelCollider previous,
            CollisionSource source,
            PartMask mask) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(source, "source");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        PartMask effectiveMask = mask != null ? mask : PartMask.ALL;

        baking = true;
        grid.clear();
        try {
            long rasterStart = System.nanoTime();
            if (source == CollisionSource.GEOMETRY_ONLY) {
                rasterizer.rasterizeGeometryOnly(def, effectivePose, spec, grid, effectiveMask);
            } else {
                rasterizer.rasterize(def, effectivePose, spec, grid, effectiveMask);
            }
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;
            lastMeshNanos = 0L;
            return finishBakeCollider(spec, previous);
        } finally {
            grid.clear();
            baking = false;
        }
    }

    /**
     * Server-friendly fast path: bakes only a {@link VoxelCollider} from custom voxel painting with
     * zero mesh generation.
     */
    public VoxelCollider bakeCustomCollider(
            GridSpec spec, VoxelCollider previous, Consumer<VoxelWriter> painter) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(painter, "painter");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }

        baking = true;
        grid.clear();
        GridVoxelWriter writer = new GridVoxelWriter(grid, spec);
        try {
            long rasterStart = System.nanoTime();
            try {
                painter.accept(writer);
            } finally {
                writer.deactivate();
            }
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;
            lastMeshNanos = 0L;
            return finishBakeCollider(spec, previous);
        } finally {
            grid.clear();
            baking = false;
        }
    }

    /**
     * Single-pass combined bake returning both visual {@link VoxelFrame} and {@link VoxelCollider}
     * using {@link CollisionSource#GEOMETRY_ONLY}.
     */
    public BakedRigSnapshot bakeWithCollider(
            VoxelRigDef def, RigPose pose, GridSpec spec, BakedRigSnapshot previous, boolean buildShadow) {
        return bakeWithCollider(def, pose, spec, previous, buildShadow, CollisionSource.GEOMETRY_ONLY);
    }

    /**
     * Single-pass combined bake returning both visual {@link VoxelFrame} and {@link VoxelCollider}.
     * When {@code source == CollisionSource.GEOMETRY_ONLY} and the rig contains transparent or
     * hidden faces, the collider is baked from pure geometry so its {@code geometryHash} stays
     * bit-identical to {@link #bakeCollider}.
     */
    public BakedRigSnapshot bakeWithCollider(
            VoxelRigDef def,
            RigPose pose,
            GridSpec spec,
            BakedRigSnapshot previous,
            boolean buildShadow,
            CollisionSource source) {
        return bakeWithCollider(def, pose, spec, previous, buildShadow, source, PartMask.ALL);
    }

    /**
     * Single-pass combined bake for the owner parts selected by {@code mask}.
     */
    public BakedRigSnapshot bakeWithCollider(
            VoxelRigDef def,
            RigPose pose,
            GridSpec spec,
            BakedRigSnapshot previous,
            boolean buildShadow,
            CollisionSource source,
            PartMask mask) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(source, "source");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        PartMask effectiveMask = mask != null ? mask : PartMask.ALL;

        baking = true;
        grid.clear();
        try {
            long rasterStart = System.nanoTime();
            boolean skippedTransparent = rasterizer.rasterize(def, effectivePose, spec, grid, effectiveMask);
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;

            VoxelFrame prevFrame = previous != null ? previous.frame() : null;
            VoxelCollider prevCollider = previous != null ? previous.collider() : null;

            VoxelFrame frame = finishBakeFrame(spec, prevFrame, buildShadow);

            VoxelCollider collider;
            if (source == CollisionSource.GEOMETRY_ONLY && skippedTransparent) {
                grid.clear();
                long colRasterStart = System.nanoTime();
                rasterizer.rasterizeGeometryOnly(def, effectivePose, spec, grid, effectiveMask);
                long colRasterEnd = System.nanoTime();
                lastRasterNanos += (colRasterEnd - colRasterStart);
                collider = finishBakeCollider(spec, prevCollider);
            } else {
                collider = finishBakeCollider(spec, prevCollider);
            }

            if (previous != null && frame == prevFrame && collider == prevCollider) {
                return previous;
            }
            if (frame.isEmpty() && collider.isEmpty()) {
                return BakedRigSnapshot.EMPTY;
            }
            return new BakedRigSnapshot(frame, collider);
        } finally {
            grid.clear();
            baking = false;
        }
    }

    /**
     * Bakes a combined collider plus per-owner colliders with deterministic overlap priority.
     * Each owner collider is produced by re-rasterizing only that owner's selected parts, so the
     * result never stores per-voxel part tags and remains bit-identical to the corresponding
     * {@link PartMask#only(String...)} bake.
     */
    public PartTaggedCollider bakePartCollider(
            VoxelRigDef def,
            RigPose pose,
            GridSpec spec,
            PartMask mask,
            List<String> priorityOrder,
            PartTaggedCollider previous,
            CollisionSource source) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(source, "source");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        PartMask effectiveMask = mask != null ? mask : PartMask.ALL;
        RigKinematics kinematics = RigKinematics.solve(def, effectivePose, effectiveMask);

        baking = true;
        grid.clear();
        try {
            long rasterStart = System.nanoTime();
            if (source == CollisionSource.GEOMETRY_ONLY) {
                rasterizer.rasterizeGeometryOnly(def, effectivePose, spec, grid, effectiveMask);
            } else {
                rasterizer.rasterize(def, effectivePose, spec, grid, effectiveMask);
            }
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;
            lastMeshNanos = 0L;

            VoxelCollider prevCombined = previous != null ? previous.combined() : null;
            VoxelCollider combined = finishBakeCollider(spec, prevCombined);

            LinkedHashMap<Integer, VoxelCollider> partColliders = new LinkedHashMap<>();
            List<String> visibleOwnerNames = new ArrayList<>();
            int partCount = def.partCount();
            for (int owner = 0; owner < partCount; owner++) {
                if (def.ownerPartIndex(owner) != owner) {
                    continue;
                }
                PartTransform transform = kinematics.transform(owner);
                if (transform == null || !transform.isVisible()) {
                    continue;
                }
                visibleOwnerNames.add(def.partName(owner));
            }
            long colliderNanos = 0L;
            for (String ownerName : visibleOwnerNames) {
                grid.clear();
                long partRasterStart = System.nanoTime();
                if (source == CollisionSource.GEOMETRY_ONLY) {
                    rasterizer.rasterizeGeometryOnly(
                            def, effectivePose, spec, grid, PartMask.only(ownerName));
                } else {
                    rasterizer.rasterize(def, effectivePose, spec, grid, PartMask.only(ownerName));
                }
                long partRasterEnd = System.nanoTime();
                lastRasterNanos += (partRasterEnd - partRasterStart);
                int ownerIndex = def.partIndex(ownerName);
                VoxelCollider prevPart = previous != null
                        ? previous.colliderForPart(ownerIndex)
                        : VoxelCollider.EMPTY;
                long colStart = System.nanoTime();
                VoxelCollider partCollider = finishBakeCollider(spec, prevPart);
                colliderNanos += (System.nanoTime() - colStart);
                if (!partCollider.isEmpty()) {
                    partColliders.put(ownerIndex, partCollider);
                }
            }
            lastColliderNanos = colliderNanos;

            PartTaggedCollider result = new PartTaggedCollider(
                    combined,
                    spec,
                    kinematics,
                    partColliders,
                    priorityOrder,
                    effectiveMask);
            if (previous != null && result.equals(previous)) {
                return previous;
            }
            return result;
        } finally {
            grid.clear();
            baking = false;
        }
    }

    /**
     * Single-pass combined bake returning both {@link VoxelFrame} and {@link VoxelCollider} from
     * custom voxel painting.
     */
    public BakedRigSnapshot bakeCustomWithCollider(
            GridSpec spec, BakedRigSnapshot previous, boolean buildShadow, Consumer<VoxelWriter> painter) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(painter, "painter");
        if (baking) {
            throw new IllegalStateException("Reentrant GridBaker invocation is not allowed");
        }

        baking = true;
        grid.clear();
        GridVoxelWriter writer = new GridVoxelWriter(grid, spec);
        try {
            long rasterStart = System.nanoTime();
            try {
                painter.accept(writer);
            } finally {
                writer.deactivate();
            }
            long rasterEnd = System.nanoTime();
            lastRasterNanos = rasterEnd - rasterStart;

            VoxelFrame prevFrame = previous != null ? previous.frame() : null;
            VoxelCollider prevCollider = previous != null ? previous.collider() : null;

            VoxelFrame frame = finishBakeFrame(spec, prevFrame, buildShadow);
            VoxelCollider collider = finishBakeCollider(spec, prevCollider);

            if (previous != null && frame == prevFrame && collider == prevCollider) {
                return previous;
            }
            if (frame.isEmpty() && collider.isEmpty()) {
                return BakedRigSnapshot.EMPTY;
            }
            return new BakedRigSnapshot(frame, collider);
        } finally {
            grid.clear();
            baking = false;
        }
    }

    /**
     * Releases all retained scratch tiles from this baker's internal pool.
     */
    public void trimPool() {
        trimPool(0);
    }

    /**
     * Trims this baker's internal scratch tile pool down to at most {@code maxRetainedTiles} tiles.
     *
     * @param maxRetainedTiles maximum number of pooled scratch tiles to keep ({@code >= 0})
     * @throws IllegalArgumentException if {@code maxRetainedTiles < 0}
     * @throws IllegalStateException if invoked reentrantly during an active bake
     */
    public void trimPool(int maxRetainedTiles) {
        if (baking) {
            throw new IllegalStateException("Cannot trim pool while GridBaker is actively baking");
        }
        tilePool.trim(maxRetainedTiles);
    }

    /**
     * Returns the number of scratch tiles currently retained in this baker's internal pool.
     */
    public int pooledTileCount() {
        return tilePool.pooledCount();
    }

    public long lastRasterNanos() {
        return lastRasterNanos;
    }

    public long lastMeshNanos() {
        return lastMeshNanos;
    }

    public long lastColliderNanos() {
        return lastColliderNanos;
    }

    public int lastTileCount() {
        return lastTileCount;
    }

    public long lastGridMemoryBytes() {
        return lastGridMemoryBytes;
    }

    private VoxelFrame finishBakeFrame(GridSpec spec, VoxelFrame previous, boolean buildShadow) {
        lastTileCount = grid.tileCount();
        lastGridMemoryBytes = grid.estimatedMemoryBytes();

        if (grid.isEmpty()) {
            lastMeshNanos = 0L;
            return VoxelFrame.EMPTY;
        }

        long hash = grid.computeCanonicalHash(spec);
        if (previous != null
                && !previous.isEmpty()
                && previous.spec().equals(spec)
                && previous.occupancyHash() == hash
                && (!buildShadow || previous.hasShadow())) {
            lastMeshNanos = 0L;
            return previous;
        }

        long geomHash = grid.computeGeometryHash(spec);
        long meshStart = System.nanoTime();
        VoxelFrame frame = mesher.mesh(grid, spec, hash, geomHash, buildShadow);
        long meshEnd = System.nanoTime();
        lastMeshNanos = meshEnd - meshStart;
        return frame;
    }

    private VoxelCollider finishBakeCollider(GridSpec spec, VoxelCollider previous) {
        lastTileCount = grid.tileCount();
        lastGridMemoryBytes = grid.estimatedMemoryBytes();

        if (grid.isEmpty()) {
            lastColliderNanos = 0L;
            return VoxelCollider.EMPTY;
        }

        long geomHash = grid.computeGeometryHash(spec);
        if (previous != null
                && !previous.isEmpty()
                && previous.spec().equals(spec)
                && previous.geometryHash() == geomHash) {
            lastColliderNanos = 0L;
            return previous;
        }

        long colStart = System.nanoTime();
        VoxelCollider collider = colliderBuilder.build(grid, spec, geomHash);
        long colEnd = System.nanoTime();
        lastColliderNanos = colEnd - colStart;
        return collider;
    }
}
