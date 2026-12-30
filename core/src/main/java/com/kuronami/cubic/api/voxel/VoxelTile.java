package com.kuronami.cubic.api.voxel;

import java.util.Arrays;
import java.util.Objects;

/**
 * Completely immutable greedy-meshed quad data for a single {@code 32x32x32} voxel tile.
 */
public final class VoxelTile {
    public static final int FACE_POS_X = 0;
    public static final int FACE_NEG_X = 1;
    public static final int FACE_POS_Y = 2;
    public static final int FACE_NEG_Y = 3;
    public static final int FACE_POS_Z = 4;
    public static final int FACE_NEG_Z = 5;

    private final int tileX;
    private final int tileY;
    private final int tileZ;
    private final int quadCount;
    private final float[] positions;
    private final int[] colors;
    private final byte[] faceDirs;
    private final float centerBlockOffsetX;
    private final float centerBlockOffsetY;
    private final float centerBlockOffsetZ;

    public VoxelTile(
            int tileX,
            int tileY,
            int tileZ,
            int quadCount,
            float[] positions,
            int[] colors,
            byte[] faceDirs,
            float centerBlockOffsetX,
            float centerBlockOffsetY,
            float centerBlockOffsetZ) {
        if (quadCount < 0) {
            throw new IllegalArgumentException("quadCount must be non-negative: " + quadCount);
        }
        Objects.requireNonNull(positions, "positions");
        Objects.requireNonNull(colors, "colors");
        Objects.requireNonNull(faceDirs, "faceDirs");
        int requiredFloats = Math.multiplyExact(quadCount, 12);
        if (positions.length < requiredFloats) {
            throw new IllegalArgumentException(
                    "positions length " + positions.length + " < required " + requiredFloats);
        }
        if (colors.length < quadCount) {
            throw new IllegalArgumentException("colors length " + colors.length + " < quadCount " + quadCount);
        }
        if (faceDirs.length < quadCount) {
            throw new IllegalArgumentException("faceDirs length " + faceDirs.length + " < quadCount " + quadCount);
        }
        byte[] dirsCopy = Arrays.copyOf(faceDirs, quadCount);
        for (int i = 0; i < quadCount; i++) {
            int d = dirsCopy[i];
            if (d < 0 || d > 5) {
                throw new IllegalArgumentException("Invalid faceDir at quad " + i + ": " + d);
            }
        }
        this.tileX = tileX;
        this.tileY = tileY;
        this.tileZ = tileZ;
        this.quadCount = quadCount;
        this.positions = Arrays.copyOf(positions, requiredFloats);
        this.colors = Arrays.copyOf(colors, quadCount);
        this.faceDirs = dirsCopy;
        this.centerBlockOffsetX = centerBlockOffsetX;
        this.centerBlockOffsetY = centerBlockOffsetY;
        this.centerBlockOffsetZ = centerBlockOffsetZ;
    }

    public int tileX() {
        return tileX;
    }

    public int tileY() {
        return tileY;
    }

    public int tileZ() {
        return tileZ;
    }

    public int quadCount() {
        return quadCount;
    }

    public boolean isEmpty() {
        return quadCount == 0;
    }

    public float pos(int floatIndex) {
        return positions[floatIndex];
    }

    public int color(int quadIndex) {
        return colors[quadIndex];
    }

    public int faceDir(int quadIndex) {
        return faceDirs[quadIndex] & 0xFF;
    }

    public float centerBlockOffsetX() {
        return centerBlockOffsetX;
    }

    public float centerBlockOffsetY() {
        return centerBlockOffsetY;
    }

    public float centerBlockOffsetZ() {
        return centerBlockOffsetZ;
    }

    @Override
    public String toString() {
        return "VoxelTile[tile=(" + tileX + "," + tileY + "," + tileZ + "), quads=" + quadCount + "]";
    }
}
