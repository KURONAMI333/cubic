package com.kuronami.cubic.api.collision;

import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelTile;
import com.kuronami.cubic.internal.collision.VoxelColliderBuilder;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Completely immutable voxel collision representation containing 3D greedy-merged {@link Box3d}
 * boxes, per-block {@link BlockSliceCollider} bitset slices, pure occupancy {@link #geometryHash()},
 * and deterministic 3D-DDA {@link #raycast}.
 */
public final class VoxelCollider {
    private static final Box3d[] EMPTY_BOXES = new Box3d[0];
    private static final BlockSliceCollider[] EMPTY_SLICES = new BlockSliceCollider[0];

    private static final int MIN_PACKED_BLOCK = -(1 << 20);
    private static final int MAX_PACKED_BLOCK = (1 << 20) - 1;
    private static final long COORD_MASK = 0x1FFFFFL;

    public static final VoxelCollider EMPTY =
            new VoxelCollider(GridSpec.SUB_16, 0L, VoxelBounds.EMPTY, 0, EMPTY_BOXES, EMPTY_SLICES);

    private static final class BlockKey {
        final int bx;
        final int by;
        final int bz;

        BlockKey(int bx, int by, int bz) {
            this.bx = bx;
            this.by = by;
            this.bz = bz;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof BlockKey o)) return false;
            return bx == o.bx && by == o.by && bz == o.bz;
        }

        @Override
        public int hashCode() {
            int h = bx;
            h = 31 * h + by;
            h = 31 * h + bz;
            return h;
        }
    }

    private final GridSpec spec;
    private final long geometryHash;
    private final VoxelBounds bounds;
    private final int occupiedVoxelCount;
    private final Box3d[] boxes;
    private final BlockSliceCollider[] blockSlices;
    private final Map<Long, BlockSliceCollider> packedSliceMap;
    private final Map<BlockKey, BlockSliceCollider> overflowSliceMap;
    private final long estimatedMemoryBytes;

    public VoxelCollider(
            GridSpec spec,
            long geometryHash,
            VoxelBounds bounds,
            int occupiedVoxelCount,
            Box3d[] boxes,
            BlockSliceCollider[] blockSlices) {
        this.spec = Objects.requireNonNull(spec, "spec");
        this.geometryHash = geometryHash;
        this.bounds = Objects.requireNonNull(bounds, "bounds");
        if (occupiedVoxelCount < 0) {
            throw new IllegalArgumentException("occupiedVoxelCount must be non-negative: " + occupiedVoxelCount);
        }
        this.occupiedVoxelCount = occupiedVoxelCount;

        if (boxes == null || boxes.length == 0) {
            this.boxes = EMPTY_BOXES;
        } else {
            Box3d[] copy = Arrays.copyOf(boxes, boxes.length);
            for (int i = 0; i < copy.length; i++) {
                Objects.requireNonNull(copy[i], "boxes[" + i + "]");
            }
            this.boxes = copy;
        }

        if (blockSlices == null || blockSlices.length == 0) {
            this.blockSlices = EMPTY_SLICES;
            this.packedSliceMap = Collections.emptyMap();
            this.overflowSliceMap = Collections.emptyMap();
        } else {
            BlockSliceCollider[] copy = Arrays.copyOf(blockSlices, blockSlices.length);
            Map<Long, BlockSliceCollider> packed = new HashMap<>(copy.length * 2);
            Map<BlockKey, BlockSliceCollider> overflow = null;
            for (int i = 0; i < copy.length; i++) {
                BlockSliceCollider s = Objects.requireNonNull(copy[i], "blockSlices[" + i + "]");
                if (isPackable(s.blockX(), s.blockY(), s.blockZ())) {
                    packed.put(packBlockKey(s.blockX(), s.blockY(), s.blockZ()), s);
                } else {
                    if (overflow == null) {
                        overflow = new HashMap<>();
                    }
                    overflow.put(new BlockKey(s.blockX(), s.blockY(), s.blockZ()), s);
                }
            }
            this.blockSlices = copy;
            this.packedSliceMap = packed;
            this.overflowSliceMap = overflow != null ? overflow : Collections.emptyMap();
        }

        long mem = 128L + (long) this.boxes.length * 88L + (long) this.blockSlices.length * 48L;
        for (BlockSliceCollider s : this.blockSlices) {
            mem += s.estimatedMemoryBytes();
        }
        this.estimatedMemoryBytes = mem;
    }

    public GridSpec spec() {
        return spec;
    }

    public long geometryHash() {
        return geometryHash;
    }

    public VoxelBounds bounds() {
        return bounds;
    }

    public int occupiedVoxelCount() {
        return occupiedVoxelCount;
    }

    public boolean isEmpty() {
        return occupiedVoxelCount == 0 || boxes.length == 0;
    }

    public int boxCount() {
        return boxes.length;
    }

    public Box3d box(int index) {
        return boxes[index];
    }

    public List<Box3d> boxes() {
        return Collections.unmodifiableList(Arrays.asList(boxes));
    }

    public int blockSliceCount() {
        return blockSlices.length;
    }

    public BlockSliceCollider blockSlice(int index) {
        return blockSlices[index];
    }

    /**
     * Returns the {@link BlockSliceCollider} for relative block {@code (bx, by, bz)}, or
     * {@code null} if that block contains no occupied voxels.
     */
    public BlockSliceCollider blockSlice(int bx, int by, int bz) {
        if (blockSlices.length == 0) {
            return null;
        }
        if (isPackable(bx, by, bz)) {
            return packedSliceMap.get(packBlockKey(bx, by, bz));
        }
        return overflowSliceMap.get(new BlockKey(bx, by, bz));
    }

    public List<BlockSliceCollider> blockSlices() {
        return Collections.unmodifiableList(Arrays.asList(blockSlices));
    }

    /**
     * O(1) exact voxel occupancy query in integer voxel coordinates.
     */
    public boolean isOccupied(int vx, int vy, int vz) {
        if (blockSlices.length == 0) {
            return false;
        }
        int n = spec.cellsPerBlock();
        int bx = Math.floorDiv(vx, n);
        int by = Math.floorDiv(vy, n);
        int bz = Math.floorDiv(vz, n);
        BlockSliceCollider slice = blockSlice(bx, by, bz);
        if (slice == null) {
            return false;
        }
        int lx = vx - bx * n;
        int ly = vy - by * n;
        int lz = vz - bz * n;
        return slice.isFull(lx, ly, lz);
    }

    /**
     * Deterministic Amanatides-Woo 3D-DDA raycast in collider-local block units using
     * {@link StrictMath}.
     *
     * @param ox ray origin X (block units)
     * @param oy ray origin Y (block units)
     * @param oz ray origin Z (block units)
     * @param dx ray direction X (need not be unit length)
     * @param dy ray direction Y (need not be unit length)
     * @param dz ray direction Z (need not be unit length)
     * @param maxDist maximum travel distance in block units ({@code >= 0})
     * @return first hit voxel and exact impact point, or {@link Optional#empty()}
     */
    public Optional<VoxelRaycastHit> raycast(
            double ox, double oy, double oz,
            double dx, double dy, double dz,
            double maxDist) {
        if (isEmpty()
                || !Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)
                || !Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                || !Double.isFinite(maxDist) || maxDist < 0.0) {
            return Optional.empty();
        }
        double dirLenSq = dx * dx + dy * dy + dz * dz;
        if (!(dirLenSq > 1e-24)) {
            return Optional.empty();
        }
        double invLen = 1.0 / StrictMath.sqrt(dirLenSq);
        double ndx = dx * invLen;
        double ndy = dy * invLen;
        double ndz = dz * invLen;

        int n = spec.cellsPerBlock();
        double cellSize = spec.cellSizeDouble();

        double bMinX = bounds.minVx() * cellSize;
        double bMinY = bounds.minVy() * cellSize;
        double bMinZ = bounds.minVz() * cellSize;
        double bMaxX = ((long) bounds.maxVx() + 1L) * cellSize;
        double bMaxY = ((long) bounds.maxVy() + 1L) * cellSize;
        double bMaxZ = ((long) bounds.maxVz() + 1L) * cellSize;

        double tEnter = 0.0;
        double tExit = maxDist;
        int enterFace = VoxelRaycastHit.FACE_INSIDE;

        // X slab
        if (Math.abs(ndx) < 1e-15) {
            if (ox < bMinX || ox > bMaxX) {
                return Optional.empty();
            }
        } else {
            double inv = 1.0 / ndx;
            double t1 = (bMinX - ox) * inv;
            double t2 = (bMaxX - ox) * inv;
            int fNear = ndx > 0.0 ? VoxelTile.FACE_NEG_X : VoxelTile.FACE_POS_X;
            if (t1 > t2) {
                double tmp = t1;
                t1 = t2;
                t2 = tmp;
            }
            if (t1 > tEnter) {
                tEnter = t1;
                enterFace = fNear;
            }
            if (t2 < tExit) {
                tExit = t2;
            }
            if (tEnter > tExit) {
                return Optional.empty();
            }
        }

        // Y slab
        if (Math.abs(ndy) < 1e-15) {
            if (oy < bMinY || oy > bMaxY) {
                return Optional.empty();
            }
        } else {
            double inv = 1.0 / ndy;
            double t1 = (bMinY - oy) * inv;
            double t2 = (bMaxY - oy) * inv;
            int fNear = ndy > 0.0 ? VoxelTile.FACE_NEG_Y : VoxelTile.FACE_POS_Y;
            if (t1 > t2) {
                double tmp = t1;
                t1 = t2;
                t2 = tmp;
            }
            if (t1 > tEnter) {
                tEnter = t1;
                enterFace = fNear;
            }
            if (t2 < tExit) {
                tExit = t2;
            }
            if (tEnter > tExit) {
                return Optional.empty();
            }
        }

        // Z slab
        if (Math.abs(ndz) < 1e-15) {
            if (oz < bMinZ || oz > bMaxZ) {
                return Optional.empty();
            }
        } else {
            double inv = 1.0 / ndz;
            double t1 = (bMinZ - oz) * inv;
            double t2 = (bMaxZ - oz) * inv;
            int fNear = ndz > 0.0 ? VoxelTile.FACE_NEG_Z : VoxelTile.FACE_POS_Z;
            if (t1 > t2) {
                double tmp = t1;
                t1 = t2;
                t2 = tmp;
            }
            if (t1 > tEnter) {
                tEnter = t1;
                enterFace = fNear;
            }
            if (t2 < tExit) {
                tExit = t2;
            }
            if (tEnter > tExit) {
                return Optional.empty();
            }
        }

        double eps = tEnter > 0.0 ? Math.min(cellSize * 1e-6, (tExit - tEnter) * 0.25 + 1e-12) : 0.0;
        double startT = tEnter;
        double sx = ox + ndx * (startT + eps);
        double sy = oy + ndy * (startT + eps);
        double sz = oz + ndz * (startT + eps);

        int vx = clampInt((int) Math.floor(sx * n), bounds.minVx(), bounds.maxVx());
        int vy = clampInt((int) Math.floor(sy * n), bounds.minVy(), bounds.maxVy());
        int vz = clampInt((int) Math.floor(sz * n), bounds.minVz(), bounds.maxVz());

        if (isOccupied(vx, vy, vz)) {
            return Optional.of(new VoxelRaycastHit(
                    vx, vy, vz, enterFace, startT,
                    ox + ndx * startT, oy + ndy * startT, oz + ndz * startT));
        }

        int stepX = ndx > 0.0 ? 1 : (ndx < 0.0 ? -1 : 0);
        int stepY = ndy > 0.0 ? 1 : (ndy < 0.0 ? -1 : 0);
        int stepZ = ndz > 0.0 ? 1 : (ndz < 0.0 ? -1 : 0);

        double tDeltaX = stepX != 0 ? Math.abs(cellSize / ndx) : Double.POSITIVE_INFINITY;
        double tDeltaY = stepY != 0 ? Math.abs(cellSize / ndy) : Double.POSITIVE_INFINITY;
        double tDeltaZ = stepZ != 0 ? Math.abs(cellSize / ndz) : Double.POSITIVE_INFINITY;

        double tMaxX = stepX > 0
                ? (((vx + 1) * cellSize - ox) / ndx)
                : (stepX < 0 ? ((vx * cellSize - ox) / ndx) : Double.POSITIVE_INFINITY);
        double tMaxY = stepY > 0
                ? (((vy + 1) * cellSize - oy) / ndy)
                : (stepY < 0 ? ((vy * cellSize - oy) / ndy) : Double.POSITIVE_INFINITY);
        double tMaxZ = stepZ > 0
                ? (((vz + 1) * cellSize - oz) / ndz)
                : (stepZ < 0 ? ((vz * cellSize - oz) / ndz) : Double.POSITIVE_INFINITY);

        int maxSteps = (int) Math.min(262_144L, (long) Math.ceil((tExit - startT) * n * 3.0) + 16L);
        for (int s = 0; s < maxSteps; s++) {
            double tHit;
            int hitFace;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                tHit = tMaxX;
                if (tHit > tExit + 1e-12) {
                    return Optional.empty();
                }
                vx += stepX;
                tMaxX += tDeltaX;
                hitFace = stepX > 0 ? VoxelTile.FACE_NEG_X : VoxelTile.FACE_POS_X;
            } else if (tMaxY <= tMaxZ) {
                tHit = tMaxY;
                if (tHit > tExit + 1e-12) {
                    return Optional.empty();
                }
                vy += stepY;
                tMaxY += tDeltaY;
                hitFace = stepY > 0 ? VoxelTile.FACE_NEG_Y : VoxelTile.FACE_POS_Y;
            } else {
                tHit = tMaxZ;
                if (tHit > tExit + 1e-12) {
                    return Optional.empty();
                }
                vz += stepZ;
                tMaxZ += tDeltaZ;
                hitFace = stepZ > 0 ? VoxelTile.FACE_NEG_Z : VoxelTile.FACE_POS_Z;
            }

            if (vx < bounds.minVx() || vx > bounds.maxVx()
                    || vy < bounds.minVy() || vy > bounds.maxVy()
                    || vz < bounds.minVz() || vz > bounds.maxVz()) {
                return Optional.empty();
            }

            if (isOccupied(vx, vy, vz)) {
                double clampedT = Math.max(0.0, Math.min(maxDist, tHit));
                return Optional.of(new VoxelRaycastHit(
                        vx, vy, vz, hitFace, clampedT,
                        ox + ndx * clampedT, oy + ndy * clampedT, oz + ndz * clampedT));
            }
        }
        return Optional.empty();
    }

    /**
     * Translates this collider by an exact integer voxel offset {@code (shiftVx, shiftVy, shiftVz)}
     * without re-rasterizing geometry. Returns {@code this} (zero allocation) when the shift is
     * zero or the collider is empty.
     *
     * <p>The resulting {@link #geometryHash()} is bit-identical to baking the geometry directly at
     * the shifted coordinates with {@code GridBaker.bakeCollider}.
     */
    public VoxelCollider translated(int shiftVx, int shiftVy, int shiftVz) {
        if (isEmpty() || (shiftVx == 0 && shiftVy == 0 && shiftVz == 0)) {
            return this;
        }
        return VoxelColliderBuilder.translate(this, shiftVx, shiftVy, shiftVz);
    }

    /**
     * Translates this collider by a continuous block-unit offset {@code (dx, dy, dz)} rounded to
     * the nearest {@code 1 / spec.cellsPerBlock()} voxel via {@code StrictMath.floor(d * n + 0.5)}.
     * Maximum snap error along each axis is {@code <= 0.5 / spec.cellsPerBlock()} blocks.
     *
     * @throws IllegalArgumentException if any offset component is non-finite or overflows int voxel range
     */
    public VoxelCollider translatedSnapped(double dx, double dy, double dz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            throw new IllegalArgumentException(
                    "Translation offset must be finite: (" + dx + ", " + dy + ", " + dz + ")");
        }
        if (isEmpty()) {
            return this;
        }
        int n = spec.cellsPerBlock();
        int sx = snapBlocksToVoxel(dx, n);
        int sy = snapBlocksToVoxel(dy, n);
        int sz = snapBlocksToVoxel(dz, n);
        return translated(sx, sy, sz);
    }

    static int snapBlocksToVoxel(double blocks, int cellsPerBlock) {
        double scaled = blocks * cellsPerBlock;
        double rounded = StrictMath.floor(scaled + 0.5);
        if (!Double.isFinite(rounded) || rounded < Integer.MIN_VALUE || rounded > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Snapped voxel shift overflows int range: " + blocks);
        }
        return (int) rounded;
    }

    public long estimatedMemoryBytes() {
        return estimatedMemoryBytes;
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static boolean isPackable(int bx, int by, int bz) {
        return bx >= MIN_PACKED_BLOCK && bx <= MAX_PACKED_BLOCK
                && by >= MIN_PACKED_BLOCK && by <= MAX_PACKED_BLOCK
                && bz >= MIN_PACKED_BLOCK && bz <= MAX_PACKED_BLOCK;
    }

    private static long packBlockKey(int bx, int by, int bz) {
        return (((long) bx & COORD_MASK) << 42)
                | (((long) by & COORD_MASK) << 21)
                | ((long) bz & COORD_MASK);
    }

    @Override
    public String toString() {
        return "VoxelCollider[spec=" + spec
                + ", voxels=" + occupiedVoxelCount
                + ", boxes=" + boxes.length
                + ", slices=" + blockSlices.length + "]";
    }
}
