package com.kuronami.cubic.common.v1;

import com.kuronami.cubic.api.collision.BlockSliceCollider;
import com.kuronami.cubic.api.collision.Box3d;
import com.kuronami.cubic.api.collision.PartRaycastHit;
import com.kuronami.cubic.api.collision.PartTaggedCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.collision.VoxelRaycastHit;
import com.kuronami.cubic.api.voxel.GridSpec;
import it.unimi.dsi.fastutil.doubles.AbstractDoubleList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Both-side safe Minecraft collision adapter converting pure {@link VoxelCollider} and
 * {@link BlockSliceCollider} instances into O(1)-indexed {@link VoxelShape}s, world {@link AABB}s,
 * and voxel-level raycasts (MC 1.20.1).
 *
 * <p>This class references zero client-only rendering classes and is safe to call on dedicated
 * servers as well as integrated/remote clients.
 *
 * <h2>Required Block &amp; Motion Contracts</h2>
 * <ul>
 *   <li><strong>{@code dynamicShape()} required:</strong> Any block whose {@code getShape} or
 *       {@code getCollisionShape} changes over time MUST be constructed with
 *       {@code BlockBehaviour.Properties#dynamicShape()} so Minecraft does not cache a stale shape
 *       on {@code BlockStateBase.Cache}.</li>
 *   <li><strong>Pathfinding / chunk cache invalidation:</strong> After mutating a block's collider,
 *       call {@code level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL)} so mob pathfinding
 *       and clients observe the updated shape.</li>
 *   <li><strong>STATIC (sculpted / state-driven blocks):</strong> Bake with
 *       {@code GridBaker.bakeCollider} only when the block state or carved voxels change, and
 *       return {@link #toVoxelShape(BlockSliceCollider)} from {@code getShape}/{@code getCollisionShape}.</li>
 *   <li><strong>STEPPED / PROXY_VOLUME (drawbridges, gates, translating platforms):</strong> Place
 *       invisible {@code dynamicShape()} proxy blocks across the swept volume ONCE on placement
 *       (never call {@code setBlock} per tick). Each proxy delegates {@code getCollisionShape} to
 *       the controller's current-tick {@link VoxelCollider} (or {@code TranslatingCollider}) via
 *       {@link #toVoxelShape(VoxelCollider, int, int, int)} in O(1). Because real block shapes exist
 *       underfoot, {@code allow-flight=false} servers never false-kick riding players.</li>
 *   <li><strong>CONTINUOUS (rotating blades / piston pushers):</strong> On both server and client
 *       ticks, use {@code EntityCollisionHelper} against the current tick {@link VoxelCollider} to
 *       push intersecting entities and carry riding entities smoothly.</li>
 * </ul>
 */
public final class CubicCollision {
    private static final GridPointRange[] POINT_RANGES = new GridPointRange[GridSpec.MAX_CELLS_PER_BLOCK + 1];
    private static final double[][] POINT_ARRAYS = new double[GridSpec.MAX_CELLS_PER_BLOCK + 1][];

    static {
        for (int n = GridSpec.MIN_CELLS_PER_BLOCK; n <= GridSpec.MAX_CELLS_PER_BLOCK; n++) {
            POINT_RANGES[n] = new GridPointRange(n);
            double[] arr = new double[n + 1];
            for (int i = 0; i <= n; i++) {
                arr[i] = (double) i / (double) n;
            }
            POINT_ARRAYS[n] = arr;
        }
    }

    private CubicCollision() {
    }

    /**
     * Converts a single {@link BlockSliceCollider} directly into an O(1)-indexed {@link VoxelShape}
     * backed by {@link BitSetDiscreteVoxelShape} without any {@code Shapes.or} loop.
     *
     * <p>Returns {@link Shapes#empty()} when {@code slice} is {@code null} or empty, and
     * {@link Shapes#block()} when completely filled.
     */
    public static VoxelShape toVoxelShape(BlockSliceCollider slice) {
        if (slice == null || slice.isEmpty()) {
            return Shapes.empty();
        }
        if (slice.isFullBlock()) {
            return Shapes.block();
        }
        int n = slice.cellsPerBlock();
        BitSetDiscreteVoxelShape discrete = fillDiscreteShape(slice, n);
        return new GridVoxelShape(discrete, n);
    }

    /**
     * Converts the slice at relative block coordinates {@code (bx, by, bz)} inside {@code collider}
     * into a {@link VoxelShape}, returning {@link Shapes#empty()} if absent.
     */
    public static VoxelShape toVoxelShape(VoxelCollider collider, int bx, int by, int bz) {
        if (collider == null || collider.isEmpty()) {
            return Shapes.empty();
        }
        return toVoxelShape(collider.blockSlice(bx, by, bz));
    }

    /**
     * Converts every occupied block slice in {@code collider} into an unmodifiable map keyed by
     * relative {@link BlockPos}.
     */
    public static Map<BlockPos, VoxelShape> toBlockShapeMap(VoxelCollider collider) {
        Objects.requireNonNull(collider, "collider");
        if (collider.isEmpty()) {
            return Collections.emptyMap();
        }
        int count = collider.blockSliceCount();
        Map<BlockPos, VoxelShape> map = new LinkedHashMap<>(count * 2);
        for (int i = 0; i < count; i++) {
            BlockSliceCollider slice = collider.blockSlice(i);
            VoxelShape shape = toVoxelShape(slice);
            if (!shape.isEmpty()) {
                map.put(new BlockPos(slice.blockX(), slice.blockY(), slice.blockZ()), shape);
            }
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * Converts the 3D greedy-merged boxes of {@code collider} into world-space {@link AABB}s offset
     * by {@code origin}.
     */
    public static List<AABB> toWorldAabbs(VoxelCollider collider, BlockPos origin) {
        Objects.requireNonNull(origin, "origin");
        return toWorldAabbs(collider, origin.getX(), origin.getY(), origin.getZ());
    }

    /**
     * Converts the 3D greedy-merged boxes of {@code collider} into world-space {@link AABB}s offset
     * by continuous coordinates {@code (originX, originY, originZ)}.
     */
    public static List<AABB> toWorldAabbs(
            VoxelCollider collider, double originX, double originY, double originZ) {
        Objects.requireNonNull(collider, "collider");
        if (collider.isEmpty()) {
            return Collections.emptyList();
        }
        int count = collider.boxCount();
        List<AABB> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Box3d b = collider.box(i);
            out.add(new AABB(
                    originX + b.minX(), originY + b.minY(), originZ + b.minZ(),
                    originX + b.maxX(), originY + b.maxY(), originZ + b.maxZ()));
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * Performs a deterministic 3D-DDA voxel raycast from world {@code start} to {@code end} against
     * {@code collider} anchored at {@code origin}.
     */
    public static Optional<VoxelRaycastHit> raycast(
            VoxelCollider collider, BlockPos origin, Vec3 start, Vec3 end) {
        Objects.requireNonNull(origin, "origin");
        return raycast(collider, origin.getX(), origin.getY(), origin.getZ(), start, end);
    }

    /**
     * Performs a deterministic 3D-DDA voxel raycast from world {@code start} to {@code end} against
     * {@code collider} anchored at continuous world offset {@code (originX, originY, originZ)}.
     */
    public static Optional<VoxelRaycastHit> raycast(
            VoxelCollider collider,
            double originX,
            double originY,
            double originZ,
            Vec3 start,
            Vec3 end) {
        Objects.requireNonNull(collider, "collider");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (collider.isEmpty()) {
            return Optional.empty();
        }
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (!(lenSq > 1e-24)) {
            return collider.raycast(
                    start.x - originX, start.y - originY, start.z - originZ,
                    1.0, 0.0, 0.0, 0.0);
        }
        double maxDist = StrictMath.sqrt(lenSq);
        return collider.raycast(
                start.x - originX, start.y - originY, start.z - originZ,
                dx, dy, dz, maxDist);
    }

    /**
     * Performs a deterministic 3D-DDA raycast against a part-tagged collider anchored at world
     * {@code origin}, returning the hit together with the owning part and optional local hit point.
     */
    public static Optional<PartRaycastHit> raycastParts(
            PartTaggedCollider collider, Vec3 origin, Vec3 start, Vec3 end) {
        Objects.requireNonNull(collider, "collider");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (collider.isEmpty()) {
            return Optional.empty();
        }
        double lx = start.x - origin.x;
        double ly = start.y - origin.y;
        double lz = start.z - origin.z;
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (!(lenSq > 1e-24)) {
            return collider.raycast(lx, ly, lz, 1.0, 0.0, 0.0, 0.0);
        }
        return collider.raycast(lx, ly, lz, dx, dy, dz, StrictMath.sqrt(lenSq));
    }

    private static BitSetDiscreteVoxelShape fillDiscreteShape(BlockSliceCollider slice, int n) {
        BitSetDiscreteVoxelShape discrete = new BitSetDiscreteVoxelShape(n, n, n);
        int wordCount = slice.bitWordCount();
        boolean pow2 = (n & (n - 1)) == 0;
        if (pow2) {
            int shift = Integer.numberOfTrailingZeros(n);
            int shift2 = shift << 1;
            int mask = n - 1;
            for (int w = 0; w < wordCount; w++) {
                long bits = slice.bitWord(w);
                if (bits == 0L) {
                    continue;
                }
                int base = w << 6;
                while (bits != 0L) {
                    int idx = base + Long.numberOfTrailingZeros(bits);
                    bits &= bits - 1L;
                    int lx = idx & mask;
                    int lz = (idx >>> shift) & mask;
                    int ly = idx >>> shift2;
                    discrete.fill(lx, ly, lz);
                }
            }
        } else {
            int nn = n * n;
            for (int w = 0; w < wordCount; w++) {
                long bits = slice.bitWord(w);
                if (bits == 0L) {
                    continue;
                }
                int base = w << 6;
                while (bits != 0L) {
                    int idx = base + Long.numberOfTrailingZeros(bits);
                    bits &= bits - 1L;
                    int ly = idx / nn;
                    int rem = idx - ly * nn;
                    int lz = rem / n;
                    int lx = rem - lz * n;
                    discrete.fill(lx, ly, lz);
                }
            }
        }
        return discrete;
    }

    /**
     * Immutable uniform point list {@code 0/parts .. parts/parts} replacing MC 1.20.1's
     * package-private {@code CubePointRange}.
     */
    private static final class GridPointRange extends AbstractDoubleList {
        private final int parts;

        GridPointRange(int parts) {
            this.parts = parts;
        }

        @Override
        public double getDouble(int index) {
            return (double) index / (double) this.parts;
        }

        @Override
        public int size() {
            return this.parts + 1;
        }
    }

    /**
     * Uniform-grid {@link VoxelShape} equivalent to vanilla {@code CubeVoxelShape}, subclassing
     * {@link ArrayVoxelShape} (since {@code VoxelShape}'s constructor is package-private in 1.20.1)
     * with O(1) coordinate indexing and shared immutable {@link GridPointRange}.
     */
    private static final class GridVoxelShape extends ArrayVoxelShape {
        private final int parts;

        GridVoxelShape(DiscreteVoxelShape shape, int parts) {
            super(shape, POINT_ARRAYS[parts], POINT_ARRAYS[parts], POINT_ARRAYS[parts]);
            this.parts = parts;
        }

        @Override
        protected DoubleList getCoords(Direction.Axis axis) {
            return POINT_RANGES[this.parts];
        }

        @Override
        protected int findIndex(Direction.Axis axis, double position) {
            return Mth.floor(Mth.clamp(position * (double) this.parts, -1.0, (double) this.parts));
        }
    }
}
