package com.kuronami.cubic.api.voxel;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable 2D ARGB texture buffer used during voxel rasterization.
 */
public final class VoxelTexture {
    private final int width;
    private final int height;
    private final int[] argb;
    private final boolean solidEmissive;

    private VoxelTexture(int width, int height, int[] argb, boolean solidEmissive) {
        this.width = width;
        this.height = height;
        this.argb = argb;
        this.solidEmissive = solidEmissive;
    }

    public static VoxelTexture of(int width, int height, int[] argb) {
        Objects.requireNonNull(argb, "argb");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Texture dimensions must be positive: " + width + "x" + height);
        }
        long expected = (long) width * (long) height;
        if (expected > Integer.MAX_VALUE || argb.length < expected) {
            throw new IllegalArgumentException(
                    "argb array length " + argb.length + " is smaller than " + width + "x" + height);
        }
        return new VoxelTexture(width, height, Arrays.copyOf(argb, (int) expected), false);
    }

    public static VoxelTexture solid(int rgb) {
        return new VoxelTexture(1, 1, new int[] {0xFF000000 | (rgb & VoxelColor.RGB_MASK)}, false);
    }

    public static VoxelTexture solidEmissive(int rgb) {
        return new VoxelTexture(1, 1, new int[] {0xFF000000 | (rgb & VoxelColor.RGB_MASK)}, true);
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int argb(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            throw new IndexOutOfBoundsException("Texel (" + x + "," + y + ") out of bounds for " + width + "x" + height);
        }
        return argb[y * width + x];
    }

    public static boolean isTransparent(int argb) {
        return (argb >>> 24) == 0;
    }

    public boolean isSolidEmissive() {
        return solidEmissive;
    }

    public int[] copyArgb() {
        return argb.clone();
    }

    /**
     * Samples the texture using strict floor-clamped texel indexing in {@code [0, 1]}.
     */
    public int sampleArgb(double u01, double v01) {
        int x = Math.min(width - 1, Math.max(0, (int) Math.floor(u01 * width)));
        int y = Math.min(height - 1, Math.max(0, (int) Math.floor(v01 * height)));
        return argb[y * width + x];
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof VoxelTexture other)) {
            return false;
        }
        return width == other.width
                && height == other.height
                && solidEmissive == other.solidEmissive
                && Arrays.equals(argb, other.argb);
    }

    @Override
    public int hashCode() {
        int h = width;
        h = 31 * h + height;
        h = 31 * h + Boolean.hashCode(solidEmissive);
        h = 31 * h + Arrays.hashCode(argb);
        return h;
    }

    @Override
    public String toString() {
        return "VoxelTexture[" + width + "x" + height + ", solidEmissive=" + solidEmissive + "]";
    }
}
