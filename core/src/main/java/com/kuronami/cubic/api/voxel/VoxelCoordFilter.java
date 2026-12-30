package com.kuronami.cubic.api.voxel;

/**
 * Callback filter allowing callers to accept, reject, or adjust integer voxel coordinates
 * during custom geometry rasterization.
 */
@FunctionalInterface
public interface VoxelCoordFilter {
    /**
     * Evaluates a voxel coordinate.
     *
     * @param vx     input voxel X
     * @param vy     input voxel Y
     * @param vz     input voxel Z
     * @param outXyz 3-element output buffer receiving the adjusted {@code (x, y, z)} when returning {@code true}
     * @return {@code true} to place the voxel at {@code outXyz}, or {@code false} to skip it
     */
    boolean accept(int vx, int vy, int vz, int[] outXyz);
}
