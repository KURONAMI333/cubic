package com.kuronami.cubic.api.collision;

import java.util.Objects;

/**
 * Pure-Java deterministic collision pushout and moving-platform carry helper for
 * {@code CONTINUOUS} animated contraptions (such as rotating blades and piston-style pushers).
 *
 * <p>All trigonometry and vector norms use {@link StrictMath} so client and server compute identical
 * separation and carry vectors.
 */
public final class EntityCollisionHelper {
    private static final double EPS = 1e-9;

    private EntityCollisionHelper() {
    }

    /**
     * Computes a cumulative minimum-translation pushout vector separating an entity AABB from all
     * intersecting boxes of {@code collider} placed at world offset {@code (originX, originY, originZ)}.
     *
     * @param entityMinX entity AABB min X
     * @param entityMinY entity AABB min Y
     * @param entityMinZ entity AABB min Z
     * @param entityMaxX entity AABB max X
     * @param entityMaxY entity AABB max Y
     * @param entityMaxZ entity AABB max Z
     * @param collider voxel collider to test against
     * @param originX world X offset of collider origin
     * @param originY world Y offset of collider origin
     * @param originZ world Z offset of collider origin
     * @param outPush3 output array of length >= 3 receiving {@code [dx, dy, dz]}
     * @return {@code true} if the entity penetrated one or more boxes and received a non-zero pushout
     */
    public static boolean computePushOut(
            double entityMinX, double entityMinY, double entityMinZ,
            double entityMaxX, double entityMaxY, double entityMaxZ,
            VoxelCollider collider,
            double originX, double originY, double originZ,
            double[] outPush3) {
        Objects.requireNonNull(collider, "collider");
        Objects.requireNonNull(outPush3, "outPush3");
        if (outPush3.length < 3) {
            throw new IllegalArgumentException("outPush3 must have length >= 3");
        }
        outPush3[0] = 0.0;
        outPush3[1] = 0.0;
        outPush3[2] = 0.0;

        if (collider.isEmpty()) {
            return false;
        }

        // Fast broadphase check against collider bounds.
        double lMinX = entityMinX - originX;
        double lMinY = entityMinY - originY;
        double lMinZ = entityMinZ - originZ;
        double lMaxX = entityMaxX - originX;
        double lMaxY = entityMaxY - originY;
        double lMaxZ = entityMaxZ - originZ;

        double cellSize = collider.spec().cellSizeDouble();
        double bMinX = collider.bounds().minVx() * cellSize;
        double bMinY = collider.bounds().minVy() * cellSize;
        double bMinZ = collider.bounds().minVz() * cellSize;
        double bMaxX = ((long) collider.bounds().maxVx() + 1L) * cellSize;
        double bMaxY = ((long) collider.bounds().maxVy() + 1L) * cellSize;
        double bMaxZ = ((long) collider.bounds().maxVz() + 1L) * cellSize;
        if (lMaxX <= bMinX || lMinX >= bMaxX
                || lMaxY <= bMinY || lMinY >= bMaxY
                || lMaxZ <= bMinZ || lMinZ >= bMaxZ) {
            return false;
        }

        double totalPx = 0.0;
        double totalPy = 0.0;
        double totalPz = 0.0;
        boolean collided = false;

        int boxCount = collider.boxCount();
        // Up to 4 relaxation passes to resolve multi-box corners cleanly.
        for (int pass = 0; pass < 4; pass++) {
            boolean hitThisPass = false;
            for (int i = 0; i < boxCount; i++) {
                Box3d box = collider.box(i);
                double curMinX = lMinX + totalPx;
                double curMinY = lMinY + totalPy;
                double curMinZ = lMinZ + totalPz;
                double curMaxX = lMaxX + totalPx;
                double curMaxY = lMaxY + totalPy;
                double curMaxZ = lMaxZ + totalPz;

                if (!box.intersects(curMinX, curMinY, curMinZ, curMaxX, curMaxY, curMaxZ)) {
                    continue;
                }

                double penPosX = box.maxX() - curMinX;
                double penNegX = curMaxX - box.minX();
                double penPosY = box.maxY() - curMinY;
                double penNegY = curMaxY - box.minY();
                double penPosZ = box.maxZ() - curMinZ;
                double penNegZ = curMaxZ - box.minZ();

                double bestPen = penPosY;
                double px = 0.0;
                double py = penPosY;
                double pz = 0.0;

                if (penNegY < bestPen) {
                    bestPen = penNegY;
                    px = 0.0;
                    py = -penNegY;
                    pz = 0.0;
                }
                if (penPosX < bestPen) {
                    bestPen = penPosX;
                    px = penPosX;
                    py = 0.0;
                    pz = 0.0;
                }
                if (penNegX < bestPen) {
                    bestPen = penNegX;
                    px = -penNegX;
                    py = 0.0;
                    pz = 0.0;
                }
                if (penPosZ < bestPen) {
                    bestPen = penPosZ;
                    px = 0.0;
                    py = 0.0;
                    pz = penPosZ;
                }
                if (penNegZ < bestPen) {
                    bestPen = penNegZ;
                    px = 0.0;
                    py = 0.0;
                    pz = -penNegZ;
                }

                if (bestPen > EPS) {
                    totalPx += px;
                    totalPy += py;
                    totalPz += pz;
                    hitThisPass = true;
                    collided = true;
                }
            }
            if (!hitThisPass) {
                break;
            }
        }

        outPush3[0] = totalPx;
        outPush3[1] = totalPy;
        outPush3[2] = totalPz;
        return collided;
    }

    /**
     * Returns {@code true} if an entity AABB is standing on top of any surface box of
     * {@code collider} within vertical tolerance {@code yTolerance}.
     */
    public static boolean isStandingOn(
            double entityMinX, double entityMinY, double entityMinZ,
            double entityMaxX, double entityMaxY, double entityMaxZ,
            VoxelCollider collider,
            double originX, double originY, double originZ,
            double yTolerance) {
        Objects.requireNonNull(collider, "collider");
        if (collider.isEmpty() || !Double.isFinite(yTolerance) || yTolerance < 0.0) {
            return false;
        }
        double lMinX = entityMinX - originX;
        double lMinY = entityMinY - originY;
        double lMinZ = entityMinZ - originZ;
        double lMaxX = entityMaxX - originX;
        double lMaxZ = entityMaxZ - originZ;

        for (int i = 0, n = collider.boxCount(); i < n; i++) {
            Box3d box = collider.box(i);
            if (lMaxX <= box.minX() || lMinX >= box.maxX()
                    || lMaxZ <= box.minZ() || lMinZ >= box.maxZ()) {
                continue;
            }
            double dy = lMinY - box.maxY();
            if (dy >= -yTolerance && dy <= yTolerance) {
                return true;
            }
        }
        return false;
    }

    /**
     * Computes the exact rigid-rotation displacement delta of a point {@code (px, py, pz)} rotated
     * by {@code deltaAngleRad} around {@code (pivotX, pivotY, pivotZ)} along axis
     * {@code (axisX, axisY, axisZ)} using Rodrigues' formula with {@link StrictMath}.
     */
    public static void computeRotationalCarryDelta(
            double px, double py, double pz,
            double pivotX, double pivotY, double pivotZ,
            double axisX, double axisY, double axisZ,
            double deltaAngleRad,
            double[] outDelta3) {
        Objects.requireNonNull(outDelta3, "outDelta3");
        if (outDelta3.length < 3) {
            throw new IllegalArgumentException("outDelta3 must have length >= 3");
        }
        double lenSq = axisX * axisX + axisY * axisY + axisZ * axisZ;
        if (!(lenSq > 1e-24) || !Double.isFinite(deltaAngleRad) || deltaAngleRad == 0.0) {
            outDelta3[0] = 0.0;
            outDelta3[1] = 0.0;
            outDelta3[2] = 0.0;
            return;
        }
        double invLen = 1.0 / StrictMath.sqrt(lenSq);
        double kx = axisX * invLen;
        double ky = axisY * invLen;
        double kz = axisZ * invLen;

        double rx = px - pivotX;
        double ry = py - pivotY;
        double rz = pz - pivotZ;

        double cos = StrictMath.cos(deltaAngleRad);
        double sin = StrictMath.sin(deltaAngleRad);
        double oneMinusCos = 1.0 - cos;

        double cx = ky * rz - kz * ry;
        double cy = kz * rx - kx * rz;
        double cz = kx * ry - ky * rx;
        double dot = kx * rx + ky * ry + kz * rz;

        double nrx = rx * cos + cx * sin + kx * dot * oneMinusCos;
        double nry = ry * cos + cy * sin + ky * dot * oneMinusCos;
        double nrz = rz * cos + cz * sin + kz * dot * oneMinusCos;

        outDelta3[0] = nrx - rx;
        outDelta3[1] = nry - ry;
        outDelta3[2] = nrz - rz;
    }
}
