package com.kuronami.cubic.api.collision;

/**
 * Immutable axis-aligned bounding box in block units, optionally carrying exact inclusive integer
 * voxel coordinates.
 */
public final class Box3d {
    private final double minX;
    private final double minY;
    private final double minZ;
    private final double maxX;
    private final double maxY;
    private final double maxZ;
    private final int minVx;
    private final int minVy;
    private final int minVz;
    private final int maxVx;
    private final int maxVy;
    private final int maxVz;
    private final boolean hasVoxelCoords;

    private Box3d(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            int minVx, int minVy, int minVz,
            int maxVx, int maxVy, int maxVz,
            boolean hasVoxelCoords) {
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            throw new IllegalArgumentException("Box3d coordinates must be finite");
        }
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException("Box3d min coordinate exceeds max coordinate");
        }
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.minVx = minVx;
        this.minVy = minVy;
        this.minVz = minVz;
        this.maxVx = maxVx;
        this.maxVy = maxVy;
        this.maxVz = maxVz;
        this.hasVoxelCoords = hasVoxelCoords;
    }

    public static Box3d of(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ) {
        return new Box3d(minX, minY, minZ, maxX, maxY, maxZ, 0, 0, 0, 0, 0, 0, false);
    }

    /**
     * Creates a box spanning inclusive integer voxel coordinates {@code [minVx..maxVx] x
     * [minVy..maxVy] x [minVz..maxVz]} scaled by {@code cellSize}.
     */
    public static Box3d ofVoxels(
            int minVx, int minVy, int minVz,
            int maxVx, int maxVy, int maxVz,
            double cellSize) {
        if (minVx > maxVx || minVy > maxVy || minVz > maxVz) {
            throw new IllegalArgumentException("min voxel coordinate exceeds max voxel coordinate");
        }
        if (!(cellSize > 0.0) || !Double.isFinite(cellSize)) {
            throw new IllegalArgumentException("cellSize must be finite and positive: " + cellSize);
        }
        double x0 = minVx * cellSize;
        double y0 = minVy * cellSize;
        double z0 = minVz * cellSize;
        double x1 = ((long) maxVx + 1L) * cellSize;
        double y1 = ((long) maxVy + 1L) * cellSize;
        double z1 = ((long) maxVz + 1L) * cellSize;
        return new Box3d(x0, y0, z0, x1, y1, z1, minVx, minVy, minVz, maxVx, maxVy, maxVz, true);
    }

    public double minX() {
        return minX;
    }

    public double minY() {
        return minY;
    }

    public double minZ() {
        return minZ;
    }

    public double maxX() {
        return maxX;
    }

    public double maxY() {
        return maxY;
    }

    public double maxZ() {
        return maxZ;
    }

    public boolean hasVoxelCoords() {
        return hasVoxelCoords;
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

    public int sizeVx() {
        return hasVoxelCoords ? (maxVx - minVx + 1) : 0;
    }

    public int sizeVy() {
        return hasVoxelCoords ? (maxVy - minVy + 1) : 0;
    }

    public int sizeVz() {
        return hasVoxelCoords ? (maxVz - minVz + 1) : 0;
    }

    public double sizeX() {
        return maxX - minX;
    }

    public double sizeY() {
        return maxY - minY;
    }

    public double sizeZ() {
        return maxZ - minZ;
    }

    public double centerX() {
        return (minX + maxX) * 0.5;
    }

    public double centerY() {
        return (minY + maxY) * 0.5;
    }

    public double centerZ() {
        return (minZ + maxZ) * 0.5;
    }

    public Box3d offset(double dx, double dy, double dz) {
        return new Box3d(
                minX + dx, minY + dy, minZ + dz,
                maxX + dx, maxY + dy, maxZ + dz,
                minVx, minVy, minVz, maxVx, maxVy, maxVz, false);
    }

    public boolean intersects(Box3d other) {
        return intersects(other.minX, other.minY, other.minZ, other.maxX, other.maxY, other.maxZ);
    }

    public boolean intersects(
            double oMinX, double oMinY, double oMinZ,
            double oMaxX, double oMaxY, double oMaxZ) {
        return this.minX < oMaxX && this.maxX > oMinX
                && this.minY < oMaxY && this.maxY > oMinY
                && this.minZ < oMaxZ && this.maxZ > oMinZ;
    }

    public boolean contains(double x, double y, double z) {
        return x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && z >= minZ && z <= maxZ;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Box3d other)) {
            return false;
        }
        return hasVoxelCoords == other.hasVoxelCoords
                && minVx == other.minVx
                && minVy == other.minVy
                && minVz == other.minVz
                && maxVx == other.maxVx
                && maxVy == other.maxVy
                && maxVz == other.maxVz
                && Double.compare(minX, other.minX) == 0
                && Double.compare(minY, other.minY) == 0
                && Double.compare(minZ, other.minZ) == 0
                && Double.compare(maxX, other.maxX) == 0
                && Double.compare(maxY, other.maxY) == 0
                && Double.compare(maxZ, other.maxZ) == 0;
    }

    @Override
    public int hashCode() {
        int h = Double.hashCode(minX);
        h = 31 * h + Double.hashCode(minY);
        h = 31 * h + Double.hashCode(minZ);
        h = 31 * h + Double.hashCode(maxX);
        h = 31 * h + Double.hashCode(maxY);
        h = 31 * h + Double.hashCode(maxZ);
        if (hasVoxelCoords) {
            h = 31 * h + minVx;
            h = 31 * h + minVy;
            h = 31 * h + minVz;
            h = 31 * h + maxVx;
            h = 31 * h + maxVy;
            h = 31 * h + maxVz;
        }
        return h;
    }

    @Override
    public String toString() {
        return "Box3d[(" + minX + "," + minY + "," + minZ + ")..(" + maxX + "," + maxY + "," + maxZ + ")]";
    }
}
