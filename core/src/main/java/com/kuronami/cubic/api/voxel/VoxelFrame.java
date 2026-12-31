package com.kuronami.cubic.api.voxel;

import java.util.Arrays;
import java.util.Objects;

/**
 * Completely immutable baked voxel frame containing tile meshes, optional shadow silhouette meshes,
 * bounding box, and canonical occupancy hash.
 */
public final class VoxelFrame {
    private static final VoxelTile[] EMPTY_TILES = new VoxelTile[0];

    public static final VoxelFrame EMPTY =
            new VoxelFrame(GridSpec.SUB_16, 0L, 0L, EMPTY_TILES, EMPTY_TILES, VoxelBounds.EMPTY, 0);

    private final GridSpec spec;
    private final long occupancyHash;
    private final long geometryHash;
    private final VoxelTile[] tiles;
    private final VoxelTile[] shadowTiles;
    private final int totalQuadCount;
    private final int totalShadowQuadCount;
    private final VoxelBounds bounds;
    private final int occupiedVoxelCount;

    public VoxelFrame(
            GridSpec spec,
            long occupancyHash,
            VoxelTile[] tiles,
            VoxelTile[] shadowTiles,
            VoxelBounds bounds,
            int occupiedVoxelCount) {
        this(spec, occupancyHash, occupancyHash, tiles, shadowTiles, bounds, occupiedVoxelCount);
    }

    public VoxelFrame(
            GridSpec spec,
            long occupancyHash,
            long geometryHash,
            VoxelTile[] tiles,
            VoxelTile[] shadowTiles,
            VoxelBounds bounds,
            int occupiedVoxelCount) {
        this.spec = Objects.requireNonNull(spec, "spec");
        this.occupancyHash = occupancyHash;
        this.geometryHash = geometryHash;
        this.bounds = Objects.requireNonNull(bounds, "bounds");
        if (occupiedVoxelCount < 0) {
            throw new IllegalArgumentException("occupiedVoxelCount must be non-negative: " + occupiedVoxelCount);
        }
        this.occupiedVoxelCount = occupiedVoxelCount;
        this.tiles = copyAndValidateTiles(tiles, "tiles");
        this.shadowTiles = copyAndValidateTiles(shadowTiles, "shadowTiles");

        int qSum = 0;
        for (VoxelTile t : this.tiles) {
            qSum += t.quadCount();
        }
        this.totalQuadCount = qSum;

        int sqSum = 0;
        for (VoxelTile t : this.shadowTiles) {
            sqSum += t.quadCount();
        }
        this.totalShadowQuadCount = sqSum;
    }

    private static VoxelTile[] copyAndValidateTiles(VoxelTile[] input, String name) {
        if (input == null || input.length == 0) {
            return EMPTY_TILES;
        }
        VoxelTile[] copy = Arrays.copyOf(input, input.length);
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new NullPointerException(name + "[" + i + "] is null");
            }
        }
        return copy;
    }

    public GridSpec spec() {
        return spec;
    }

    public long occupancyHash() {
        return occupancyHash;
    }

    /**
     * Returns the 64-bit hash of pure voxel occupancy geometry, independent of color and emissive flags.
     */
    public long geometryHash() {
        return geometryHash;
    }

    public int tileCount() {
        return tiles.length;
    }

    public VoxelTile tile(int i) {
        return tiles[i];
    }

    public int shadowTileCount() {
        return shadowTiles.length;
    }

    public VoxelTile shadowTile(int i) {
        return shadowTiles[i];
    }

    public int totalQuadCount() {
        return totalQuadCount;
    }

    public int totalShadowQuadCount() {
        return totalShadowQuadCount;
    }

    public VoxelBounds bounds() {
        return bounds;
    }

    public boolean hasShadow() {
        return shadowTiles.length > 0;
    }

    public boolean isEmpty() {
        return occupiedVoxelCount == 0 && tiles.length == 0;
    }

    public int occupiedVoxelCount() {
        return occupiedVoxelCount;
    }

    @Override
    public String toString() {
        return "VoxelFrame[spec=" + spec
                + ", voxels=" + occupiedVoxelCount
                + ", tiles=" + tiles.length
                + ", quads=" + totalQuadCount
                + ", shadowQuads=" + totalShadowQuadCount + "]";
    }
}
