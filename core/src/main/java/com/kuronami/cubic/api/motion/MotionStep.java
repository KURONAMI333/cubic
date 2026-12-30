package com.kuronami.cubic.api.motion;

/**
 * Reusable zero-allocation step input and collision constraint POD for motion simulators.
 */
public final class MotionStep {
    public static final int MAX_COLLIDERS = 4;

    public float windX;
    public float windY;
    public float windZ;
    public double timeSec;
    public double dt;

    public boolean sphereActive;
    public double sphereX;
    public double sphereY;
    public double sphereZ;
    public double sphereRadius;

    private final double[] capsuleX = new double[MAX_COLLIDERS];
    private final double[] capsuleY0 = new double[MAX_COLLIDERS];
    private final double[] capsuleY1 = new double[MAX_COLLIDERS];
    private final double[] capsuleZ = new double[MAX_COLLIDERS];
    private final double[] capsuleRadius = new double[MAX_COLLIDERS];
    private int colliderCount;

    public boolean planeActive;
    public double planePointX;
    public double planePointY;
    public double planePointZ;
    public double planeNormalX;
    public double planeNormalY;
    public double planeNormalZ;
    public double planeMinDist;

    public boolean cylinderActive;
    public double cylinderX;
    public double cylinderZ;
    public double cylinderMinY;
    public double cylinderMaxY;
    public double cylinderRadius;

    public void setWind(float x, float y, float z) {
        this.windX = Float.isFinite(x) ? x : 0.0f;
        this.windY = Float.isFinite(y) ? y : 0.0f;
        this.windZ = Float.isFinite(z) ? z : 0.0f;
    }

    public float windMagnitude() {
        return (float) Math.sqrt((double) windX * windX + (double) windY * windY + (double) windZ * windZ);
    }

    public float windX() {
        return windX;
    }

    public float windY() {
        return windY;
    }

    public float windZ() {
        return windZ;
    }

    public double timeSec() {
        return timeSec;
    }

    public double dt() {
        return dt;
    }

    public void setSphereCollider(double x, double y, double z, double radius) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
            || !Double.isFinite(radius) || radius <= 0.0) {
            clearSphereCollider();
            return;
        }
        this.sphereX = x;
        this.sphereY = y;
        this.sphereZ = z;
        this.sphereRadius = radius;
        this.sphereActive = true;
    }

    public void clearSphereCollider() {
        this.sphereActive = false;
        this.sphereX = 0.0;
        this.sphereY = 0.0;
        this.sphereZ = 0.0;
        this.sphereRadius = 0.0;
    }

    public boolean sphereActive() {
        return sphereActive;
    }

    public double sphereX() {
        return sphereX;
    }

    public double sphereY() {
        return sphereY;
    }

    public double sphereZ() {
        return sphereZ;
    }

    public double sphereRadius() {
        return sphereRadius;
    }

    public boolean addCapsuleCollider(double x, double y0, double y1, double z, double radius) {
        if (colliderCount >= MAX_COLLIDERS) {
            return false;
        }
        if (!Double.isFinite(x) || !Double.isFinite(y0) || !Double.isFinite(y1)
            || !Double.isFinite(z) || !Double.isFinite(radius) || radius <= 0.0) {
            return false;
        }
        int idx = colliderCount++;
        capsuleX[idx] = x;
        capsuleY0[idx] = Math.min(y0, y1);
        capsuleY1[idx] = Math.max(y0, y1);
        capsuleZ[idx] = z;
        capsuleRadius[idx] = radius;
        return true;
    }

    public void clearCapsuleColliders() {
        this.colliderCount = 0;
    }

    public int colliderCount() {
        return colliderCount;
    }

    public double capsuleX(int index) {
        checkColliderIndex(index);
        return capsuleX[index];
    }

    public double capsuleY0(int index) {
        checkColliderIndex(index);
        return capsuleY0[index];
    }

    public double capsuleY1(int index) {
        checkColliderIndex(index);
        return capsuleY1[index];
    }

    public double capsuleZ(int index) {
        checkColliderIndex(index);
        return capsuleZ[index];
    }

    public double capsuleRadius(int index) {
        checkColliderIndex(index);
        return capsuleRadius[index];
    }

    public void setPlaneConstraint(
        double px,
        double py,
        double pz,
        double nx,
        double ny,
        double nz,
        double minDist
    ) {
        if (!Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)
            || !Double.isFinite(nx) || !Double.isFinite(ny) || !Double.isFinite(nz)
            || !Double.isFinite(minDist)) {
            clearPlaneConstraint();
            return;
        }
        double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len <= 1e-12) {
            clearPlaneConstraint();
            return;
        }
        this.planePointX = px;
        this.planePointY = py;
        this.planePointZ = pz;
        this.planeNormalX = nx / len;
        this.planeNormalY = ny / len;
        this.planeNormalZ = nz / len;
        this.planeMinDist = minDist;
        this.planeActive = true;
    }

    public void clearPlaneConstraint() {
        this.planeActive = false;
        this.planePointX = 0.0;
        this.planePointY = 0.0;
        this.planePointZ = 0.0;
        this.planeNormalX = 0.0;
        this.planeNormalY = 0.0;
        this.planeNormalZ = 0.0;
        this.planeMinDist = 0.0;
    }

    public boolean planeActive() {
        return planeActive;
    }

    public double planePointX() {
        return planePointX;
    }

    public double planePointY() {
        return planePointY;
    }

    public double planePointZ() {
        return planePointZ;
    }

    public double planeNormalX() {
        return planeNormalX;
    }

    public double planeNormalY() {
        return planeNormalY;
    }

    public double planeNormalZ() {
        return planeNormalZ;
    }

    public double planeMinDist() {
        return planeMinDist;
    }

    public void setCylinderExclusion(double cx, double cz, double minY, double maxY, double radius) {
        if (!Double.isFinite(cx) || !Double.isFinite(cz) || !Double.isFinite(minY)
            || !Double.isFinite(maxY) || !Double.isFinite(radius) || radius <= 0.0) {
            clearCylinderExclusion();
            return;
        }
        this.cylinderX = cx;
        this.cylinderZ = cz;
        this.cylinderMinY = Math.min(minY, maxY);
        this.cylinderMaxY = Math.max(minY, maxY);
        this.cylinderRadius = radius;
        this.cylinderActive = true;
    }

    public void clearCylinderExclusion() {
        this.cylinderActive = false;
        this.cylinderX = 0.0;
        this.cylinderZ = 0.0;
        this.cylinderMinY = 0.0;
        this.cylinderMaxY = 0.0;
        this.cylinderRadius = 0.0;
    }

    public boolean cylinderActive() {
        return cylinderActive;
    }

    public double cylinderX() {
        return cylinderX;
    }

    public double cylinderZ() {
        return cylinderZ;
    }

    public double cylinderMinY() {
        return cylinderMinY;
    }

    public double cylinderMaxY() {
        return cylinderMaxY;
    }

    public double cylinderRadius() {
        return cylinderRadius;
    }

    public void clearAllConstraints() {
        clearSphereCollider();
        clearCapsuleColliders();
        clearPlaneConstraint();
        clearCylinderExclusion();
    }

    private void checkColliderIndex(int index) {
        if (index < 0 || index >= colliderCount) {
            throw new IndexOutOfBoundsException("Collider index out of range: " + index);
        }
    }
}
