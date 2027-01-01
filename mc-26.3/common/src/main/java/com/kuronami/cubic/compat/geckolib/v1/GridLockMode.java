package com.kuronami.cubic.compat.geckolib.v1;

/**
 * World-space alignment strategy for grid-locked GeckoLib rendering (MC 26.3).
 */
public enum GridLockMode {
    /**
     * Snaps the world placement offset to exact multiples of {@code 1 / cellsPerBlock}, locking
     * every voxel face to the global world voxel lattice without sub-voxel jitter.
     */
    WORLD_SNAPPED,

    /**
     * Anchors to the containing {@code BlockPos} and applies the smooth sub-block entity offset via
     * {@code RenderOptions.withOffset}, keeping voxels axis-aligned while preserving smooth motion.
     */
    ENTITY_TRANSLATED
}
