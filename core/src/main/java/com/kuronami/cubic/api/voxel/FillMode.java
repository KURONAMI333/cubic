package com.kuronami.cubic.api.voxel;

/**
 * Voxelization coverage mode used when rasterizing oriented boxes into a discrete grid.
 */
public enum FillMode {
    /**
     * Uses pure center sampling on axes with thickness {@code >= 2} cells, and applies a
     * conservative half-extent floor on thin axes ({@code < 2} cells) to guarantee 6-connected
     * continuity across all orientations without inflating thick volumes.
     */
    THIN_SAFE_CENTER,

    /**
     * Pure voxel-center point-in-box sampling on all axes.
     */
    CENTER_SAMPLE,

    /**
     * Conservative voxel-box intersection approximation on all axes.
     */
    CONSERVATIVE
}
