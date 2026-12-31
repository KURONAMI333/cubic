package com.kuronami.cubic.api.collision;

import java.util.Objects;

/**
 * Dual-frequency helper for smooth axis-aligned translating contraptions (drawers, sliding doors,
 * elevators, gondolas, moving platforms):
 *
 * <ul>
 *   <li><strong>Visuals</strong>: reuse a single immutable {@code VoxelFrame} with continuous
 *       {@link #interpolatedOffset(double, double[])} passed to {@code RenderOptions.withOffset}
 *       (0.00 ms CPU re-bake; world-axis alignment stays 100% intact).</li>
 *   <li><strong>Collision</strong>: reuse a single immutable base {@link VoxelCollider} shifted
 *       to the nearest {@code 1 / cellsPerBlock} voxel via {@link VoxelCollider#translated(int, int, int)}
 *       ({@link #currentCollider()} returns the exact cached instance with zero allocation whenever
 *       the snapped integer voxel shift has not changed).</li>
 *   <li><strong>Entity carry</strong>: apply {@link #tickDelta(double[])} to entities standing on
 *       the platform (checked via {@link EntityCollisionHelper#isStandingOn}) for jitter-free
 *       continuous riding.</li>
 * </ul>
 *
 * <p><strong>Authoring note (Z-fighting):</strong> Leave at least 1 voxel of clearance (or a
 * recessed rail/groove) between moving parts and flush stationary walls so coplanar faces do not
 * Z-fight during sub-voxel translation.
 */
public final class TranslatingCollider {
    private final VoxelCollider baseCollider;
    private final int cellsPerBlock;

    private double prevX;
    private double prevY;
    private double prevZ;
    private double curX;
    private double curY;
    private double curZ;

    private int snappedShiftVx;
    private int snappedShiftVy;
    private int snappedShiftVz;
    private VoxelCollider cachedCollider;

    public TranslatingCollider(VoxelCollider baseCollider) {
        this(baseCollider, 0.0, 0.0, 0.0);
    }

    public TranslatingCollider(
            VoxelCollider baseCollider, double initialX, double initialY, double initialZ) {
        this.baseCollider = Objects.requireNonNull(baseCollider, "baseCollider");
        this.cellsPerBlock = baseCollider.spec().cellsPerBlock();
        this.cachedCollider = baseCollider;
        teleport(initialX, initialY, initialZ);
    }

    /**
     * Advances the translating offset for the current tick, recording the previous tick's offset
     * for interpolation and {@link #tickDelta(double[])}. Re-shifts the cached collider only when
     * the nearest-voxel snapped integer offset actually changes.
     */
    public void setOffset(double dx, double dy, double dz) {
        validateFinite(dx, dy, dz);
        this.prevX = this.curX;
        this.prevY = this.curY;
        this.prevZ = this.curZ;
        this.curX = dx;
        this.curY = dy;
        this.curZ = dz;
        updateSnappedCollider(dx, dy, dz);
    }

    /**
     * Immediately moves both previous and current offsets to {@code (dx, dy, dz)} (zero tick delta
     * and zero interpolation trail).
     */
    public void teleport(double dx, double dy, double dz) {
        validateFinite(dx, dy, dz);
        this.prevX = dx;
        this.prevY = dy;
        this.prevZ = dz;
        this.curX = dx;
        this.curY = dy;
        this.curZ = dz;
        updateSnappedCollider(dx, dy, dz);
    }

    /**
     * Writes the linearly interpolated continuous visual offset for {@code partialTick in [0, 1]}
     * into {@code out3[0..2]}, ready for {@code RenderOptions.withOffset}.
     */
    public void interpolatedOffset(double partialTick, double[] out3) {
        Objects.requireNonNull(out3, "out3");
        if (out3.length < 3) {
            throw new IllegalArgumentException("out3 must have length >= 3");
        }
        double pt = Double.isFinite(partialTick) ? Math.max(0.0, Math.min(1.0, partialTick)) : 1.0;
        out3[0] = prevX + (curX - prevX) * pt;
        out3[1] = prevY + (curY - prevY) * pt;
        out3[2] = prevZ + (curZ - prevZ) * pt;
    }

    /**
     * Writes the continuous single-tick displacement {@code (cur - prev)} into {@code out3[0..2]}
     * for smooth entity carry.
     */
    public void tickDelta(double[] out3) {
        Objects.requireNonNull(out3, "out3");
        if (out3.length < 3) {
            throw new IllegalArgumentException("out3 must have length >= 3");
        }
        out3[0] = curX - prevX;
        out3[1] = curY - prevY;
        out3[2] = curZ - prevZ;
    }

    /**
     * Returns the current nearest-voxel snapped {@link VoxelCollider}. When the snapped integer
     * shift has not changed since the previous tick, the exact same instance is returned with zero
     * allocation.
     */
    public VoxelCollider currentCollider() {
        return cachedCollider;
    }

    public VoxelCollider baseCollider() {
        return baseCollider;
    }

    public double prevX() {
        return prevX;
    }

    public double prevY() {
        return prevY;
    }

    public double prevZ() {
        return prevZ;
    }

    public double curX() {
        return curX;
    }

    public double curY() {
        return curY;
    }

    public double curZ() {
        return curZ;
    }

    public int snappedShiftVx() {
        return snappedShiftVx;
    }

    public int snappedShiftVy() {
        return snappedShiftVy;
    }

    public int snappedShiftVz() {
        return snappedShiftVz;
    }

    private void updateSnappedCollider(double dx, double dy, double dz) {
        if (baseCollider.isEmpty()) {
            this.snappedShiftVx = 0;
            this.snappedShiftVy = 0;
            this.snappedShiftVz = 0;
            this.cachedCollider = baseCollider;
            return;
        }
        int sx = VoxelCollider.snapBlocksToVoxel(dx, cellsPerBlock);
        int sy = VoxelCollider.snapBlocksToVoxel(dy, cellsPerBlock);
        int sz = VoxelCollider.snapBlocksToVoxel(dz, cellsPerBlock);
        if (sx != snappedShiftVx || sy != snappedShiftVy || sz != snappedShiftVz) {
            this.snappedShiftVx = sx;
            this.snappedShiftVy = sy;
            this.snappedShiftVz = sz;
            this.cachedCollider = baseCollider.translated(sx, sy, sz);
        }
    }

    private static void validateFinite(double dx, double dy, double dz) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            throw new IllegalArgumentException(
                    "TranslatingCollider offset must be finite: (" + dx + ", " + dy + ", " + dz + ")");
        }
    }
}
