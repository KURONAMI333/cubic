package com.kuronami.cubic.api.collision;

/**
 * Immutable raycast result carrying both the underlying voxel hit and the owning part.
 */
public final class PartRaycastHit {
    private final VoxelRaycastHit voxelHit;
    private final int partIndex;
    private final String partName;
    private final boolean hasLocalHit;
    private final double localHitX;
    private final double localHitY;
    private final double localHitZ;

    public PartRaycastHit(
            VoxelRaycastHit voxelHit,
            int partIndex,
            String partName,
            boolean hasLocalHit,
            double localHitX,
            double localHitY,
            double localHitZ) {
        if (voxelHit == null) {
            throw new NullPointerException("voxelHit");
        }
        if (partIndex < 0) {
            throw new IllegalArgumentException("partIndex must be >= 0: " + partIndex);
        }
        if (partName == null) {
            throw new NullPointerException("partName");
        }
        if (!Double.isFinite(localHitX)
                || !Double.isFinite(localHitY)
                || !Double.isFinite(localHitZ)) {
            throw new IllegalArgumentException("Local hit coordinates must be finite");
        }
        this.voxelHit = voxelHit;
        this.partIndex = partIndex;
        this.partName = partName;
        this.hasLocalHit = hasLocalHit;
        this.localHitX = localHitX;
        this.localHitY = localHitY;
        this.localHitZ = localHitZ;
    }

    public VoxelRaycastHit voxelHit() {
        return voxelHit;
    }

    public int partIndex() {
        return partIndex;
    }

    public String partName() {
        return partName;
    }

    public boolean hasLocalHit() {
        return hasLocalHit;
    }

    public double localHitX() {
        return localHitX;
    }

    public double localHitY() {
        return localHitY;
    }

    public double localHitZ() {
        return localHitZ;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PartRaycastHit other)) {
            return false;
        }
        return partIndex == other.partIndex
                && hasLocalHit == other.hasLocalHit
                && voxelHit.equals(other.voxelHit)
                && partName.equals(other.partName)
                && Double.compare(localHitX, other.localHitX) == 0
                && Double.compare(localHitY, other.localHitY) == 0
                && Double.compare(localHitZ, other.localHitZ) == 0;
    }

    @Override
    public int hashCode() {
        int h = voxelHit.hashCode();
        h = 31 * h + partIndex;
        h = 31 * h + partName.hashCode();
        h = 31 * h + Boolean.hashCode(hasLocalHit);
        h = 31 * h + Double.hashCode(localHitX);
        h = 31 * h + Double.hashCode(localHitY);
        h = 31 * h + Double.hashCode(localHitZ);
        return h;
    }

    @Override
    public String toString() {
        return "PartRaycastHit[part=" + partIndex + ":" + partName
                + ", voxel=" + voxelHit
                + ", local=" + (hasLocalHit
                        ? "(" + localHitX + "," + localHitY + "," + localHitZ + ")"
                        : "none") + "]";
    }
}
