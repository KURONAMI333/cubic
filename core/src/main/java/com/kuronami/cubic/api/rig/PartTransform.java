package com.kuronami.cubic.api.rig;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable solved world transform for one rig part.
 */
public final class PartTransform {
    private final int partIndex;
    private final String partName;
    private final int ownerPartIndex;
    private final String ownerPartName;
    private final double pivotWorldX;
    private final double pivotWorldY;
    private final double pivotWorldZ;
    private final double[] worldMatrix;
    private final double[] inverseMatrix;
    private final boolean pruned;
    private final boolean selfHidden;
    private final boolean affine;

    PartTransform(
            int partIndex,
            String partName,
            int ownerPartIndex,
            String ownerPartName,
            double pivotWorldX,
            double pivotWorldY,
            double pivotWorldZ,
            double[] worldMatrix,
            double[] inverseMatrix,
            boolean pruned,
            boolean selfHidden,
            boolean affine) {
        this.partIndex = partIndex;
        this.partName = Objects.requireNonNull(partName, "partName");
        this.ownerPartIndex = ownerPartIndex;
        this.ownerPartName = Objects.requireNonNull(ownerPartName, "ownerPartName");
        this.pivotWorldX = pivotWorldX;
        this.pivotWorldY = pivotWorldY;
        this.pivotWorldZ = pivotWorldZ;
        this.worldMatrix = worldMatrix.clone();
        this.inverseMatrix = inverseMatrix.clone();
        this.pruned = pruned;
        this.selfHidden = selfHidden;
        this.affine = affine;
    }

    public int partIndex() {
        return partIndex;
    }

    public String partName() {
        return partName;
    }

    public int ownerPartIndex() {
        return ownerPartIndex;
    }

    public String ownerPartName() {
        return ownerPartName;
    }

    public double pivotWorldX() {
        return pivotWorldX;
    }

    public double pivotWorldY() {
        return pivotWorldY;
    }

    public double pivotWorldZ() {
        return pivotWorldZ;
    }

    public double[] worldMatrix() {
        return worldMatrix.clone();
    }

    public void worldMatrix(double[] out) {
        copyMatrix(worldMatrix, out);
    }

    public double[] inverseMatrix() {
        return inverseMatrix.clone();
    }

    public void inverseMatrix(double[] out) {
        copyMatrix(inverseMatrix, out);
    }

    public boolean isPruned() {
        return pruned;
    }

    public boolean isSelfHidden() {
        return selfHidden;
    }

    public boolean isVisible() {
        return !pruned && !selfHidden;
    }

    public boolean isAffine() {
        return affine;
    }

    public boolean toWorldPoint(double lx, double ly, double lz, double[] out) {
        requireOut3(out, "out");
        if (pruned || !Double.isFinite(lx) || !Double.isFinite(ly) || !Double.isFinite(lz)) {
            zero3(out);
            return false;
        }
        double x = pivotWorldX + worldMatrix[0] * lx + worldMatrix[1] * ly + worldMatrix[2] * lz;
        double y = pivotWorldY + worldMatrix[3] * lx + worldMatrix[4] * ly + worldMatrix[5] * lz;
        double z = pivotWorldZ + worldMatrix[6] * lx + worldMatrix[7] * ly + worldMatrix[8] * lz;
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            zero3(out);
            return false;
        }
        out[0] = x;
        out[1] = y;
        out[2] = z;
        return true;
    }

    public boolean toWorldDirection(double dx, double dy, double dz, double[] out) {
        requireOut3(out, "out");
        if (pruned || !Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            zero3(out);
            return false;
        }
        double x = worldMatrix[0] * dx + worldMatrix[1] * dy + worldMatrix[2] * dz;
        double y = worldMatrix[3] * dx + worldMatrix[4] * dy + worldMatrix[5] * dz;
        double z = worldMatrix[6] * dx + worldMatrix[7] * dy + worldMatrix[8] * dz;
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            zero3(out);
            return false;
        }
        out[0] = x;
        out[1] = y;
        out[2] = z;
        return true;
    }

    public boolean toLocalPoint(double wx, double wy, double wz, double[] out) {
        requireOut3(out, "out");
        if (pruned || !Double.isFinite(wx) || !Double.isFinite(wy) || !Double.isFinite(wz)) {
            zero3(out);
            return false;
        }
        double dx = wx - pivotWorldX;
        double dy = wy - pivotWorldY;
        double dz = wz - pivotWorldZ;
        double x = inverseMatrix[0] * dx + inverseMatrix[1] * dy + inverseMatrix[2] * dz;
        double y = inverseMatrix[3] * dx + inverseMatrix[4] * dy + inverseMatrix[5] * dz;
        double z = inverseMatrix[6] * dx + inverseMatrix[7] * dy + inverseMatrix[8] * dz;
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            zero3(out);
            return false;
        }
        out[0] = x;
        out[1] = y;
        out[2] = z;
        return true;
    }

    private static void copyMatrix(double[] src, double[] out) {
        if (out == null || out.length < 9) {
            throw new IllegalArgumentException("Matrix output array must have length >= 9");
        }
        System.arraycopy(src, 0, out, 0, 9);
    }

    private static void requireOut3(double[] out, String name) {
        if (out == null) {
            throw new NullPointerException(name);
        }
        if (out.length < 3) {
            throw new IllegalArgumentException(name + " must have length >= 3");
        }
    }

    private static void zero3(double[] out) {
        out[0] = 0.0;
        out[1] = 0.0;
        out[2] = 0.0;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PartTransform other)) {
            return false;
        }
        return partIndex == other.partIndex
                && ownerPartIndex == other.ownerPartIndex
                && Double.compare(pivotWorldX, other.pivotWorldX) == 0
                && Double.compare(pivotWorldY, other.pivotWorldY) == 0
                && Double.compare(pivotWorldZ, other.pivotWorldZ) == 0
                && pruned == other.pruned
                && selfHidden == other.selfHidden
                && affine == other.affine
                && partName.equals(other.partName)
                && ownerPartName.equals(other.ownerPartName)
                && Arrays.equals(worldMatrix, other.worldMatrix)
                && Arrays.equals(inverseMatrix, other.inverseMatrix);
    }

    @Override
    public int hashCode() {
        int h = partIndex;
        h = 31 * h + partName.hashCode();
        h = 31 * h + ownerPartIndex;
        h = 31 * h + ownerPartName.hashCode();
        h = 31 * h + Double.hashCode(pivotWorldX);
        h = 31 * h + Double.hashCode(pivotWorldY);
        h = 31 * h + Double.hashCode(pivotWorldZ);
        h = 31 * h + Arrays.hashCode(worldMatrix);
        h = 31 * h + Arrays.hashCode(inverseMatrix);
        h = 31 * h + Boolean.hashCode(pruned);
        h = 31 * h + Boolean.hashCode(selfHidden);
        h = 31 * h + Boolean.hashCode(affine);
        return h;
    }

    @Override
    public String toString() {
        return "PartTransform[part=" + partIndex + ":" + partName
                + ", owner=" + ownerPartIndex + ":" + ownerPartName
                + ", pivot=(" + pivotWorldX + "," + pivotWorldY + "," + pivotWorldZ + ")"
                + ", pruned=" + pruned + ", selfHidden=" + selfHidden + ", affine=" + affine + "]";
    }
}
