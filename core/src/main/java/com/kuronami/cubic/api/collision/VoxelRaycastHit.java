package com.kuronami.cubic.api.collision;

import com.kuronami.cubic.api.voxel.VoxelTile;

/**
 * Immutable result of a 3D-DDA voxel raycast hit against a {@link VoxelCollider}.
 */
public final class VoxelRaycastHit {
    /** Returned for {@link #faceDir()} when the ray origin starts inside an occupied voxel. */
    public static final int FACE_INSIDE = -1;

    private final int vx;
    private final int vy;
    private final int vz;
    private final int faceDir;
    private final double distance;
    private final double hitX;
    private final double hitY;
    private final double hitZ;

    public VoxelRaycastHit(
            int vx, int vy, int vz,
            int faceDir,
            double distance,
            double hitX, double hitY, double hitZ) {
        if (faceDir < FACE_INSIDE || faceDir > VoxelTile.FACE_NEG_Z) {
            throw new IllegalArgumentException("Invalid faceDir: " + faceDir);
        }
        if (!Double.isFinite(distance) || distance < 0.0) {
            throw new IllegalArgumentException("distance must be finite and >= 0: " + distance);
        }
        if (!Double.isFinite(hitX) || !Double.isFinite(hitY) || !Double.isFinite(hitZ)) {
            throw new IllegalArgumentException("hit coordinates must be finite");
        }
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
        this.faceDir = faceDir;
        this.distance = distance;
        this.hitX = hitX;
        this.hitY = hitY;
        this.hitZ = hitZ;
    }

    public int vx() {
        return vx;
    }

    public int vy() {
        return vy;
    }

    public int vz() {
        return vz;
    }

    /**
     * Outward face direction entered by the ray ({@code VoxelTile.FACE_POS_X..FACE_NEG_Z}),
     * or {@link #FACE_INSIDE} ({@code -1}) if the ray started inside the voxel.
     */
    public int faceDir() {
        return faceDir;
    }

    public double distance() {
        return distance;
    }

    public double hitX() {
        return hitX;
    }

    public double hitY() {
        return hitY;
    }

    public double hitZ() {
        return hitZ;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof VoxelRaycastHit other)) {
            return false;
        }
        return vx == other.vx
                && vy == other.vy
                && vz == other.vz
                && faceDir == other.faceDir
                && Double.compare(distance, other.distance) == 0
                && Double.compare(hitX, other.hitX) == 0
                && Double.compare(hitY, other.hitY) == 0
                && Double.compare(hitZ, other.hitZ) == 0;
    }

    @Override
    public int hashCode() {
        int h = vx;
        h = 31 * h + vy;
        h = 31 * h + vz;
        h = 31 * h + faceDir;
        h = 31 * h + Double.hashCode(distance);
        h = 31 * h + Double.hashCode(hitX);
        h = 31 * h + Double.hashCode(hitY);
        h = 31 * h + Double.hashCode(hitZ);
        return h;
    }

    @Override
    public String toString() {
        return "VoxelRaycastHit[v=(" + vx + "," + vy + "," + vz + "), face=" + faceDir
                + ", dist=" + distance + ", hit=(" + hitX + "," + hitY + "," + hitZ + ")]";
    }
}
