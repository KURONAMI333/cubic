package com.kuronami.cubic.compat.geckolib.v1;

/**
 * Placement strategy used when rendering a Cubic voxel frame for a GeckoLib animatable.
 */
public enum GridLockMode {
    /**
     * Snaps the rendered voxel grid origin to whole grid cells in world space. Sub-voxel motion
     * pops between cells; use {@link #ENTITY_TRANSLATED} for smooth continuous translation.
     */
    WORLD_SNAPPED,
    /**
     * Keeps the voxel grid aligned to the animatable's continuous render-space origin while still
     * drawing with the grid-locked voxel pipeline.
     */
    ENTITY_TRANSLATED
}
