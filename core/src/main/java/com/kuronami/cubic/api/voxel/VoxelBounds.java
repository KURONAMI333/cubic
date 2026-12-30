package com.kuronami.cubic.api.voxel;

/**
 * Immutable axis-aligned bounding box in both integer voxel coordinates and block-unit coordinates.
 */
public final class VoxelBounds {
    public static final VoxelBounds EMPTY = new VoxelBounds();

    private final boolean empty;
    private final int minVx;
    private final int minVy;
    private final int minVz;
    private final int maxVx;
    private final int maxVy;
    private final int maxVz;
    private final float minX;
    private final float minY;
    private final float minZ;
    private final float maxX;
    private final float maxY;
    private final float maxZ;

    private VoxelBounds() {
        this.empty = true;
        this.minVx = 0;
        this.minVy = 0;
        this.minVz = 0;
        this.maxVx = 0;
        this.maxVy = 0;
        this.maxVz = 0;
        this.minX = 0.0f;
        this.minY = 0.0f;
        this.minZ = 0.0f;
        this.maxX = 0.0f;
        this.maxY = 0.0f;
        this.maxZ = 0.0f;
    }

    private VoxelBounds(int minVx, int minVy, int minVz, int maxVx, int maxVy, int maxVz, double cellSize) {
        if (minVx > maxVx || minVy > maxVy || minVz > maxVz) {
            throw new IllegalArgumentException("min voxel coordinate exceeds max voxel coordinate");
        }
        if (!(cellSize > 0.0) || !Double.isFinite(cellSize)) {
            throw new IllegalArgumentException("cellSize must be finite and positive, got: " + cellSize);
        }
        this.empty = false;
        this.minVx = minVx;
        this.minVy = minVy;
        this.minVz = minVz;
        this.maxVx = maxVx;
        this.maxVy = maxVy;
        this.maxVz = maxVz;
        this.minX = (float) (minVx * cellSize);
        this.minY = (float) (minVy * cellSize);
        this.minZ = (float) (minVz * cellSize);
        this.maxX = (float) (((long) maxVx + 1L) * cellSize);
        this.maxY = (float) (((long) maxVy + 1L) * cellSize);
        this.maxZ = (float) (((long) maxVz + 1L) * cellSize);
    }

    public static VoxelBounds of(int minVx, int minVy, int minVz, int maxVx, int maxVy, int maxVz, float cellSize) {
        return new VoxelBounds(minVx, minVy, minVz, maxVx, maxVy, maxVz, cellSize);
    }

    public static VoxelBounds of(int minVx, int minVy, int minVz, int maxVx, int maxVy, int maxVz, double cellSize) {
        return new VoxelBounds(minVx, minVy, minVz, maxVx, maxVy, maxVz, cellSize);
    }

    public boolean isEmpty() {
        return empty;
    }

    public int minVx() {
        return minVx;
    }

    public int minVy() {
        return minVy;
    }

    public int minVz() {
        return minVz;
    }

    public int maxVx() {
        return maxVx;
    }

    public int maxVy() {
        return maxVy;
    }

    public int maxVz() {
        return maxVz;
    }

    public float minX() {
        return minX;
    }

    public float minY() {
        return minY;
    }

    public float minZ() {
        return minZ;
    }

    public float maxX() {
        return maxX;
    }

    public float maxY() {
        return maxY;
    }

    public float maxZ() {
        return maxZ;
    }

    public int sizeVx() {
        return empty ? 0 : (maxVx - minVx + 1);
    }

    public int sizeVy() {
        return empty ? 0 : (maxVy - minVy + 1);
    }

    public int sizeVz() {
        return empty ? 0 : (maxVz - minVz + 1);
    }

    public float centerX() {
        return empty ? 0.0f : (minX + maxX) * 0.5f;
    }

    public float centerY() {
        return empty ? 0.0f : (minY + maxY) * 0.5f;
    }

    public float centerZ() {
        return empty ? 0.0f : (minZ + maxZ) * 0.5f;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof VoxelBounds other)) {
            return false;
        }
        return empty == other.empty
                && minVx == other.minVx
                && minVy == other.minVy
                && minVz == other.minVz
                && maxVx == other.maxVx
                && maxVy == other.maxVy
                && maxVz == other.maxVz
                && Float.compare(minX, other.minX) == 0
                && Float.compare(minY, other.minY) == 0
                && Float.compare(minZ, other.minZ) == 0
                && Float.compare(maxX, other.maxX) == 0
                && Float.compare(maxY, other.maxY) == 0
                && Float.compare(maxZ, other.maxZ) == 0;
    }

    @Override
    public int hashCode() {
        if (empty) {
            return 0;
        }
        int h = minVx;
        h = 31 * h + minVy;
        h = 31 * h + minVz;
        h = 31 * h + maxVx;
        h = 31 * h + maxVy;
        h = 31 * h + maxVz;
        h = 31 * h + Float.hashCode(minX);
        h = 31 * h + Float.hashCode(maxX);
        return h;
    }

    @Override
    public String toString() {
        if (empty) {
            return "VoxelBounds[EMPTY]";
        }
        return "VoxelBounds[v=(" + minVx + "," + minVy + "," + minVz + ")..("
                + maxVx + "," + maxVy + "," + maxVz + "), b=("
                + minX + "," + minY + "," + minZ + ")..(" + maxX + "," + maxY + "," + maxZ + ")]";
    }
}
